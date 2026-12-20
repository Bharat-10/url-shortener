# Runs the redirect load test and reports MySQL reads + Redis hit/miss counts.
# Usage (from backend\load-tests):
#   powershell -ExecutionPolicy Bypass -File .\scripts\run-load-test.ps1 -Code 1Tq1E7p
param([string]$Code = "1Tq1E7p")
Set-Location $PSScriptRoot

function Get-Clicks {
    $line = docker exec url-shortener-mysql-1 mysql -uroot -proot -N -e "SELECT COUNT(*) FROM urlshortener.clicks;" 2>$null
    return [int](($line -split "\s+")[-1])
}

function Get-Selects {
    $line = docker exec url-shortener-mysql-1 mysql -uroot -proot -N -e "SHOW GLOBAL STATUS LIKE 'Com_select';" 2>$null
    return [int](($line -split "\s+")[-1])
}

docker exec url-shortener-redis-1 redis-cli CONFIG RESETSTAT | Out-Null
$before = Get-Selects
$clicksBefore = Get-Clicks

k6 run -e CODE=$Code redirect-test.js

$after = Get-Selects
$clicksAfter = Get-Clicks
Write-Host ""
Write-Host "MySQL SELECT queries during the test: $($after - $before)" -ForegroundColor Cyan
Write-Host "Clicks saved to MySQL during the test: $($clicksAfter - $clicksBefore)" -ForegroundColor Cyan
docker exec url-shortener-redis-1 redis-cli INFO stats | Select-String "keyspace_hits|keyspace_misses"
