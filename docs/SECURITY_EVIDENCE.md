# Security verification

Acceptance environment used loopback HTTP, Java Zulu 21.0.13.1, Spring Boot 4.2.0, Spring Framework 7.1.0, Spring Security 7.2.0, Tomcat 11.0.27, Jackson 3.1.8, PostgreSQL 17.12, Maven 3.9.12 and Mailpit 1.28.3. All account and transaction fixtures were fictional.

## Dependency and secret audit

The starting Spring Boot 3.5.16 runtime graph contained 64 resolved Maven packages. The OSV batch API returned 28 advisories. Critical entries covered the older Tomcat, Spring MVC, and Bouncy Castle generations. High entries also affected Jackson and the PostgreSQL JDBC driver. Moderate entries included Log4j API and other framework issues.

Moved to Spring Boot 4.2.0 and its supported Spring Framework 7.1 line, Jackson 3.1.8, Log4j API 2.26.1, PostgreSQL JDBC 42.7.14, and explicit Bouncy Castle 1.87. Updated the native preview's PostgreSQL and Zulu releases as well. The second OSV query matched zero advisories across 80 Maven runtime packages on 13 December 2026. This audit covers the resolved Maven runtime graph and advisory availability on that date. The Windows OSV Scanner path could not identify the Maven or SBOM input, so the scan used Maven Dependency Plugin 3.8.1's `dependency:list` output and OSV's documented package-and-version query. See [OSV API](https://google.github.io/osv.dev/api/), [Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html), and [PostgreSQL 17.12 release](https://www.postgresql.org/docs/17/release-17-12.html).

The source check used Gitleaks 8.30.1 in directory mode with redaction, skipping compiled binaries larger than 2 MB. Local runtime secrets are stored outside the project in the workspace's work directory. See the implementation log for final run output.

## Scope of release evidence

- JUnit and real PostgreSQL/MVC verify password reset with second factor, TOTP/recovery replay, session rotation, idle/absolute expiry, IP throttling, anti-CSRF, two independent ledgers, denied foreign identifiers, webhook media/body/credential rejection, transfer calculations, inbound batch and revision handling, exact 24-hour boundary, competing deletion and ingestion, report versions and SMTP retry.
- The Chromium walkthrough sends JSON fixtures through the real webhook endpoints, receives verification and report email from local SMTP capture, and uses real browser sign-in and TOTP enrollment. It verifies private rendering, mobile drill-down without JavaScript, multi-tab polling, lock/unlock, session restoration behavior and deletion.
- The local pipeline does not exercise real SMS, Android background scheduling, a phone-facing TLS endpoint, Docker on this host, SMTP provider behavior, or production backup restore. Deployment requires independent security and privacy review and the operations prerequisites.
