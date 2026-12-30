# 阅读与书库回归测试

从项目根目录运行。Android 测试会在目标应用内创建临时书库、生成样书并测试数据库升级，只在独立测试模拟器上运行。Windows 测试把进度写入单独的临时目录。

液态玻璃的[双端离屏采样和对比度实验](../docs/liquid-glass/evidence.md)有独立入口。运行 `node tests/glass-contrast.cjs` 可复算已记录的 v1.6.0 样本。它不会启动应用，也不会测量当前构建。

预览版基线和两个取景路径的差异见[重构记录](../docs/liquid-glass/preview.md)。Android 测试程序仍指向普通 Debug 包，独立的 `glassPreview` 包用于手动对照。

[三档外观复测](../docs/liquid-glass/redesign.md#复测)覆盖六个材质预设。执行 `node tests/glass-matrix.cjs` 只复核已归档的双端 216 行。要测新构建，先分别运行 Android 与 Windows 的 GlassProbe，并把两个输出文件传给脚本。

[折射色带复测](../docs/liquid-glass/dynamics/README.md#光学探针)以两端各 21 个读数比较两版的边缘位移与中心漂移。默认 `node tests/glass-optics.cjs` 使用已归档数据。传入结果目录可检查重新渲染的四份 CSV。

## 快速检查

```powershell
node --test tests/online-reading.test.cjs tests/source-browse.test.cjs
gradle testDebugUnitTest assembleDebug lintDebug
```

## Android

在 Windows 上安装 JDK 21、Android SDK 34、Build Tools 36.0.0 和 platform-tools。配置 ANDROID_HOME，并让 JDK 的 bin 目录在 PATH 中排在其他 Java 版本之前。先完成上面的 Debug 编译。

使用新的 Android 14 模拟器。将下面的设备序列号替换为该模拟器的实际序列号，先核对 AVD 名称。测试 APK 和被测 APK 需要相同签名。构建脚本默认使用本机的 Android 调试签名。

```powershell
$serial = "emulator-5686"
adb -s $serial emu avd name
powershell -NoProfile -ExecutionPolicy Bypass -File tests/android/build-probe.ps1
adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $serial install -r build/reader-test/probe.apk
adb -s $serial shell am instrument -w -e mode fresh org.koma.audit/.Probe
```

覆盖升级单独用一个空白模拟器。把旧版和新版 APK 路径换成测试用包，在同一设备内按以下顺序运行，两个阶段之间保留所有数据。默认用 v1.6.1 的数据库版本 7 验证覆盖升级。seed158 适用于 v1.5.8 至 v1.6.1，会在独立测试环境中开启玻璃并检查覆盖后是否保留。若要验证版本 6 的遗留失效书签，可改用 v1.5.7，并把 seed158 换成 seed。

```powershell
adb -s $serial install -r KomaComic-v1.6.1-android.apk
adb -s $serial install -r build/reader-test/probe.apk
adb -s $serial shell am instrument -w -e mode seed158 org.koma.audit/.Probe
adb -s $serial shell am instrument -w -e mode checkSeed org.koma.audit/.Probe
adb -s $serial install -r KomaComic-v1.6.2-android.apk
adb -s $serial shell am instrument -w -e mode verify org.koma.audit/.Probe
```

各阶段应分别打印 `ALL PASSED fresh`、`ALL PASSED seed158`、`ALL PASSED checkSeed` 和 `ALL PASSED verify`。checkSeed 在覆盖安装前用新进程检查旧设置已落盘。仅有 ADB 返回码 0 不能证明测试通过。测试在设备回环地址上使用受控的 HTTP 服务验证 PROPFIND、Basic 认证、单次 GET、401、503 和恢复。使用测试内容提供程序检查 SAF 子目录枚举。另有同名 CBZ 替换、损坏与修复、章节调序、书签、失败退出及成功打开章节的进度检查。

## 双端共用 WebDAV 样本

安装测试依赖后，在单独的终端启动只监听本机的 HTTP 服务器。样本在内存生成，包含根目录图片、带空格和加号的中文目录、嵌套目录、CBZ、图片型 EPUB、PDF 和两组长章节。

```powershell
python -m pip install Pillow PyMuPDF
python tests/dav_fixture.py --port 57121
```

Android 模拟器通过 ADB 反向端口映射连接测试服务。对已安装新包的干净环境运行下列命令。覆盖升级时在 seed158 之后的 verify 阶段也传入 `-e port 57121`。重复跑请求计数前请使用全新的测试环境，避免之前的图片缓存影响计数。

```powershell
adb -s $serial reverse tcp:57121 tcp:57121
adb -s $serial shell am instrument -w -e mode fresh -e port 57121 org.koma.audit/.Probe
```

## Windows

在 Windows 桌面会话内运行。构建完成后也可以将 $portable 指向从发布包新解压出的目录。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File windows/build-windows.ps1
$portable = (Resolve-Path 'build/windows/KomaComic-windows-x64').Path
$work = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid().ToString('N')))).FullName
$fx = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319'
& "$fx\csc.exe" /nologo /target:exe /platform:x64 "/out:$work\DesktopProbe.exe" "/r:$fx\System.Xaml.dll" "/r:$fx\WPF\WindowsBase.dll" "/r:$fx\WPF\PresentationCore.dll" "/r:$fx\WPF\PresentationFramework.dll" (Resolve-Path tests\windows\DesktopProbe.cs).Path
if ($LASTEXITCODE -eq 0) {
    $env:Path = "$portable;$env:Path"
    & "$work\DesktopProbe.exe" $work $portable 57121
}
```

传入端口时会检查 WebDAV、PDF、EPUB、画质切换以及通过 WebView2 测试源显示的单话评论和翻页。单独验证本地阅读时可省略最后的端口参数。测试结束后可在服务器终端按 Ctrl+C 退出。

测试进程直接加载 KomaComic.exe 并使用真实 WPF 阅读控件，固定视口为 800 × 560。预期输出 `ALL PASSED Windows WPF`。检查滚动、关闭后从磁盘重读、恢复页内偏移、快速拖动、普通翻页和预加载。另在临时副本的便携目录 data 内写入一个测试标记，重新打包后标记应保留在本地，且不出现在 ZIP 中。
