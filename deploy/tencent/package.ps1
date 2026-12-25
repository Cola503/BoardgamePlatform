# Run after mvn verify. Build a small, explicit allow-list of public deployment artifacts.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$stage = Join-Path $root '.cache\tencent'
$archive = Join-Path $root '.cache\boardgame-avalon-release.tar'
$files = @('boardgame-platform.jar', 'install.sh', 'http.conf', 'https.conf',
           'boardgame-renew.service', 'boardgame-renew.timer')
$utf8 = [System.Text.UTF8Encoding]::new($false)
New-Item -ItemType Directory -Path $stage -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $root 'platform-server\target\boardgame-platform.jar') -Destination $stage
foreach ($name in $files[1..5]) {
    $source = Get-Content -LiteralPath (Join-Path $PSScriptRoot $name) -Encoding utf8 -Raw
    [System.IO.File]::WriteAllText((Join-Path $stage $name), ($source -replace '\r?\n', "`n"), $utf8)
}
$manifest = foreach ($name in $files) {
    (Get-FileHash -LiteralPath (Join-Path $stage $name)).Hash.ToLowerInvariant() + '  ' + $name
}
[System.IO.File]::WriteAllText((Join-Path $stage 'files.sha256'), ($manifest -join "`n") + "`n", $utf8)
tar.exe -cf $archive -C $stage @files files.sha256
if ($LASTEXITCODE -ne 0) { throw 'Release archive failed' }
Get-FileHash -LiteralPath $archive | Format-List Path,Hash
