[CmdletBinding()]
param(
    [string[]] $Tasks = @("testDebugUnitTest", "lintDebug", "assembleDaily")
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$workRoot = $projectRoot
$substDrive = $null

function Get-JavaMajor([string] $JavaExecutable) {
    $versionOutput = (& $JavaExecutable -version 2>&1 | Out-String)
    if ($versionOutput -match 'version "(\d+)(?:\.(\d+))?') {
        if ([int]$Matches[1] -eq 1) { return [int]$Matches[2] }
        return [int]$Matches[1]
    }
    return 0
}

$javaCandidates = @()
if ($env:JAVA_HOME) { $javaCandidates += (Join-Path $env:JAVA_HOME "bin\java.exe") }
if ($env:USERPROFILE) {
    $gradleJdks = Join-Path $env:USERPROFILE ".gradle\jdks"
    if (Test-Path $gradleJdks) {
        $javaCandidates += Get-ChildItem $gradleJdks -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName "bin\java.exe" }
    }
}
$javaCommand = Get-Command java -ErrorAction SilentlyContinue
if ($javaCommand) { $javaCandidates += $javaCommand.Source }

$selectedJava = $javaCandidates |
    Where-Object { Test-Path $_ } |
    Select-Object -Unique |
    ForEach-Object { [pscustomobject]@{ Path = $_; Major = (Get-JavaMajor $_) } } |
    Where-Object { $_.Major -ge 17 } |
    Sort-Object @{ Expression = { if ($_.Major -eq 21) { 0 } else { 1 } } }, Major |
    Select-Object -First 1

if (-not $selectedJava) { throw "Нужна JDK 17 или новее; рекомендуется JDK 21." }
$env:JAVA_HOME = Split-Path (Split-Path $selectedJava.Path -Parent) -Parent
$env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"

$containsNonAscii = $projectRoot.ToCharArray() | Where-Object { [int]$_ -gt 127 } | Select-Object -First 1
if ($containsNonAscii) {
    $usedDrives = @(Get-PSDrive -PSProvider FileSystem | ForEach-Object Name)
    $driveName = @("R", "Q", "P", "O", "N", "M") | Where-Object { $_ -notin $usedDrives } | Select-Object -First 1
    if (-not $driveName) {
        throw "Не найдено свободной буквы диска для безопасной сборки из пути с кириллицей."
    }
    & subst "${driveName}:" $projectRoot
    if ($LASTEXITCODE -ne 0) { throw "Не удалось создать временный диск ${driveName}: для сборки." }
    $substDrive = $driveName
    $workRoot = "${driveName}:\"
}

try {
    Push-Location $workRoot
    try {
        & (Join-Path $workRoot "gradlew.bat") @Tasks "--console=plain"
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally {
        Pop-Location
    }
} finally {
    if ($substDrive) { & subst "${substDrive}:" /d | Out-Null }
}
