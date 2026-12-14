param(
    [ValidateSet('all', 'eureka-server', 'kafka-server', 'orders-service', 'inventory-service')]
    [string]$Service = 'all',
    [switch]$SkipBuild
)

. (Join-Path $PSScriptRoot 'lab-common.ps1')

if (-not $SkipBuild) {
    Push-Location $LabRoot
    try {
        & .\gradlew.bat prepareLab --console=plain
        if ($LASTEXITCODE -ne 0) { throw 'Gradle compilation failed.' }
    } finally { Pop-Location }
}

$javaPathFile = Join-Path $LabState 'java.txt'
if (-not (Test-Path -LiteralPath $javaPathFile)) { throw 'Run without -SkipBuild first.' }
$javaExecutable = (Get-Content -LiteralPath $javaPathFile -Raw).Trim()
$services = if ($Service -eq 'all') { @('eureka-server', 'kafka-server', 'orders-service', 'inventory-service') } else { @($Service) }
$started = [System.Collections.Generic.List[string]]::new()
New-Item -ItemType Directory -Path (Join-Path $LabState 'logs') -Force | Out-Null

try {
    foreach ($name in $services) {
        $existing = Get-LabProcess $name
        if ($null -ne $existing) {
            Wait-LabReady $name $existing
            Write-Host "$name is already running (PID $($existing.Id))."
            continue
        }
        if ($name -in @('orders-service', 'inventory-service')) {
            if (-not (Test-Path -LiteralPath (Join-Path $LabState 'kafka.properties'))) {
                throw 'Start kafka-server first; its broker connection file is missing.'
            }
            $kafkaHealth = Invoke-RestMethod -Uri 'http://127.0.0.1:8083/actuator/health' -TimeoutSec 3
            if ($kafkaHealth.status -ne 'UP') { throw 'kafka-server is not ready.' }
        }
        $port = Get-LabPort $name
        $probe = [System.Net.Sockets.TcpClient]::new()
        try {
            try { $probe.Connect('127.0.0.1', $port) } catch { }
            if ($probe.Connected) { throw "Port $port is already in use; no new $name process was started." }
        } finally { $probe.Dispose() }

        $argumentFile = Join-Path $LabState "$name.args"
        if (-not (Test-Path -LiteralPath $argumentFile)) { throw "Missing $argumentFile. Run without -SkipBuild." }
        $process = Start-Process -FilePath $javaExecutable -ArgumentList ('@"' + $argumentFile + '"') `
            -WorkingDirectory $LabRoot -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput (Join-Path $LabState "logs/$name.log") `
            -RedirectStandardError (Join-Path $LabState "logs/$name.err.log")
        @{
            ProcessId = $process.Id
            StartedUtcTicks = $process.StartTime.ToUniversalTime().Ticks
            JavaExecutable = $javaExecutable
        } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $LabState "$name.process.json") -Encoding UTF8
        $started.Add($name)
        Write-Host "Starting $name (PID $($process.Id))..."
        Wait-LabReady $name $process
        Write-Host "$name ready: http://127.0.0.1:$port"
    }
    Write-Host 'Logs: .local/logs. Stop: .\scripts\stop-lab.ps1'
} catch {
    # Only clean up processes started by THIS invocation, in reverse order.
    for ($index = $started.Count - 1; $index -ge 0; $index--) {
        Stop-LabService $started[$index]
    }
    throw
}
