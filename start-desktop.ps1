$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$javaExe = Get-ChildItem -Path (Join-Path $projectRoot 'tools\jdk21') -Filter 'java.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if ($null -eq $javaExe) {
    throw 'Adoptium JDK 21 not found in tools/jdk21. Run install-dependencies.cmd first.'
}
$jh = $javaExe.Directory.Parent.FullName
$env:JAVA_HOME = $jh
$env:Path = (Join-Path $jh 'bin') + ';' + $env:Path

$mvn = Join-Path $projectRoot 'tools\apache-maven-3.10.2\bin\mvn.cmd'
$repo = '-Dmaven.repo.local=' + (Join-Path $projectRoot 'tools\m2-repository')

Write-Host "Starting DevPulse JavaFX Desktop Workspace Client..."
Push-Location $projectRoot
try {
    & $mvn $repo -o -B -f desktop/pom.xml javafx:run
} finally {
    Pop-Location
}
