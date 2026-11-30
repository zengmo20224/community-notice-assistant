param(
  [ValidateSet('run','demo','admin','cloud','stop','build','summary','briefs')][string]$Action='run',
  [int]$Port=0, [int]$NoticeId=0, [int]$NoticeVersion=0,
  [switch]$OpenBrowser, [string]$Manifest
)
$ErrorActionPreference='Stop'
$repo=Split-Path $PSScriptRoot
$project=Join-Path $repo 'server-spring'
$jarDirectory=Join-Path $repo 'yudao/yudao-server/target'
$defaultJar=Join-Path $jarDirectory 'yudao-server.jar'
$windowsJar=Join-Path $jarDirectory 'yudao-server-windows.jar'
if($Port -eq 0){$Port=if($Action -eq 'demo'){8766}else{8765}}
if($Port -lt 1 -or $Port -gt 65535){throw '端口应介于 1 与 65535 之间。'}
$env:COMMUNITY_PORT=[string]$Port
function Use-LocalCloud([switch]$Configure){
    Add-Type -AssemblyName System.Security
    $file=Join-Path $env:LOCALAPPDATA 'RAGLEX/CommunityAssistant/cloud-credentials.dpapi'
    $scope=[Security.Cryptography.DataProtectionScope]::CurrentUser
    $values=@{}
    if(Test-Path -LiteralPath $file){
        $plain=[Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($file),$null,$scope)
        try {
            $stored=[Text.Encoding]::UTF8.GetString($plain) | ConvertFrom-Json
            foreach($key in $stored.PSObject.Properties){$values[$key.Name]=[string]$key.Value}
        } finally {[Array]::Clear($plain,0,$plain.Length)}
    }
    $names=@('DEEPSEEK_API_KEY','TENCENTCLOUD_SECRET_ID','TENCENTCLOUD_SECRET_KEY')
    if($Configure){
        foreach($name in $names){
            $answer=Read-Host "$name (Enter = keep)" -AsSecureString
            if($answer.Length){
                $ptr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($answer)
                try{$values[$name]=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)}
                finally{[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)}
            }
        }
        $bytes=[Text.Encoding]::UTF8.GetBytes(($values | ConvertTo-Json -Compress))
        try{
            $cipher=[Security.Cryptography.ProtectedData]::Protect($bytes,$null,$scope)
            [IO.Directory]::CreateDirectory((Split-Path $file)) | Out-Null
            $tmp=$file+'.'+[guid]::NewGuid().ToString('N')+'.tmp'
            [IO.File]::WriteAllBytes($tmp,$cipher)
            if(Test-Path -LiteralPath $file){[IO.File]::Replace($tmp,$file,$null)}else{[IO.File]::Move($tmp,$file)}
        } finally {[Array]::Clear($bytes,0,$bytes.Length)}
        Write-Output '密钥已使用当前 Windows 用户的加密存储保存。'
    }else{
        foreach($name in ($names+@('TENCENTCLOUD_TOKEN'))){
            if(!$([Environment]::GetEnvironmentVariable($name)) -and $values[$name]){
                [Environment]::SetEnvironmentVariable($name,$values[$name],'Process')
            }
        }
    }
}
if($Action -eq 'cloud'){Use-LocalCloud -Configure;return}
function Get-Owner {
    $bind=if($env:COMMUNITY_BIND){$env:COMMUNITY_BIND}else{'127.0.0.1'}
    Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue |
        Where-Object {$_.LocalAddress -in @($bind,'0.0.0.0','::')} | Select-Object -First 1
}
function Test-OwnedJava($listener){
    if(!$listener){return $false}
    $process=Get-CimInstance Win32_Process -Filter ("ProcessId="+$listener.OwningProcess)
    return (Test-JavaJar $process $defaultJar) -or (Test-JavaJar $process $windowsJar)
}
function Test-JavaJar($process,[string]$jar){
    $argument=[regex]::Escape($jar)
    return ($process.Name -in @('java.exe','javaw.exe') -and $process.CommandLine -match
        ('(?:^|\s)-jar\s+(?:"'+$argument+'"|'+$argument+')(?=\s|$)'))
}
function Test-ExecutableJar([string]$jar){
    if(!(Test-Path -LiteralPath $jar -PathType Leaf)){return $false}
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    try {
        $archive=[IO.Compression.ZipFile]::OpenRead($jar)
        try {
            return $null -ne $archive.GetEntry('org/springframework/boot/loader/launch/JarLauncher.class') -and
                $null -ne $archive.GetEntry('BOOT-INF/classes/cn/iocoder/yudao/server/YudaoServerApplication.class')
        } finally {$archive.Dispose()}
    } catch [IO.IOException] {return $false}
    catch [IO.InvalidDataException] {return $false}
}
if($Action -eq 'stop'){
    $l=Get-Owner
    if(!$l){Write-Output '该端口没有运行中的服务。';return}
    if(!(Test-OwnedJava $l)){throw '该端口不是本项目的 Java 进程。'}
    Stop-Process -Id $l.OwningProcess -ErrorAction Stop
    return
}
$url="http://127.0.0.1:$Port/"
if($Action -in @('run','demo')){
    $l=Get-Owner
    if($l){
        if(!(Test-OwnedJava $l)){throw "端口 $Port 已被其他程序使用。"}
        if($OpenBrowser){Start-Process $url}
        Write-Output "服务已在运行 $url";return
    }
}
function Build-App {
    $javaProcesses=Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'"
    if($javaProcesses | Where-Object {Test-JavaJar $_ $windowsJar}){
        throw '当前 Windows 启动包正在使用。请停止相应社区服务后再重新构建。'
    }
    Push-Location (Join-Path $repo 'law_front')
    try{
        if(!(Test-Path -LiteralPath 'node_modules/vite/bin/vite.js')){& npm.cmd ci; if($LASTEXITCODE){throw '安装网页依赖失败'}}
        & npm.cmd run build; if($LASTEXITCODE){throw '网页构建失败'}
    } finally{Pop-Location}
    Push-Location $project
    try{& mvn.cmd -f (Join-Path $repo 'yudao/pom.xml') -pl yudao-server -am -B -ntp '-Dcommunity.server.finalName=yudao-server-windows' verify; if($LASTEXITCODE){throw 'Spring Boot 构建失败'}}
    finally{Pop-Location}
}
$compiled=$windowsJar,$defaultJar | Where-Object {Test-ExecutableJar $_} | Select-Object -First 1
if($Action -eq 'build' -or !$compiled){
    Build-App
    if(!(Test-ExecutableJar $windowsJar)){throw 'Spring Boot 构建未生成可启动的 Windows 运行包。'}
    $compiled=$windowsJar
}
if($Action -eq 'build'){return}
$java=if($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME/bin/java.exe")){"$env:JAVA_HOME/bin/java.exe"}else{'java'}
. "$PSScriptRoot/local-mysql.ps1"
Connect-CommunityMysql $repo ($Action -eq 'demo')
$javaTask=@()
if($Action -eq 'demo'){
    $demoDir=Join-Path $repo ('.run/java-demo-'+[guid]::NewGuid().ToString('N'))
    $env:COMMUNITY_DATABASE=Join-Path $demoDir 'community.db'
    $env:COMMUNITY_AUDIO_DATABASE=Join-Path $demoDir 'approved-brief-audio.sqlite3'
    $env:COMMUNITY_IMPORT_FROM=$null
    $env:COMMUNITY_IMPORT_AUDIO_FROM=$null
    $javaTask=@('demo-serve')
} else {
    if(!$env:COMMUNITY_DATABASE){
        $env:COMMUNITY_DATABASE=Join-Path $project 'data/community.db'
    }
    if(!$env:COMMUNITY_AUDIO_DATABASE){
        $env:COMMUNITY_AUDIO_DATABASE=Join-Path (Split-Path $env:COMMUNITY_DATABASE) 'approved-brief-audio.sqlite3'
    }
    if($Action -eq 'admin'){$javaTask=@('setup-admin')}
    if($Action -eq 'briefs'){
        if(!$Manifest){throw '请指定通知版本清单'}
        $javaTask=@('backfill-senior-briefs',(Resolve-Path -LiteralPath $Manifest).Path)
    }
    if($Action -eq 'summary'){
        if($NoticeId -lt 1 -or $NoticeVersion -lt 1){throw '请指定通知编号和当前已发布版本'}
        $javaTask=@('backfill-summary',[string]$NoticeId,[string]$NoticeVersion)
    }
}
if(!$env:COMMUNITY_FREE_VOICE_FILE){$env:COMMUNITY_FREE_VOICE_FILE=Join-Path $repo '.run/free-voice.json'}
if($Action -ne 'admin'){Use-LocalCloud}
# Opt-in by installing the local Vosk model in the documented per-user cache.
# Explicit configuration wins; set auto-detection false to retain cloud-only ASR.
if($Action -in @('run','demo') -and !$env:COMMUNITY_VOSK_MODEL -and
    $env:COMMUNITY_LOCAL_ASR_AUTODETECT -ne 'false' -and (Get-Command ffmpeg -ErrorAction SilentlyContinue)){
    $model=Join-Path $env:USERPROFILE '.cache/raglex-speech/vosk-model-small-cn-0.22'
    if(Test-Path -LiteralPath (Join-Path $model 'am/final.mdl') -PathType Leaf){
        $env:COMMUNITY_VOSK_MODEL=$model
        Write-Output '已启用本机普通话识别。'
    }
}
Push-Location $project
try{
    if($OpenBrowser -and $Action -in @('run','demo')){
        $browserJob=Start-Job -ArgumentList $url -ScriptBlock {
            param($root)
            for($i=0;$i -lt 60;$i++){
                try{if((Invoke-RestMethod ($root+'api/health') -TimeoutSec 2).data.backend -eq 'spring-boot'){
                        Start-Process $root; break}}
                catch{}
                Start-Sleep -Seconds 1
            }
        }
    }
    & $java '-Dfile.encoding=UTF-8' -jar $compiled @javaTask
    if($LASTEXITCODE){throw 'Java 服务退出异常，请查看上方信息。'}
}finally{Pop-Location}
