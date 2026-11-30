param([Parameter(Mandatory)][string]$TextFile,[Parameter(Mandatory)][string]$WaveFile)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Speech
$reader=New-Object System.Speech.Synthesis.SpeechSynthesizer
try {
    $voice=$reader.GetInstalledVoices() | Where-Object {$_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'zh-CN'} | Select-Object -First 1
    if (!$voice) {throw '演示需要一项本机简体中文朗读声音'}
    $reader.SelectVoice($voice.VoiceInfo.Name)
    $reader.SetOutputToWaveFile($WaveFile)
    $reader.Speak([IO.File]::ReadAllText($TextFile))
} finally { $reader.Dispose() }
