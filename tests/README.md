# 阅读与书库回归测试

从项目根目录运行。Android 测试会在目标应用内创建临时书库、生成样书并测试数据库升级，只在独立测试模拟器上运行。Windows 测试把进度写入单独的临时目录。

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

覆盖升级单独用一个空白模拟器。把旧版和新版 APK 路径换成测试用包，在同一设备内按以下顺序运行，两个阶段之间保留所有数据。旧包必须使用数据库版本 6。

```powershell
adb -s $serial install -r KomaComic-v1.5.7-android.apk
adb -s $serial install -r build/reader-test/probe.apk
adb -s $serial shell am instrument -w -e mode seed org.koma.audit/.Probe
adb -s $serial install -r KomaComic-v1.5.8-android.apk
adb -s $serial shell am instrument -w -e mode verify org.koma.audit/.Probe
```

各阶段应分别打印 `ALL PASSED fresh`、`ALL PASSED seed` 和 `ALL PASSED verify`。仅有 ADB 返回码 0 不能证明测试通过。测试在设备回环地址上使用受控的 HTTP 服务验证 PROPFIND、Basic 认证、单次 GET、401、503 和恢复。使用测试内容提供程序检查 SAF 子目录枚举。另有同名 CBZ 替换、损坏与修复、章节调序、书签、失败退出及成功打开章节的进度检查。

## Windows

在 Windows 桌面会话内运行。构建完成后也可以将 $portable 指向从发布包新解压出的目录。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File windows/build-windows.ps1
$portable = (Resolve-Path 'build/windows/KomaComic-windows-x64').Path
$work = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid().ToString('N')))).FullName
$fx = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319'
& "$fx\csc.exe" /nologo /target:exe /platform:x64 "/out:$work\DesktopProbe.exe" "/r:$fx\System.Xaml.dll" "/r:$fx\WPF\WindowsBase.dll" "/r:$fx\WPF\PresentationCore.dll" "/r:$fx\WPF\PresentationFramework.dll" tests/windows/DesktopProbe.cs
if ($LASTEXITCODE -eq 0) { & "$work\DesktopProbe.exe" $work $portable }
```

测试进程直接加载 KomaComic.exe 并使用真实 WPF 阅读控件，固定视口为 800 × 560。预期输出 `ALL PASSED Windows WPF`。检查滚动、关闭后从磁盘重读、恢复页内偏移、快速拖动、普通翻页和预加载。另在临时副本的便携目录 data 内写入一个测试标记，重新打包后标记应保留在本地，且不出现在 ZIP 中。
