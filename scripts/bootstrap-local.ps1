[CmdletBinding()]
param([string] $ToolsDirectory)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$workspace = Split-Path (Split-Path $project -Parent) -Parent
if (!$ToolsDirectory) { $ToolsDirectory = Join-Path $workspace 'work/tools' }
$runtime = Join-Path $workspace 'work'
$postgres = Join-Path $ToolsDirectory 'postgresql-current/pgsql/bin'
if (!(Test-Path $postgres)) { $postgres = Join-Path $ToolsDirectory 'pgsql/bin' }
$database = Join-Path $runtime 'pgdata'
$config = Join-Path $runtime 'local.env.json'
if (!(Test-Path $config)) {
    $values = @{
        DATABASE_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
        MFA_KEY = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    }
    $values | ConvertTo-Json | Set-Content -LiteralPath $config
}
$values = Get-Content -LiteralPath $config -Raw | ConvertFrom-Json
if (!(Test-Path (Join-Path $database 'PG_VERSION'))) {
    $passwordFile = Join-Path $runtime 'pg-password'
    $values.DATABASE_PASSWORD | Set-Content -LiteralPath $passwordFile -NoNewline
    try {
        & "$postgres/initdb.exe" -D $database -U mirror -A scram-sha-256 "--pwfile=$passwordFile" --locale=C -E UTF8
        if ($LASTEXITCODE) { throw 'PostgreSQL initialization failed' }
    } finally { Remove-Item -LiteralPath $passwordFile }
}
& "$postgres/pg_isready.exe" -h 127.0.0.1 -p 55432 | Out-Null
if ($LASTEXITCODE) {
    & "$postgres/pg_ctl.exe" -D $database -l (Join-Path $runtime 'pg.log') -o '-h 127.0.0.1 -p 55432' -w start
    if ($LASTEXITCODE) { throw 'PostgreSQL did not start' }
}
try {
    $env:PGPASSWORD = $values.DATABASE_PASSWORD
    foreach ($name in @('mirror','mirror_test')) {
        $exists = & "$postgres/psql.exe" -X -h 127.0.0.1 -p 55432 -U mirror -d postgres -Atc "select 1 from pg_database where datname='$name'"
        if ($LASTEXITCODE) { throw 'Database authentication check failed' }
        if (!$exists) {
            & "$postgres/createdb.exe" -h 127.0.0.1 -p 55432 -U mirror $name
            if ($LASTEXITCODE) { throw "Database creation failed for $name" }
        }
    }
} finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
