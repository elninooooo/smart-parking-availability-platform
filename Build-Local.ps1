param([switch]$MySql)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$jdks = @(Get-ChildItem "$env:ProgramFiles/Java/jdk*/bin/javac.exe" -ErrorAction SilentlyContinue |
    Where-Object { $_.VersionInfo.ProductMajorPart -ge 17 } |
    Sort-Object { $_.VersionInfo.ProductMajorPart })
if ($jdks.Count -gt 0) {
    $env:JAVA_HOME = $jdks[0].Directory.Parent.FullName
    $env:Path = "$env:JAVA_HOME/bin;$env:Path"
}
if ($MySql) { $env:PARKING_TEST_MYSQL = 'true' }
& mvn.cmd -gs build/central.xml -B -ntp clean verify
exit $LASTEXITCODE
