# 离屏测量、方案对照和验收

[路线比较](README.md) · [双端盘点](surfaces.md) · [Android 原始读数](android.csv) · [Windows 原始读数](windows.csv)

下面保留 v1.6.0 的基线和推演。第一轮改造后的运行时读数及滚动采样见[预览版复测](preview.md)。

## v1.6.0 测到了什么

2026-12-29 使用本地归档的 v1.6.0 发布包，校验值与归档清单一致。Android 14 API 34 独立 x86_64 模拟器使用 SwiftShader，调用 APK 中的 LiquidGlassDrawable，确认 RuntimeShader 已创建，用 Picture 记录并输出硬件位图。Windows x64 加载便携版程序集，在隐藏的 WPF 宿主中实例化 LiquidGlassSurface，确认光学路径已启用，再用 RenderTargetBitmap 读回。两端均重复运行并在各自平台复现了相同读数。表中每端只计一轮。

**口径**　对每种控件传入均匀黑、灰、白三种底图，读取中心一个像素，按 sRGB 相对亮度与指定前景色计算对比度。测试固定 Android 密度为 1、WPF 输出为 96 dpi。搜索条尺寸 240×44、页码 72×28、译球 50×50，圆角分别为 22、14、25。尺寸是统一夹具。译球尺寸也与现有布局吻合。

| 预设和参考文字 | 黑底 Android / Windows | 灰底 Android / Windows | 白底 Android / Windows |
| --- | ---: | ---: | ---: |
| 浅色搜索输入 `#151B26` | **1.66 / 1.66** | 6.42 / 6.36 | 15.41 / 15.41 |
| 深色搜索输入 `#EEF2F8` | 17.64 / 17.64 | 6.17 / 5.97 | **2.31 / 2.31** |
| 页码 `#E1EAF8` | 16.33 / 16.33 | 5.81 / 5.60 | **2.17 / 2.17** |
| 译球 `#FFFFFF` | 19.19 / 19.19 | 6.15 / 5.96 | **2.31 / 2.31** |

两端在极端底色上的短板相似。加大均匀区域的模糊半径仍会得到同一底色。优先检查前景和局部明暗保护。

**不能从表中推出的结论**　这里没有经过完整首页、真实壁纸叠加、Android Binder、字体栅格化、译字阴影、交互或滚动。选用的是输入文字色，提示文字还需另测。黑白底是压力输入，不代表每个页面实际会送入这样的底图。数字不能证明整屏不合格、帧率达标或视觉已与 iPhone 一致。

## 同一批背景上的四种策略

从仓库根目录执行 `node tests/glass-contrast.cjs`。无第三方依赖。[脚本](../../tests/glass-contrast.cjs) 先核对采样行和对比度，再用相同输入复算。每端四种控件条件乘三档灰度，共 24 个实测中心色。另为每端每种条件把黑底、白底的中心色并排，当作同一行文字下的两个色块，共 8 组**合成压力场景**。

| 策略 | 24 个均匀样本的最低值 | 8 组拼接样本的最低值 | 代价 |
| --- | ---: | ---: | --- |
| 原文字色与原材质 | 1.66 | 1.66 | 固定字色在反差背景上失效 |
| 保留原文字色，额外混合 50% 白底或黑底 | 6.58 | 6.58 | 各种背景都降低通透度。适合作为低能力设备的对照 |
| 在深墨色和白色之间择优 | 5.96 | 1.66 | 一个控件只能选一个字色，跨过黑白分界时仍有一侧失效 |
| 择优并按需增加局部底色 | 5.96 | 5.04 | 需选择文字覆盖区域、保持同组一致并处理连续帧的闪变 |

只有第一行的均匀样本来自运行时测量。后三行都是离线推演。固定底按浅色搜索用白、其余用黑。择优以一组色块中最差的对比度为准，候选前景为 `#151B26` 与 `#FFFFFF`。最后一行给深字配白底、白字配黑底，按 5 个百分点增加覆盖量，直到较优组合达到实验目标 5∶1。混合在 8 位 sRGB 中计算。均匀样本未额外加底，拼接样本用到 35%–40%。这些参数仅用于比较，不作为全局令牌，也不等于 Apple 的 Clear 遮罩建议。

在真实滚动画面上，应按文字和图标的覆盖范围采样亮暗分布，并以组为单位平滑变化。分开的两色块无法模拟散射、空间混合和连续帧。在 WPF 先试由已解码的封面或页图生成小尺寸亮度摘要，按视口映射查询，避免每帧将窗口读回 CPU。未知或过期数据回到稳定底。

## 光学与渲染成本

- Android [LiquidGlass.kt](../../app/src/main/java/com/arkreader/comic/ui/LiquidGlass.kt) 第 355、416、613–628 行与 Windows [LiquidGlass.cs](../../windows/LiquidGlass.cs) 第 471、622 行和 [LiquidGlass.hlsl](../../windows/LiquidGlass.hlsl) 第 39–56 行均可回查。50 单位的译球使用峰值 26 的向内位移及 3.8 的单侧色散。两端的边缘带宽分别为 22、23，已经接近 25 的半径。
- 沿水平直径看左边缘，绿色通道取样位置近似为 `x + D × (1 − x/b)³`。这里 x 从边缘向内增加，b 为带宽，D 为峰值位移。若 `3D > b`，位置在边缘附近会反向移动。代入现值，前约 10.3 / 10.5 个单位存在反向取样。反向本身可以营造透镜感，范围过大则有重复线条、反色边的风险。这是公式分析，尚未测到失真程度。
- 对照试验先关闭色散，分别保留原位移、把峰值限制在带宽的四分之一、完全关闭位移。用网格、细线、对白、纯白与彩封比较。中心区域保持清晰，文字不参与折射。最后才单独增加短弧高光、暗边及触点光。
- 用 [Windows 构建脚本](../../windows/build-windows.ps1) 相同入口 `main_ps2` 和标志 `1 << 15`，本机 `d3dcompiler_47.dll` 调用 D3DCompile、D3DDisassemble。ps_2_0 编译产物与 v1.6.0 程序集内的 `LiquidGlass_ps2.ps` 逐字节一致，共 1580 字节，约 3 个纹理指令槽加 62 个算术指令槽。相同源码试编 ps_3_0 为 3 加 59。当前打包只嵌入 ps_2_0。它有 64 个算术指令槽，剩余空间很少。编译统计不代表帧耗时，也不证明 ps_3_0 更快。[Microsoft 指令表](https://learn.microsoft.com/en-us/windows/win32/direct3dhlsl/dx9-graphics-reference-asm-ps-differences)

## 如何重新采样

两个探针依赖 v1.6.0 的内部类型和预设。重命名或更换渲染后端时一起更新取样入口，保留原始 CSV 供对照。前景来自源码的参考色，若改成动态前景需额外读取实际选定的颜色。请将新结果另存到 build 下。

### Android

按[测试环境说明](../../tests/README.md#android)准备 JDK、SDK、Debug 类和**独立的空白模拟器**。在该模拟器上安装与探针同签名的被测 APK。编译 [GlassProbe.java](../../tests/android/GlassProbe.java) 时复用已有脚本。将示例序列号换成刚核对过的独立模拟器。

```powershell
$serial = 'emulator-5678'
adb -s $serial emu avd name
.\tests\android\build-probe.ps1
adb -s $serial install -r build/reader-test/probe.apk
adb -s $serial shell am instrument -w org.koma.audit/.GlassProbe |
    Tee-Object -Variable glassOutput
$glassOutput | Set-Content -Encoding UTF8 build/reader-test/android-glass.csv
```

确认 12 行读数以及 `GLASS SAMPLED API 34` 等与目标系统对应的结束标记。API 33+ 在 AGSL 未就绪时会报告错误。更早版本走网格，单列其结果。

### Windows x64

从仓库根目录执行。将 `$exe` 指向要验证的本地便携版程序。探针只加载程序集，不启动主程序。

```powershell
$fx = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319'
$work = New-Item -ItemType Directory -Force -Path build/reader-test
$exe = (Resolve-Path 'build/windows/KomaComic-windows-x64/KomaComic.exe').Path
& "$fx\csc.exe" /nologo /target:exe /platform:x64 "/out:$work\GlassProbe.exe" `
    "/r:$fx\System.Xaml.dll" "/r:$fx\WPF\WindowsBase.dll" `
    "/r:$fx\WPF\PresentationCore.dll" "/r:$fx\WPF\PresentationFramework.dll" `
    (Resolve-Path 'tests/windows/GlassProbe.cs').Path
if ($LASTEXITCODE -ne 0) { throw 'GlassProbe compile failed' }
& "$work\GlassProbe.exe" $exe | Set-Content -Encoding UTF8 "$work\windows-glass.csv"
node tests/glass-contrast.cjs "$work\android-glass.csv" "$work\windows-glass.csv"
```

若 [GlassProbe.cs](../../tests/windows/GlassProbe.cs) 报告未启用 ShaderEffect，不得将普通回退当作光学路径。仅读单端也可以给 Node 脚本传一个 CSV。

## 产品验收仍需补齐

- **可读性**　项目以普通文字 4.5∶1、大字及关键非文本识别线索 3∶1 为目标，按未舍入数判断。另测提示、光标、焦点和选中态。译球的字形阴影需在实际画面核验。Android 触控区域优先达到 48×48 dp，视觉尺寸可以更小。[Android 可访问性](https://developer.android.com/guide/topics/ui/accessibility/apps) · [WCAG 文字](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) · [非文字](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html)
- **画面**　同样本录制关闭玻璃、v1.6.0、候选版，分别保留初始、滚动穿过、急停、按压取消、展开收起和旋转或缩放后的帧。用黑白分界、网点、彩色高饱和封面、纯白气泡、长中文标题和空白加载态。检查真实取景、重影、亮暗闪烁、嵌套和字形。
- **功能和访问**　手机底栏与宽屏侧栏、切源、搜词、封面回收、长按、续读、章节、横翻与竖滚、跨页、翻译重试、抽屉、亮度和键盘导航均需保留。检查主题热切、关闭玻璃、减少透明、关闭动效及高对比。Android 34+ 可读 [UiModeManager](https://developer.android.com/reference/android/app/UiModeManager)，WPF 检查 [SystemParameters.HighContrast](https://learn.microsoft.com/en-us/dotnet/api/system.windows.systemparameters.highcontrast) 和 ClientAreaAnimation。
- **性能**　Android 按 API 28–30、31–32、33+ 分组，Windows 覆盖 100%、150%、跨屏、硬件和回退。相同设备、刷新率、缓存和手势各跑三轮，记录 P50/P95/P99 帧时间、超时帧比例、背景抓取次数、分配和峰值内存。60/120 Hz 帧周期约 16.7/8.3 ms。静止后抓取应归零，关闭时无取景。快滚多次出现旧帧或明显多出超时帧时退一级再试。[Android 帧指标](https://developer.android.com/topic/performance/views/benchmarking/macrobenchmark-metrics-views) · [WPF 渲染层级](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/graphics-rendering-tiers)
- **参考机**　同一素材在 iPhone 系统组件中录制，注记 iOS 版本和外观偏好。逐项对比玻璃覆盖范围、底图移动、边缘、响应与明暗过渡。本轮未做 iPhone 对拍、Android 真机、Windows 前台动态性能或全场景验收。
