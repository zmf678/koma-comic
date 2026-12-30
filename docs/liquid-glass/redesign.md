# 页光 Koma · 从 v1.6.1 重做液态玻璃

最新的搜索工具组合、滚动和按压行为见[动态对照](dynamics/README.md)。

本地开发预览，2026-12-29 至 12-30。Android 使用 View / ViewBinding，Windows 使用 WPF。基于 `2163b88` 与本机已有的菜单、详情、设置和动效改动。旧版测量见 [v1.6.1](preview.md)。本轮不改变书库格式、阅读手势、翻译请求或正式包的默认开关。

**设计选择**　让封面、书名和漫画线稿保持清楚。只在悬浮操作组使用动态取景。首页给内容留出更多空间，阅读器根据所在位置控制字色。想看最明显的变化，可以在有封面的列表里滚动，或让一张白纸黑线的漫画从工具栏下经过。

## Apple 公开了什么

| 观察点 | 公开实现和依据 | 在 Koma 中怎么判断 |
| --- | --- | --- |
| 层次与用途 | [HIG 材料](https://developer.apple.com/design/human-interface-guidelines/materials)将导航、功能层与内容分开。带文字的操作优先 Regular。Clear 更适合能承受压暗的媒体和醒目的前景。[WWDC25 219](https://developer.apple.com/videos/play/wwdc2025/219/?time=631) | 连续看十张封面，书名与章节上没有透镜。选中底、菜单行、弹窗里的按钮不再取景。漫画白底不整页压暗。 |
| 容器和形变 | SwiftUI 的 [glassEffect 与 GlassEffectContainer](https://developer.apple.com/documentation/swiftui/applying-liquid-glass-to-custom-views)区分静态合组、按距离融合和按身份变形。UIKit 将内容放进承载 UIGlassEffect 的 UIVisualEffectView.contentView，交互由 isInteractive 配置。[UIKit 演示](https://developer.apple.com/videos/play/wwdc2025/284/?time=188) | 保留原生输入及焦点。标签之间只有一块选中填色在移位。菜单从动作附近展开。当前没有实现任意形状的实时融合。 |
| 宽窄屏与滚动 | [WWDC25 356](https://developer.apple.com/videos/play/wwdc2025/356/?time=662)将滚动边缘与控件材质分开，强调同心嵌套和同一视图避免重复边缘处理。[AppKit 容器](https://developer.apple.com/documentation/appkit/nsglasseffectcontainerview)可将同类效果一起处理。 | 每个方向只做一次内容渐隐。空白处不盖大玻璃条。平板和桌面保留侧栏，列表末尾和搜索输入要能操作。 |
| 深度、反馈与偏好 | [WWDC25 219 自适应](https://developer.apple.com/videos/play/wwdc2025/219/?time=360)展示了阴影、按压、大小和底图联动。[WWDC26 102](https://developer.apple.com/videos/play/wwdc2026/102/?time=1363)加强复杂背景散射、暗边和定向高光，并提供通透程度设置。 | 在滚动、按住、取消、关闭动画、降低透明度等状态分别检查。记录参考机版本、外观和系统设置。 |

这里能核对的是系统 API 与公开的效果说明。下文的取样方式、曲线、阈值和三档偏好均由 Koma 设计。没有从这些资料推断出 Apple 的私有着色器，也没有把 Koma 的「通透」等同于 Apple 的 Clear。代码中 `CLEAR_LENS` / `ClearLens` 是沿用的译球标识。

## 哪些方向值得做

用三个问题比较每条路线。能否让画面与操作同步，能否保护细线和字色，是否保留原生输入与既有设备范围。下表区分了本轮做过的试验和只做资料评估的方案。

| 路线 | 适用条件与代价 | 本轮取舍 |
| --- | --- | --- |
| 仅调整透明度、描边、模糊 | 改动小。无法解决第二排空底板、重复页码或大工具栏长期灰暗 | 旧版截图作为对照，舍弃单独调参方案 |
| 导航重新分组 | 直接减少遮挡。需要复查长源名、栏目滚动、窄屏和续读 | 已做。Windows 本地与收藏收成一行，有频道时保留第二行。手机区分标题和筛选，右侧更多独立 |
| 单次取景、分区域散射和折射 | 延续本机渲染，着色器多读四个邻点，需测动态开销 | 已做。保留已有的内容平面，重写两端材质计算。对照标准、通透、稳定底 |
| 整组明暗切换 | 白纸上减少深灰条。单点判断容易被对白或局部黑块干扰 | 已做。长栏横向五处采样，译球和页码独立判断，抽屉维持稳定 |
| 触点反馈与连续选中 | 不改点击语义。真实弹性与键盘交互需要分别验证 | 已做原生控件下的选中移动与局部亮光。保留已有菜单展开方式。未试无关联控件相互吸合 |
| 系统磨砂或统一 UI 引擎 | [Android RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect)只处理传入的节点。[Windows 系统材质](https://learn.microsoft.com/en-us/windows/apps/develop/ui/materials)的窗口背景不能替代正在滚动的漫画视口。Compose、WinUI 或独立 GPU 合成还要重新验证虚拟列表和输入 | 只做可行性评估。若实际设备上局部渲染超过预算，先做同样本的一屏对照，再考虑换框架。更多替代方案见[路线比较](README.md#可组合的技术路线) |

## 维护地图

| 区域 | 处理与必须保留的行为 | 入口 |
| --- | --- | --- |
| 首页、搜索、来源、筛选 | 内容和壁纸在下层，搜索、刷新及网格工具、更多、栏目在上层。标题随列表退出。封面、角标、图下书名保持普通内容 | [MainActivity](../../app/src/main/java/com/arkreader/comic/ui/MainActivity.kt) · [LibraryMaterial](../../app/src/main/java/com/arkreader/comic/ui/LibraryMaterial.kt) · [Program / BuildHomeView](../../windows/Program.cs) |
| 底部导航、宽屏侧栏、续读 | 移动一块选中底，目标取自导航项。足够宽时续读与底栏并排，平板有空间时移到侧栏下方。保留头像、独立设置与书架管理 | [GlassSelection](../../app/src/main/java/com/arkreader/comic/ui/GlassSelection.kt) · [Program / SwitchMainTab](../../windows/Program.cs) |
| 作品详情、操作、章节 | 封面氛围或壁纸提供背景，主操作清晰。简介、进度和章节为内容。复查收藏、顺序切换、长标题、横屏和关闭 | [ComicDetailActivity](../../app/src/main/java/com/arkreader/comic/ui/ComicDetailActivity.kt) · [Program / OpenComicDetailDialog](../../windows/Program.cs) |
| 阅读上下栏、页码、译球 | 每栏独立切换底色与前景。进度和页码避免重复，隐藏工具时恢复用户的页码偏好。抽屉遮挡时让出译球。状态、等待和重试保持稳定 | [ComicReaderActivity](../../app/src/main/java/com/arkreader/comic/ui/ComicReaderActivity.kt) · [ReaderScroll](../../windows/ReaderScroll.cs) · [译球](../../windows/ReaderTranslationControls.cs) |
| 菜单、弹窗、抽屉 | 可取景的跨窗口菜单打开时只取一次内容快照。失败或降低透明度用稳定底。对话框走平台可用的背景与原生焦点，保留取消和键盘语义 | [GlassPrompts](../../app/src/main/java/com/arkreader/comic/ui/GlassPrompts.kt) · [GlassMotion](../../windows/GlassMotion.cs) |
| 个人页、仓库、设置、滚动条、滑块 | 统计、账号、表单和滚动指示不新增折射。玻璃开关与外观分开存。安卓 `glass_appearance`、桌面 `glassAppearance`，0 标准，1 通透，2 降低透明度 | [MainSettingsPanel](../../app/src/main/java/com/arkreader/comic/ui/MainSettingsPanel.kt) · [PrefsManager](../../app/src/main/java/com/arkreader/comic/data/PrefsManager.kt) · [Program / ApplyLibraryMaterial](../../windows/Program.cs) |

### 两端共同的计算顺序

1. **内容**　只取背景、壁纸和滚动内容。Android [GlassScene](../../app/src/main/java/com/arkreader/comic/ui/GlassScene.kt) 在硬件路径使用 RenderNode。WPF [LiquidGlassSurface](../../windows/LiquidGlass.cs) 用坐标变换后的 VisualBrush。不要把自己的文字、阴影或父级玻璃写回输入。
2. **材质**　[AGSL](../../app/src/main/java/com/arkreader/comic/ui/LiquidGlass.kt) 和 [HLSL](../../windows/LiquidGlass.hlsl) 在局部预模糊之上，用圆角距离与法线取一处折射样本、四处邻域样本。中心增加散射，边缘保留折射的背景色。局部亮度决定中性底的覆盖量。暗边与短亮弧保留轮廓。两个平台的模糊单位和实现不同。
3. **反馈**　WPF 将触点光放到独立的径向画刷，位于文字下方。首版把全部计算塞入一个像素着色器时需要 74 个算术槽，超过 [ps_2_0 的 64 槽限制](https://learn.microsoft.com/en-us/windows/win32/direct3dhlsl/dx9-graphics-reference-asm-ps-2-0)。现版已用原目标编译通过。这个限制与实际渲染帧率是两项指标。
4. **前景**　只读已解码页图。长栏沿宽度 10%、30%、50%、70%、90% 各取一处小区域，至少三处有效才更新。亮度超过 0.76 用深字，低于 0.34 用浅字。长栏首次有效读数立即生效，后续反转先等 160 ms 再读取当前画面。其间若亮度回到原区间则取消，防止快速划过的线条触发整组换色。译球、角落页码仍单独判断，小控件两阈值为 0.73 与 0.43。其间和取样失败时保留前值。数值是启发式亮度，不能直接当作对比度。
5. **回退**　API 33+ 尝试 AGSL，31–32 使用局部模糊与轮廓，更早版本使用限频小图。WPF 无着色器时使用稳定底。降低透明度和高对比时退出实时取景。Android 34+ 监听[系统对比度](https://developer.android.com/reference/android/app/UiModeManager)。关闭动效时仍要看得见选中、焦点和操作结果。

## 复测

从仓库根目录执行。正式构建首次使用仍默认关闭玻璃。两个预览构建默认开启，Android 包名为 `com.arkreader.comic.glasspreview`，Windows 预览使用程序目录下独立的 `data-glass-preview`。手动测试请将预览解压到新目录。

```powershell
gradle assembleGlassPreview assembleDebug testDebugUnitTest lintDebug
powershell -NoProfile -ExecutionPolicy Bypass -File windows/build-windows.ps1 -GlassPreview
node tests/glass-matrix.cjs
```

最后一条命令复核归档的 [Android 数据](android-matrix.csv) 与 [Windows 数据](windows-matrix.csv)。测量新构建时，按[现有环境说明](evidence.md)编译两个探针，用本次源码的同签名 Debug APK 和独立测试模拟器。沿用其中的 `$serial`、`$work` 和被测程序 `$exe`。

```powershell
adb -s $serial shell am instrument -w -e matrix yes org.koma.audit/.GlassProbe |
    Set-Content -Encoding UTF8 "$work/android-matrix.csv"
& "$work/GlassProbe.exe" $exe --matrix |
    Set-Content -Encoding UTF8 "$work/windows-matrix.csv"
node tests/glass-matrix.cjs "$work/android-matrix.csv" "$work/windows-matrix.csv"
```

每端 6 预设 × 2 种前景极性 × 3 个均匀灰度 × 3 档外观，共 108 个中心色。测试包含故意强制的浅色抽屉等组合，实际页面根据角色选择状态。脚本重算对比度，检查档位变化和稳定底是否仍随背景变色。以下为固定参考字色在各档的最低中心对比度。

| 平台 | 标准 | 通透 | 降低透明度 |
| --- | ---: | ---: | ---: |
| Android 14 模拟器 | 7.66∶1 | 6.05∶1 | 12.96∶1 |
| Windows x64 离屏 | 7.69∶1 | 6.05∶1 | 13.62∶1 |

两端透光档相同输入的中心色，RGB 单通道最大差值为 1（8 位）。该结果只比较均匀底上的固定取样点。它不能证明实际字形、混合背景、运动中的帧或与 iOS 的相似程度。高光和阴影应另查原尺寸图。

**本轮检查**　Android 单元测试 24 项通过，包括长栏换色延迟与取消。Lint 为 0 错误、245 警告。独立模拟器上的 Debug 全新书库通过 20 项本地回归，预览 APK 签名和安装通过。另跑过独立测试库的导航、设置、弹出菜单、详情和阅读场景，覆盖 360 dp 窄屏、432 dp 手机和 800 dp 横屏平板。Windows 解压预览包通过 12 项本地 WPF 阅读检查与启动冒烟。漫画源和在线阅读 Node 测试通过 10 项。场景截图覆盖多个迭代，不能当成所有组合的最终验收。

**验证边界**　Android 14 使用独立模拟器和软件图形后端，Windows 使用隐藏 WPF 宿主与 RenderTargetBitmap。使用 24 本离线样书，译球在场景测试中强制显示，没有发起翻译请求。没有 iPhone 同素材对拍、Android 28–32 或实体机功耗测试，也没有验证 Windows 实机跨屏缩放和完整无障碍体验。后续应在同一硬件、相同壁纸及相同滚动路径记录玻璃开关前后的帧时间分布、快速反向滚动、连续翻页和读屏焦点，再决定哪档作为长期默认。
