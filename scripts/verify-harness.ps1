#requires -Version 7.0
[CmdletBinding()]
param(
    [string] $HarnessPath = (Join-Path $PSScriptRoot '../../suiyi-harness'),
    [string] $Maven = 'mvn',
    [string] $Settings,
    [switch] $Offline
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$harness = (Resolve-Path $HarnessPath).Path
$options = @('-B', '-ntp', '-nsu')
if ($Settings) { $options += @('-s', (Resolve-Path $Settings).Path) }
if ($Offline) { $options += '-o' }

function Invoke-HarnessBuild([string] $Directory, [string[]] $Goals) {
    Push-Location -LiteralPath $Directory
    try {
        & $Maven @options @Goals
        if ($LASTEXITCODE -ne 0) { throw "Maven failed in $Directory" }
    } finally {
        Pop-Location
    }
}

$library = [xml](Get-Content -Raw -LiteralPath (Join-Path $harness 'pom.xml'))
$bom = [xml](Get-Content -Raw -LiteralPath (Join-Path $root 'chat-book-cloud-dependencies/pom.xml'))
$version = $bom.project.properties.'suiyi-harness.version'
if ($library.project.groupId -ne 'online.putl' -or $library.project.artifactId -ne 'suiyi-harness' -or
        $library.project.version -ne $version) {
    throw "Expected online.putl:suiyi-harness:$version in $harness"
}

Invoke-HarnessBuild $harness @('clean', 'install')
Invoke-HarnessBuild $root @('-pl', 'chat-book-cloud-agent', '-am', 'clean', 'verify')

$name = "suiyi-harness-$version.jar"
$expected = Get-FileHash -LiteralPath (Join-Path $harness "target/$name") -Algorithm SHA256
$jars = @(Get-ChildItem -LiteralPath (Join-Path $root 'chat-book-cloud-agent/target') -Filter 'chat-book-cloud-agent-*.jar' -File |
    Where-Object { $_.Name -notmatch '-(sources|javadoc|tests)\.jar$' })
if ($jars.Count -ne 1) { throw 'Expected a single Agent application JAR' }
$bundle = [IO.Compression.ZipFile]::OpenRead($jars[0].FullName)
try {
    $entry = $bundle.GetEntry("BOOT-INF/lib/$name")
    if (!$entry) { throw "Missing dependency $name" }
    $stream = $entry.Open()
    try {
        $embedded = Get-FileHash -InputStream $stream -Algorithm SHA256
    } finally {
        $stream.Dispose()
    }
} finally {
    $bundle.Dispose()
}
if ($embedded.Hash -ne $expected.Hash) { throw 'Agent packaged a different Harness build' }
Write-Output "Verified $name in the Agent package. SHA-256 $($embedded.Hash)"
