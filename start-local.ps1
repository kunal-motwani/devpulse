param([int]$Port = 8080)
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$classes = Join-Path $projectRoot 'build\local'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$packages = @('domain', 'scoring', 'workspace', 'local')
$sources = foreach ($package in $packages) {
    Get-ChildItem -LiteralPath (Join-Path $projectRoot "src\main\java\com\devpulse\$package") -Filter '*.java' -Recurse | ForEach-Object FullName
}
& javac -encoding UTF-8 -d $classes @sources
if ($LASTEXITCODE -ne 0) {
    throw 'Java compilation failed.'
}
$env:DEVPULSE_PORT = "$Port"
$classpath = $classes + [IO.Path]::PathSeparator + (Join-Path $projectRoot 'lib\*')
& java "-Ddevpulse.root=$projectRoot" -cp $classpath com.devpulse.local.LocalServer
exit $LASTEXITCODE
