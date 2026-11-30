# Starts the project-local MySQL 8 instance without changing the Windows service used by ERP.
function Connect-CommunityMysql([string]$repo,[bool]$demo=$false){
    if($env:COMMUNITY_DB_URL){return}
    Add-Type -AssemblyName System.Security
    $dbRoot=Join-Path $repo '.run/mysql8'
    [void][IO.Directory]::CreateDirectory($dbRoot)
    $userScope=[Security.Cryptography.DataProtectionScope]::CurrentUser
    $keyfile=Join-Path $dbRoot 'accounts.dpapi'
    function New-Password {
        $b=New-Object byte[] 32
        $g=[Security.Cryptography.RandomNumberGenerator]::Create()
        try{$g.GetBytes($b);return [Convert]::ToBase64String($b)}finally{$g.Dispose()}
    }
    function Get-MySqlHash([string]$value){
        $s=[Security.Cryptography.SHA1]::Create()
        try{$bytes=$s.ComputeHash($s.ComputeHash([Text.Encoding]::UTF8.GetBytes($value)))
            return '*'+[BitConverter]::ToString($bytes).Replace('-','')
        }finally{$s.Dispose()}
    }
    if(!(Test-Path -LiteralPath $keyfile)){
        $auth=@{owner=(New-Password);app=(New-Password)}
        $plain=[Text.Encoding]::UTF8.GetBytes(($auth|ConvertTo-Json -Compress))
        try{$cipher=[Security.Cryptography.ProtectedData]::Protect($plain,$null,$userScope)
            $stream=[IO.File]::Open($keyfile,[IO.FileMode]::CreateNew)
            try{$stream.Write($cipher,0,$cipher.Length)}finally{$stream.Dispose()}
        }finally{[Array]::Clear($plain,0,$plain.Length)}
    }
    $bytes=[Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($keyfile),$null,$userScope)
    try{$cred=[Text.Encoding]::UTF8.GetString($bytes)|ConvertFrom-Json}finally{[Array]::Clear($bytes,0,$bytes.Length)}
    $data=Join-Path $dbRoot 'data'
    $daemon=(Get-Command mysqld.exe -ErrorAction Stop).Source
    $port=13316
    $config=Join-Path $dbRoot 'community.ini'
    $log=Join-Path $dbRoot 'mysql.log'
    $base=Split-Path (Split-Path $daemon)
    # Quote values because local paths can contain spaces.
    $configText=@('[mysqld]',('basedir="'+$base.Replace('\','/')+'"'),('datadir="'+$data.Replace('\','/')+'"'),('log-error="'+$log.Replace('\','/')+'"'),'bind-address=127.0.0.1',"port=$port",'mysqlx=OFF','skip-name-resolve=ON','character-set-server=utf8mb4','innodb-buffer-pool-size=64M','max-connections=60','general_log=OFF','skip-log-bin')
    [IO.File]::WriteAllLines($config,$configText,(New-Object Text.UTF8Encoding($false)))
    $opt='--defaults-file='+$config
    if(!(Test-Path -LiteralPath (Join-Path $data 'mysql'))){
        [void][IO.Directory]::CreateDirectory($data)
        & $daemon $opt --initialize-insecure
        if($LASTEXITCODE){throw "项目 MySQL 初始化失败，请查看 $log"}
    }
    $listener=Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue | Select-Object -First 1
    if($listener){
        $proc=Get-CimInstance Win32_Process -Filter ("ProcessId="+$listener.OwningProcess)
        if($proc.Name -ne 'mysqld.exe' -or !$proc.CommandLine.Contains($config)){throw "端口 $port 正由其他程序使用。"}
    }else{
        $ap=Get-MySqlHash $cred.app; $owner=Get-MySqlHash $cred.owner
        $init=Join-Path $dbRoot 'initialize-accounts.sql'
        $commands=@("ALTER USER 'root'@'localhost' IDENTIFIED WITH mysql_native_password AS '$owner';","CREATE DATABASE IF NOT EXISTS raglex_community CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;","CREATE USER IF NOT EXISTS 'raglex_app'@'127.0.0.1' IDENTIFIED WITH mysql_native_password AS '$ap';","GRANT ALL PRIVILEGES ON raglex_community.* TO 'raglex_app'@'127.0.0.1';","GRANT ALL PRIVILEGES ON ``raglex\_demo\_%``.* TO 'raglex_app'@'127.0.0.1';")
        [IO.File]::WriteAllLines($init,$commands,[Text.Encoding]::ASCII)
        $proc=Start-Process -WindowStyle Hidden -FilePath $daemon -ArgumentList @(('"'+$opt+'"'),('"--init-file='+$init+'"')) -PassThru
        for($i=0;$i -lt 90;$i++){
            if($proc.HasExited){throw "项目 MySQL 启动失败，请查看 $log"}
            $client=New-Object Net.Sockets.TcpClient
            try{$client.Connect('127.0.0.1',$port);break}catch{Start-Sleep -Milliseconds 350}finally{$client.Dispose()}
        }
        if(!(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue)){throw "项目 MySQL 启动超时，请查看 $log"}
        [IO.File]::Delete($init)
    }
    $dbname=if($demo){'raglex_demo_'+[guid]::NewGuid().ToString('N')}else{'raglex_community'}
    $env:COMMUNITY_DB_URL="jdbc:mysql://127.0.0.1:$port/${dbname}?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true"
    $env:COMMUNITY_DB_USER='raglex_app'
    $env:COMMUNITY_DB_PASSWORD=$cred.app
}
