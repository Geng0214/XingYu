param([string[]]$Tasks=@(':app:testDebugUnitTest',':app:assembleRelease'),[string]$EvidenceStage='PET_ROOMS')
$ErrorActionPreference='Stop'
$taskRepo=Split-Path $PSScriptRoot -Parent
if($EvidenceStage -notmatch '^[A-Z0-9_-]+$'){throw 'Invalid evidence stage.'}
$env:JAVA_HOME='C:/Users/15942/dev/jdk-21'
$env:ANDROID_HOME='C:/Users/15942/dev/sdk/android-sdk'
$env:GRADLE_USER_HOME=Join-Path $taskRepo '.local/.gradle-m0'
$env:PATH="$env:JAVA_HOME/bin;$env:ANDROID_HOME/platform-tools;$env:PATH"
Push-Location $taskRepo
try {
  & ./gradlew.bat @Tasks "-PevidenceStage=$EvidenceStage" --no-daemon --console=plain --stacktrace
  if($LASTEXITCODE -ne 0) {throw "Gradle failed ($LASTEXITCODE)"}
} finally {Pop-Location}
