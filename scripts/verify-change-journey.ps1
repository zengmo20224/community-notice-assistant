param(
    [string]$Jar,
    [string]$Evidence,
    [switch]$ResidentProof,
    [switch]$ResidentFlow,
    [switch]$PlaybackProof,
    [switch]$AskProof,
    [switch]$PrivateReplyProof,
    [switch]$GroupReplyProof,
    [switch]$WithdrawProof,
    [switch]$ReissueProof,
    [switch]$FollowupProof,
    [ValidateRange(0, 900)][int]$NativeHandoffSeconds = 0,
    [switch]$LiveBriefAudit
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot
if ($env:COMMUNITY_DB_URL) { throw '请在未设置 COMMUNITY_DB_URL 的终端运行，联调会创建独立数据库。' }
if (!$Jar) {
    $jarDirectory = Join-Path $repo 'yudao/yudao-server/target'
    $windowsJar = Join-Path $jarDirectory 'yudao-server-windows.jar'
    $Jar = if (Test-Path -LiteralPath $windowsJar -PathType Leaf) { $windowsJar }
        else { Join-Path $jarDirectory 'yudao-server.jar' }
}
if ($FollowupProof -and !$Evidence) { $Evidence = Join-Path $repo 'docs/联调材料/体检代领连续追问' }
if (!$Evidence) { $Evidence = if ($ReissueProof) {Join-Path $repo 'docs/联调材料/代领新规实演'} elseif ($WithdrawProof) {Join-Path $repo 'docs/联调材料/正式补充撤回实演'} elseif ($GroupReplyProof) {Join-Path $repo 'docs/联调材料/同类留言与正式补充实演'} elseif ($PrivateReplyProof) {Join-Path $repo 'docs/联调材料/本人报名核实与私下答复'} elseif ($AskProof) {Join-Path $repo 'docs/联调材料/体检通知追问实演'} elseif ($LiveBriefAudit) {Join-Path $repo 'docs/联调材料/适老简版云端审核'} elseif ($PlaybackProof) {Join-Path $repo 'docs/联调材料/体检通知三种收听情形'} elseif ($ResidentFlow) { Join-Path $repo 'docs/联调材料/居民收听与求助' } else { Join-Path $repo 'docs/联调材料/三期业务实演' } }
if (!(Test-Path -LiteralPath $Jar -PathType Leaf)) { throw '请提供已构建的芋道 JAR。' }
$node = (Get-Command node.exe -ErrorAction Stop).Source
[void](Get-Command mysql.exe -ErrorAction Stop)
if (!(Test-Path -LiteralPath "$PSScriptRoot/node_modules/@playwright/test/package.json")) {
    throw '请先在项目根目录运行 npm --prefix scripts ci。'
}
. "$PSScriptRoot/local-mysql.ps1"
try {
    Connect-CommunityMysql $repo $true
    $arguments = @("$PSScriptRoot/verify-change-journey.mjs", '--jar', (Resolve-Path -LiteralPath $Jar).Path, '--evidence', $Evidence)
    if ($LiveBriefAudit) {
        if (!$env:DEEPSEEK_API_KEY) {throw '本次真实审核需在进程环境中提供 DEEPSEEK_API_KEY。'}
        $arguments += '--live-brief-audit'
    }
    if ($AskProof) {
        if (!$env:DEEPSEEK_API_KEY) {throw '追问演练需要通过进程环境提供 DEEPSEEK_API_KEY。'}
        $arguments += '--ask-proof'
    }
    if ($PlaybackProof) { $arguments += '--playback-proof' }
    if ($ReissueProof) { $arguments += '--reissue-proof' }
    if ($FollowupProof) { $arguments += '--followup-proof' }
    if ($NativeHandoffSeconds) { $arguments += @('--native-handoff-seconds', "$NativeHandoffSeconds") }
    if ($WithdrawProof) { $arguments += '--withdraw-proof' }
    if ($GroupReplyProof) { $arguments += '--group-reply-proof' }
    if ($PrivateReplyProof) { $arguments += '--private-reply-proof' }
    if ($ResidentProof) { $arguments += '--resident-proof' }
    if ($ResidentFlow) { $arguments += '--resident-flow' }
    & $node @arguments
    if ($LASTEXITCODE) { throw "业务联调退出码 $LASTEXITCODE" }
} finally {
    foreach ($name in @('COMMUNITY_DB_URL','COMMUNITY_DB_USER','COMMUNITY_DB_PASSWORD')) {
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
}
