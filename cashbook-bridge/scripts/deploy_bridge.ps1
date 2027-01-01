<#
  部署/更新群晖上的 cashbook-bridge：分块 base64 经 ssh 上传 app.py（群晖无 sftp/scp），
  再 sudo 覆盖、docker compose up -d --build，并打印几行日志确认起来。

  用法：
    .\deploy_bridge.ps1 -SudoPass '你的sudo口令'
    .\deploy_bridge.ps1 -SudoPass '...' -LocalFile .\app.py
#>
param(
    [Parameter(Mandatory = $true)][string]$SudoPass,
    [string]$LocalFile = "",
    [string]$NasHost = "192.168.31.173",
    [int]$SshPort = 1022,
    [string]$SshUser = "zjm",
    [string]$SshKey = "$env:USERPROFILE\.ssh\nas_kx8808",
    [string]$RemoteDir = "/volume1/docker/cashbook-bridge",
    [string]$RemoteTmp = "/tmp/app_new.py",
    [long]$MaxChunk = 6000,
    [string]$SshExe = "ssh",
    [string]$Docker = "/usr/local/bin/docker"
)

$ErrorActionPreference = "Stop"

# 本脚本位于 <repo>/cashbook-bridge/scripts/，桥接目录是它的上一级
$bridgeDir = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($LocalFile)) { $LocalFile = Join-Path $bridgeDir "app.py" }
if (-not (Test-Path -LiteralPath $LocalFile)) { throw "找不到要上传的文件：$LocalFile" }

$target = "$SshUser@$NasHost"
$sshArgs = @("-p", "$SshPort", "-i", $SshKey, "-o", "StrictHostKeyChecking=no", $target)

$bytes = [System.IO.File]::ReadAllBytes($LocalFile)
$b64 = [Convert]::ToBase64String($bytes)
$parts = New-Object System.Collections.ArrayList
for ($i = 0; $i -lt $b64.Length; $i += $MaxChunk) {
    $len = [Math]::Min($MaxChunk, $b64.Length - $i)
    [void]$parts.Add($b64.Substring($i, $len))
}
$md5 = (Get-FileHash -LiteralPath $LocalFile -Algorithm MD5).Hash.ToLower()

Write-Output "uploading $($bytes.Length) bytes in $($parts.Count) chunks..."

& $SshExe @sshArgs "rm -f $RemoteTmp.b64" | Out-Null
foreach ($p in $parts) {
    & $SshExe @sshArgs "printf '%s' '$p' >> $RemoteTmp.b64" | Out-Null
}
& $SshExe @sshArgs "base64 -d $RemoteTmp.b64 > $RemoteTmp && md5sum $RemoteTmp && wc -c < $RemoteTmp" 2>&1

Write-Output "local md5: $md5"

$cmd = "echo '$SudoPass' | sudo -S cp $RemoteTmp '$RemoteDir/app.py' && " +
       "echo '$SudoPass' | sudo -S chmod 644 '$RemoteDir/app.py' && " +
       "cd '$RemoteDir' && echo '$SudoPass' | sudo -S $Docker compose up -d --build"
& $SshExe @sshArgs $cmd 2>&1

Start-Sleep -Seconds 5
& $SshExe @sshArgs "echo '$SudoPass' | sudo -S $Docker logs --tail 5 cashbook-bridge" 2>&1
