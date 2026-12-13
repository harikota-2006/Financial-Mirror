# Local development and verification

This guide records the native Windows development workflow and the browser checks used for the local verification. For a fresh clone, start with the [repository README](../README.md).
## Start this Windows workspace

From the workspace root, after the portable Java, Maven, PostgreSQL and Mailpit tools have been placed in `work/tools`:

```powershell
& outputs/expense-tracker/scripts/bootstrap-local.ps1
& outputs/expense-tracker/scripts/local.ps1 package
```

Keep two shells open at the same root:

```powershell
# Shell 1
& outputs/expense-tracker/scripts/local.ps1 mail

# Shell 2
& outputs/expense-tracker/scripts/local.ps1 start
```

Open [Financial Mirror](http://127.0.0.1:8080), [health](http://127.0.0.1:8080/health), or [Mailpit](http://127.0.0.1:18025). PostgreSQL listens on 127.0.0.1:55432 and SMTP capture listens on 127.0.0.1:11025. If a process is already running, reuse it. Use Ctrl+C to stop the app and Mailpit, then run `& outputs/expense-tracker/scripts/local.ps1 stop-db`. The portable configuration intentionally lives outside source at `work/local.env.json`. These helpers are for this Windows workspace. For a moved copy, use Compose or the generic commands below.

## Start with Docker Compose

Install Docker with Compose. From the project directory, copy `.env.example` to `.env`, fill `DATABASE_PASSWORD` with a generated password and `MFA_KEY` with the Base64 encoding of 32 cryptographically random bytes. On PowerShell 7, `[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))` generates a key. Store it separately from PostgreSQL backups. Run:

```sh
docker compose up --build -d
docker compose ps
docker compose stop
```

Open the same links above after startup. The containers do not publish outside loopback. Stop preserves the database volume. Compose has not been exercised on the Windows host because Docker is absent. The verified Windows path uses the same Flyway migrations on a native PostgreSQL server.

## Generic Maven run

Start PostgreSQL with databases `mirror` and `mirror_test` and Mailpit with SMTP on 11025. Provide the environment variables in `.env.example` through your process environment. Spring Boot does not load that file directly. Set `DATABASE_URL` and `DATABASE_USER` if database settings differ. Run `mvn -B -ntp verify`, then `java -Djava.awt.headless=true -jar target/expense-tracker-0.1.0.jar`. The local HTTP profile uses loopback and an insecure transport cookie setting solely for local preview. Real records require trusted HTTPS and secure cookies.

## Demo walkthrough

1. Select **Try simulation**. Select a positive donut segment with a pointer or focus it and press Enter. Its legend link opens the same drill-down.
2. Change the reporting period, account or sort. Open **Report history** and select a completed sample week. **Reset simulation** restores the base view. Simulation needs no account and keeps no mutations.
3. For a local account, use a disposable address under `example.invalid`. Copy the verification code from Mailpit, sign in, enroll TOTP, save the recovery codes, and skip or complete the optional profile. Connection setup offers separate test and live credentials.
4. The local acceptance runner sends fictional, source-shaped webhook requests. Only its live fixture unlocks the dashboard. Actual phone delivery needs a separately authorized HTTPS path. See the [upstream contract](PENNYWISE_CONTRACT.md).

## Test

```powershell
# From the workspace root, with PostgreSQL listening
& outputs/expense-tracker/scripts/local.ps1 test
```

For a generic Maven install, set `RUN_DB_TESTS=true`, `TEST_DATABASE_URL=jdbc:postgresql://127.0.0.1:55432/mirror_test`, the database credentials and MFA key, then use `mvn -B -ntp verify`. Tests delete only accounts they create. The Chromium runner in [scripts/browser_acceptance.py](../scripts/browser_acceptance.py) needs Python, Playwright, a loopback website and Mailpit, and PostgreSQL's `psql`. Use `PGPASSWORD` from the local runtime configuration. The runner advances connection age using a scoped SQL update for its own `example.invalid` sample account. It must run only on the disposable local preview.

With the preview, Mailpit and the workspace-local test tools already running, reproduce the Chromium run from the workspace root:

```powershell
$env:PYTHONPATH = Join-Path (Get-Location) 'work/python'
$env:PGPASSWORD = (Get-Content work/local.env.json -Raw | ConvertFrom-Json).DATABASE_PASSWORD
python outputs/expense-tracker/scripts/browser_acceptance.py --chrome 'C:/Program Files/Google/Chrome/Application/chrome.exe' --psql "$PWD/work/tools/postgresql-current/pgsql/bin/psql.exe" --axe work/tools/axe/package/axe.min.js
Remove-Item Env:PGPASSWORD
```

## Verification and additional browser suites

See [deep verification](DEEP_VERIFICATION.md) and the [Java method inventory](JAVA_COVERAGE.md). The header switches between dark and light modes. The simulation uses the browser's system preference unless overridden.

Run these commands from the workspace root with PostgreSQL, the application and local Mailpit already running. The outage drill launches a temporary second database and JVM and shuts down only those two. The account runner never uses the owner's credentials.

```powershell
$env:PYTHONPATH = Join-Path (Get-Location) 'work/python'
$env:PYTHONDONTWRITEBYTECODE = '1'
$chrome = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
$jdk = (Get-ChildItem work/tools -Directory -Filter 'zulu21.54*').FullName
python outputs/expense-tracker/scripts/reconcile.py
python outputs/expense-tracker/scripts/account_acceptance.py --chrome $chrome
python outputs/expense-tracker/scripts/outage_acceptance.py --chrome $chrome --pg work/tools/postgresql-current/pgsql/bin --java "$jdk/bin/java.exe" --jar outputs/expense-tracker/target/expense-tracker-0.1.0.jar --scratch work
```

## Project map

- `src/main/java/org/financialmirror` contains auth, webhook adaptation, analytics, scheduling and web controllers.
- `src/main/resources` contains application config, Flyway migrations, Thymeleaf templates and static assets.
- [Architecture and data flow](ARCHITECTURE.md), [decisions](DECISIONS.md), [security model](THREAT_MODEL.md), [security evidence](SECURITY_EVIDENCE.md), [operations](OPERATIONS.md), [OpenAPI](openapi.yml), and [implementation status](IMPLEMENTATION_STATUS.md) describe the verified behavior and release limits.
