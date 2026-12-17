$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$jar = Join-Path $PSScriptRoot 'parking.jar'
if (-not (Test-Path -LiteralPath $jar)) { $jar = Join-Path $PSScriptRoot 'target/parking.jar' }
if (-not (Test-Path -LiteralPath $jar)) { throw 'Build with mvn clean verify or use the packaged demo.' }
$candidates = @()
if ($env:JAVA_HOME) { $candidates += "$env:JAVA_HOME/bin/java.exe" }
$candidates += @(Get-ChildItem "$env:ProgramFiles/Java/jdk*/bin/java.exe" -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
$candidates += @(Get-Command java.exe -ErrorAction SilentlyContinue | ForEach-Object { $_.Source })
foreach ($exe in $candidates) {
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    $major = (Get-Item -LiteralPath $exe).VersionInfo.ProductMajorPart
    if ($major -ge 17) {
        Write-Host 'Open http://127.0.0.1:8080/ when the application starts. Press Ctrl+C to stop.'
        & $exe -jar $jar
        exit $LASTEXITCODE
    }
}
throw 'Install Java 17 or newer and set JAVA_HOME to its installation directory.'
