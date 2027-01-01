<#
  发布记账本手机端新版本：把 release APK 与 latest.json 推到群晖 cashbook-bridge/releases

  用法（在本机 PowerShell 7 里跑，先改好 app/build.gradle.kts 的 versionCode/versionName 并 assembleRelease）：
    .\publish.ps1 -SudoPass '你的sudo口令' -Version 1.0.8 -VersionCode 9 -Notes "1. xxx`n2. yyy"

  口令、主机、密钥全部运行时传入，脚本本身不含任何凭证。
#>
param(
    [Parameter(Mandatory = $true)][string]$SudoPass,
    [Parameter(Mandatory = $true)][string]$Version,
    [Parameter(Mandatory = $true)][int]$VersionCode,
    [string]$Notes = "",
    [string]$NasHost = "192.168.31.173",
    [int]$SshPort = 1022,
    [string]$SshUser = "zjm",
    [string]$SshKey = "$env:USERPROFILE\.ssh\nas_kx8808",
    [string]$ReleasesDir = "/volume1/docker/cashbook-bridge/releases",
    [string]$SshExe = "ssh"
)

$ErrorActionPreference = "Stop"

# 本脚本位于 <repo>/cashbook-bridge/scripts/，仓库根往上两级
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$dist = Join-Path $root "dist"
$target = "$SshUser@$NasHost"
$name = "cashbook-app-$Version.apk"
$apk = Join-Path $dist "记账本-v$Version.apk"

if (-not (Test-Path -LiteralPath $dist)) { New-Item -ItemType Directory -Path $dist | Out-Null }

$srcApk = Join-Path $root "cashbook-app\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path -LiteralPath $srcApk)) { throw "找不到 release APK：$srcApk（先跑 assembleRelease）" }
Copy-Item -LiteralPath $srcApk -Destination $apk -Force

$srcDbg = Join-Path $root "cashbook-app\app\build\outputs\apk\debug\app-debug.apk"
if (Test-Path -LiteralPath $srcDbg) {
    Copy-Item -LiteralPath $srcDbg -Destination (Join-Path $dist "记账本-v$Version-debug.apk") -Force
}

$obj = [ordered]@{
    versionCode = $VersionCode
    versionName = $Version
    file        = $name
    notes       = $Notes
}
$jsonPath = Join-Path $dist "latest.json"
[IO.File]::WriteAllText($jsonPath, ($obj | ConvertTo-Json -Depth 4), (New-Object System.Text.UTF8Encoding($false)))

Write-Output ("local apk md5: " + (Get-FileHash -LiteralPath $apk -Algorithm MD5).Hash + "  size " + (Get-Item -LiteralPath $apk).Length)

# 群晖没有 sftp/scp，APK 走 ssh stdin 管道直传
$p = Start-Process $SshExe -ArgumentList @("-i", $SshKey, "-p", "$SshPort", "-o", "StrictHostKeyChecking=no", $target, "cat > /tmp/cb.apk") `
        -RedirectStandardInput $apk -NoNewWindow -Wait -PassThru
Write-Output ("upload exit: " + $p.ExitCode)

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($jsonPath))
$cmd = "echo $b64 | base64 -d > /tmp/latest.json; " +
       "echo '$SudoPass' | sudo -S cp /tmp/cb.apk '$ReleasesDir/$name'; " +
       "echo '$SudoPass' | sudo -S cp /tmp/latest.json '$ReleasesDir/latest.json'; " +
       "echo '$SudoPass' | sudo -S chmod 644 '$ReleasesDir/$name' '$ReleasesDir/latest.json'; " +
       "echo '$SudoPass' | sudo -S md5sum '$ReleasesDir/$name'"
& $SshExe -p $SshPort -i $SshKey -o StrictHostKeyChecking=no $target $cmd
