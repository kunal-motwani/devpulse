$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$toolsDirectory = Join-Path $projectRoot 'tools'
$jdkDirectory = Join-Path $toolsDirectory 'jdk21'
$mavenDirectory = Join-Path $toolsDirectory 'apache-maven-3.10.2'
New-Item -ItemType Directory -Force -Path $toolsDirectory | Out-Null

# Keep the toolchain inside the project so system settings remain under your control.
$javaExecutable = Get-ChildItem -Path $jdkDirectory -Filter 'java.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if ($null -eq $javaExecutable) {
    Write-Host 'Downloading the Java 21 toolchain from Eclipse Adoptium...'
    $releaseUrl = 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse'
    $releases = Invoke-RestMethod -Uri $releaseUrl -TimeoutSec 60
    $package = $releases[0].binary.package
    $packageUri = [Uri]$package.link
    if ($packageUri.Scheme -ne 'https' -or $packageUri.Host -ne 'github.com' -or -not $packageUri.AbsolutePath.StartsWith('/adoptium/temurin21-binaries/releases/download/')) {
        throw 'The Java download location did not match the expected official release source.'
    }
    $archive = Join-Path $toolsDirectory 'jdk21.zip'
    Invoke-WebRequest -Uri $package.link -OutFile $archive -UseBasicParsing -TimeoutSec 600
    $actualHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash
    if ($actualHash -ne $package.checksum) {
        throw 'Java archive checksum verification failed.'
    }
    Expand-Archive -LiteralPath $archive -DestinationPath $jdkDirectory -Force
    $javaExecutable = Get-ChildItem -Path $jdkDirectory -Filter 'java.exe' -Recurse | Select-Object -First 1
}
if ($null -eq $javaExecutable) {
    throw 'Java 21 could not be installed.'
}
$env:JAVA_HOME = Split-Path (Split-Path $javaExecutable.FullName -Parent) -Parent
$env:Path = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:Path

$maven = Join-Path $mavenDirectory 'bin\mvn.cmd'
if (-not (Test-Path -LiteralPath $maven)) {
    Write-Host 'Downloading Apache Maven...'
    $archive = Join-Path $toolsDirectory 'maven.zip'
    Invoke-WebRequest -Uri 'https://downloads.apache.org/maven/maven-3/3.10.2/binaries/apache-maven-3.10.2-bin.zip' -OutFile $archive -UseBasicParsing -TimeoutSec 180
    $expectedHash = 'a24007fbf26eb885de8ba07c54fa05bb12e97082d16bfcd37283708b9db60232768435a0165ef0ed7c1309af843c11bf797f9959b9ca0a7343b055a165d8761c'
    if ((Get-FileHash -LiteralPath $archive -Algorithm SHA512).Hash -ne $expectedHash) {
        throw 'Maven archive checksum verification failed.'
    }
    Expand-Archive -LiteralPath $archive -DestinationPath $toolsDirectory -Force
}

$repositoryArgument = '-Dmaven.repo.local=' + (Join-Path $toolsDirectory 'm2-repository')
Push-Location $projectRoot
try {
    Write-Host 'Downloading backend libraries and running Maven tests...'
    & $maven $repositoryArgument -B -U clean verify
    if ($LASTEXITCODE -ne 0) {
        throw 'Backend dependency download or build failed. Read the Maven error above.'
    }
    Write-Host 'Downloading JavaFX libraries and compiling the desktop client...'
    & $maven $repositoryArgument -B -U -f desktop/pom.xml package
    if ($LASTEXITCODE -ne 0) {
        throw 'Desktop dependency download or build failed. Read the Maven error above.'
    }
    & $maven $repositoryArgument -B -f desktop/pom.xml dependency:go-offline
    if ($LASTEXITCODE -ne 0) {
        throw 'Desktop plugin preparation failed. Read the Maven error above.'
    }
    Write-Host 'Dependencies installed and builds completed. You can now run start-spring.cmd.'
} finally {
    Pop-Location
}
