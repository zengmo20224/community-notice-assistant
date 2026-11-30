# Run the complete YuDao suite with two dedicated local MySQL schemas.
$ErrorActionPreference='Stop'
$repo=Split-Path $PSScriptRoot
if($env:COMMUNITY_DB_URL){throw '请在未设置外部数据库连接的终端运行。本命令会创建专用测试库。'}
. "$PSScriptRoot/local-mysql.ps1"
$names=@('COMMUNITY_DB_URL','COMMUNITY_DB_USER','COMMUNITY_DB_PASSWORD','RAGLEX_MYSQL_MIGRATION_TEST','RAGLEX_NOTICE_TEST_MYSQL_URL')
$before=@{}
foreach($name in $names){$before[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
Push-Location $repo
try{
    Connect-CommunityMysql $repo $true
    $first=($env:COMMUNITY_DB_URL -split '/')[3].Split('?')[0]
    $env:RAGLEX_MYSQL_MIGRATION_TEST='1'
    $env:RAGLEX_NOTICE_TEST_MYSQL_URL=$env:COMMUNITY_DB_URL.Replace($first,('raglex_demo_'+[guid]::NewGuid().ToString('N')))
    & mvn.cmd -B -ntp -f yudao/pom.xml -pl yudao-server -am clean verify
    if($LASTEXITCODE){throw '芋道完整测试未通过'}
    [xml]$report=Get-Content -Raw -Encoding UTF8 server-spring/target/site/jacoco/jacoco.xml
    $line=$report.report.counter | Where-Object type -eq LINE
    $rate=100*[double]$line.covered/([double]$line.covered+[double]$line.missed)
    Write-Output ('社区业务行覆盖率 {0:F2}%' -f $rate)
    if($rate -lt 80){throw '社区业务行覆盖率低于 80%'}
}finally{
    foreach($name in $names){[Environment]::SetEnvironmentVariable($name,$before[$name],'Process')}
    Pop-Location
}
