# Architecture

```mermaid
flowchart LR
    Phone[PennyWise on Android] -->|Selected fields, scoped header, HTTPS| Receiver[Spring MVC webhook]
    Browser[Browser] -->|Session + CSRF| MVC[Spring MVC and Spring Security]
    MVC --> HTML[Thymeleaf and SVG]
    MVC --> Services[Account, freshness and ledger services]
    Receiver --> Services
    Services -->|JDBC / Flyway| PG[(PostgreSQL)]
    Scheduler[Weekly scheduler] --> PG
    Scheduler -->|Privacy-safe notices| Mail[SMTP]
    Demo[Deterministic fictional provider] --> HTML
```

```mermaid
erDiagram
    OWNER ||--o{ AUTH_TOKEN : owns
    OWNER ||--o{ RECOVERY_CODE : owns
    OWNER ||--o| INTEGRATION : consents
    OWNER ||--o{ SOURCE_BATCH : receives
    OWNER ||--o{ LEDGER_ENTRY : tracks
    OWNER ||--o{ ACCOUNT_SNAPSHOT : sees
    OWNER ||--o{ WEEKLY_REPORT : versions
    OWNER ||--o{ REPORT_MAIL : notifies
```

The owner PK is a randomly generated UUID. All financial and account security tables have cascading owner FKs. Ledgers and snapshots each have owner + source ID keys. Webhook receipts use owner + run ID + index. Reports use owner + week + version. The email outbox has one row per owner + week. Partial ledger indexes cover time and effective category. Hibernate and an ORM are unnecessary because JDBC statements and transaction boundaries are explicit.

Authenticated financial reads and writes check session version and freshness from the database. Ingestion, deletion, credential rotation, reports and financial reads serialize on the owner row. The browser has a session ID cookie and no financial client storage. Demo routes use only deterministic fictional rows and the shared dashboard template.

Reports read exact decimal values. Rendered percentage rounding is one decimal, so displayed percentages can sum to 99.9 or 100.1 even when exact amounts reconcile. SVG geometry uses floating point strictly for drawing. A matched category limits the transaction drill-down while the chart and totals retain the selected period and account denominator. Unknown or ambiguous transfer/income groups are separate. Refunds are shown separately. Net cash flow is identified income minus identified expenses. Snapshot balances have source timestamps and are grouped by cash, wallet, card or loan.

## Routes

| Route | Behavior |
| --- | --- |
| GET /, /privacy, /simulation | Public HTML. Simulation accepts the same reporting filters as the dashboard. |
| GET/POST /auth/login, /auth/register, /auth/verify, /auth/mfa, /auth/enroll, /auth/forgot, /auth/reset | CSRF-protected auth, verification, enrollment, and recovery forms. POST /auth/resend requests a new verification message. |
| GET/POST /profile, GET /settings, GET/POST /settings/factor, POST /settings/password | MFA-authenticated account and profile management. |
| GET/POST /account/delete, POST /logout, POST /logout/everywhere | Explicit account lifecycle controls. |
| GET/POST /connection | Consent, setup, rotate, disconnect, and recovery instructions. |
| GET /dashboard, /reports | MFA, current session version, and fresh sync required. Filters include period, from, to, account, category, sort and 1-based page. Reports default to history. |
| POST /transactions/category | Fresh owner session + CSRF. Validates the category and applies a durable owner-scoped override. |
| GET /api/connection | Session-authenticated JSON status, used for polling. |
| POST /webhook/pennywise/test, /webhook/pennywise/live | Separate scoped header credentials and versioned payload validation. |
| GET /health | Minimal database-backed readiness response. |

Report filters use `period=week|past|month|year|history|custom`; past takes the selected Monday as `from` (defaults to the previous Monday), and custom takes inclusive `from` and `to` ISO dates. The account and category filters use the values rendered by the current view. Sorting supports `date-desc`, `date-asc`, `amount-desc` and `amount-asc`. Transaction pages contain up to 12 records, ordered by the selected field and source ID.

## Browser script inventory

`src/main/resources/static/assets/mirror.js`

- `copyValue` reads a specific code element's text and uses the Clipboard API after an explicit click. The catch handler shows a manual-copy message.
- `checkConnection` requests the current state from GET /api/connection using the session cookie. It aborts previous requests, limits each fetch to five seconds, uses server remaining milliseconds to schedule the next check, and redirects or clears the financial view on inactivity, failure or expiry.
- `pollAfter` owns the single next-check timer. `armDeadline` subtracts request time measured by performance.now() from the server budget and sets an independent deadline. `blankFinancialView` cancels both timers and any pending request, empties the detached content and inserts the paused template. An online event or retry checks status before a fresh GET. A per-login view marker detects account changes in another tab. A state transition uses GET /connection to avoid repeating a credential POST.
- Page show and visibility listeners recheck restored or visible documents. Page hide clears the private dashboard before the browser can restore it from its back-forward cache. Device sleep and background throttling can delay JavaScript, so the server independently enforces expiry and checks again on any financial request.
- Drill-downs are ordinary links in SVG and HTML. No JavaScript is needed for filtering, navigation or arithmetic.

`src/main/resources/static/assets/theme.js`

- The head script reads a single light or dark preference before painting. CSS follows the system setting when it is absent.
- On DOMContentLoaded, `darkMode` resolves the selection and `labelTheme` names the alternate mode. Clicking changes the document attribute and, where available, stores only the choice under mirror-theme. A media query change refreshes the label. The pagehide listener clears private account forms and any QR or recovery codes. A restored account page goes to a clean sign-in page.
- Neither script writes financial records or credentials to storage. The clipboard changes only on the user's Copy action. Browser-managed form history, screenshots, downloaded copies and the system clipboard cannot be recalled.
