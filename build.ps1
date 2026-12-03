# Compila el APK de Franchute. Uso:  .\build.ps1   (o  .\build.ps1 release)
param([string]$tipo = "debug")
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Set-Location $PSScriptRoot
$tarea = if ($tipo -eq "release") { "assembleRelease" } else { "assembleDebug" }
.\gradlew.bat $tarea --console=plain
if ($LASTEXITCODE -eq 0) {
    Get-ChildItem "app\build\outputs\apk\$tipo\*.apk" | Select-Object FullName, @{n='MB';e={[math]::Round($_.Length/1MB,1)}}
}
