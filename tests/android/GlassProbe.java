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
  private boolean matrix, ramp;
  private int appearance;
  private final StringBuilder output = new StringBuilder();

  @Override public void onCreate(Bundle args) {
    super.onCreate(args);
    matrix = "yes".equals(args.getString("matrix"));
    ramp = "yes".equals(args.getString("ramp"));
    start();
  }

  private void sample(String name, LiquidGlassPreset preset, boolean dark, int w, int h,
                      float radius, String ink) throws Exception {
    LiquidGlassDrawable plate = new LiquidGlassDrawable(1f, preset, radius, dark, false);
    plate.setBounds(0, 0, w, h);
    if (matrix) {
      plate.setAiry(appearance == 1);
      plate.setOpaque(appearance == 2);
    }
    if (Build.VERSION.SDK_INT >= 33) {
      java.lang.reflect.Field shader = LiquidGlassDrawable.class.getDeclaredField("runtimeShader");
      shader.setAccessible(true);
      if (shader.get(plate) == null) throw new IllegalStateException("AGSL unavailable");
    }
    for (int gray : ramp ? new int[] {0, 1, 2} : new int[] {0, 128, 255}) {
      Bitmap source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      if (ramp) {
        // Calibrate red at both endpoints, then encode the Y coordinate at nearly constant luma.
        for (int y = 0; y < h; y++) {
          int red = 16 + 4 * (gray == 2 ? y : gray * (h - 1));
          int color = Color.rgb(red, 192 - Math.round(.298f * red), 110);
          for (int x = 0; x < w; x++) source.setPixel(x, y, color);
        }
      } else source.eraseColor(Color.rgb(gray, gray, gray));
      plate.updateBackdrop(source, true);
      Picture picture = new Picture();
      Canvas canvas = picture.beginRecording(w, h);
      plate.draw(canvas);
      picture.endRecording();
      Bitmap rendered = Bitmap.createBitmap(picture, w, h, Bitmap.Config.HARDWARE);
      Bitmap pixels = rendered.copy(Bitmap.Config.ARGB_8888, false);
      if (ramp) {
        for (int y : new int[] {2, 4, 8, 25, 41, 45, 47}) {
          int px = pixels.getPixel(w / 2, y);
          if (Color.alpha(px) != 255) throw new IllegalStateException("Transparent ramp sample");
          output.append(gray).append(',').append(y).append(',').append(Color.red(px)).append('\n');
        }
        pixels.recycle();
        rendered.recycle();
        continue;
      }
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

  private void sampleMatrix() throws Exception {
    String[] names = {"dock", "search", "reader", "panel", "translate", "page"};
    LiquidGlassPreset[] kinds = {LiquidGlassPreset.FLOATING_DOCK, LiquidGlassPreset.FROSTED_BAR,
        LiquidGlassPreset.READER_CAPSULE, LiquidGlassPreset.READER_DRAWER,
        LiquidGlassPreset.CLEAR_LENS, LiquidGlassPreset.SUBTLE_PILL};
    int[][] dimensions = {{288,68,34}, {240,44,22}, {292,96,32}, {142,156,28}, {50,50,25}, {72,28,14}};
    for (appearance = 0; appearance < 3; appearance++) {
      for (int i = 0; i < kinds.length; i++) {
        int[] size = dimensions[i];
        for (boolean dark : new boolean[] {false, true}) {
          sample(appearance + "-" + names[i] + (dark ? "-dark" : "-light"), kinds[i], dark,
              size[0], size[1], size[2], dark ? "#E1EAF8" : "#151B26");
        }
      }
    }
  }

  @Override public void onStart() {
    Bundle result = new Bundle();
    int code = Activity.RESULT_OK;
    try {
      output.append(ramp ? "input,y,red\n" : "case,gray,center,ink,contrast\n");
      if (ramp) sample("translate", LiquidGlassPreset.CLEAR_LENS, true, 50, 50, 25, "#FFFFFF");
      else if (matrix) sampleMatrix();
      else {
        sample("search-light", LiquidGlassPreset.FROSTED_BAR, false, 240, 44, 22, "#151B26");
        sample("search-dark", LiquidGlassPreset.FROSTED_BAR, true, 240, 44, 22, "#EEF2F8");
        sample("page", LiquidGlassPreset.SUBTLE_PILL, true, 72, 28, 14, "#E1EAF8");
        sample("translate", LiquidGlassPreset.CLEAR_LENS, true, 50, 50, 25, "#FFFFFF");
      }
      output.append("GLASS SAMPLED API ").append(Build.VERSION.SDK_INT);
    } catch (Throwable e) {
      output.append(Log.getStackTraceString(e));
      code = Activity.RESULT_CANCELED;
    }
    result.putString("stream", "\n" + output);
    finish(code, result);
  }
}
