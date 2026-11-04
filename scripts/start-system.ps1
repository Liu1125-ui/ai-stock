#requires -Version 7.0
[CmdletBinding()]
param([switch]$NoBrowser, [ValidateRange(30,1800)][int]$TimeoutSeconds = 600)

function Test-ContainerIdentity($Project, $Service, $Expected) {
    return ($Project -eq 'aistock-sdd001' -and $Service -eq $Expected)
}

function Invoke-StartupSequence {
    param([scriptblock]$Start, [scriptblock]$Wait)
    $groups = @(
        @('mysql','nacos','algorithm'),
        @('stock-user-service','stock-market-service','stock-prediction-service','stock-scheduler-service','stock-notification-service'),
        @('stock-gateway'), @('frontend')
    )
    foreach ($group in $groups) {
        foreach ($service in $group) { & $Start $service }
        foreach ($service in $group) { & $Wait $service }
    }
}

function Invoke-BoundedProcess {
    param([string]$FileName, [string[]]$Arguments, [int]$TimeoutMilliseconds = 30000)
    $info = [Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $FileName
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    foreach ($argument in $Arguments) { $info.ArgumentList.Add($argument) }
    $process = [Diagnostics.Process]::new()
    $process.StartInfo = $info
    try {
        $null = $process.Start()
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit($TimeoutMilliseconds)) {
            $process.Kill($true)
            throw 'Command timed out; startup stopped. Check Docker Desktop and retry.'
        }
        $output = $stdout.GetAwaiter().GetResult()
        $null = $stderr.GetAwaiter().GetResult()
        if ($process.ExitCode -ne 0) { throw "Command failed: $($Arguments[0]). Check Docker Desktop and retry." }
        return $output.Trim()
    } finally { $process.Dispose() }
}

function Invoke-DockerCommand {
    param([string[]]$Arguments)
    return (Invoke-BoundedProcess -FileName (Get-Command docker -ErrorAction Stop).Source -Arguments $Arguments)
}

function Get-SystemContainer($Service) {
    $name = "aistock-sdd001-$Service-1"
    $raw = Invoke-DockerCommand @('inspect','--format','{{json .State}}|{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.service"}}', $name)
    $parts = $raw -split '\|'
    if ($parts.Count -ne 3 -or -not (Test-ContainerIdentity $parts[1] $parts[2] $Service)) {
        throw "Container identity mismatch: $name. Startup stopped."
    }
    return ($parts[0] | ConvertFrom-Json)
}

function Test-SystemHttp($Service) {
    $ports = @{'algorithm'=18090; 'stock-user-service'=18081; 'stock-market-service'=18082; 'stock-prediction-service'=18083; 'stock-scheduler-service'=18084; 'stock-notification-service'=18085; 'stock-gateway'=18080; 'frontend'=15173}
    $path = if ($Service -eq 'frontend') { '/login' } elseif ($Service -eq 'algorithm') { '/health' } else { '/actuator/health' }
    try {
        $response = Invoke-WebRequest "http://127.0.0.1:$($ports[$Service])$path" -TimeoutSec 3 -SkipHttpErrorCheck
        if ($response.StatusCode -ne 200) { return $false }
        $content = if ($response.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($response.Content) } else { [string]$response.Content }
        if ($Service -eq 'frontend') { return ($content -match '<html') }
        $body = $content | ConvertFrom-Json
        return ($body.status -in @('UP','ok','healthy'))
    } catch { return $false }
}

function Start-StockSystem {
    $ErrorActionPreference = 'Stop'
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Docker CLI not found. Install Docker Desktop first.' }
    $engineReady = $false
    try { $null = Invoke-DockerCommand @('info','--format','{{.ServerVersion}}'); $engineReady = $true } catch { }
    if (-not $engineReady) {
        $desktop = Join-Path $env:ProgramFiles 'Docker/Docker/Docker Desktop.exe'
        if (-not (Test-Path -LiteralPath $desktop)) { throw 'Docker Desktop not found. Start Docker Desktop manually.' }
        Write-Host 'Starting Docker Desktop...'
        Start-Process -FilePath $desktop -WindowStyle Hidden
        $dockerDeadline = [DateTime]::UtcNow.AddSeconds(120)
        do {
            Start-Sleep -Seconds 3
            try { $null = Invoke-DockerCommand @('info','--format','{{.ServerVersion}}'); $engineReady = $true; break } catch { }
        } while ([DateTime]::UtcNow -lt $dockerDeadline)
        if (-not $engineReady) { throw 'Docker engine did not become ready within 120 seconds. Check Docker Desktop; do not reset its data.' }
    }
    $services = @('mysql','nacos','algorithm','stock-user-service','stock-market-service','stock-prediction-service','stock-scheduler-service','stock-notification-service','stock-gateway','frontend')
    foreach ($service in $services) {
        try { $null = Get-SystemContainer $service } catch { throw "Original container missing or invalid: $service. Use the existing deployment environment; this launcher will not create an empty database. $($_.Exception.Message)" }
    }
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    $start = {
        param($service)
        $state = Get-SystemContainer $service
        if (-not $state.Running) {
            Write-Host "Starting $service..."
            $null = Invoke-DockerCommand @('start',"aistock-sdd001-$service-1")
        }
    }
    $wait = {
        param($service)
        $restarted = $false
        while ([DateTime]::UtcNow -lt $deadline) {
            $state = Get-SystemContainer $service
            if (-not $state.Running) {
                if ($restarted -or $service -in @('mysql','nacos')) { throw "Service exited: $service. Inspect its Docker logs. Existing data is retained." }
                $restarted = $true
                $null = Invoke-DockerCommand @('start',"aistock-sdd001-$service-1")
            }
            $ready = $false
            if ($service -in @('mysql','nacos')) {
                $ready = ($state.Health.Status -eq 'healthy')
                if ($ready -and $service -eq 'nacos') {
                    try { $null = Invoke-DockerCommand @('exec','aistock-sdd001-nacos-1','bash','-c','exec 3<>/dev/tcp/127.0.0.1/9848'); $ready = $true } catch { $ready = $false }
                }
            } elseif ($state.Running) { $ready = Test-SystemHttp $service }
            if ($ready) { Write-Host "Ready: $service"; return }
            Start-Sleep -Seconds 2
        }
        throw "Startup timed out waiting for $service. Inspect Docker logs and rerun this launcher. Existing data is retained."
    }
    Invoke-StartupSequence -Start $start -Wait $wait
    $url = 'http://127.0.0.1:15173/'
    Write-Host "System ready: $url"
    if (-not $NoBrowser) { Start-Process $url }
}

if ($MyInvocation.InvocationName -ne '.') {
    try { Start-StockSystem } catch { Write-Host "STARTUP FAILED: $($_.Exception.Message)" -ForegroundColor Red; exit 1 }
}
