# 页光 Koma

<p>
  <img src="app/src/main/res/drawable-nodpi/ic_koma_logo.png" alt="KomaComic Icon" width="96" />
</p>

**中文** | [English](README_EN.md)

**页光 Koma** 是一款面向 Windows、Android 平板与手机的开源本地/WebDAV 与在线漫画阅读器，取名自日语漫画“分格（Koma）”概念，专注多源漫画阅读、平板竖单横双自适应分屏阅读与纯粹无干扰体验——无广告、无过期弹窗、无任何第三方统计分析。

> 包名：`com.arkreader.comic` · 最低支持：Android 9.0 (API 28) · 目标版本：Android 14 (API 34)

---

## 核心特性

### 1. 内置 Venera 兼容动漫源 & 作品集系统
- **内置在线动漫源 + 标准 Venera 源仓库订阅**：
  - 内置轻量无依赖 JS 运行时 (`WebView` / Windows `WebView2` + 原生 Cookie/AES/Hash 桥接)，直接兼容 Venera / Venera-Next 标准 `ComicSource` JS 脚本与 `index.json` 源仓库订阅。
  - **内置 65 个漫画源**，包括再漫画、快看漫画、禁漫天堂与 Komiic。Komiic 的阅读章节需要源账号，可在「设置 → 漫画源与登录」登录。
  - 首页记住上次漫画源，栏目横排，滚动自动续页。在线收藏与本地书架分别管理；已缓存的封面和简介可离线查看。
- **作品集与隐私加密**：
  - 自定义作品集分组，支持从「本地全部」隐藏隐私作品集。
  - 支持 **数字 PIN 密码锁** 与系统 **`BiometricPrompt` 指纹/生物识别锁**（可选切出后台 2 秒自动重锁）。

### 2. 多来源本地/云端仓库与格式支持
- **本地目录 (SAF)**：通过 Android Storage Access Framework (`OpenDocumentTree`) 持久化授权访问内置存储与 SD 卡目录，支持自定义封面文件名、在相册屏蔽扫描 (`.nomedia`)。
- **WebDAV 网盘仓库**。在设置中打开仓库管理，填写最终的 HTTP 或 HTTPS 目录地址和账号，测试成功后选择「保存并扫描」。Windows 和 Android 都会在书架展示远端作品，支持带 Basic 认证的图片、压缩包与 PDF。两端均为只读访问，建议使用 HTTPS。
- **书库与续读**：Android 重扫遇到暂时无法读取的书时保留原有记录。恢复文件或网络后可重新扫描。Windows 连续滚动会保存页码与页内位置。
- **多格式解析引擎**：
  - 图片文件夹 (`jpg` / `jpeg` / `png` / `webp` / `bmp` / `gif`)
  - 压缩包漫画（ZIP、CBZ）和图片型 EPUB。优先按 OPF spine 的顺序读取 XHTML 或 SVG 引用的图片。
  - PDF 漫画（Android 使用 PdfRenderer，Windows 使用系统 PDF 渲染接口）。

### WebDAV 使用说明

- Android 可以添加多个仓库，一级目录下的子目录按章节显示。Windows 同时连接一个 WebDAV 仓库，每个图片目录按独立作品显示，标题包含上级目录。两端都可扫描根目录图片以及最多八层子目录。
- 远端图片按需获取，封面与正文优先复用同一版本。压缩包和 PDF 需要下载到本地缓存后阅读。大文件的封面可能需要打开作品后才显示。文件更新后请重新扫描，连接异常时保留已有索引和进度。服务器应支持 PROPFIND 和 GET，使用同一协议、主机和端口。请直接配置最终地址。
- Windows 的 WebDAV 密码使用当前 Windows 账户保护。把便携目录迁移到另一账户或设备时，请重新输入密码。断开连接会移除旧仓库的书架索引，保留阅读记录。双端分别保存阅读进度，暂未提供跨设备同步。

### 3. 沉浸式平板阅读器与悬浮胶囊 UI
- **全屏沉浸与透明状态栏**：阅读时彻底隐藏系统状态栏与导航栏，点击屏幕中央呼出菜单时才以透明状态栏渐变浮层显示系统时间与章节标题，最大化阅读视野。
- **悬浮圆角胶囊菜单 + 跨页匹配胶囊**：采用居中半透明暗色圆角胶囊控制栏（含进度条、上/下一章切换、阅读设置、书签与章节目录）以及右上方 **「更改跨页匹配」** 悬浮按键。
- **Android 自动双页**。连续滚动和水平翻页都支持竖屏单页、横屏双页。阅读时识别宽图，原生跨页独立显示。阅读器内可以切换跳过空白页，原始文件和书签页码保持不变。
- **Windows 阅读设置**。三档画质按视口改变解码尺寸，去白边按图像内容裁剪。当在线漫画源提供单话评论接口时，可启用「展示单话评论页」，在章末查看、翻页和重试。
- **高度可定制阅读配置**：垂直连续滚动、水平从左到右 (LTR)、水平从右到左 (RTL / 日漫)、多种点击翻页区、音量键翻页、智能白边裁剪、空白页跳过、背景色及自定义分页参数。

### 4. 漫画翻译与外观

在设置中开启「液态玻璃」。Android 位于「外观与显示」，Windows 位于「外观主题」。全新安装默认关闭，升级保留原设置。首页搜索栏和导航会随滚动内容变化，书名显示在封面下方。阅读器的页码和译球可根据页图明暗调整字色。自定义壁纸保持清晰。

从 v1.6.2 起，可在「玻璃外观」里选「标准」「通透」或「降低透明度」。前两档根据背景调整材质，后一档使用稳定底色。Android 13 及以上与支持着色器的 Windows 设备上，开启动画后，下滚首页时搜索和快捷工具会逐渐合拢，向上滚动即可分开。阅读器上下栏分别根据页图明暗调整字色，展开工具时只显示一处页码。

正式版跟随系统动画设置。独立预览版的书库不会自动合并进正式版。详见[动态效果对照](docs/liquid-glass/dynamics/README.md)、[材料与验收](docs/liquid-glass/redesign.md)和[设计约定](DESIGN.md)。

- **API 直连**：Windows 和 Android 均可在「设置 → 漫画翻译」选择「API 直连」。填入 OpenAI 兼容的 API 地址和 Key，可从服务商获取模型列表或手动填写模型 ID。开启「发送漫画页图片」时，请选支持图片输入的模型，应用在本机覆盖排版。关闭图片输入后，通过阅读器输入原文进行文字翻译。思考强度默认由服务商决定，其他档位需模型支持。
- **已有翻译服务**：选择「服务端默认」，填入 [manga-image-translator](https://github.com/zyddnys/manga-image-translator) 等服务的地址。支持用户模型参数的 [manga-translator-ui](https://github.com/hgmzhn/manga-translator-ui) 也可通过「自定义文本模型」或「自定义视觉模型」继续使用。

点击「测试翻译」验证配置，再点击「保存」。在阅读器选择「翻译」会显示悬浮译球。它可打开翻译菜单、查看最近 7 天的 Token 用量，或进入「翻译设置」。预翻译默认关闭，启用后可提前处理本章后续 1–5 页。Token 统计使用 API 响应里的实际用量，思考 Token 计在输出内。

左上角头像打开个人页，可查看近七天、当日和累计阅读时长，并按日期筛选作品明细。问题反馈在应用内提交到 GitHub Issues，首次需填写可向本仓库创建 Issue 的 GitHub Token，可选在本机加密保存。提交成功后显示 Issue 编号。切回漫画源时，浏览列表及位置保存在会话中。


---

## 项目结构

```text
koma-comic/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/                             # Venera JS 兼容垫片与内置开源动漫源脚本
│       │   ├── java/com/arkreader/comic/
│       │   │   ├── ArkReaderApp.kt                 # 应用入口与全局单例 (DB / Prefs / Cache / VeneraRuntime)
│       │   │   ├── data/                           # 数据模型、SQLite DatabaseHelper 与配置持久化
│       │   │   ├── engine/                         # Venera JS 运行时、源仓库订阅、本地/WebDAV/PDF/ZIP 引擎
│       │   │   └── ui/                             # 首页动漫源/本地图库、源管理、详情页、阅读器、作品集、仓库与设置界面
│       │   └── res/                                # 平板/手机自适应布局、主题配色与图标资源
│       └── test/java/com/arkreader/comic/
│           └── CoreEngineTest.kt                   # 核心引擎与源解析单元测试
├── windows/                                        # Windows 原生桌面端 (WPF DirectX + Per-Monitor V2 高清矢量渲染 + 后台 JS 引擎)
│   ├── Program.cs
│   ├── app.manifest
│   └── build-windows.ps1
├── build.gradle.kts
├── gradle.properties
├── settings.gradle.kts
└── LICENSE
```

---

## 编译与安装

### Windows 原生桌面版

#### 环境要求
- Windows 10 / 11 (x64)，.NET Framework 4.8、系统 WinMetadata 和 Microsoft Edge WebView2 运行时
- 构建时需要 Python 3 和 Pillow 生成图标。

#### 一键构建便携版
```powershell
powershell -ExecutionPolicy Bypass -File windows/build-windows.ps1
# 或通过 Gradle 任务：
gradle assembleWindows
```
输出目录：`build/windows/KomaComic-windows-x64/KomaComic.exe`  
发布压缩包：`build/release/KomaComic-v1.6.2-windows-x64.zip`

打包与运行目录分离。Windows 打包脚本会保留便携版的 `data`，并将其排除在发布包之外。长期使用请解压到 `build` 之外的独立目录，以便安全清理构建产物。

---

### Android 端环境依赖
- **JDK**: Java 17 或 Java 21
- **Android SDK**: Compile / Target SDK 34 (`platforms;android-34`, `build-tools;34.0.0`)
- **Gradle**: 8.7+

### 构建步骤

1. 在仓库根目录创建 `local.properties`，指定本机 Android SDK 路径（以 Windows 为例）：
   ```properties
   sdk.dir=D\:\\Android
   ```
2. 执行单元测试并编译 Debug APK：
   ```bash
   gradle testDebugUnitTest assembleDebug --no-daemon
   ```
   编译产物位于：`app/build/outputs/apk/debug/app-debug.apk`
3. 使用 ADB 安装到平板或手机：
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
