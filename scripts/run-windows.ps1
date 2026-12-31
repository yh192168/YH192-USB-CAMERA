[CmdletBinding()]
param(
    [ValidateSet("preview", "virtual-camera", "both")]
    [string]$Mode = "virtual-camera",

    [string]$Backend = "unitycapture",

    [string]$DeviceSerial = "",

    [switch]$SkipInstall
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

function Require-Command([string]$Name) {
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        throw "Required command '$Name' was not found. Install it and reopen PowerShell."
    }
}

Require-Command "adb"
Require-Command "py"

$deviceRows = @(
    & adb devices |
        Select-String -Pattern '^\S+\s+device$' |
        ForEach-Object { $_.Line -split '\s+' }
)
if ($DeviceSerial) {
    $deviceRows = @($deviceRows | Where-Object { $_[0] -eq $DeviceSerial })
}
if ($deviceRows.Count -eq 0) {
    throw "No authorized Android device matched. Connect the phone with a data USB cable, enable USB debugging, and accept the authorization prompt."
}
if ($deviceRows.Count -gt 1) {
    throw "Multiple authorized devices detected. Re-run with -DeviceSerial <serial>. Use 'adb devices' to list serials."
}
$DeviceSerial = $deviceRows[0][0]

$Python = Join-Path $RepoRoot ".venv\Scripts\python.exe"
if (-not (Test-Path $Python)) {
    Write-Host "Creating Python virtual environment..."
    & py -3 -m venv (Join-Path $RepoRoot ".venv")
    if ($LASTEXITCODE -ne 0) { throw "Creating the Python virtual environment failed." }
}

if (-not $SkipInstall) {
    Write-Host "Installing/updating Python dependencies..."
    & $Python -m pip install --disable-pip-version-check -r (Join-Path $RepoRoot "receiver\requirements.txt")
    if ($LASTEXITCODE -ne 0) { throw "Dependency installation failed." }
}

Write-Host "Forwarding USB camera port for device $DeviceSerial..."
& adb -s $DeviceSerial forward --remove tcp:8765 2>$null | Out-Null
& adb -s $DeviceSerial forward tcp:8765 tcp:8765
if ($LASTEXITCODE -ne 0) { throw "ADB port forwarding failed." }

Write-Host "Start the YH192 USB Camera app on the phone and tap 'Start USB stream'."
Write-Host "Starting receiver in '$Mode' mode. Press Ctrl+C to stop."
& $Python (Join-Path $RepoRoot "receiver\receiver.py") --mode $Mode --backend $Backend
exit $LASTEXITCODE
