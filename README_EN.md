# 页光 Koma

<p>
  <img src="app/src/main/res/drawable-nodpi/ic_koma_logo.png" alt="KomaComic Icon" width="96" />
</p>

[中文](README.md) | **English**

**Koma** is an open-source online-source, local, and WebDAV comic/manga reader built for Windows and Android tablets and phones. Named after the comic panel (*Koma*), it features a built-in Venera-compatible JavaScript comic source engine, adaptive portrait/landscape double-page reading on large screens, and an edge-to-edge distraction-free interface—no ads, no expiration popups, and no third-party tracking SDKs.

> Package ID: `com.arkreader.comic` · Minimum SDK: Android 9.0 (API 28) · Target SDK: Android 14 (API 34)

---

## Features

### 1. Built-in Venera-Compatible Comic Sources & Collections (`作品集`)
- **Built-in JS Comic Source Runtime & Repository Subscription**:
  - Zero-dependency Android `WebView` / Windows `WebView2` + native HTTP/Cookie/Crypto/DOM bridge compatible with standard Venera / Venera-Next `ComicSource` JS scripts and `index.json` repositories.
  - Includes 65 sources. Komiic chapter reading requires a source account. Source management and sign-in are available in Settings.
  - Home remembers the last source, shows channels as horizontal tabs, and loads the next page as you scroll. Online favorites retain cached covers and summaries.
- **Collections & Privacy Lock**:
  - Group imported comics into local Collections (`作品集`), optionally hiding private collections from the Local gallery.
  - Protect any collection with a **Numeric PIN** or system **`BiometricPrompt` fingerprint lock** (with optional 2-second quick relock).

### 2. Multi-Source Local / WebDAV Libraries & Formats
- **Local Directories (SAF)**: Persistent Storage Access Framework (`OpenDocumentTree`) permissions for internal storage and SD cards, with optional `.nomedia` creation and custom cover filenames.
- **WebDAV** supports read-only access on both platforms. Enter the final folder URL and credentials, test it, then save and scan. The server must allow PROPFIND and GET. Use HTTPS and a single origin. Both apps index root images and scan up to eight levels of folders.
- Android supports multiple repositories and groups nested folders as chapters. Windows supports one WebDAV connection and lists image folders separately. Windows protects the saved password with the current user account. Re-enter credentials after moving to another machine or account. Reading progress is local to each device.
- Images are loaded on demand. Archives and PDFs are downloaded to a local cache before reading. Re-scan to pick up changes. A large archive may only get its cover after opening it.
- Android keeps reading records when files are temporarily unavailable. Rescan after connectivity or file access returns. Windows restores both the page and the position within it in continuous scrolling mode.
- **Supported Formats**:
  - Online comic source streams (`ComicFormat.ONLINE`)
  - Local / remote image folders (`jpg` / `jpeg` / `png` / `webp` / `bmp` / `gif`)
  - ZIP, CBZ and image-based EPUB, with OPF spine ordering for XHTML and SVG image references
  - Native PDF rendering on Android and Windows

### 3. Immersive Reader & Floating Capsule Menu
- **Edge-to-Edge Fullscreen with Transparent Status Bar Reveal**: Hides system status and navigation bars completely during reading, revealing a clean transparent status bar over a subtle top gradient only when tapping the center of the screen to open the menu.
- **Floating Rounded Capsule Menu & Spread Pairing Pill**: Minimalist dark floating bottom capsule (progress seek bar, previous/next chapter, hexagon reader settings, bookmarks, chapters directory) topped by the **Change Spread Pairing (`更改跨页匹配`)** floating pill.
- **Android auto spread** works in continuous and horizontal modes. Native spreads are shown individually. Skip blank pages in the reader without renumbering bookmarks.
- **Windows quality and margins** adjust image decoding and crop detected white borders. Enable chapter comments for supported online sources to browse the discussion at the end of an episode.
- **Customizable Per-Comic Reader Profiles**: Vertical continuous scroll, Horizontal LTR, Horizontal RTL, pinch/double-tap zoom, customizable tap zones, volume-key flipping, smart white-margin trimming, blank-page detection, and bookmarks.

### 4. Translation and Appearance

Enable Liquid Glass in Settings under Appearance. It is off on fresh installs and respects your previous choice on upgrade. Cover titles sit below the artwork. Floating navigation follows the scrolling content, and the page number and translation button adjust their text color to the underlying page.

Starting in v1.6.2, choose Standard, Translucent, or Reduce Transparency under Glass Appearance. With animations enabled, the home search field and tools merge as you scroll down and separate as you scroll up on Android 13+ and Windows systems with shader support. The reader adjusts the upper and lower toolbars independently and hides the corner page count while the controls are visible.

Release builds follow system animation preferences. The separate glass preview keeps its own library. See the [design guidelines](DESIGN.md) and [motion comparison](docs/liquid-glass/dynamics/README.md) (in Chinese).

- **Direct API.** On Windows or Android, enter the provider's OpenAI-compatible API address and API key, then fetch the model list or enter a model ID. Enable image input to translate pages with a vision model and render the result on the device. With image input disabled, paste or type the source text in the reader. Reasoning effort defaults to the provider's setting.
- **Existing translation server.** The server-default option still accepts [manga-image-translator](https://github.com/zyddnys/manga-image-translator) services. Custom text and vision modes still support [manga-translator-ui](https://github.com/hgmzhn/manga-translator-ui) services with per-request model settings.

Test the configuration before saving. The reader's Translate button opens a floating translation control with a seven-day token chart and pretranslation settings. Pretranslation is off by default and can cover the next 1–5 pages in the current chapter. The chart uses token counts reported by the API and includes reasoning tokens within output tokens.

The profile shows the last seven days of reading. Select a date to see the works read that day, or switch to all-time totals. Feedback creates a GitHub issue in the app and shows its number. It requires a GitHub token with permission to create issues for this repository, which can be saved locally in encrypted form. Browsing state is restored when returning to a source in the same session.


---

## Project Structure

```text
koma-comic/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/                             # Clean-room Venera JS host shim & built-in comic sources
│       │   ├── java/com/arkreader/comic/
│       │   │   ├── ArkReaderApp.kt                 # Application entry point & singletons (DB / Prefs / Cache / VeneraRuntime)
│       │   │   ├── data/                           # Models, SQLite DatabaseHelper & SharedPreferences
│       │   │   ├── engine/                         # Venera JS runtime, repo client, WebDAV/PDF/ZIP & spread engine
│       │   │   └── ui/                             # Home feeds, source manager, detail view, reader, collections & settings UIs
│       │   └── res/                                # Tablet/phone responsive layouts, themes & icon assets
│       └── test/java/com/arkreader/comic/
│           └── CoreEngineTest.kt                   # Core engine & script parser unit tests
├── windows/                                        # Native Windows desktop host (WPF DirectX + Per-Monitor V2 High-DPI + background JS engine)
│   ├── Program.cs
│   ├── app.manifest
│   └── build-windows.ps1
├── build.gradle.kts
├── gradle.properties
├── settings.gradle.kts
└── LICENSE
```

---

## Build & Installation

### Windows Desktop (Portable x64)

#### Prerequisites
- Windows 10 / 11 (x64) with .NET Framework 4.8, system WinMetadata and Microsoft Edge WebView2 Runtime
- Building the icon requires Python 3 and Pillow.

#### Build Steps
```powershell
powershell -ExecutionPolicy Bypass -File windows/build-windows.ps1
# Or via Gradle:
gradle assembleWindows
```
Portable output: `build/windows/KomaComic-windows-x64/KomaComic.exe`  
Release archive: `build/release/KomaComic-v1.6.2-windows-x64.zip`

The Windows build script stages the distribution separately and preserves existing portable data. Extract the ZIP outside the build directory for daily use so that cleaning build outputs will leave your reading history intact.

---

### Android Prerequisites
- **JDK**: Java 17 or Java 21
- **Android SDK**: Compile/Target SDK 34 (`platforms;android-34`, `build-tools;34.0.0`)
- **Gradle**: 8.7+

### Steps

1. Create `local.properties` in the project root pointing to your Android SDK (Windows example):
   ```properties
   sdk.dir=D\:\\Android
   ```
2. Run unit tests and build the Debug APK:
   ```bash
   gradle testDebugUnitTest assembleDebug --no-daemon
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`
3. Install onto a connected tablet or phone via ADB:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

---

## License

Released under the [MIT License](LICENSE).
