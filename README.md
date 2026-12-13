# Financial Mirror

**[Live Interactive Demo](https://harikota-2006.github.io/Financial-Mirror/)** — no installation or sign-in required.

Financial Mirror is a Java expense tracker that turns an opt-in PennyWise Android export into an INR spending dashboard. It shows where totals came from by linking each category in the chart to the underlying transactions. The public simulation uses fictional data and opens without an account.

![Financial Mirror spending chart in dark mode](docs/simulation-dark.png)

[Light-mode screenshot](docs/simulation-chart.png) · [Mobile screenshot](docs/simulation-mobile.png)

## Features

- Weekly, monthly, yearly and custom-range views with account filters, category drill-downs and transaction sorting.
- Exact decimal amounts, separate income and expense totals, and the latest reported account balances.
- Manual expense category corrections, versioned weekly reports and email notices that contain a sign-in link.
- Email verification, authenticator-based two-factor authentication, single-use recovery codes and account deletion.
- Responsive server-rendered pages, a public simulation, and light and navy dark modes.

## Stack and architecture

Java 21, Spring Boot 4.2.0, Spring MVC, Spring Security, Thymeleaf, vanilla JavaScript, PostgreSQL 17, JDBC and Flyway. Maven builds the application. The local test setup uses Mailpit and Chromium.

```mermaid
flowchart LR
    B["Browser"] -->|"Forms and status checks"| W["Spring Boot"]
    P["PennyWise on Android"] -->|"JSON webhook"| W
    W -->|"Thymeleaf HTML and SVG"| B
    W -->|"JDBC and Flyway"| D[("PostgreSQL")]
    W -->|"Verification and report notices"| M["SMTP / local Mailpit"]
```

Java validates deliveries, enforces access and calculates financial totals. PostgreSQL stores owner-scoped transactions, balances, sync receipts and reports. The browser scripts handle theme selection, clipboard actions and connection status. Chart links and filters use ordinary HTTP navigation.

## PennyWise synchronization

Financial Mirror supports the reviewed **F-Droid PennyWise 2.28.0** webhook contract for INR transactions and account snapshots. Separate test and live endpoints authenticate with scoped `X-Mirror-Token` credentials. The test endpoint validates connectivity. A completed, authenticated, newer live run establishes freshness. Batch receipts handle exact retries, transaction revisions resolve updates, and tombstones prevent older events from resurrecting deleted transactions. The integration uses exported records and does not request bank passwords or UPI PINs. See the [webhook contract](docs/PENNYWISE_CONTRACT.md) and [endpoint reference](docs/openapi.yml).

### 24-hour fail-safe

Private financial views lock when 24 hours have passed since the last qualifying live sync. The server enforces the rule for dashboard data, reports and expense corrections. An open tab checks status and clears its financial content when access lapses. Sign-in, connection instructions and account deletion remain available. Stored data survives the lock. Access resumes after another qualifying live run; a synthetic test, an exact retry or an incomplete batch cannot reset the timer.

## Security

The application uses Argon2id password hashing, encrypted TOTP seeds, hashed integration and recovery tokens, server-side sessions, CSRF protection and owner-scoped SQL. PostgreSQL constraints and owner-row locking coordinate concurrent ingestion, credential rotation and cascading account deletion. Local preview uses loopback HTTP. A real phone connection needs a trusted HTTPS endpoint. See the [threat model](docs/THREAT_MODEL.md) and [security verification](docs/SECURITY_EVIDENCE.md).

## Run locally

### Docker Compose

1. Install Docker with Compose and copy `.env.example` to `.env` in the repository root.
2. Set `DATABASE_PASSWORD` to a generated password and `MFA_KEY` to a Base64-encoded 32-byte random key.
3. From the repository root, run:

```sh
docker compose up --build -d
```

Open the [application](http://127.0.0.1:8080), [public simulation](http://127.0.0.1:8080/simulation) or [Mailpit](http://127.0.0.1:18025). Use `docker compose stop` to stop the services and keep the database volume. The Compose configuration is included. Recorded local verification used native services.

### Java and Maven

Install Java 21 and Maven. Start PostgreSQL with a `mirror` database, and configure a local SMTP test service such as Mailpit. Set `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `MFA_KEY`, `SMTP_HOST` and `SMTP_PORT` as appropriate. For loopback HTTP, set `SITE_ORIGIN=http://127.0.0.1:8080` and `COOKIE_SECURE=false` in the process environment. Run:

```sh
mvn -B -ntp verify
java -Djava.awt.headless=true -jar target/expense-tracker-0.1.0.jar
```

Spring Boot reads process environment variables in this mode. The [local development guide](docs/LOCAL_DEVELOPMENT.md) contains Windows helpers, test configuration and the disposable demo walkthrough. Use fictional records and local mail capture while testing.

## Run the tests

From the repository root, with Java 21 and Maven installed:

```sh
mvn -B -ntp verify
```

By default, the database/MVC suite is skipped. To reproduce the full Java test suite, start PostgreSQL, create a separate disposable `mirror_test` database, and configure the following process environment variables before running the same Maven command:

| Variable | Test configuration |
| --- | --- |
| `RUN_DB_TESTS` | `true` |
| `TEST_DATABASE_URL` | `jdbc:postgresql://127.0.0.1:55432/mirror_test` (adjust the port to your PostgreSQL instance) |
| `DATABASE_USER` | Local test database user with migration permissions |
| `DATABASE_PASSWORD` | Password for that user |
| `MFA_KEY` | Base64 encoding of 32 randomly generated bytes |

Use a disposable database and fictional data, never a production ledger. The database suite runs Flyway migrations and uses captured mail. Do not commit test credentials. For browser acceptance suites and Windows-specific commands, see the [local development guide](docs/LOCAL_DEVELOPMENT.md#test).

## Recorded verification results

The following results are from the local verification recorded on 13 December 2026, not a live CI status.

- **27 Java tests passed**, including 5 unit cases and 22 PostgreSQL/MVC cases. Zero failures, errors or skips in the final recorded run.
- **92.6% Java line coverage** (975/1,053 lines) and **68.9% branch coverage** (550/798 branches), measured with JaCoCo in the recorded run. See the [Java coverage inventory](docs/JAVA_COVERAGE.md).
- Chromium verified theme persistence, dashboard and chart navigation, account setup, MFA, multi-tab locking, reconnection and deletion. Separate local walkthroughs covered account recovery and isolated database/backend restarts.
- **180 financial drill-down checks reconciled**. The test clock verified access at **23:59:59** and denial at **24:00:00**.
- The [verification report](docs/DEEP_VERIFICATION.md) records coverage and scope. Physical Android delivery, phone-facing HTTPS, production SMTP and backup restoration remain unverified.

[Architecture](docs/ARCHITECTURE.md) · [Operations](docs/OPERATIONS.md) · [Implementation decisions](docs/DECISIONS.md)
