Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$LabRoot = Split-Path -Parent $PSScriptRoot
$LabState = Join-Path $LabRoot '.local'

function Get-LabPort([string]$Service) {
    if ($Service -eq 'eureka-server') { return 8761 }
    if ($Service -eq 'kafka-server') { return 8083 }
    if ($Service -eq 'orders-service') { return 8081 }
    return 8082
}

function Get-LabProcess([string]$Service) {
    $metadataPath = Join-Path $LabState "$Service.process.json"
    if (-not (Test-Path -LiteralPath $metadataPath)) { return $null }
    $metadata = Get-Content -LiteralPath $metadataPath -Raw | ConvertFrom-Json
    $process = Get-Process -Id $metadata.ProcessId -ErrorAction SilentlyContinue
    if ($null -eq $process) { return $null }
    # Never stop an unrelated process if Windows has reused the stored PID.
    if ($process.StartTime.ToUniversalTime().Ticks -ne [long]$metadata.StartedUtcTicks -or
        $process.Path -ne $metadata.JavaExecutable) {
        throw "PID for $Service belongs to a different process. Inspect $metadataPath."
    }
    return $process
}

function Stop-LabService([string]$Service) {
    $process = Get-LabProcess $Service
    if ($null -ne $process) {
        $port = Get-LabPort $Service
        try {
            Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:$port/actuator/shutdown" -TimeoutSec 5 | Out-Null
        } catch {
            Write-Warning "$Service did not accept graceful shutdown; waiting before stopping its process."
        }
        if (-not $process.WaitForExit(15000)) {
            # Check the identity again immediately before forcefully stopping anything.
            $current = Get-LabProcess $Service
            if ($null -ne $current) {
                Stop-Process -Id $current.Id
                $current.WaitForExit(10000) | Out-Null
            }
        }
        Write-Host "Stopped $Service."
    }
    $metadataPath = Join-Path $LabState "$Service.process.json"
    if (Test-Path -LiteralPath $metadataPath) { Remove-Item -LiteralPath $metadataPath }
}

function Wait-LabReady([string]$Service, [System.Diagnostics.Process]$Process) {
    $port = Get-LabPort $Service
    $deadline = [DateTime]::UtcNow.AddSeconds(120)
    while ([DateTime]::UtcNow -lt $deadline) {
        $Process.Refresh()
        if ($Process.HasExited) {
            throw "$Service exited. Check .local/logs/$Service.log and $Service.err.log."
        }
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/actuator/health" -TimeoutSec 2
            if ($health.status -eq 'UP') { return }
        } catch { }
        Start-Sleep -Milliseconds 500
    }
    throw "Timed out starting $Service. Check .local/logs/$Service.log."
}
