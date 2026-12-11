[CmdletBinding()]
param(
    [string] $LanIP,
    [switch] $AllowFirewall,
    [Parameter(DontShow)]
    [switch] $FirewallOnly
)

$ErrorActionPreference = 'Stop'
$port = 8443

try {
    $connected = @(Get-NetIPInterface -AddressFamily IPv4 -ConnectionState Connected |
        Select-Object -ExpandProperty InterfaceIndex)
    $addresses = @(Get-NetIPAddress -AddressFamily IPv4 -AddressState Preferred |
        Where-Object {
            $_.InterfaceIndex -in $connected -and -not $_.SkipAsSource -and
            $_.IPAddress -match '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)'
        } |
        Sort-Object InterfaceIndex, IPAddress)

    if ($LanIP) {
        $selected = $addresses | Where-Object IPAddress -eq $LanIP | Select-Object -First 1
        if (-not $selected) { throw 'Указанный IPv4 не назначен подключённому интерфейсу в частной сети.' }
    } else {
        if ($FirewallOnly) { throw 'Для настройки брандмауэра укажите IPv4.' }
        if ($addresses.Count -eq 0) {
            throw 'Включите «Мобильный хот-спот» в настройках Windows или подключите компьютер к локальной сети.'
        }
        $hotspot = $addresses | Where-Object IPAddress -eq '192.168.137.1' | Select-Object -First 1
        if ($hotspot) {
            $selected = $hotspot
        } elseif ($addresses.Count -eq 1) {
            $selected = $addresses[0]
        } else {
            Write-Host 'Выберите интерфейс, через который телефон подключён к компьютеру.'
            for ($i = 0; $i -lt $addresses.Count; $i++) {
                Write-Host ('  {0}. {1} ({2})' -f ($i + 1), $addresses[$i].InterfaceAlias, $addresses[$i].IPAddress)
            }
            $index = 0
            if (-not [int]::TryParse((Read-Host 'Номер интерфейса'), [ref] $index) -or
                $index -lt 1 -or $index -gt $addresses.Count) { throw 'Введите номер из списка.' }
            $selected = $addresses[$index - 1]
        }
    }

    $ip = $selected.IPAddress
    if ($FirewallOnly) {
        $rule = "CorpGuide-WiFi-$ip"
        $network = @{
            Direction = 'Inbound'
            Action = 'Allow'
            Enabled = 'True'
            Protocol = 'TCP'
            LocalAddress = $ip
            LocalPort = $port
            RemoteAddress = 'LocalSubnet4'
            InterfaceAlias = [WildcardPattern]::Escape($selected.InterfaceAlias)
            Profile = 'Any'
        }
        if (Get-NetFirewallRule -Name $rule -ErrorAction SilentlyContinue) {
            Set-NetFirewallRule -Name $rule @network | Out-Null
        } else {
            New-NetFirewallRule -Name $rule -DisplayName $rule @network | Out-Null
        }
        exit 0
    }

    $listener = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Where-Object { $_.LocalAddress -in @($ip, '0.0.0.0', '::') } |
        Select-Object -First 1
    if ($listener) { throw "Порт $port на адресе $ip уже занят." }

    $savedPassword = [Microsoft.Win32.Registry]::GetValue('HKEY_CURRENT_USER\Software\CorpGuide', 'DemoPassword', $null)
    if ($null -ne $savedPassword) {
        try {
            Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1')
            $secret = ConvertTo-SecureString -String $savedPassword
            $env:CORPGUIDE_DEMO_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
        } catch {
            throw 'Не удалось прочитать сохранённый пароль. Задайте его заново через Set-CorpGuide-Password.cmd.'
        }
    }

    if ($AllowFirewall) {
        $arguments = @('-NoProfile', '-ExecutionPolicy', 'RemoteSigned', '-File', ('"{0}"' -f $PSCommandPath),
            '-LanIP', $ip, '-FirewallOnly')
        $processOptions = @{ FilePath = 'powershell.exe'; Verb = 'RunAs'; WindowStyle = 'Hidden'
            ArgumentList = $arguments; Wait = $true; PassThru = $true }
        $admin = Start-Process @processOptions
        if ($admin.ExitCode -ne 0) { throw 'Windows не удалось добавить правило для локального HTTPS.' }
    }

    Write-Host "Интерфейс: $($selected.InterfaceAlias) ($ip)"
    Write-Host "Адрес для телефона: https://${ip}:$port"
    Write-Host 'Для остановки стенда нажмите Ctrl+C.'
    & (Join-Path $PSScriptRoot 'Start-CorpGuide.cmd') $ip
    exit $LASTEXITCODE
} catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
