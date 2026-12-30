# 页光 Koma 的液态玻璃重构调研

**v1.6.2**　正式版默认关闭玻璃，升级保留原设置。Windows 的临时动效试用选项仅在独立预览中提供。　[Apple 视频对照与双端动态改进](dynamics/README.md)记录折射、按压、融合及滚动实验。[从 v1.6.1 重做双端玻璃](redesign.md)保留前一轮取舍、构建命令与中心色采样。下文是上一轮立项记录。

基线为 [v1.6.0 · b135d21](https://github.com/zmf678/koma-comic/tree/b135d21817b78830b6b3c36b878ec49cbc29633c)，调研于 2026-12-29。范围为 Android 手机、平板和 Windows。本文保留最初的路线比较。v1.6.1 已在两端采用第一种布局，实装范围、复测与限制见[单层导航重构记录](preview.md)。

**先做两个小样，分别回答两个问题。** 在首页，让同一排封面从搜索栏背后经过，比较壁纸、真实内容和渐隐边缘三种取景。在阅读器，让页码和译球跨过黑白分界，比较固定底、切换前景和局部保护。两组独立做，避免把布局变化误认成着色器进步。

| 从哪开始 | 内容 |
| --- | --- |
| [项目设计约定](../../DESIGN.md#液态玻璃重构约定) | 改页面时先看哪些表面可以用玻璃 |
| [双端盘点](surfaces.md) | 现有预设、调用点、容易遗漏的静态样式及迁移顺序 |
| [测量与验收](evidence.md) | 双端 24 个离屏样本、8 组混合背景推演、复测命令和验收清单 |

## 从苹果系统提取哪些行为

以 iOS 26 的交互原则为起点，用 iOS 27 的可读性调整校准视觉方向。Apple 给出了框架接口、示例工程和行为说明。下面的跨平台算法、尺寸与性能计划均为 Koma 的工程选择，公开资料不足以确定系统内部的着色器代码、折射率或弹簧常数。[Apple 采用指南](https://developer.apple.com/documentation/technologyoverviews/adopting-liquid-glass) · [Landmarks 示例](https://developer.apple.com/documentation/swiftui/landmarks-building-an-app-with-liquid-glass)

| 可观察的行为 | 在 Koma 中怎么判定 | 一手参考 |
| --- | --- | --- |
| 玻璃形成悬浮的功能层，内容保持安静 | 首屏先看见封面和书名。选中标签属于导航底板，标题和每个筛选项都没有独立透镜 | [HIG 材料](https://developer.apple.com/design/human-interface-guidelines/materials) · [工具栏](https://developer.apple.com/design/human-interface-guidelines/toolbars) |
| 透镜弯折背景，几何、触点与光照共同变化 | 拖动时高光跟手，松手和取消后恢复。文字、图标、光标均在材质之上，不能一起折弯 | [WWDC25 · 动态特性 1:29](https://developer.apple.com/videos/play/wwdc2025/219/?time=89) |
| 阴影、透光量和明暗由底下的内容影响 | 在同一浅色主题内让黑封面通过，观察控件和字色是否协同变化。大抽屉保留稳定底色，避免整片反相 | [WWDC25 · 自适应 6:00](https://developer.apple.com/videos/play/wwdc2025/219/?time=360) · [材质原则 10:31](https://developer.apple.com/videos/play/wwdc2025/219/?time=631) |
| 滚动边缘效果独立于玻璃 | 内容进入悬浮条下方才逐渐柔化。每个滚动区域在同一边缘只处理一次，普通工具条用软过渡，固定列头等需要更强边界时才试硬过渡 | [WWDC25 · 滚动边缘 11:02](https://developer.apple.com/videos/play/wwdc2025/356/?time=662) |
| 相近操作共用背景，同心嵌套 | 刷新和列数可共用一个底板。搜索、主导航和独立设置保持各自的操作边界。手机底栏和宽屏侧栏承载一致的目的地 | [HIG 标签栏](https://developer.apple.com/design/human-interface-guidelines/tab-bars) · [采用指南](https://developer.apple.com/documentation/technologyoverviews/adopting-liquid-glass) |
| 新版本强化复杂背景的散射，边缘更暗，定向高光更亮 | 用对白、网点纸和黑底彩封检查边缘。保留暗边与短亮弧，比较去掉整圈蓝边和大面积顶光后的效果 | [WWDC26 · 22:43](https://developer.apple.com/videos/play/wwdc2026/102/?time=1363) |

### 三个独立选择

1. **控件材质。** Regular 用于导航、搜索、带文字的工具栏和面板。Clear 要同时满足媒体背景、允许压暗、前景粗且亮。两种材质避免同场混用。HIG 对明亮媒体提出可试 35% 黑色遮罩，暗底可省略。漫画白纸、对白和网点属于阅读内容，优先让译球沿用 Regular，Clear 只作独立场景实验。[HIG 材料](https://developer.apple.com/design/human-interface-guidelines/materials) · [WWDC25 材质选择](https://developer.apple.com/videos/play/wwdc2025/219/?time=631)
2. **系统偏好。** iOS 27 可调整整体通透程度。比对截图需记下系统版本、外观、滑块位置、减少透明度、增强对比度和减少动态。应用内的 `Glass.clear` 与用户设置里的透明度是两个维度。[iPhone 显示设置](https://support.apple.com/en-euro/guide/iphone/iphd6804774e/27/ios/27)
3. **强调色。** 仅在关键操作或被选中的目的地上使用。Koma 的蓝色可保留在选中图标和进度上。先用中性玻璃检查层次，再放回品牌色。[HIG 颜色](https://developer.apple.com/design/human-interface-guidelines/color)

### 苹果端公开实现给出的线索

| 框架 | 公开路径 | 可迁移的设计 |
| --- | --- | --- |
| SwiftUI | 系统栏和控件优先。自定义视图在内容、内边距和形状确定后使用 `glassEffect`，需要反馈时用 `.interactive()`。同组放入 `GlassEffectContainer`，用 spacing 控制融合距离，Union 合并静态形状，ID 连接跨状态形状 | 同组共享背景、坐标和状态。刷新按钮与列数按钮合组无需额外动画。译球展开菜单才值得验证形变连续性。[自定义视图](https://developer.apple.com/documentation/swiftui/applying-liquid-glass-to-custom-views) |
| UIKit | `UIVisualEffectView` 承载 `UIGlassEffect`，内容放在 `contentView`，交互和染色分开配置。`UIGlassContainerEffect` 可以把多个效果一起合成 | 将纯内容、材质和前景拆开。容器聚合与给父子各叠一层玻璃效果不同。[UIGlassEffect](https://developer.apple.com/documentation/uikit/uiglasseffect) · [容器](https://developer.apple.com/documentation/uikit/uiglasscontainereffect) · [自定义边缘](https://developer.apple.com/documentation/uikit/uiscrolledgeelementcontainerinteraction) |
| AppKit | `NSGlassEffectView` 承载内容，容器 spacing 为零也能批量处理而不合并形状 | Windows 先做坐标和背景复用，独立保留鼠标悬停、焦点和键盘操作。侧栏不必照搬手机底栏形状。[NSGlassEffectView](https://developer.apple.com/documentation/appkit/nsglasseffectview) · [容器间距](https://developer.apple.com/documentation/appkit/nsglasseffectcontainerview/spacing) |

## 可组合的技术路线

下表按能解决的差异、代价和淘汰条件评估。没有实测帧耗时的方案不标性能排名。选材质层次、选背景来源和选渲染后端可以分开决策。

| 方向 | 能解决什么 | 代价、局限与试验结论 |
| --- | --- | --- |
| 只调现有 AGSL、HLSL 常量 | 便宜，可隔离色散、暗边、顶光和折射的影响 | 取景错误、内容层套玻璃、固定文字色都会保留。留作对照组，先在相同取景上调 |
| 内容去玻璃化，控件按功能分组 | 两端通用，直接减少每屏透镜数。书名可放封面下，也可用贴底渐变 | 比较同列数下的封面可见面积、长书名和首屏容量。首先试，保留纯封面和标题行数选项 |
| 原生 View 共享背景层 | 保留 XML、RecyclerView 和 ViewPager2。API 33+ 试硬件记录、局部模糊与 AGSL。31–32 试局部模糊加轮廓，28–30 试低频小图或稳定底 | 需要显式记录内容层、正确映射坐标和脏区。把 RenderEffect 挂在按钮上只会处理该节点自身。若快滚触发逐控件重绘整页，退到稳定底。[RenderNode](https://developer.android.com/reference/android/graphics/RenderNode) · [RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect) |
| Android 第三方或局部 Compose | [BlurView](https://github.com/Dimezis/BlurView) 可对照独立 BlurTarget 和新旧系统模糊路径。[Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) 与 [Haze](https://github.com/chrisbanes/haze) 可对照 Compose 取景和光学效果 | 当前是 ViewBinding。Compose 试验需另验证原生列表如何成为有效输入、焦点和包体。BlurView 也需要单独处理前景和交互。先作为实现参考，未引入依赖 |
| WPF 延续 VisualBrush + BlurEffect + ShaderEffect | 复用已有首页内容层与阅读视口，先把自适应决策放在像素着色器之外，传入整组一致的参数 | 现有 ps_2_0 已用约 62/64 算术槽。先减去默认色散等成本，再评估增强版。避免每帧读回整窗。ps_3_0 需独立能力判断和回退。[ShaderEffect](https://learn.microsoft.com/en-us/dotnet/api/system.windows.media.effects.shadereffect) · [指令限制](https://learn.microsoft.com/en-us/windows/win32/direct3dhlsl/dx9-graphics-reference-asm-ps-differences) |
| Windows 系统材质或重做合成 | WinUI 应用内 Acrylic 可对照磨砂。Mica 和桌面 Acrylic 适合窗口背景。Direct3D 互操作能自定义处理多通道 | 窗口背景无法代替漫画视口，WinUI 也非现有 WPF 的直接替换。D3DImage 有复制、同步及多显示器成本。只有现有方案实测无法满足帧预算时再比较。[Windows 材料](https://learn.microsoft.com/en-us/windows/apps/develop/ui/materials) · [互操作代价](https://learn.microsoft.com/en-us/dotnet/framework/wpf/advanced/performance-considerations-for-direct3d9-and-wpf-interoperability) |
| 两端统一渲染引擎或用 WebView | 能共享更多绘制代码。Web 的位移图适合快速比较透镜曲线 | 两端原生控件、滚动、输入和可访问性仍需接入。用同一组测试图和行为规范先解决一致性。独立图形实验可参考 [SVG 位移](https://github.com/shuding/liquid-glass) 和 [截面折射推导](https://kube.io/blog/liquid-glass-css-svg/)，二者都是作者的近似实现 |

## 原型的最小共同约定

1. **画面顺序**　壁纸及内容 → 可选的滚动边缘处理 → 同组的采样、局部散射与边缘折射 → 局部明暗保护、高光和阴影 → 清晰文字、图标、选中及焦点。只允许单向取景。用当前内容帧和坐标标识采样结果，避免异步结果套到下一本书。
2. **可读性**　从文字覆盖区域的亮暗两端判断同组前景。切换前景仍不够时局部增加底色，无法可靠取样时用稳态底。加入切换迟滞，焦点输入期间优先保持字色和光标一致。大面板不随每次翻页整体变黑变白。实测和推演分见[对比度实验](evidence.md)。
3. **形状与运动**　先以圆、胶囊和同心圆角做基准。圆角矩形可从外半径减去内缩量得到内半径，限制在零与短边一半之间。按压改变接触处的光和形状，松开、取消、失焦或回收时恢复。形变不改变命中范围。远距离或无关联的操作不强行融合。
4. **资源与降级**　仅在可见且变化时更新。先取消色散和装饰动效，再减少采样分辨率或更新频率，最后使用稳定底。高对比和关闭开关优先于外观偏好。关闭后不得继续采样。任何级别都能看清字并完成原操作。

## 第一轮怎样选

| 小样 | 控制变量 | 推进条件 |
| --- | --- | --- |
| 首页搜索与导航 | 固定封面顺序、壁纸、滚动轨迹、列数和文字。依次换取景源、滚动边缘、控件分组，最后换光学参数 | 首尾不遮书名，经过搜索框的封面与背景同步，快滚后无旧帧，帧时间相对同设备关闭玻璃的基线可接受 |
| 阅读页码与译球 | 固定同一页的白纸、黑块、网点、跨页中缝，分别试稳态底、自适应前景、局部保护。译球独处时另试 Clear | 白底与黑白交界都能辨认，连续翻页不闪，不压暗整幅原图，菜单和阅读手势仍正常 |
| 内容页与低能力设备 | 同一网格分别试图下标题和贴底渐变，详情试普通表面。强制无着色器、减少动态、关闭玻璃 | 读者可以分清封面和操作，设置开关不改变书库、选中、进度与阅读功能。若单个后端不达标，保留该端的稳定底 |

拿到以上结果后再选两端的生产实现。首轮不需要决定是否迁移整个 UI 框架，也无需先为所有页面锁死一组光学常量。
