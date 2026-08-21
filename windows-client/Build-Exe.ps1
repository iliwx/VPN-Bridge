$ErrorActionPreference = "Stop"
$log = Join-Path $PSScriptRoot "build-error.log"
try {
  $out = Join-Path $PSScriptRoot "VpnBridge.exe"
  $icon = Join-Path $PSScriptRoot "assets\VpnBridge.ico"
  if (-not (Test-Path $icon)) { throw "Icon file was not found: $icon" }
  if (-not (Get-Command Invoke-ps2exe -ErrorAction SilentlyContinue)) {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Install-PackageProvider NuGet -MinimumVersion 2.8.5.201 -Force -Scope CurrentUser | Out-Null
    Set-PSRepository PSGallery -InstallationPolicy Trusted
    Install-Module ps2exe -Scope CurrentUser -Force -AllowClobber
  }
  Import-Module ps2exe -Force
  Invoke-ps2exe `
    -inputFile (Join-Path $PSScriptRoot "VpnBridge.ps1") `
    -outputFile $out `
    -iconFile $icon `
    -noConsole `
    -title "VPN Bridge" `
    -description "VPN Bridge desktop client" `
    -company "Tech Hub" `
    -product "VPN Bridge" `
    -version "0.3.0.0"
  if (-not (Test-Path $out)) { throw "The executable was not created." }
  Remove-Item $log -Force -ErrorAction SilentlyContinue
  Write-Host "Build completed successfully:" -ForegroundColor Green
  Write-Host $out -ForegroundColor Green
} catch {
  $_ | Out-File -FilePath $log -Encoding UTF8
  Write-Host "Build failed. Read build-error.log for details." -ForegroundColor Red
  Write-Host $_.Exception.Message -ForegroundColor Red
  exit 1
}
