# Financial Mirror · deep verification

13 December 2026 · local Windows build · fictional data only

**Result** — The local regression suite passed. No known unresolved critical or high-severity defect emerged from these checks. Real-device acceptance and production release remain unverified. The restrictions under “Limits” matter before using real records.

[Local preview](http://127.0.0.1:8080/) · [Interactive simulation](http://127.0.0.1:8080/simulation) · [Run instructions](../README.md) · [Java coverage by method](JAVA_COVERAGE.md) · [Status log](IMPLEMENTATION_STATUS.md)

## What ran

| Check | Observed result |
|---|---|
| Java 21, Spring Boot 4.2.0, PostgreSQL 17.12, Maven verify | **27 passed**, including 5 unit cases and 22 database/MVC cases. Zero failures, errors or skips. The packaged jar and the preview copy matched at verification time. |
| JaCoCo 0.8.14 | 42/42 measured production classes, 239/243 methods, 975/1,053 lines (92.6%), 550/798 branches (68.9%). The process-level suites separately exercised the remaining startup, mail and failure handler methods. |
| Playwright with installed Chrome | Three suites passed. They covered the interactive site, account lifecycle and a clean database with server and database restarts. All SMTP delivery went to loopback Mailpit. |
| Financial drill-downs | 180/180 rendered category routes reconciled using decimal arithmetic across five periods, three account scopes and twelve categories. Checked filter preservation, amounts and sort order. |
| Browser accessibility and layout | No axe-core 4.11.1 violations in the WCAG 2/2.1 A/AA rules run. Covered the simulation in both modes and selected public, onboarding, account, dashboard and locked views. Checked five widths from 320 to 1440 pixels and a separate 390-pixel touch context with JavaScript disabled. |
| Validation | Strict HTML5 parsing of 10 rendered public routes, CSS rule and declaration parsing, OpenAPI YAML parsing and Node syntax checks for both authored scripts passed. Reconciliation also parsed each returned simulation page strictly. |
| Data consistency | Flyway V1 through V4 succeeded on the preview and test database and in the fresh outage cluster. No unvalidated public constraints, idle-in-transaction sessions or remaining matching browser fixture owners in the preview at final check. |
| Advisory and source checks | OSV returned 80 results with zero matching advisories for the 80 resolved Maven runtime coordinates. Only public package coordinates and versions were submitted. Gitleaks found zero leaks in the size-limited directory scan. The packaged binary exceeds the 2 MB scan limit. |

The jar hash before the navy theme revision was `83940FBE2BE865AA2CE047E0623EB49B5008B864CA27F385AE3B47FB04F77A18`. Session and database secrets are outside the project. The site uses loopback HTTP for this test environment only.

## Fail-safe evidence

The four phone-side silence cases intentionally use the same observable input. Once a validated production-format delivery commits, no further HTTP request arrives. The backend has no evidence distinguishing those causes. They were simulated separately in a fixed-clock parameterized test. No Android device was altered.

| Scenario | Observed behavior |
|---|---|
| PennyWise removed, internet unavailable, delivery disabled or Android delayed | At 23:59:59 access remained available. At precisely 24:00:00 the backend denied the financial pages. The warning listed possibilities without asserting an uninstall. |
| Wrong or expired credentials, duplicate header, wrong profile, invalid request or incomplete batch | Denied or held incomplete. No new successful sync. Mixed valid and invalid rows in one malformed batch produced no financial writes. |
| Duplicate delivery or retry | An identical accepted batch can receive 204 again. It cannot advance freshness. Twelve concurrent copies of 250 entries at ₹0.01 yielded one receipt, 250 entries, a single snapshot and exactly ₹2.50. A conflicting reuse of a batch index was rejected. |
| Synthetic test | A valid test marked connectivity only. The live endpoint rejected the pinned synthetic payload. Tests during lock left the previous receipt and lock intact. |
| Temporary browser network loss | Chromium offline mode removed the private view. No financial data appeared in localStorage, sessionStorage or Cache Storage in the checked flow. Returning online revalidated access. |
| Open tabs and historical navigation | Two tabs cleared when the deadline arrived. Back and Forward did not recover the merchant. Verified no-store, a direct 403 for reports, direct dashboard filters and drill-downs, and 403 for a locked correction with a valid CSRF token. The status API returned connection metadata only. |
| Warning window | Full-page lock offered Resynchronize, Delete account and Log out. The resync instructions refer to the existing profile and Android Sync. No browser click can advance the server clock. |
| PostgreSQL stopped | An isolated database shutdown produced 503 for the dashboard, reports, status API, health and authenticated delivery. No financial response body or stack trace was returned. The open view cleared. Restart retained the timestamp and row. Retrying the failed delivery committed the second row. |
| Spring Boot stopped and both services restarted | The open page cleared. The isolated fixture timestamp was aged by 17 days in SQL. Restarting both processes preserved that value, rejected the prior browser session, required MFA again and kept both ledger entries locked. Duplicate and synthetic requests failed to unlock it. |
| Long interruption | A newly generated, validated production-format request for the bound profile with the correct live header restored access. Prior entries remained. A separate test deleted a locked account and verified all nine application tables were empty and the webhook returned 401. |
| Notifications | The controlled 17-day absence produced zero mail attempts after initial account setup. Weekly report notices were exercised separately, including retry and revision. No external connection warning was sent. |

The exact cutoff used an injected Java clock. The browser test advanced only its own disposable fixture to three seconds before cutoff. The restart drill used an independent data directory, random database password and loopback ports. No test-clock HTTP endpoint exists.

## Defects found and corrected

| Finding | Fix and evidence |
|---|---|
| High · replacing the second factor left the old integration token usable | Revoke test and live credentials under the account row lock. The original test failed and the repeated request now receives 401. |
| High · unfinished runs could be completed using parts from two credential generations | Drop unfinished snapshot staging during rotation and revocation. Confirmed one new part cannot complete the old run. Acknowledged ledger entries survive. |
| High · financial content could remain attached to an old page after a same-browser account switch | Compare a random per-login display marker on every status check. The old tab clears and leaves the dashboard. It cannot use this marker to authenticate. |
| Availability and privacy · detached content, stalled fetches and POST refresh | Clear private nodes, abort pending work, use an independent deadline and retry after an outage. State transitions perform a GET. Account forms and setup secrets clear on page hide. Exercised offline, history and new-session cases. |
| Invalid time zone and category values produced server errors | Return 400, restrict manual corrections to owned expenses, and reject query parameters on POST. Repeated negative MVC tests passed. |
| Calendar boundaries | January 1, 1970 could break the entire weekly computation and a custom range allowed one extra day. Fixed both and verified the Sunday/Monday split, leap-year limit and earliest source date. |
| Amount presentation and timestamp ordering | Split transfers from other movement, corrected the decorative sample and aligned timestamps to database microsecond precision. Repeated source time under another run ID cannot extend the clock. |
| Repeated processing and database downtime | Load staged snapshots only at completion, skip report invalidation on unchanged revisions, index and prune expired receipts, bound connection acquisition, and return a retryable error for database unavailability. |
| Missing dark mode | Added system preference and an accessible manual switch. Only the theme choice persists. Checked computed colors and persistence after refresh. |

The first expanded Java run produced two failures and one error in 18 cases. Its retest passed all 18. The later boundary run caught two failures in 24 cases, then passed all 24 after fixes. The final regression passed all 27. A Windows pg_ctl capture pipe initially kept the drill waiting. File-based startup output fixed it. One browser assertion raced a redirect. Waiting for navigation fixed the test and the entire flow passed on rerun.

## Module review

| Source area | Scope checked |
|---|---|
| Mirror, Settings, Security, RateLimit, Secrets | Startup, trusted origin validation, key length, Argon2id use, owner-bound authenticated encryption and tamper rejection, TOTP vector and replay, configured session expiry, CSRF, rate limits, headers, access filters and cookie behavior. |
| Accounts, AuthController, AccountDelivery and its executor | Registration, verification, token expiry and resend cooldown, pending sessions, QR enrollment, recovery consumption, profile, reset, password change, authenticator replacement, logout everywhere, deletion confirmation and redacted failure handling. |
| WebhookController, PennyWise, Integration | Methods, content and size restrictions, header mapping, JSON parsing, INR and time validation, source ordering, batch atomicity, owner serialization, credentials, snapshot reconciliation and freshness. |
| Ledger, Simulation, Website | Decimal totals, zero denominator, ties, recurring merchants, excluded movement, prior week, historical and custom filters, pagination, masked labels, escaped markup, SVG links, owner-specific reads and writes. |
| WeeklyReports and Availability | Clock boundaries, prior weeks, late revisions, durable mail records, retry, suppression, lock ordering and database outage errors. |
| V1–V4 SQL | Owner-scoped keys, cascade deletion, exact numeric amounts, revisions, tombstones, staged snapshots, scheduler state and due/date/category/receipt indexes. |
| Templates | layout, landing, privacy, auth, connection, dashboard and error reviewed. Browser flows covered public and member navigation, account forms, lock actions, charts, filters and reports. Invalid paths and inputs exercised HTTP error behavior. |
| CSS and scripts | Header, hero, forms, notices, credentials, cards, chart series and legends, tables, filters, focus states, responsive breakpoints, reduced motion, themes, clipboard handling, timers, history and status polling. See the [function inventory](ARCHITECTURE.md) and [JSON routes](openapi.yml). |

### Resource and performance observations

Eight concurrent clients exercised public simulation, health, home and privacy routes. The preview passed 880 requests. Its ten pooled PostgreSQL connections were idle at the sampling points. The sandbox denied JVM attachment across command sessions, so a separate copy of the same jar ran against the test database with a 192 MB maximum heap and GC logging. All 2,520 requests succeeded. After 120 warm-up requests, three rounds of 800 had 95th percentile times of 25.26, 18.34 and 17.64 ms. Threads remained at 67 and handles ranged from 570 to 573. The last three observed young collections retained 28, 27 and 28 MB. These measurements cover a brief local run. A long soak, large private ledgers and production capacity remain unmeasured.

## Limits and next gates

- The official synthetic test and test IDs are rejected for production freshness. Local tests used fictional, production-shaped requests on the real receiver. A party with the correct live bearer can construct a valid request because this sender supplies no independent signature or device attestation. The website cannot establish physical device provenance or distinguish a forged, correctly authenticated live request. An actual phone, reachable trusted HTTPS and user consent are still required for device acceptance.
- A restored app with a different source profile ID cannot silently merge records. The original profile is needed for this recovery path. See the [contract](PENNYWISE_CONTRACT.md).
- Server checks apply to each financial request. JavaScript timers depend on a running browser. Frozen or script-disabled documents, screenshots, copied material and saved responses cannot be remotely erased. Restoring session cookies can preserve a still-valid session. The server enforces idle and absolute expiry.
- Current filtered private reports load the matching period in memory. Weekly recalculation can revisit older weeks. Plan separate load tests before supporting large imports. Standard SMTP has a duplicate-delivery window if the process fails between delivery and recording success.
- No physical Android test, Docker run, external SMTP delivery, encrypted backup restoration, independent penetration test, legal review, exhaustive assistive-technology review or long-duration soak was performed. Production storage, TLS, monitoring, retention and restore controls need provisioning and validation. No release approval is implied.

## Reproduction

Use [README](../README.md) for exact PowerShell launch and test commands. The fresh outage runner depends on local Mailpit and the packaged jar. [Light chart](simulation-chart.png) · [Dark chart](simulation-dark.png) · [Mobile example](simulation-mobile.png). The status log lists the local evidence files. No Git operation, publication, tunnel, real banking import or interview PDF was performed.
