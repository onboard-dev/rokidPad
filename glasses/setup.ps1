# RokidPad をグラスに入れ、必要な許可を与える。最初の1回と、入れ直したときに実行する。
param([string]$Serial, [string]$Apk)
$ErrorActionPreference = 'Stop'
if (-not $Apk) { $Apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk' }
if (-not $Serial) {
    $glasses = @(adb devices -l | Select-String 'model:RG_glasses' | ForEach-Object { ($_ -split '\s+')[0] })
    if ($glasses.Count -ne 1) { throw "Rokid Glasses を1台だけ USB でつないでください（見つかった数: $($glasses.Count)）" }
    $Serial = $glasses[0]
}
$app = 'dev.rokidpad.glasses'
function Invoke-Adb {
    adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "失敗: adb $args" }
}
Invoke-Adb install -r $Apk
foreach ($p in 'BLUETOOTH_CONNECT', 'BLUETOOTH_ADVERTISE', 'WRITE_SECURE_SETTINGS') {
    Invoke-Adb shell pm grant $app "android.permission.$p"
}
Invoke-Adb shell appops set $app SYSTEM_ALERT_WINDOW allow
Invoke-Adb shell dumpsys deviceidle whitelist "+$app"
Invoke-Adb shell am start -n "$app/.MainActivity"
Write-Host '完了しました。'
