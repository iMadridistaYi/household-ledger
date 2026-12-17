# Windows PowerShell 5.1 or PowerShell 7
[CmdletBinding()]
param([switch]$InitOnly, [switch]$ShowToken)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$file = Join-Path $PSScriptRoot '.env'
function New-LedgerSecret {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}
if ($ShowToken) {
    $line = Get-Content -LiteralPath $file | Where-Object { $_ -match '^HOUSEHOLD_SETUP_TOKEN=.' }
    if (!$line) { throw '未找到初始化口令，请检查 .env。' }
    Write-Host ('首次设置口令（请勿分享） ' + ($line -replace '^HOUSEHOLD_SETUP_TOKEN=', ''))
    return
}
if (!(Test-Path -LiteralPath $file)) {
    $lines = @(
        'HOUSEHOLD_BIND=127.0.0.1'
        'HOUSEHOLD_PORT=21884'
        'HOUSEHOLD_ONLINE_GOLD=false'
        "HOUSEHOLD_DB_PASSWORD=$(New-LedgerSecret)"
        "HOUSEHOLD_DB_ROOT_PASSWORD=$(New-LedgerSecret)"
        "HOUSEHOLD_SETUP_TOKEN=$(New-LedgerSecret)"
    )
    $stream = [IO.File]::Open($file, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $bytes = [Text.Encoding]::ASCII.GetBytes(($lines -join [Environment]::NewLine)+[Environment]::NewLine)
        $stream.Write($bytes,0,$bytes.Length)
    } finally { $stream.Dispose() }
    Write-Host '已在本机创建 .env，请妥善保存，不要发给他人。'
}
if (!$InitOnly) {
    docker compose up -d --build
    if ($LASTEXITCODE -ne 0) { throw '启动失败，请检查 Docker、端口和 .env，勿删除已有配置。' }
    Write-Host '启动后请运行 docker compose port app 8080 查看访问地址。'
}
Write-Host '首次设置时运行 .\start.ps1 -ShowToken 查看本机口令。'
