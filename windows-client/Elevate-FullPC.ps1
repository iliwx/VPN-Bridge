# Relaunches the GUI elevated in whole-PC mode. Separate file so the .bat does not have to
# fight with nested quoting.
$script = Join-Path $PSScriptRoot "VpnBridge.ps1"
Start-Process -FilePath "powershell.exe" -Verb RunAs -ArgumentList @(
    "-NoProfile", "-ExecutionPolicy", "Bypass", "-STA", "-WindowStyle", "Hidden",
    "-File", "`"$script`"", "-Mode", "tun"
)
