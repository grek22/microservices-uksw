param([switch]$IncludeRestart)

. (Join-Path $PSScriptRoot 'lab-common.ps1')

function Assert-Lab([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Wait-OrderStatus([string]$OrderId, [string]$Expected) {
    $deadline = [DateTime]::UtcNow.AddSeconds(20)
    do {
        $order = Invoke-RestMethod -Uri "http://127.0.0.1:8081/orders/$OrderId"
        if ($order.status -eq $Expected) { return $order }
        Start-Sleep -Milliseconds 200
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Order $OrderId did not reach $Expected; actual status: $($order.status)."
}

foreach ($port in @(8761, 8081, 8082)) {
    $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/actuator/health"
    Assert-Lab ($health.status -eq 'UP') "Health check failed on port $port."
}

$deadline = [DateTime]::UtcNow.AddSeconds(60)
do {
    $registry = Invoke-RestMethod -Uri 'http://127.0.0.1:8761/eureka/apps' -Headers @{ Accept = 'application/json' }
    $up = @($registry.applications.application | ForEach-Object { $_.instance } |
        Where-Object { $_.status -eq 'UP' } | ForEach-Object { "$($_.app):$($_.port.'$')" })
    if ($up -contains 'orders-service:8081' -and $up -contains 'inventory-service:8082') { break }
    if ([DateTime]::UtcNow -ge $deadline) { throw "Expected both services in Eureka. UP instances: $up" }
    Start-Sleep -Seconds 1
} while ($true)
Write-Host 'Both services registered in Eureka.'

$productId = 'SMOKE-' + [Guid]::NewGuid().ToString('N')
$stockUrl = "http://127.0.0.1:8082/inventory/$productId"
$stock = Invoke-RestMethod -Method Put -Uri $stockUrl -ContentType 'application/json' -Body '{"availableQuantity":7}'
Assert-Lab ($stock.availableQuantity -eq 7) 'Stock setup failed.'
$body = @{ productId = $productId; quantity = 2 } | ConvertTo-Json
$order = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/orders' -ContentType 'application/json' -Body $body
$stored = Wait-OrderStatus $order.id 'CONFIRMED'
Assert-Lab ($stored.id -eq $order.id -and $stored.quantity -eq 2) 'Order was not stored correctly.'
$reserved = Invoke-RestMethod -Uri $stockUrl
Assert-Lab ($reserved.availableQuantity -eq 5) 'OrderPlaced did not reserve exactly two items.'
$rejectedBody = @{ productId = $productId; quantity = 20 } | ConvertTo-Json
$rejected = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/orders' -ContentType 'application/json' -Body $rejectedBody
Wait-OrderStatus $rejected.id 'REJECTED' | Out-Null
Write-Host 'OrderPlaced -> StockReserved / StockRejected -> order status verified through both services.'

if ($IncludeRestart) {
    & (Join-Path $PSScriptRoot 'stop-lab.ps1') -Service inventory-service
    $offlineOrder = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/orders' -ContentType 'application/json' -Body $body
    Assert-Lab ($offlineOrder.status -eq 'PENDING') 'Orders must remain pending while inventory is stopped.'
    & (Join-Path $PSScriptRoot 'start-lab.ps1') -Service inventory-service -SkipBuild
    Wait-OrderStatus $offlineOrder.id 'CONFIRMED' | Out-Null
    $restored = Invoke-RestMethod -Uri $stockUrl
    Assert-Lab ($restored.productId -eq $productId -and $restored.availableQuantity -eq 3) 'Inventory data or pending event did not survive restart.'
    Write-Host 'Inventory restart, database persistence and queued event processing verified.'
}
Write-Host 'Smoke test passed. Use check-exercise.ps1 to verify the student cancellation exercise separately.'
