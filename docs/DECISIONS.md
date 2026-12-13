# Architecture decisions

- Use a Spring Boot modular monolith with server-rendered Thymeleaf, Spring Security, JDBC, PostgreSQL and Flyway. Keep demonstration records independent from PostgreSQL financial tables.
- Store INR as decimal amounts, use UTC instants at rest, and report in Asia/Kolkata by default. Weeks start Monday and use half-open boundaries.
- Serialize account lifecycle, webhook ingestion and report processing on the owner row. Treat webhook receipt time and upstream transaction revision as different clocks.
- Local services bind to loopback. A production receiver requires trusted HTTPS and separately provisioned secrets.
- Upgrade the Spring baseline to 4.2.0 after the first audit identified issues on Spring Boot 3.5's older runtime branches. Keep the Java 21 baseline and migrate the webhook mapper to Jackson 3 as part of the upgrade.
- Record user activity independently of connection polling. Polling must not extend an unattended browser session.
- Keep completed receipt digests for at least three days and prune during later live deliveries. The receiver refuses sender timestamps outside its two-day past window or ten-minute forward tolerance. Preserve source ordering watermarks and all ledger data. Discard incomplete snapshot staging on credential change.
- Revoking and replacing an authenticator invalidates integration credentials as well as browser sessions. Require the original source profile for subsequent imports to avoid cross-profile ID collisions.
- Use server receipt time for eligibility. Recheck after calculating a report, use a separate browser expiry timer, and clear content before retrying any unavailable status request. A random per-login view tag identifies a session change without granting access.
- Split transfer amounts from other movement. Align inbound timestamps with PostgreSQL microsecond precision before ordering. Include the first 1970 week and its previous comparison week internally, keeping the public custom range bounded to a calendar year.
- Use system theme defaults and a manual browser preference. Keep amount calculations and chart links on the server.
