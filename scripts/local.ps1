[CmdletBinding()]
param([ValidateSet('start','package','test','mail','postgres','stop-db')][string] $Action = 'start')
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
$workspace = Split-Path (Split-Path $project -Parent) -Parent
$runtime = Join-Path $workspace 'work'
$tools = Join-Path $runtime 'tools'
$postgres = Join-Path $tools 'postgresql-current/pgsql/bin'
if (!(Test-Path $postgres)) { $postgres = Join-Path $tools 'pgsql/bin' }
if ($Action -eq 'mail') {
    & "$tools/mailpit.exe" --listen 127.0.0.1:18025 --smtp 127.0.0.1:11025 --disable-version-check --smtp-disable-rdns
    exit $LASTEXITCODE
}
if ($Action -eq 'postgres') {
    & "$postgres/postgres.exe" -D "$runtime/pgdata" -h 127.0.0.1 -p 55432
    exit $LASTEXITCODE
}
if ($Action -eq 'stop-db') {
    & "$postgres/pg_ctl.exe" -D "$runtime/pgdata" -m fast -w stop
    exit $LASTEXITCODE
}
$jdk = Get-ChildItem -LiteralPath $tools -Directory -Filter 'zulu*' | Sort-Object Name -Descending | Select-Object -First 1
$maven = Get-ChildItem -LiteralPath $tools -Directory -Filter 'apache-maven-*' | Select-Object -First 1
$env:JAVA_HOME = $jdk.FullName
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
if ($Action -eq 'package') {
    & "$($maven.FullName)/bin/mvn.cmd" -B -ntp "-Dmaven.repo.local=$runtime/m2" -f "$project/pom.xml" package
    exit $LASTEXITCODE
}
$values = Get-Content -LiteralPath "$runtime/local.env.json" -Raw | ConvertFrom-Json
$env:MFA_KEY = $values.MFA_KEY
$env:DATABASE_PASSWORD = $values.DATABASE_PASSWORD
$env:DATABASE_URL = 'jdbc:postgresql://127.0.0.1:55432/mirror'
$env:COOKIE_SECURE = 'false'
$env:SITE_ORIGIN = 'http://127.0.0.1:8080'
$env:HTTP_BIND = '127.0.0.1'
$env:HTTP_PORT = '8080'
if ($Action -eq 'test') {
    $env:TEST_DATABASE_URL = 'jdbc:postgresql://127.0.0.1:55432/mirror_test'
    $env:RUN_DB_TESTS = 'true'
    & "$($maven.FullName)/bin/mvn.cmd" -B -ntp "-Dmaven.repo.local=$runtime/m2" -f "$project/pom.xml" verify
} else {
    & "$env:JAVA_HOME/bin/java.exe" -Djava.awt.headless=true -jar "$project/target/expense-tracker-0.1.0.jar"
}
exit $LASTEXITCODE
