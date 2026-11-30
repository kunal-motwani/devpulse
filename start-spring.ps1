$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$javaExecutable = Get-ChildItem -Path (Join-Path $projectRoot 'tools\jdk21') -Filter 'java.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
$application = Join-Path $projectRoot 'target\devpulse-1.0.0.jar'
if ($null -eq $javaExecutable -or -not (Test-Path -LiteralPath $application)) {
    throw 'Run install-dependencies.cmd first. It downloads Java 21, resolves dependencies, tests and packages the application.'
}
Push-Location $projectRoot
try {
    & $javaExecutable.FullName -jar $application
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
