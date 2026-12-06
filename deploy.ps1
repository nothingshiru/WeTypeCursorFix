<#
.SYNOPSIS
    本地编译 wetype-optimize Debug APK，安装到手机并重启微信输入法使其生效。

.EXAMPLE
    .\deploy.ps1
    .\deploy.ps1 -CleanInstall
    .\deploy.ps1 -Device 192.168.1.100:5555
#>
param(
    [string]$Device,
    [switch]$CleanInstall,
    [switch]$NoRestart
)

$ErrorActionPreference = "Stop"
$DefaultWirelessDevice = "192.168.5.10:5555"

# 1. 确保当前会话具备 ANDROID_HOME 与工具路径
if (-not $env:ANDROID_HOME -and (Test-Path "C:\Users\beta\Programs\android-sdk")) {
    $env:ANDROID_HOME = "C:\Users\beta\Programs\android-sdk"
}
$extraPaths = @(
    "C:\Users\beta\Programs\gradle-8.10.2\bin",
    "C:\Users\beta\Programs\android-sdk\platform-tools"
)
foreach ($p in $extraPaths) {
    if ((Test-Path $p) -and ($env:Path -notlike "*$p*")) {
        $env:Path = "$p;$env:Path"
    }
}

$gradleCmd = Get-Command gradle -ErrorAction SilentlyContinue
$adbCmd = Get-Command adb -ErrorAction SilentlyContinue
if (-not $gradleCmd) { throw "未找到 gradle，请确认 C:\Users\beta\Programs\gradle-8.10.2\bin 已配置。" }
if (-not $adbCmd) { throw "未找到 adb，请确认 C:\Users\beta\Programs\android-sdk\platform-tools 已配置。" }

# 2. 如果未指定设备且当前无在线设备，则自动连接默认无线调试地址
$onlineDevices = @(& adb devices | Select-String "^\S+\s+device$" | ForEach-Object { ($_ -split "\s+")[0] })
if (-not $Device -and $onlineDevices.Count -eq 0) {
    $Device = $DefaultWirelessDevice
}

# 3. 如果指定了无线调试地址 (IP:Port)，尝试自动连接
if ($Device -and $Device -match "^\d{1,3}(\.\d{1,3}){3}:\d+$") {
    if ($onlineDevices -notcontains $Device) {
        Write-Host "[ADB] 正在连接 $Device ..." -ForegroundColor Cyan
        & adb connect $Device
        $onlineDevices = @(& adb devices | Select-String "^\S+\s+device$" | ForEach-Object { ($_ -split "\s+")[0] })
    }
}

# 4. 检查在线设备
if ($onlineDevices.Count -eq 0) {
    throw "未检测到已授权的 ADB 设备。请确认手机无线调试 ($DefaultWirelessDevice) 已开启，或连接 USB 调试。"
}

$adbArgs = @()
if ($Device) {
    if ($onlineDevices -notcontains $Device) {
        throw "指定设备 '$Device' 未在线。当前在线设备: $($onlineDevices -join ', ')"
    }
    $env:ANDROID_SERIAL = $Device
    $adbArgs = @("-s", $Device)
} elseif ($onlineDevices.Count -gt 1) {
    throw "检测到多台设备 ($($onlineDevices -join ', '))，请使用 -Device 指定目标设备。"
}

# 4. 可选：先卸载旧签名版本
if ($CleanInstall) {
    Write-Host "[ADB] 卸载旧版本 com.beta.wetypeoptimize ..." -ForegroundColor Yellow
    & adb @adbArgs uninstall com.beta.wetypeoptimize 2>$null | Out-Null
}

# 5. 编译并安装 Debug APK
Write-Host "[Gradle] 正在编译并安装 Debug APK ..." -ForegroundColor Cyan
& gradle installDebug
if ($LASTEXITCODE -ne 0) {
    throw "编译或安装失败。如果是初次从 GitHub Actions 版本切换到本地构建导致签名冲突，请运行: .\deploy.ps1 -CleanInstall"
}

# 6. 重启微信输入法进程使 Xposed Hook 立即生效
if (-not $NoRestart) {
    Write-Host "[ADB] 正在重启微信输入法 (com.tencent.wetype) ..." -ForegroundColor Cyan
    & adb @adbArgs shell am force-stop com.tencent.wetype
}

Write-Host "[完成] 模块已更新并生效。" -ForegroundColor Green
