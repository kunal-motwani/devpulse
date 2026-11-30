$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$classes = Join-Path $projectRoot 'build\local'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$sources = foreach ($package in @('domain', 'scoring', 'workspace', 'local')) {
    Get-ChildItem -LiteralPath (Join-Path $projectRoot "src\main\java\com\devpulse\$package") -Filter '*.java' -Recurse | ForEach-Object FullName
}
$sources += Get-ChildItem -LiteralPath (Join-Path $projectRoot 'local-tests') -Filter '*.java' -Recurse | ForEach-Object FullName
& javac -encoding UTF-8 -d $classes @sources
if ($LASTEXITCODE -ne 0) {
    throw 'Compilation failed.'
}
& java -cp $classes com.devpulse.local.LocalApplicationTest $projectRoot
if ($LASTEXITCODE -ne 0) {
    throw 'Local tests failed.'
}
