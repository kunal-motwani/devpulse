$ErrorActionPreference = 'Stop'
$projectRoot = 'C:\Users\DELL\Downloads\city aiiii\devpulse'
Set-Location $projectRoot
$javaExe = Get-ChildItem -Path (Join-Path $projectRoot 'tools\jdk21') -Filter 'java.exe' -Recurse | Select-Object -First 1
$jh = $javaExe.Directory.Parent.FullName
$env:JAVA_HOME = $jh
$env:Path = (Join-Path $jh 'bin') + ';' + $env:Path
Write-Host "Java version:"
& java -version

Write-Host "`nRunning test-local.ps1..."
& .\test-local.ps1

$mvn = Join-Path $projectRoot 'tools\apache-maven-3.10.2\bin\mvn.cmd'
$repo = '-Dmaven.repo.local=' + (Join-Path $projectRoot 'tools\m2-repository')

Write-Host "`nRunning Maven test..."
& $mvn $repo -o -B test
if ($LASTEXITCODE -ne 0) { throw "Maven test failed" }

Write-Host "`nPackaging backend..."
& $mvn $repo -o -B package -DskipTests
if ($LASTEXITCODE -ne 0) { throw "Maven package failed" }

Write-Host "`nCompiling desktop..."
& $mvn $repo -o -B -f desktop/pom.xml compile
if ($LASTEXITCODE -ne 0) { throw "Desktop compile failed" }

Write-Host "`nAll verification checks completed successfully!"
