<#
    VPN Bridge - Windows desktop client (WPF GUI, portable)
    =======================================================
    Shares the VPN that is running on your Android phone with this PC.

    * No installation needed - uses the WPF stack built into Windows.
    * Two modes:
        System proxy : browsers and most apps (no admin needed)
        Full PC      : every process, transparent (needs admin, uses tun2socks)
    * Closing the window ALWAYS restores the normal connection.

    Launch it with VPN-Bridge.bat (or VPN-Bridge-FullPC.bat for the elevated mode),
    or build a real VpnBridge.exe with Build-Exe.bat.
#>

[CmdletBinding()]
param(
    [string]$PhoneIp   = "",
    [int]   $HttpPort  = 8080,
    [int]   $SocksPort = 1080,
    [ValidateSet("proxy", "tun")]
    [string]$Mode      = "proxy"
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName PresentationFramework, PresentationCore, WindowsBase, System.Xaml, System.Drawing

# lets Windows group/identify this app by its own name instead of the host process
try {
    Add-Type -Namespace VpnBridgeShell -Name AppId -MemberDefinition @"
[DllImport("shell32.dll", CharSet = CharSet.Unicode)]
public static extern int SetCurrentProcessExplicitAppUserModelID(string AppID);
"@ -ErrorAction SilentlyContinue
    [VpnBridgeShell.AppId]::SetCurrentProcessExplicitAppUserModelID("TechHub.VpnBridge") | Out-Null
} catch { }

# ------------------------------------------------------------------ constants
$script:RegPath = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings"
$script:AppDir = if ($PSScriptRoot) {
    $PSScriptRoot
} elseif ($PSCommandPath -and (Test-Path $PSCommandPath -ErrorAction SilentlyContinue)) {
    Split-Path -Parent $PSCommandPath
} else {
    [AppDomain]::CurrentDomain.BaseDirectory.TrimEnd('\')
}
# resolves correctly whether this is the .ps1 (dev) or the compiled .exe (ps2exe)
$script:SelfPath = if ($PSCommandPath -and (Test-Path $PSCommandPath -ErrorAction SilentlyContinue) -and ($PSCommandPath -match '\.(ps1|exe)$')) {
    $PSCommandPath
} else {
    [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName
}
$script:IconPath     = Join-Path $script:AppDir "assets\VpnBridge.ico"
$script:Tun2SocksExe = Join-Path $script:AppDir "tun2socks.exe"
$script:Tun2SocksUrl = "https://github.com/xjasonlyu/tun2socks/releases/latest/download/tun2socks-windows-amd64.zip"
$script:GithubUrl    = "https://github.com/iliwx/VPN-Bridge"
$script:AuthorUrl    = "https://t.me/Noeron"
$script:HistorySize  = 60

# colors
$C = @{
    Accent = "#FFFF7A18"
    Text   = "#FFE7EAF0"
    Muted  = "#FF8B93A7"
    Line   = "#FF1E2432"
    Danger = "#FFFF5A5A"
    Ok     = "#FF4ADE80"
}

# ------------------------------------------------------------------ state
$script:State        = "Idle"       # Idle | Connecting | Connected | Error
$script:Mode         = $Mode
$script:PhoneIp      = $PhoneIp
$script:Candidates   = @()
$script:CandidateIdx = 0
$script:TunProcess   = $null
$script:NicId        = $null
$script:LastSent     = 0
$script:LastRecv     = 0
$script:LastStamp    = $null
$script:DownHistory  = New-Object System.Collections.Generic.List[double]
$script:UpHistory    = New-Object System.Collections.Generic.List[double]

# ------------------------------------------------------------------ helpers
function Test-Elevated {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    (New-Object Security.Principal.WindowsPrincipal($id)).IsInRole(
        [Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Test-Port([string]$ip, [int]$port, [int]$timeoutMs = 450) {
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $task   = $client.ConnectAsync($ip, $port)
        $ok     = $task.Wait($timeoutMs) -and $client.Connected
        $client.Close()
        return $ok
    } catch { return $false }
}

function Get-PhoneCandidates {
    $list = New-Object System.Collections.Generic.List[string]
    try {
        Get-NetIPConfiguration -ErrorAction SilentlyContinue | ForEach-Object {
            if ($_.IPv4DefaultGateway) {
                foreach ($hop in $_.IPv4DefaultGateway.NextHop) { if ($hop) { $list.Add($hop) } }
            }
        }
    } catch { }
    foreach ($fallback in @("192.168.43.1", "192.168.137.1", "172.20.10.1", "192.168.42.129")) {
        $list.Add($fallback)
    }
    return ($list | Select-Object -Unique)
}

function Set-SystemProxy([string]$ip, [int]$port) {
    Set-ItemProperty -Path $script:RegPath -Name ProxyServer   -Value "${ip}:${port}"
    Set-ItemProperty -Path $script:RegPath -Name ProxyOverride -Value "<local>"
    Set-ItemProperty -Path $script:RegPath -Name ProxyEnable   -Value 1 -Type DWord
    Sync-WinInet
}

function Clear-SystemProxy {
    try {
        Set-ItemProperty -Path $script:RegPath -Name ProxyEnable -Value 0 -Type DWord
        Sync-WinInet
    } catch { }
}

function Sync-WinInet {
    if (-not ("VpnBridge.WinInet" -as [type])) {
        Add-Type -Namespace VpnBridge -Name WinInet -MemberDefinition @"
[DllImport("wininet.dll", SetLastError = true, CharSet = CharSet.Auto)]
public static extern bool InternetSetOption(IntPtr hInternet, int dwOption, IntPtr lpBuffer, int dwBufferLength);
"@
    }
    [VpnBridge.WinInet]::InternetSetOption([IntPtr]::Zero, 39, [IntPtr]::Zero, 0) | Out-Null  # settings changed
    [VpnBridge.WinInet]::InternetSetOption([IntPtr]::Zero, 37, [IntPtr]::Zero, 0) | Out-Null  # refresh
}

function Get-Tun2Socks {
    if (Test-Path $script:Tun2SocksExe) { return $true }
    try {
        $zip = Join-Path $env:TEMP "tun2socks.zip"
        Invoke-WebRequest -Uri $script:Tun2SocksUrl -OutFile $zip -UseBasicParsing -TimeoutSec 90
        $dir = Join-Path $env:TEMP ("t2s_" + [guid]::NewGuid().ToString("N"))
        Expand-Archive -Path $zip -DestinationPath $dir -Force
        $exe = Get-ChildItem $dir -Filter "tun2socks*.exe" -Recurse | Select-Object -First 1
        if (-not $exe) { return $false }
        Copy-Item $exe.FullName $script:Tun2SocksExe -Force
        Remove-Item $zip, $dir -Recurse -Force -ErrorAction SilentlyContinue
        return $true
    } catch { return $false }
}

function Start-Tun([string]$ip, [int]$port) {
    $tunArgs = @("-device", "tun://vpnbridge", "-proxy", "socks5://${ip}:${port}", "-loglevel", "warning")
    $script:TunProcess = Start-Process -FilePath $script:Tun2SocksExe -ArgumentList $tunArgs `
        -WindowStyle Hidden -PassThru
    Start-Sleep -Milliseconds 900
    try {
        $if = Get-NetAdapter -ErrorAction SilentlyContinue | Where-Object { $_.InterfaceDescription -match "wintun|vpnbridge" -or $_.Name -match "vpnbridge" }
        if ($if) { Set-DnsClientServerAddress -InterfaceIndex $if.ifIndex -ServerAddresses "1.1.1.1","1.0.0.1" -ErrorAction SilentlyContinue }
    } catch { }
    return ($null -ne $script:TunProcess -and -not $script:TunProcess.HasExited)
}

function Stop-Tun {
    try {
        if ($script:TunProcess -and -not $script:TunProcess.HasExited) {
            $script:TunProcess.Kill()
            $script:TunProcess.WaitForExit(3000) | Out-Null
        }
    } catch { }
    try { Get-Process tun2socks -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue } catch { }
    $script:TunProcess = $null
}

function Select-Nic {
    $script:NicId = $null
    try {
        $nics = [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
                Where-Object { $_.OperationalStatus -eq "Up" -and $_.NetworkInterfaceType -ne "Loopback" }
        if ($script:Mode -eq "tun") {
            $tun = $nics | Where-Object { $_.Name -match "vpnbridge" -or $_.Description -match "wintun" } | Select-Object -First 1
            if ($tun) { $script:NicId = $tun.Id; return }
        }
        foreach ($nic in $nics) {
            $props = $nic.GetIPProperties()
            foreach ($gw in $props.GatewayAddresses) {
                if ($gw.Address.ToString() -eq $script:PhoneIp) { $script:NicId = $nic.Id; return }
            }
        }
    } catch { }
}

function Get-Throughput {
    $now = Get-Date
    $sent = 0; $recv = 0
    try {
        $nics = [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
                Where-Object { $_.OperationalStatus -eq "Up" -and $_.NetworkInterfaceType -ne "Loopback" }
        $target = $null
        if ($script:NicId) { $target = $nics | Where-Object { $_.Id -eq $script:NicId } | Select-Object -First 1 }
        if (-not $target) { $target = $nics | Select-Object -First 1 }
        if ($target) {
            $stats = $target.GetIPv4Statistics()
            $sent  = [double]$stats.BytesSent
            $recv  = [double]$stats.BytesReceived
        }
    } catch { }

    $result = @{ Down = 0.0; Up = 0.0 }
    if ($script:LastStamp) {
        $seconds = ($now - $script:LastStamp).TotalSeconds
        if ($seconds -gt 0.2) {
            $result.Down = [math]::Max(0, ($recv - $script:LastRecv) / $seconds)
            $result.Up   = [math]::Max(0, ($sent - $script:LastSent) / $seconds)
        }
    }
    $script:LastStamp = $now
    $script:LastRecv  = $recv
    $script:LastSent  = $sent
    return $result
}

function Format-Speed([double]$bytesPerSecond) {
    if ($bytesPerSecond -ge 1048576) { return ("{0:N1} MB/s" -f ($bytesPerSecond / 1048576)) }
    if ($bytesPerSecond -ge 1024)    { return ("{0:N0} KB/s" -f ($bytesPerSecond / 1024)) }
    return ("{0:N0} B/s" -f $bytesPerSecond)
}

# ------------------------------------------------------------------ UI markup
$xaml = @'
<Window xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation"
        xmlns:x="http://schemas.microsoft.com/winfx/2006/xaml"
        Title="VPN Bridge" Width="392" SizeToContent="Height"
        WindowStyle="None" AllowsTransparency="True" Background="Transparent"
        ResizeMode="NoResize" ShowInTaskbar="True" FontFamily="Segoe UI"
        SnapsToDevicePixels="True" UseLayoutRounding="True">
  <Border Background="#FF0F1115" CornerRadius="18" BorderBrush="#FF1E2432" BorderThickness="1">
    <StackPanel Margin="0,0,0,18">

      <!-- ============ title bar ============ -->
      <Grid x:Name="TitleBar" Height="46" Background="#01000000">
        <StackPanel Orientation="Horizontal" VerticalAlignment="Center" Margin="18,0,0,0">
          <Ellipse x:Name="Dot" Width="9" Height="9" Fill="#FF3A4152"/>
          <TextBlock Text="VPN Bridge" Foreground="#FFE7EAF0" FontSize="13" FontWeight="SemiBold" Margin="10,0,0,0"/>
        </StackPanel>
        <StackPanel Orientation="Horizontal" HorizontalAlignment="Right" VerticalAlignment="Center" Margin="0,0,10,0">
          <Border x:Name="BtnRefresh" Width="28" Height="28" CornerRadius="8" Background="#01000000" Cursor="Hand" Margin="0,0,2,0">
            <Path Width="13" Height="13" Stretch="Uniform" Fill="#FF8B93A7"
                  Data="M17.65,6.35C16.2,4.9,14.21,4,12,4c-4.42,0-7.99,3.58-7.99,8s3.57,8,7.99,8c3.73,0,6.84-2.55,7.73-6h-2.08c-0.82,2.33-3.04,4-5.65,4c-3.31,0-6-2.69-6-6s2.69-6,6-6c1.66,0,3.14,0.69,4.22,1.78L13,11h7V4L17.65,6.35z"/>
          </Border>
          <Border x:Name="BtnGithub" Width="28" Height="28" CornerRadius="8" Background="#01000000" Cursor="Hand" Margin="0,0,2,0">
            <Path Width="14" Height="14" Stretch="Uniform" Fill="#FF8B93A7"
                  Data="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0 0 16 8c0-4.42-3.58-8-8-8z"/>
          </Border>
          <Border x:Name="BtnMin" Width="28" Height="28" CornerRadius="8" Background="#01000000" Cursor="Hand" Margin="0,0,2,0">
            <Rectangle Width="11" Height="1.6" Fill="#FF8B93A7" VerticalAlignment="Center" HorizontalAlignment="Center"/>
          </Border>
          <Border x:Name="BtnClose" Width="28" Height="28" CornerRadius="8" Background="#01000000" Cursor="Hand">
            <TextBlock Text="&#x2715;" Foreground="#FF8B93A7" FontSize="12" HorizontalAlignment="Center" VerticalAlignment="Center"/>
          </Border>
        </StackPanel>
      </Grid>

      <!-- ============ mode pills ============ -->
      <Border Margin="18,4,18,0" CornerRadius="12" Background="#FF12151D" BorderBrush="#FF1E2432" BorderThickness="1" Padding="4">
        <Grid>
          <Grid.ColumnDefinitions>
            <ColumnDefinition Width="*"/>
            <ColumnDefinition Width="*"/>
          </Grid.ColumnDefinitions>
          <Border x:Name="PillProxy" Grid.Column="0" CornerRadius="9" Background="#FF1E2432" Padding="0,9,0,9" Cursor="Hand">
            <TextBlock x:Name="PillProxyText" Text="System proxy" Foreground="#FFE7EAF0" FontSize="12" HorizontalAlignment="Center"/>
          </Border>
          <Border x:Name="PillTun" Grid.Column="1" CornerRadius="9" Background="#01000000" Padding="0,9,0,9" Cursor="Hand">
            <TextBlock x:Name="PillTunText" Text="Whole PC" Foreground="#FF8B93A7" FontSize="12" HorizontalAlignment="Center"/>
          </Border>
        </Grid>
      </Border>

      <!-- ============ power button ============ -->
      <Grid Height="200">
        <Grid x:Name="PowerHit" Width="168" Height="168" Cursor="Hand" Background="#01000000" HorizontalAlignment="Center" VerticalAlignment="Center">
          <Ellipse x:Name="Glow" Width="168" Height="168" Stroke="#33FF7A18" StrokeThickness="16" Opacity="0"/>
          <Ellipse x:Name="Track" Width="132" Height="132" Stroke="#FF1E2432" StrokeThickness="6"/>
          <Ellipse x:Name="Spinner" Width="132" Height="132" Stroke="#FFFF7A18" StrokeThickness="6"
                   StrokeDashArray="12 30" StrokeDashCap="Round" Opacity="0" RenderTransformOrigin="0.5,0.5">
            <Ellipse.RenderTransform>
              <RotateTransform x:Name="SpinnerRotate" Angle="0"/>
            </Ellipse.RenderTransform>
          </Ellipse>
          <Ellipse x:Name="Core" Width="104" Height="104" Fill="#FF161A22"/>
          <Grid Width="46" Height="46">
            <Ellipse x:Name="GlyphRing" Width="38" Height="38" Stroke="#FF8B93A7" StrokeThickness="3"/>
            <Rectangle x:Name="GlyphMask" Width="10" Height="12" Fill="#FF161A22" VerticalAlignment="Top" HorizontalAlignment="Center" Margin="0,2,0,0"/>
            <Rectangle x:Name="GlyphStem" Width="3" Height="19" RadiusX="1.5" RadiusY="1.5" Fill="#FF8B93A7" VerticalAlignment="Top" HorizontalAlignment="Center" Margin="0,1,0,0"/>
          </Grid>
        </Grid>
      </Grid>

      <!-- ============ status ============ -->
      <StackPanel Margin="18,0,18,0">
        <TextBlock x:Name="StatusText" Text="Disconnected" Foreground="#FFE7EAF0" FontSize="17" FontWeight="SemiBold" HorizontalAlignment="Center"/>
        <TextBlock x:Name="StatusHint" Text="Tap the power button to route this PC through your phone" Foreground="#FF8B93A7"
                   FontSize="11.5" HorizontalAlignment="Center" TextAlignment="Center" TextWrapping="Wrap" Margin="0,6,0,0"/>
      </StackPanel>

      <!-- ============ details card ============ -->
      <Border Margin="18,16,18,0" CornerRadius="14" Background="#FF12151D" BorderBrush="#FF1E2432" BorderThickness="1" Padding="14,12,14,12">
        <StackPanel>
          <Grid>
            <Grid.ColumnDefinitions><ColumnDefinition Width="Auto"/><ColumnDefinition Width="*"/></Grid.ColumnDefinitions>
            <TextBlock Text="Phone" Foreground="#FF8B93A7" FontSize="11.5"/>
            <TextBlock x:Name="ValPhone" Grid.Column="1" Text="not detected" Foreground="#FFE7EAF0" FontSize="11.5" HorizontalAlignment="Right" FontFamily="Consolas"/>
          </Grid>
          <Grid Margin="0,8,0,0">
            <Grid.ColumnDefinitions><ColumnDefinition Width="Auto"/><ColumnDefinition Width="*"/></Grid.ColumnDefinitions>
            <TextBlock x:Name="LblRoute" Text="Route" Foreground="#FF8B93A7" FontSize="11.5"/>
            <TextBlock x:Name="ValRoute" Grid.Column="1" Text="-" Foreground="#FFE7EAF0" FontSize="11.5" HorizontalAlignment="Right" FontFamily="Consolas"/>
          </Grid>
          <Grid Margin="0,8,0,0">
            <Grid.ColumnDefinitions><ColumnDefinition Width="Auto"/><ColumnDefinition Width="*"/></Grid.ColumnDefinitions>
            <TextBlock Text="DNS" Foreground="#FF8B93A7" FontSize="11.5"/>
            <TextBlock x:Name="ValDns" Grid.Column="1" Text="-" Foreground="#FFE7EAF0" FontSize="11.5" HorizontalAlignment="Right" FontFamily="Consolas"/>
          </Grid>
        </StackPanel>
      </Border>

      <!-- ============ live chart ============ -->
      <Border Margin="18,12,18,0" CornerRadius="14" Background="#FF12151D" BorderBrush="#FF1E2432" BorderThickness="1" Padding="14,10,14,12">
        <StackPanel>
          <Grid>
            <StackPanel Orientation="Horizontal">
              <Ellipse Width="7" Height="7" Fill="#FFFF7A18" VerticalAlignment="Center"/>
              <TextBlock x:Name="ValDown" Text="0 KB/s" Foreground="#FFE7EAF0" FontSize="11.5" Margin="6,0,14,0"/>
              <Ellipse Width="7" Height="7" Fill="#FF5B8CFF" VerticalAlignment="Center"/>
              <TextBlock x:Name="ValUp" Text="0 KB/s" Foreground="#FFE7EAF0" FontSize="11.5" Margin="6,0,0,0"/>
            </StackPanel>
            <TextBlock x:Name="ValPeak" Text="" Foreground="#FF8B93A7" FontSize="10.5" HorizontalAlignment="Right" VerticalAlignment="Center"/>
          </Grid>
          <Canvas x:Name="ChartCanvas" Height="78" Width="308" ClipToBounds="True" Margin="0,8,0,0">
            <Polygon  x:Name="DownFill" Fill="#26FF7A18"/>
            <Polyline x:Name="DownLine" Stroke="#FFFF7A18" StrokeThickness="2" StrokeLineJoin="Round"/>
            <Polyline x:Name="UpLine"   Stroke="#FF5B8CFF" StrokeThickness="1.6" StrokeLineJoin="Round"/>
          </Canvas>
        </StackPanel>
      </Border>

      <!-- ============ footer ============ -->
      <TextBlock x:Name="Footer" Text="Made by Noah Rojhalat"
                 Foreground="#FFFF7A18" FontSize="10.5" Cursor="Hand"
                 HorizontalAlignment="Center" Margin="0,16,0,0"/>
    </StackPanel>
  </Border>
</Window>
'@

$reader = New-Object System.Xml.XmlNodeReader ([xml]$xaml)
$win    = [Windows.Markup.XamlReader]::Load($reader)

# element handles
$ui = @{}
foreach ($name in @("TitleBar","Dot","BtnRefresh","BtnGithub","BtnMin","BtnClose","PillProxy","PillProxyText","PillTun","PillTunText",
                    "PowerHit","Glow","Track","Spinner","SpinnerRotate","Core","GlyphRing","GlyphMask","GlyphStem",
                    "StatusText","StatusHint","ValPhone","LblRoute","ValRoute","ValDns",
                    "ValDown","ValUp","ValPeak","ChartCanvas","DownFill","DownLine","UpLine","Footer")) {
    $ui[$name] = $win.FindName($name)
}

if (Test-Path $script:IconPath) {
    try {
        $iconObj = New-Object System.Drawing.Icon($script:IconPath)
        $bitmapSource = [System.Windows.Interop.Imaging]::CreateBitmapSourceFromHIcon(
            $iconObj.Handle, [System.Windows.Int32Rect]::Empty,
            [System.Windows.Media.Imaging.BitmapSizeOptions]::FromEmptyOptions())
        $win.Icon = $bitmapSource
    } catch { }
}

function Get-Brush([string]$hex) {
    [System.Windows.Media.BrushConverter]::new().ConvertFromString($hex)
}

# ------------------------------------------------------------------ animations
function Start-Spin {
    Stop-Spin
    $anim = New-Object System.Windows.Media.Animation.DoubleAnimation
    $anim.From = 0; $anim.To = 360
    $anim.Duration = [Windows.Duration]::new([timespan]::FromMilliseconds(1100))
    $anim.RepeatBehavior = [System.Windows.Media.Animation.RepeatBehavior]::Forever
    $ui.Spinner.Opacity = 1
    $ui.SpinnerRotate.BeginAnimation([System.Windows.Media.RotateTransform]::AngleProperty, $anim)
}

function Stop-Spin {
    try { $ui.SpinnerRotate.BeginAnimation([System.Windows.Media.RotateTransform]::AngleProperty, $null) } catch { }
    $ui.Spinner.Opacity = 0
}

function Start-Pulse {
    Stop-Pulse
    $anim = New-Object System.Windows.Media.Animation.DoubleAnimation
    $anim.From = 0.22; $anim.To = 0.85
    $anim.Duration = [Windows.Duration]::new([timespan]::FromMilliseconds(1600))
    $anim.AutoReverse = $true
    $anim.RepeatBehavior = [System.Windows.Media.Animation.RepeatBehavior]::Forever
    $ui.Glow.BeginAnimation([System.Windows.UIElement]::OpacityProperty, $anim)
}

function Stop-Pulse {
    try { $ui.Glow.BeginAnimation([System.Windows.UIElement]::OpacityProperty, $null) } catch { }
    $ui.Glow.Opacity = 0
}

# ------------------------------------------------------------------ rendering
function Set-Mode([string]$targetMode) {
    if ($script:State -ne "Idle" -and $script:State -ne "Error") { return }
    $script:Mode = $targetMode
    if ($targetMode -eq "proxy") {
        $ui.PillProxy.Background     = Get-Brush $C.Line
        $ui.PillProxyText.Foreground = Get-Brush $C.Text
        $ui.PillTun.Background       = Get-Brush "#01000000"
        $ui.PillTunText.Foreground   = Get-Brush $C.Muted
        $ui.StatusHint.Text = "Browsers and most apps will use the phone VPN"
    } else {
        $ui.PillTun.Background       = Get-Brush $C.Line
        $ui.PillTunText.Foreground   = Get-Brush $C.Text
        $ui.PillProxy.Background     = Get-Brush "#01000000"
        $ui.PillProxyText.Foreground = Get-Brush $C.Muted
        $ui.StatusHint.Text = if (Test-Elevated) { "Every app on this PC will use the phone VPN" }
                              else { "Whole-PC mode needs admin - start VPN-Bridge-FullPC.bat" }
    }
}

function Set-UiState([string]$state, [string]$title, [string]$hint) {
    $script:State = $state
    $ui.StatusText.Text = $title
    if ($hint) { $ui.StatusHint.Text = $hint }

    switch ($state) {
        "Idle" {
            Stop-Spin; Stop-Pulse
            $ui.Dot.Fill = Get-Brush "#FF3A4152"
            $ui.StatusText.Foreground = Get-Brush $C.Text
            $ui.GlyphRing.Stroke = Get-Brush $C.Muted
            $ui.GlyphStem.Fill   = Get-Brush $C.Muted
            $ui.Track.Stroke     = Get-Brush $C.Line
        }
        "Connecting" {
            Stop-Pulse; Start-Spin
            $ui.Dot.Fill = Get-Brush $C.Accent
            $ui.StatusText.Foreground = Get-Brush $C.Text
            $ui.GlyphRing.Stroke = Get-Brush "#FFB35510"
            $ui.GlyphStem.Fill   = Get-Brush "#FFB35510"
        }
        "Connected" {
            Stop-Spin; Start-Pulse
            $ui.Dot.Fill = Get-Brush $C.Ok
            $ui.StatusText.Foreground = Get-Brush $C.Accent
            $ui.GlyphRing.Stroke = Get-Brush $C.Accent
            $ui.GlyphStem.Fill   = Get-Brush $C.Accent
            $ui.Track.Stroke     = Get-Brush "#FF2A3346"
        }
        "Error" {
            Stop-Spin; Stop-Pulse
            $ui.Dot.Fill = Get-Brush $C.Danger
            $ui.StatusText.Foreground = Get-Brush $C.Danger
            $ui.GlyphRing.Stroke = Get-Brush $C.Muted
            $ui.GlyphStem.Fill   = Get-Brush $C.Muted
        }
    }
}

function Reset-Chart {
    $script:DownHistory.Clear()
    $script:UpHistory.Clear()
    $ui.DownLine.Points.Clear()
    $ui.UpLine.Points.Clear()
    $ui.DownFill.Points.Clear()
    $ui.ValDown.Text = "0 KB/s"
    $ui.ValUp.Text   = "0 KB/s"
    $ui.ValPeak.Text = ""
}

function Update-Chart([double]$down, [double]$up) {
    $script:DownHistory.Add($down)
    $script:UpHistory.Add($up)
    while ($script:DownHistory.Count -gt $script:HistorySize) { $script:DownHistory.RemoveAt(0) }
    while ($script:UpHistory.Count   -gt $script:HistorySize) { $script:UpHistory.RemoveAt(0) }

    $w = if ($ui.ChartCanvas.ActualWidth  -gt 10) { $ui.ChartCanvas.ActualWidth }  else { 308 }
    $h = if ($ui.ChartCanvas.ActualHeight -gt 10) { $ui.ChartCanvas.ActualHeight } else { 78 }

    $peak = 16384.0
    foreach ($v in $script:DownHistory) { if ($v -gt $peak) { $peak = $v } }
    foreach ($v in $script:UpHistory)   { if ($v -gt $peak) { $peak = $v } }

    $stepX = $w / ($script:HistorySize - 1)

    $downPoints = New-Object System.Windows.Media.PointCollection
    $upPoints   = New-Object System.Windows.Media.PointCollection
    $fillPoints = New-Object System.Windows.Media.PointCollection

    $offset = $script:HistorySize - $script:DownHistory.Count
    for ($i = 0; $i -lt $script:DownHistory.Count; $i++) {
        $x = ($offset + $i) * $stepX
        $yd = $h - (($script:DownHistory[$i] / $peak) * ($h - 6)) - 3
        $yu = $h - (($script:UpHistory[$i]   / $peak) * ($h - 6)) - 3
        $downPoints.Add([Windows.Point]::new($x, $yd))
        $upPoints.Add([Windows.Point]::new($x, $yu))
        $fillPoints.Add([Windows.Point]::new($x, $yd))
    }
    if ($fillPoints.Count -gt 1) {
        $fillPoints.Add([Windows.Point]::new($fillPoints[$fillPoints.Count - 1].X, $h))
        $fillPoints.Add([Windows.Point]::new($fillPoints[0].X, $h))
    }

    $ui.DownLine.Points = $downPoints
    $ui.UpLine.Points   = $upPoints
    $ui.DownFill.Points = $fillPoints

    $ui.ValDown.Text = Format-Speed $down
    $ui.ValUp.Text   = Format-Speed $up
    $ui.ValPeak.Text = "peak " + (Format-Speed $peak)
}

# ------------------------------------------------------------------ timers
$statsTimer = New-Object System.Windows.Threading.DispatcherTimer
$statsTimer.Interval = [timespan]::FromSeconds(1)
$statsTimer.Add_Tick({
    if ($script:State -ne "Connected") { return }
    if ($script:Mode -eq "tun" -and $script:TunProcess -and $script:TunProcess.HasExited) {
        Disconnect-Bridge
        Set-UiState "Error" "Engine stopped" "The tunnel engine exited unexpectedly"
        return
    }
    $t = Get-Throughput
    Update-Chart $t.Down $t.Up
})

$connectTimer = New-Object System.Windows.Threading.DispatcherTimer
$connectTimer.Interval = [timespan]::FromMilliseconds(160)
$connectTimer.Add_Tick({
    if ($script:CandidateIdx -ge $script:Candidates.Count) {
        $connectTimer.Stop()
        Set-UiState "Error" "Phone not found" "Turn on the hotspot, connect this PC to it, then enable sharing in the app"
        return
    }
    $ip   = $script:Candidates[$script:CandidateIdx]
    $port = if ($script:Mode -eq "tun") { $SocksPort } else { $HttpPort }
    $ui.StatusHint.Text = "Probing $ip ..."
    $script:CandidateIdx++
    if (-not (Test-Port $ip $port)) { return }

    $connectTimer.Stop()
    $script:PhoneIp = $ip
    $ui.ValPhone.Text = $ip

    if ($script:Mode -eq "proxy") {
        Set-SystemProxy $ip $HttpPort
        $ui.LblRoute.Text = "HTTP proxy"
        $ui.ValRoute.Text = "${ip}:$HttpPort"
        $ui.ValDns.Text   = "resolved by phone"
        Select-Nic
        Set-UiState "Connected" "Connected" "This PC is using your phone's VPN"
        $statsTimer.Start()
    } else {
        Set-UiState "Connecting" "Preparing engine" "Fetching the tunnel engine if needed ..."
        if (-not (Get-Tun2Socks)) {
            Set-UiState "Error" "Engine missing" "Could not download tun2socks.exe - place it next to this app manually"
            return
        }
        $ui.StatusHint.Text = "Starting tunnel ..."
        if (-not (Start-Tun $ip $SocksPort)) {
            Set-UiState "Error" "Could not start" "tun2socks failed to start - try running as administrator"
            return
        }
        $ui.LblRoute.Text = "SOCKS5 tunnel"
        $ui.ValRoute.Text = "${ip}:$SocksPort"
        $ui.ValDns.Text   = "1.1.1.1 via tunnel"
        Select-Nic
        Set-UiState "Connected" "Connected" "Whole PC is using your phone's VPN"
        $statsTimer.Start()
    }
})

# ------------------------------------------------------------------ actions
function Connect-Bridge {
    Reset-Chart
    $script:LastStamp = $null
    $script:Candidates = if ($PhoneIp) { @($PhoneIp) } else { @(Get-PhoneCandidates) }
    $script:CandidateIdx = 0
    if ($script:Mode -eq "tun" -and -not (Test-Elevated)) {
        Set-UiState "Error" "Admin required" "Close this and start VPN-Bridge-FullPC.bat for whole-PC mode"
        return
    }
    Set-UiState "Connecting" "Connecting" "Looking for your phone on this network ..."
    $connectTimer.Start()
}

function Disconnect-Bridge {
    $connectTimer.Stop()
    $statsTimer.Stop()
    Clear-SystemProxy
    Stop-Tun
    Reset-Chart
    $ui.ValRoute.Text = "-"
    $ui.ValDns.Text   = "-"
    Set-UiState "Idle" "Disconnected" "Tap the power button to route this PC through your phone"
}

function Restart-App {
    try {
        if ($script:SelfPath -match '\.ps1$') {
            Start-Process -FilePath "powershell.exe" -ArgumentList @(
                "-NoProfile", "-ExecutionPolicy", "Bypass", "-STA", "-WindowStyle", "Hidden",
                "-File", "`"$script:SelfPath`""
            )
        } else {
            Start-Process -FilePath $script:SelfPath
        }
    } catch { }
    $win.Close()
}

# ------------------------------------------------------------------ events
$ui.TitleBar.Add_MouseLeftButtonDown({ $win.DragMove() })
$ui.BtnMin.Add_MouseLeftButtonDown({ $win.WindowState = "Minimized" })
$ui.BtnClose.Add_MouseLeftButtonDown({ $win.Close() })
$ui.BtnRefresh.Add_MouseLeftButtonDown({ Restart-App })
$ui.BtnGithub.Add_MouseLeftButtonDown({ try { Start-Process $script:GithubUrl } catch { } })
$ui.Footer.Add_MouseLeftButtonDown({ try { Start-Process $script:AuthorUrl } catch { } })
$ui.PillProxy.Add_MouseLeftButtonDown({ Set-Mode "proxy" })
$ui.PillTun.Add_MouseLeftButtonDown({ Set-Mode "tun" })

$ui.PowerHit.Add_MouseLeftButtonDown({
    switch ($script:State) {
        "Connected"  { Disconnect-Bridge }
        "Connecting" { Disconnect-Bridge }
        default {
            Set-UiState "Connecting" "Connecting" "Looking for your phone on this network ..."
            $win.Dispatcher.BeginInvoke([Action]{ Connect-Bridge }) | Out-Null
        }
    }
})
$ui.PowerHit.Add_MouseEnter({ if ($script:State -eq "Idle") { $ui.Track.Stroke = Get-Brush "#FF2A3346" } })
$ui.PowerHit.Add_MouseLeave({ if ($script:State -eq "Idle") { $ui.Track.Stroke = Get-Brush $C.Line } })

$win.Add_Loaded({
    $area = [System.Windows.SystemParameters]::WorkArea
    $win.Left = $area.Right  - $win.ActualWidth  - 16
    $win.Top  = $area.Bottom - $win.ActualHeight - 16
    Set-Mode $script:Mode
    Set-UiState "Idle" "Disconnected" $null
    Reset-Chart
})

$win.Add_Closing({ Disconnect-Bridge })

[void]$win.ShowDialog()
