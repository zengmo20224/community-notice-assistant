param([ValidateRange(1,65535)][int]$Port=8765)
& (Join-Path $PSScriptRoot 'scripts/spring-community.ps1') -Action stop -Port $Port
