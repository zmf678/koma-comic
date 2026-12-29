# 液态玻璃双端盘点（重构前）

本页记录原始版本。新代码中已删除封面标题切片和专用着色器，现行职责见[双端重构记录](preview.md)。

[调研与路线](README.md) · [验证方法](evidence.md) · [设计约定](../../DESIGN.md)

以 v1.6.0 的代码路径为准。下文行号用于回查该版本，改动后按符号定位。Android 文件位于 [ui](../../app/src/main/java/com/arkreader/comic/ui)、[data](../../app/src/main/java/com/arkreader/comic/data) 和 [res](../../app/src/main/res)。Windows 入口为 [Program.cs](../../windows/Program.cs)。以下是源码观察，离屏测量仅覆盖验证页列出的四种条件。

## 先找对层

Android 的 [LiquidGlass.kt](../../app/src/main/java/com/arkreader/comic/ui/LiquidGlass.kt) 有七个预设，Windows 的 [LiquidGlass.cs](../../windows/LiquidGlass.cs) 有六个预设及单独的标题类。两端名称相似，实际输入、模糊、触发时机和显示单位不同。表中的“普通表面”可以是实色、渐变或克制的半透明底，均无需读取背景。

| 当前预设（Android / Windows） | 现用位置 | 建议去向 |
| --- | --- | --- |
| FLOATING_DOCK / FloatingDock | 手机底栏、侧栏、独立设置、头像 | 导航保留 Regular，选中项为同一底板内填色。头像优先保留原图和焦点环 |
| FROSTED_BAR / FrostedBar | 搜索、浏览栏、详情头图和章节大面板 | 搜索保留，浏览栏按是否悬浮决定。详情两个面板回到内容层 |
| SUBTLE_PILL / SubtlePill | 刷新、列数、跨页、页码、状态、加载、桌面书架操作及提示的不同子集 | 按交互职责拆开。相关动作成组，信息提示用稳定普通底，重试仍可操作 |
| READER_CAPSULE / ReaderCapsule | 阅读器底部控制条 | 单个 Regular 工具组。内部按钮与进度不再各自采样 |
| READER_DRAWER / ReaderDrawer | 阅读设置抽屉 | 文字密集，优先稳定底或厚实的 Regular，内部设置卡不叠玻璃 |
| CLEAR_LENS / ClearLens | 译球 | 默认与阅读控制组统一。单独显示且三项条件满足才试 Clear，保留菜单与可访问名称 |
| CARD_CAPTION / LiquidGlassCoverCaption | 网格书名 | 先试图下标题与贴底渐变，去除逐卡折射、色散和反光。不要改变封面裁切与阅读入口 |

## 跨页面追踪

| 区域 | Android 路径与实际输入 | Windows 路径与实际输入 | 重构时容易漏掉的事 |
| --- | --- | --- | --- |
| 开关、主题、壁纸 | `PrefsManager.kt:13` 的 `glass_material` 默认关。 `MainSettingsPanel.kt:63` 重建 Activity。`LibraryMaterial.kt:54` 使用自选图片或四个环境光斑 | `Program.cs:2162,2313,6856,7341` 的 `glassMaterial` 默认关。壁纸和环境层分别有主窗口与首页副本 | 两端壁纸都保持清晰，深色 0.62、浅色 0.86 是当前壁纸不透明度。保留用户选择，别把这些值直接用作玻璃强度 |
| 手机底栏、宽屏侧栏、独立设置和头像 | `MainActivity.kt:245–256,290`、`LibraryMaterial.kt:236,280`、`ProfileActivity.kt:37`，均取 `libraryWallpaper`。手机与 `layout-w600dp` 两份布局 | `Program.cs:3836–4044` 的 `MakeDockPlate` 取 `_backdropStage`，其中没有书架列表 | 宽屏侧栏有独立列，下面并无书格时用真实底色或适度延展邻近背景。手机底栏要跟随真正经过的当前面板。保留手机四项、宽屏三项和独立设置 |
| 首页搜索、刷新、列数、源和分类 | `MainActivity.kt:208,246–254` 只传壁纸。两个首页布局的 `rvComics` 都设了 `clipToPadding=false`，列表能经过悬浮顶栏。筛选 Chip 由 `LibraryMaterial.kt:210` 着色 | `Program.cs:4051–4199` 将 `_homeFeedScroll` 加到 `homeBackdrop`，搜索、刷新、密度和浏览栏都取该层 | **最明显的取景差异。** Android 需要把壁纸与列表放在同一纯内容层。只采透明列表会漏壁纸，直接采包含顶栏的根布局会摄入其他浮层。保留搜索键盘、筛选、切源及列表位置 |
| 网格、列表、封面角标与续读 | `item_comic_card.xml`、`MainActivity.kt:1704,1741–1776,1829`。网格标题使用封面底部约 30% 的 72×28 切片，异步模糊，缓存 96 项。列表用静态卡片 | `Program.cs:5099–5328` 的封面、顶光、悬浮标题和悬停缩放，`LiquidGlass.cs:719` 直接用 ImageBrush 裁封面 | 处理图片尚未到达、复用、仅封面、长标题、收藏和来源角标。切换材质不要强制标题两行。续读按钮独立评估，不要顺势多加一块透镜 |
| 详情、章节与标签 | `ComicDetailActivity.kt:77–88,134,203,414`。两块面板取 `detailBackdrop`，封面氛围是 `activity_comic_detail.xml` 的兄弟层 `detailCoverAtmosphere`，并未进入此输入 | `Program.cs:5903–6015,6072` 的 `detailBackdrop` 可包含光斑和封面图。另有封面边线、投影 | 保留封面氛围作为内容背景，标题和章节表面独立保证对比。移除大透镜时不要误删氛围图或自选壁纸逻辑 |
| 书架、仓库、设置、个人页 | `MainWarehousePanel.kt:128,316`、`MainSettingsPanel.kt:731`、`ProfileActivity.kt:100,119,158,184`。头像用壁纸，分组和行多为静态外观 | `Program.cs:6239–6271` 的四个书架动作取 `_backdropStage`。仓库、设置走 `MakeCardBlock`，个人页 [ReadingProfile.cs](../../windows/ReadingProfile.cs) 引用全局画刷 | 书架内联操作优先普通按钮。编辑框、说明、图表、分隔线、头像和焦点都检查一次。不要让全局画刷把正文重新染成玻璃 |
| 滚动条与滑块 | `LiquidGlass.kt:1030–1162` 的装饰器为渐变绘制，挂在书格、仓库、章节和阅读列表。阅读进度为 SeekBar | `Program.cs:490,610,7962,8113` 的 ScrollBar 和 Slider 模板。滚动条资源在两种开关状态都生成 | 两端都有不经过光学着色器的仿玻璃样式。关闭后用朴素滑块，保留拖动、悬停、方向键和可见焦点。可单独试按住滑块时的临时透镜 |
| 阅读器上下栏、跨页、抽屉 | `ComicReaderActivity.kt:305–375,806–831,1272,1466`，取可见的 `rvVertical` 或 `vpHorizontal`，各预设强制暗色。顶部有渐变，跨页按钮另取景 | `Program.cs:7771,7873,7930,8080,8769,8829`。底栏和抽屉取 `_readerViewport`，该层含亮度遮罩。顶部是渐变和普通按钮 | 沿用原阅读背景和手势，检查亮度叠加、单双页、RTL、连续滚动、抽屉开关及工具栏互斥。隐藏时不再绘制和取景 |
| 页码、加载、翻译状态、译球和菜单 | `ComicReaderActivity.kt:332–368,381,434`，四者各自绑定。译球开启 PopupMenu，抽屉打开时隐藏。 `activity_comic_reader.xml:49–97` 定义字色和阴影 | `Program.cs:7829–7871,9438` 的翻译状态是固定深底，加载与页码是玻璃。[ReaderTranslationControls.cs:39](../../windows/ReaderTranslationControls.cs#L39) 创建译球和 ContextMenu | 状态类合并为稳定反馈，区分纯提示、重试和打开菜单。保留恢复原文、用量、翻译设置及读屏播报。不要在译球、弹出菜单和底栏重复取景 |
| 全局提示与回退 | `res/drawable/bg_search_pill.xml`、`bg_reader_*.xml`、`values[-night]/colors.xml` 与 `LibraryMaterial.kt` 的非玻璃分支 | `Program.cs:3877` 的 Toast 取主背景，`UiTheme.ApplyTheme:299` 修改 Surface、InputBg、Border、Accent 等。 `LiquidGlass.cs:571` 也给禁用或无着色器的控件提供底色 | 把“关闭”和“开启但不支持”分开验收。提示不必采当前书页。检查纯色背景、自选图和缺图，确保关开关后没有遗留高光和采样任务 |

## 代码证据与待测风险

### Android

- `LiquidGlassBinder.captureNow`（749–842）在预绘制阶段用缩小位图调用 `backdropView.draw`，再做 4×4 指纹比较和两轮盒式模糊。32/48 ms 是非强制抓取的最短间隔。位置与尺寸没变、也没标脏时直接返回。阅读器在切页、停止滚动等时机主动刷新。**不能把这个间隔解读为持续帧率。**
- 每个 Binder 有自己的位图和像素缓冲。给每个 Binder 改传整页根视图，再逐帧强制刷新，可能引入重复绘制与反馈。重构时先拆独立内容层，在一个窗口内按取景区域复用。
- `attachTouchFeedback` 通过 `setOnTouchListener` 安装反馈，`detach` 没有对称清理该监听，排队的首次采样也要检查是否已解绑。测试触摸取消、连续进出、旋转和重新绑定。不要覆盖业务手势。
- AGSL 走 API 33+，否则走位图网格，缺图走静态渐变。三条路径的高光、形变和明暗响应都要单独检查。不要把模拟器上运行的 AGSL 当作旧设备效果。

### Windows

- `LiquidGlassSurface:257–453` 由 VisualBrush、预模糊、裁剪、[HLSL](../../windows/LiquidGlass.hlsl)、投影和独立的前景组成。取景依赖同一 PresentationSource 和坐标变换。切换视图、弹窗、移动动画以及跨屏缩放时，用对齐线检查画面有没有滑出控件。
- `LiquidGlassRegistry` 管理普通玻璃面，封面标题是独立类。全局刷新时还要检查标题、局部模板、主题画刷和旧的缓存对象。
- `ClientAreaAnimation` 已用于部分缩放，但 `SyncReaderChromeVisibility` 和 `SetReaderDrawerVisible` 内部直接用传入的 animate 参数。补测系统动画关闭、丢失捕获和键盘焦点。高对比优先用系统颜色。

## 拆分顺序

1. 固定两端同一组样本和开关关闭的基线，分别试首页取景与阅读器对比度。先给普通内容和操作层独立颜色，避免改变全局 Surface 时影响所有页面。
2. 对照网格两种标题布局，收回详情与设置等内容层上的装饰。确认书格复用后才移除旧的切片任务、缓存、标签和对应绘制分支。
3. 合并搜索旁的相关动作，处理手机底栏、宽屏侧栏和滚动边缘。阅读器独立处理页码、译球、进度与抽屉。逐项记录普通底、Regular 和降级状态。
4. 校准边缘和运动，最后验证开关、无障碍、主题、帧时间和回退。避免同时替换两端绘制框架和导航结构，便于定位回归。
