param(
    [ValidateSet('all', 'eureka-server', 'kafka-server', 'orders-service', 'inventory-service')]
    [string]$Service = 'all'
)

. (Join-Path $PSScriptRoot 'lab-common.ps1')

# Stop consumers before the process that owns Kafka.
if ($Service -eq 'all') {
    Stop-LabService 'inventory-service'
    Stop-LabService 'orders-service'
    Stop-LabService 'kafka-server'
    Stop-LabService 'eureka-server'
} else {
    Stop-LabService $Service
}
