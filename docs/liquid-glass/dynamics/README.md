# 对照 iOS 原生演示，改进页光 Koma 双端液态玻璃

2026-12-30 · 以 `Koma-Glass-Rebuild-1229` 交付包为上版。复用 24 本本地样书，比较手机和 WPF 的预览构建。上一轮[材质分层与三档偏好](../redesign.md)仍有效。

## 视频定位与逐项差距

查看了 Apple 官方视频的演示帧。时间为原片位置，打开链接稍早于动作，便于看清起止。概念慢镜头用来确定变化方向，UIKit 和 SwiftUI 的运行示例用来确定交互关系。没有从视频反推系统私有常数。

| 关注点 | 原片观察 | 上版差距 | 这次实现与边界 |
| --- | --- | --- | --- |
| 折射 | [Meet Liquid Glass 02:43–02:47](https://developer.apple.com/videos/play/wwdc2025/219/?time=163) 中黄蓝交界经过胶囊时，在边缘明显转向。中间加号保持锐利 | 上版手机录屏约 3–5 秒能看到封面换色，边缘的弯折被预模糊和白色覆盖压弱 | 降低边缘预模糊，沿圆角法线按非线性曲线偏移。离边越近越能看见原色，中心保持字色保护。两端的模糊核和采样器仍有差别 |
| 按压 | [Meet Liquid Glass 03:53–03:55](https://developer.apple.com/videos/play/wwdc2025/219/?time=233) 的分享键朝接触方向拉长并回弹。[04:14–04:25](https://developer.apple.com/videos/play/wwdc2025/219/?time=254) 展示触摸时短暂浮起的开关和滑块 | 上版录屏没有足够长的偏心拖动，另在上版程序中重放。Android 长条主要变亮，小按钮统一缩放。WPF 部分按钮按下时缩小 | 按压和拖动带动背景独立伸展、偏移、接触光与折射。原生文字、滑块、光标和点击区不跟着拉伸。采用有上限的整体弹性变换，没有模拟指尖局部的三维曲面，也没有照搬演示中的文字失焦 |
| 融合 | [UIKit 24:30–24:33](https://developer.apple.com/videos/play/wwdc2025/284/?time=1470) 的两块玻璃先连接再合成一个圆。[SwiftUI 20:43–20:45](https://developer.apple.com/videos/play/wwdc2025/323/?time=1243) 的一串徽章从同一个按钮长出 | 搜索和快捷工具分别取景，两侧内缘一直存在。切换导航只移动选中填色 | 同行搜索与工具共享背景和轮廓。内侧曲线先收拢，再消除接缝。拼合后仍能独立输入、筛选、刷新和改密度。仅支持这对同轴胶囊，未实现任意数量的徽章合并或跨窗口菜单变形 |
| 滚动 | [Mail 09:11–09:33](https://developer.apple.com/videos/play/wwdc2025/219/?time=551) 的图像和文字经过边缘时缓慢退入背景。[Apple TV 05:02–05:08](https://developer.apple.com/videos/play/wwdc2025/323/?time=302) 的标签栏收为小控件 | 上版录屏约 1.8–5.5 秒可以看见背景滚动，但操作组占用的高度和形状基本不变 | 列表下滚时收紧顶栏，上滚时在列表中段就能恢复。起点清空累计行程。底部标签、阅读器翻页与进度操作仍常驻各自原有位置。没有让整页漫画变暗，也没有照抄 Apple TV 的隐藏式标签导航 |

## 双端实现规则

- 同一组用一个内容源。用两个真实按钮组之间的间隙定位接缝。折射、透明度、法线、高光共用一条轮廓。Android 的投影轮廓也分开，避免空隙残留灰条。与交互无关的头像、书名、详情行不参与融合。
- 列表行程累计在 0 至 96 dp 或 DIP 内，前 6 个单位过滤微小滚动。中间用平滑三次函数控制两端靠近，融合后上下各收 2 个单位。Android 快滚按经过的时间追赶，WPF 对较大的滚轮步进做短过渡。参数由 Koma 选择。
- 按下约 105 ms，释放约 325 ms。横纵拉伸受拖动方向影响，形变量有上限。取消、多指接管、失焦、隐藏或回收时检查是否恢复。输入框与真实点击范围应保持不变。
- Android 33+ 使用 [AGSL 与触摸处理](../../../app/src/main/java/com/arkreader/comic/ui/LiquidGlass.kt)、[滚动取景](../../../app/src/main/java/com/arkreader/comic/ui/GlassScene.kt)和[几何函数](../../../app/src/main/java/com/arkreader/comic/ui/GlassDynamics.kt)。较低版本沿用独立控件的模糊或位图路径。WPF 保留 ps_2_0，使用[常规与双胶囊两个着色器入口](../../../windows/LiquidGlass.hlsl)，由[材质层](../../../windows/LiquidGlass.cs)处理接触和滚动，原生控件负责输入。
- 关闭玻璃、降低透明度或高对比时不做动态背景采样。关闭动画时停止弹性与连续融合。Windows 预览若检测到系统动画关闭，在设置的玻璃外观下提供可选的「试用按压和融合动效（仅本次运行）」。不改系统值，不写入用户偏好。正式构建不提供该试用开关。

## 光学探针

给 50 × 50 的深色译球输入两张端点色和一张纵向色带。红通道随行数递增，用绿通道补偿亮度。取中间列的 7 行像素，用端点校准每一行的红色增益。有效来源行近似为 `49 × (色带红值 − 起点红值) / (终点红值 − 起点红值)`。表中边缘值取第 2、47 行向内偏移的均值，行号从 0 起。

| 路径 | 上版平均偏移 | 本版平均偏移 | 第 25 行绝对偏移 |
| --- | ---: | ---: | ---: |
| Android 14 · [上版](android-old.csv) / [本版](android-new.csv) | 2.67 px | 5.84 px | 均约 0.17 px |
| Windows 96 dpi · [上版](windows-old.csv) / [本版](windows-new.csv) | 2.61 px | 5.61 px | 均约 0.17 px |

这是模糊、折射和颜色合成后的有效采样位置估计，不能当作 Apple 的折射率或还原度。Android 用硬件位图离屏绘制指定输入，绕过取景绑定。Windows 用含局部模糊的真实 WPF 控件离屏读回。应在各自平台内比较两版，偏移越大也不必然越好。另用[原有对比度矩阵](../redesign.md#复测)复测 216 行，最低中心对比度仍为 6.05∶1。

从仓库根目录执行，使用已归档的输入。若要重新采样，按[上轮探针说明](../evidence.md)重新编译两个探针，再给 Android 增加 `-e ramp yes`，给 Windows 增加 `--ramp`。测试设备上的目标包与 instrumentation 清单、签名须一致。仓库默认清单指向 Debug。采两次结果时分别命名为 `android-old.csv`、`android-new.csv`、`windows-old.csv`、`windows-new.csv`。

```powershell
node tests/glass-optics.cjs
node tests/glass-matrix.cjs
gradle testDebugUnitTest assembleGlassPreview lintDebug
powershell -NoProfile -ExecutionPolicy Bypass -File windows/build-windows.ps1 -GlassPreview
```

## 检查动态过程

1. 同一内容从顶部逐步下滚，每次 8 dp 或 DIP，保留起点和后续 12 帧。看内边消失、图标位置、长条缩短和反向恢复。另在中段反向滚动，检查不必返回列表起点即可分开。
2. 固定封面位置，按住网格按钮，向右上方移动，取消再等待回弹。Android 预览搜索输入框坐标保持 (216, 156) px。Windows 的输入框起止坐标保持 (343.82, 18) DIP。两端取样区域在压力释放后与按压前像素相同。
3. 测黑白漫画翻页、译球、抽屉、关闭玻璃、降低透明度与减少动态。保留两端原生焦点、长按、键盘与可读性。光学探针不能覆盖点击语义。
4. Android 使用独立 API 34 模拟器的应用录屏。Windows 在隐藏 WPF 宿主中启用试用开关，程序驱动列表和接触状态，采集 126 幅画面按每秒 15 帧回放。上版 Windows 跟随该电脑关闭动画的设置，故按压对照包含设置差异。未在 iPhone 上用同一漫画素材录制，也未验证 Android 低版本、实体机长时间帧率、功耗和 Windows 高 DPI 跨屏。
