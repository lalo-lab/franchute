# Compila y publica una versión nueva en GitHub Releases. La app la detecta sola al abrir.
# Uso: .\publicar.ps1 "Qué cambió (texto corto que verá el usuario)"
# Antes: subir versionCode y versionName en app/build.gradle.kts.
param([Parameter(Mandatory = $true)][string]$Notas)
$ErrorActionPreference = 'Continue'   # git y gh escriben avisos normales en stderr
function Test-Ok($paso) { if ($LASTEXITCODE -ne 0) { throw "Falló: $paso" } }
Set-Location $PSScriptRoot
$gh = 'C:\Program Files\GitHub CLI\gh.exe'
$git = 'C:\Program Files\Git\cmd\git.exe'
$env:PATH = "C:\Program Files\Git\cmd;$env:PATH"   # gh necesita encontrar git

$ver = (Select-String -Path app\build.gradle.kts -Pattern 'versionName = "(.+)"').Matches[0].Groups[1].Value
& $gh release view "v$ver" *> $null; $existe = ($LASTEXITCODE -eq 0)
if ($existe) { throw "La versión v$ver ya existe: sube versionCode/versionName." }

& .\build.ps1
if (-not (Test-Path app\build\outputs\apk\debug\app-debug.apk)) { throw 'No compiló' }
$apk = 'app\build\outputs\apk\debug\app-debug.apk'
New-Item -ItemType Directory -Force salida | Out-Null
Copy-Item $apk "salida\franchute-$ver.apk" -Force
Copy-Item $apk salida\franchute.apk -Force

& $git add -A
& $git commit -m "Franchute $ver" -m $Notas -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
& $git push; Test-Ok 'git push'
& $gh release create "v$ver" salida\franchute.apk --title "Franchute $ver" --notes $Notas
Write-Host "Publicada v$ver"
