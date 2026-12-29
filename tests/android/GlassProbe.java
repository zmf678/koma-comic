package org.koma.audit;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Picture;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import com.arkreader.comic.ui.LiquidGlassDrawable;
import com.arkreader.comic.ui.LiquidGlassPreset;
import java.util.Locale;

// Compare a v1.6.0 ink swatch with the actual drawable on a uniform input.
// This deliberately bypasses screen capture, the binder, glyphs and text shadows.
public class GlassProbe extends Instrumentation {
  private final StringBuilder output = new StringBuilder();

  @Override public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  private void sample(String name, LiquidGlassPreset preset, boolean dark, int w, int h,
                      float radius, String ink) throws Exception {
    LiquidGlassDrawable plate = new LiquidGlassDrawable(1f, preset, radius, dark, false);
    plate.setBounds(0, 0, w, h);
    if (Build.VERSION.SDK_INT >= 33) {
      java.lang.reflect.Field shader = LiquidGlassDrawable.class.getDeclaredField("runtimeShader");
      shader.setAccessible(true);
      if (shader.get(plate) == null) throw new IllegalStateException("AGSL unavailable");
    }
    for (int gray : new int[] {0, 128, 255}) {
      Bitmap source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      source.eraseColor(Color.rgb(gray, gray, gray));
      plate.updateBackdrop(source, true);
      Picture picture = new Picture();
      Canvas canvas = picture.beginRecording(w, h);
      plate.draw(canvas);
      picture.endRecording();
      Bitmap rendered = Bitmap.createBitmap(picture, w, h, Bitmap.Config.HARDWARE);
      Bitmap pixels = rendered.copy(Bitmap.Config.ARGB_8888, false);
      int center = pixels.getPixel(w / 2, h / 2);
      if (Color.alpha(center) != 255) throw new IllegalStateException("Expected opaque center");
      double x = Color.luminance(Color.parseColor(ink)) + 0.05;
      double y = Color.luminance(center) + 0.05;
      output.append(String.format(Locale.ROOT, "%s,%d,#%06X,%s,%.2f%n",
          name, gray, center & 0xffffff, ink, Math.max(x, y) / Math.min(x, y)));
      pixels.recycle();
      rendered.recycle();
    }
  }

  @Override public void onStart() {
    Bundle result = new Bundle();
    int code = Activity.RESULT_OK;
    try {
      output.append("case,gray,center,ink,contrast\n");
      sample("search-light", LiquidGlassPreset.FROSTED_BAR, false, 240, 44, 22, "#151B26");
      sample("search-dark", LiquidGlassPreset.FROSTED_BAR, true, 240, 44, 22, "#EEF2F8");
      sample("page", LiquidGlassPreset.SUBTLE_PILL, true, 72, 28, 14, "#E1EAF8");
      sample("translate", LiquidGlassPreset.CLEAR_LENS, true, 50, 50, 25, "#FFFFFF");
      output.append("GLASS SAMPLED API ").append(Build.VERSION.SDK_INT);
    } catch (Throwable e) {
      output.append(Log.getStackTraceString(e));
      code = Activity.RESULT_CANCELED;
    }
    result.putString("stream", "\n" + output);
    finish(code, result);
  }
}
