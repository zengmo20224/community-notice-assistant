param(
    [Parameter(Mandatory)][string]$TextFile,
    [Parameter(Mandatory)][string]$WaveFile,
    [Parameter(Mandatory)][string]$ResultFile
)
$ErrorActionPreference = 'Stop'
& "$PSScriptRoot/proof-speech.ps1" -TextFile $TextFile -WaveFile $WaveFile
Add-Type -AssemblyName System.Speech
$recognizer = [System.Speech.Recognition.SpeechRecognitionEngine]::new([cultureinfo]'zh-CN')
try {
    # Open dictation lets the demonstration exercise real mistakes and user confirmation.
    $recognizer.LoadGrammar([System.Speech.Recognition.DictationGrammar]::new())
    $recognizer.SetInputToWaveFile($WaveFile)
    $recognized = $recognizer.Recognize()
    if (!$recognized -or [string]::IsNullOrWhiteSpace($recognized.Text)) {
        throw 'Windows Mandarin dictation did not recognize speech in the demonstration recording.'
    }
    $result = [ordered]@{
        transcript = $recognized.Text
        engine = $recognizer.RecognizerInfo.Name
        confidence = $recognized.Confidence
    }
    [IO.File]::WriteAllText($ResultFile, ($result | ConvertTo-Json), [Text.UTF8Encoding]::new($false))
} finally {
    $recognizer.Dispose()
}
