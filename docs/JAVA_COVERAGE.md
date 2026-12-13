# Java execution inventory

JaCoCo 0.8.14 measured the 27 JUnit cases in the final Maven verify. Counts cover production bytecode only. The separate packaged application, browser, outage and load runs do not contribute to these counters. A hit means at least one instruction executed. It does not prove all paths are correct. Synthetic methods and constructors appear where JaCoCo reports them.

| Class | Lines | Branches | Methods |
|---|---:|---:|---:|
| AccountDelivery | 5/13 | — | 2/4 |
| AccountMailConfiguration | 7/7 | — | 2/2 |
| Accounts | 122/126 | 74/114 | 30/30 |
| Accounts$Owner | 1/1 | — | 1/1 |
| AuthController | 96/123 | 49/97 | 18/18 |
| AuthController$Pending | 1/1 | — | 1/1 |
| Availability | 1/2 | — | 1/2 |
| Integration | 121/127 | 92/106 | 23/23 |
| Integration$Credential | 1/1 | — | 1/1 |
| Integration$Link | 1/1 | — | 1/1 |
| Integration$Progress | 1/1 | — | 1/1 |
| Integration$Status | 1/1 | — | 1/1 |
| Ledger | 76/87 | 44/66 | 25/25 |
| Ledger$AccountView | 1/1 | — | 1/1 |
| Ledger$Movement | 1/1 | — | 1/1 |
| Ledger$Recurrence | 1/1 | — | 1/1 |
| Ledger$Slice | 1/1 | — | 1/1 |
| Ledger$Summary | 1/1 | — | 1/1 |
| Ledger$Totals | 1/1 | — | 1/1 |
| Ledger$Window | 6/6 | 5/8 | 2/2 |
| Mirror | 2/4 | — | 2/3 |
| PennyWise | 137/137 | 82/138 | 19/19 |
| PennyWise$Balance | 1/1 | — | 1/1 |
| PennyWise$Entry | 1/1 | — | 1/1 |
| PennyWise$Run | 1/1 | — | 1/1 |
| RateLimit | 13/13 | 13/16 | 3/3 |
| RateLimit$Window | 1/1 | — | 1/1 |
| Secrets | 39/41 | 14/14 | 12/12 |
| Security | 41/46 | 15/22 | 21/21 |
| Security$1 | 20/22 | 16/20 | 2/2 |
| Security$Identity | 3/3 | — | 2/2 |
| Settings | 8/8 | 19/34 | 2/2 |
| Simulation | 27/27 | 9/10 | 6/6 |
| WebhookController | 22/26 | 15/26 | 3/3 |
| Website | 128/132 | 69/83 | 24/24 |
| Website$Chart | 1/1 | — | 1/1 |
| Website$Formatting | 4/4 | — | 4/4 |
| Website$Option | 1/1 | — | 1/1 |
| Website$ReportLink | 1/1 | — | 1/1 |
| WeeklyReports | 77/79 | 34/44 | 15/15 |
| WeeklyReports$Existing | 1/1 | — | 1/1 |
| WeeklyReports$Job | 1/1 | — | 1/1 |
| Total | 975/1053 | 550/798 | 239/243 |

## Method detail

The four methods outside JUnit coverage ran in the process-level tests. The packaged jar starts through Mirror.main, verification and reset mail use AccountDelivery.issue and its worker, and stopping the database exercises the Availability handler on unauthenticated health and webhook requests.

| Class | Method | First line | Lines | Branches | Hit in JUnit |
|---|---|---:|---:|---:|---|
| AccountDelivery | `<init>` | 17 | 4/4 | — | Yes |
| AccountDelivery | `issue` | 24 | 0/5 | — | No |
| AccountDelivery | `lambda$issue$0` | 25 | 0/3 | — | No |
| AccountDelivery | `<clinit>` | 13 | 1/1 | — | Yes |
| AccountMailConfiguration | `<init>` | 35 | 1/1 | — | Yes |
| AccountMailConfiguration | `accountMailExecutor` | 38 | 6/6 | — | Yes |
| Accounts | `<init>` | 25 | 9/9 | — | Yes |
| Accounts | `email` | 36 | 3/4 | 2/4 | Yes |
| Accounts | `passwordPolicy` | 43 | 3/4 | 4/8 | Yes |
| Accounts | `find` | 50 | 2/2 | 2/2 | Yes |
| Accounts | `owner` | 57 | 1/1 | — | Yes |
| Accounts | `lock` | 58 | 1/1 | — | Yes |
| Accounts | `validSession` | 61 | 2/2 | — | Yes |
| Accounts | `register` | 67 | 4/4 | — | Yes |
| Accounts | `passwordLogin` | 73 | 3/3 | 4/6 | Yes |
| Accounts | `matches` | 79 | 1/1 | 4/6 | Yes |
| Accounts | `now` | 82 | 1/1 | — | Yes |
| Accounts | `issue` | 86 | 11/13 | 6/8 | Yes |
| Accounts | `send` | 107 | 7/7 | — | Yes |
| Accounts | `tokenOwner` | 116 | 3/3 | 2/2 | Yes |
| Accounts | `consume` | 122 | 1/1 | 1/2 | Yes |
| Accounts | `verify` | 127 | 5/5 | 4/6 | Yes |
| Accounts | `reset` | 136 | 9/9 | 8/12 | Yes |
| Accounts | `enroll` | 150 | 6/6 | 5/10 | Yes |
| Accounts | `makeRecoveryCodes` | 159 | 6/6 | 2/2 | Yes |
| Accounts | `secondFactor` | 170 | 2/2 | 5/8 | Yes |
| Accounts | `verifyFactor` | 175 | 7/7 | 7/8 | Yes |
| Accounts | `replaceFactor` | 187 | 9/9 | 6/10 | Yes |
| Accounts | `revokeWebhook` | 200 | 3/3 | — | Yes |
| Accounts | `discardPending` | 208 | 2/2 | — | Yes |
| Accounts | `secureAction` | 213 | 6/6 | 7/12 | Yes |
| Accounts | `updatePassword` | 222 | 3/3 | — | Yes |
| Accounts | `logoutEverywhere` | 228 | 3/3 | — | Yes |
| Accounts | `profile` | 233 | 6/6 | 5/8 | Yes |
| Accounts | `lambda$tokenOwner$1` | 118 | 1/1 | — | Yes |
| Accounts | `lambda$find$0` | 51 | 3/3 | — | Yes |
| Accounts$Owner | `<init>` | 15 | 1/1 | — | Yes |
| AuthController | `<init>` | 32 | 7/7 | — | Yes |
| AuthController | `page` | 42 | 5/6 | 7/14 | Yes |
| AuthController | `auth` | 55 | 7/21 | 4/17 | Yes |
| AuthController | `normalizedOrEmpty` | 86 | 1/2 | — | Yes |
| AuthController | `login` | 91 | 10/10 | 4/8 | Yes |
| AuthController | `pending` | 104 | 4/5 | 4/6 | Yes |
| AuthController | `complete` | 113 | 9/13 | 7/18 | Yes |
| AuthController | `profile` | 131 | 2/2 | — | Yes |
| AuthController | `profileSave` | 138 | 6/6 | — | Yes |
| AuthController | `settings` | 148 | 1/1 | 2/2 | Yes |
| AuthController | `newFactor` | 153 | 4/4 | — | Yes |
| AuthController | `replace` | 162 | 7/12 | 5/10 | Yes |
| AuthController | `sensitive` | 182 | 9/10 | 9/14 | Yes |
| AuthController | `everywhere` | 196 | 3/3 | — | Yes |
| AuthController | `end` | 202 | 3/3 | — | Yes |
| AuthController | `showKey` | 207 | 14/14 | 7/8 | Yes |
| AuthController | `screen` | 225 | 3/3 | — | Yes |
| AuthController | `<clinit>` | 24 | 1/1 | — | Yes |
| AuthController$Pending | `<init>` | 25 | 1/1 | — | Yes |
| Availability | `<init>` | 10 | 1/1 | — | Yes |
| Availability | `unavailable` | 13 | 0/1 | — | No |
| Integration | `<init>` | 28 | 6/6 | — | Yes |
| Integration | `state` | 36 | 7/7 | 14/14 | Yes |
| Integration | `status` | 46 | 1/1 | — | Yes |
| Integration | `requireOwner` | 49 | 3/3 | 2/4 | Yes |
| Integration | `requireFresh` | 54 | 4/4 | 2/2 | Yes |
| Integration | `configure` | 62 | 18/18 | 17/20 | Yes |
| Integration | `disconnect` | 90 | 3/3 | — | Yes |
| Integration | `ownerByDigest` | 95 | 2/2 | 2/2 | Yes |
| Integration | `byOwner` | 100 | 2/2 | — | Yes |
| Integration | `instant` | 108 | 1/1 | 2/2 | Yes |
| Integration | `ingest` | 112 | 52/56 | 51/60 | Yes |
| Integration | `markAttempt` | 191 | 2/2 | — | Yes |
| Integration | `reportsDirty` | 195 | 2/2 | — | Yes |
| Integration | `writeBalances` | 199 | 1/2 | — | Yes |
| Integration | `readBalances` | 204 | 1/2 | — | Yes |
| Integration | `storeEntry` | 209 | 3/3 | — | Yes |
| Integration | `replaceSnapshot` | 223 | 7/7 | 2/2 | Yes |
| Integration | `lambda$ingest$4` | 162 | 2/2 | — | Yes |
| Integration | `lambda$ingest$3` | 150 | 1/1 | — | Yes |
| Integration | `lambda$ingest$2` | 141 | 1/1 | — | Yes |
| Integration | `lambda$byOwner$1` | 100 | 6/6 | — | Yes |
| Integration | `lambda$ownerByDigest$0` | 96 | 1/1 | — | Yes |
| Integration | `<clinit>` | 16 | 1/1 | — | Yes |
| Integration$Credential | `<init>` | 20 | 1/1 | — | Yes |
| Integration$Link | `<init>` | 17 | 1/1 | — | Yes |
| Integration$Progress | `<init>` | 21 | 1/1 | — | Yes |
| Integration$Status | `<init>` | 19 | 1/1 | — | Yes |
| Ledger | `<init>` | 20 | 1/1 | — | Yes |
| Ledger | `monday` | 38 | 1/1 | — | Yes |
| Ledger | `category` | 41 | 5/14 | 4/14 | Yes |
| Ledger | `kind` | 59 | 8/10 | 12/18 | Yes |
| Ledger | `movements` | 73 | 3/3 | — | Yes |
| Ledger | `balances` | 84 | 1/1 | — | Yes |
| Ledger | `oldestMovement` | 90 | 2/2 | — | Yes |
| Ledger | `override` | 95 | 6/6 | 6/8 | Yes |
| Ledger | `totals` | 103 | 8/8 | 2/2 | Yes |
| Ledger | `summarize` | 114 | 23/23 | 6/6 | Yes |
| Ledger | `percentage` | 141 | 1/1 | 2/2 | Yes |
| Ledger | `arc` | 145 | 6/6 | 3/4 | Yes |
| Ledger | `date` | 154 | 2/2 | 1/2 | Yes |
| Ledger | `money` | 159 | 2/2 | 3/4 | Yes |
| Ledger | `lambda$summarize$9` | 134 | 1/1 | — | Yes |
| Ledger | `lambda$summarize$8` | 132 | 2/2 | 2/2 | Yes |
| Ledger | `lambda$summarize$7` | 133 | 1/1 | — | Yes |
| Ledger | `lambda$summarize$6` | 131 | 1/1 | — | Yes |
| Ledger | `lambda$summarize$5` | 130 | 1/1 | 1/2 | Yes |
| Ledger | `lambda$summarize$4` | 129 | 1/1 | 2/2 | Yes |
| Ledger | `lambda$summarize$3` | 115 | 1/1 | — | Yes |
| Ledger | `lambda$oldestMovement$2` | 91 | 1/1 | — | Yes |
| Ledger | `lambda$balances$1` | 85 | 2/2 | — | Yes |
| Ledger | `lambda$movements$0` | 79 | 2/2 | — | Yes |
| Ledger | `<clinit>` | 14 | 2/2 | — | Yes |
| Ledger$AccountView | `<init>` | 23 | 1/1 | — | Yes |
| Ledger$Movement | `<init>` | 22 | 1/1 | — | Yes |
| Ledger$Recurrence | `<init>` | 35 | 1/1 | — | Yes |
| Ledger$Slice | `<init>` | 34 | 1/1 | — | Yes |
| Ledger$Summary | `<init>` | 36 | 1/1 | — | Yes |
| Ledger$Totals | `<init>` | 33 | 1/1 | — | Yes |
| Ledger$Window | `<init>` | 25 | 5/5 | 5/8 | Yes |
| Ledger$Window | `previousWeek` | 31 | 1/1 | — | Yes |
| Mirror | `<init>` | 11 | 1/1 | — | Yes |
| Mirror | `main` | 13 | 0/2 | — | No |
| Mirror | `clock` | 18 | 1/1 | — | Yes |
| PennyWise | `parse` | 30 | 49/49 | 33/50 | Yes |
| PennyWise | `entry` | 82 | 28/28 | 11/16 | Yes |
| PennyWise | `balance` | 114 | 17/17 | 15/32 | Yes |
| PennyWise | `accountName` | 134 | 5/5 | 5/10 | Yes |
| PennyWise | `safeLabel` | 142 | 3/3 | 2/4 | Yes |
| PennyWise | `money` | 148 | 3/3 | — | Yes |
| PennyWise | `inr` | 153 | 1/1 | — | Yes |
| PennyWise | `uuid` | 155 | 3/3 | — | Yes |
| PennyWise | `date` | 161 | 5/5 | 3/6 | Yes |
| PennyWise | `bool` | 170 | 2/2 | — | Yes |
| PennyWise | `integer` | 175 | 2/2 | 2/4 | Yes |
| PennyWise | `optional` | 180 | 2/2 | 2/2 | Yes |
| PennyWise | `value` | 185 | 3/3 | 2/4 | Yes |
| PennyWise | `array` | 191 | 3/3 | 2/4 | Yes |
| PennyWise | `fields` | 197 | 4/4 | 3/4 | Yes |
| PennyWise | `expect` | 202 | 1/1 | 2/2 | Yes |
| PennyWise | `invalid` | 203 | 1/1 | — | Yes |
| PennyWise | `lambda$fields$0` | 199 | 1/1 | — | Yes |
| PennyWise | `<clinit>` | 15 | 5/5 | — | Yes |
| PennyWise$Balance | `<init>` | 23 | 1/1 | — | Yes |
| PennyWise$Entry | `<init>` | 21 | 1/1 | — | Yes |
| PennyWise$Run | `<init>` | 24 | 1/1 | — | Yes |
| RateLimit | `<init>` | 13 | 2/2 | — | Yes |
| RateLimit | `check` | 20 | 11/11 | 10/12 | Yes |
| RateLimit | `lambda$check$0` | 22 | 1/1 | 3/4 | Yes |
| RateLimit$Window | `<init>` | 12 | 1/1 | — | Yes |
| Secrets | `<init>` | 19 | 1/1 | — | Yes |
| Secrets | `random` | 22 | 3/3 | — | Yes |
| Secrets | `token` | 28 | 1/1 | — | Yes |
| Secrets | `hash` | 31 | 1/1 | — | Yes |
| Secrets | `hash` | 34 | 1/2 | — | Yes |
| Secrets | `encrypt` | 39 | 3/3 | — | Yes |
| Secrets | `decrypt` | 45 | 1/1 | — | Yes |
| Secrets | `crypt` | 50 | 5/5 | — | Yes |
| Secrets | `base32` | 58 | 11/11 | 6/6 | Yes |
| Secrets | `totp` | 75 | 6/7 | — | Yes |
| Secrets | `acceptedStep` | 85 | 5/5 | 8/8 | Yes |
| Secrets | `<clinit>` | 15 | 1/1 | — | Yes |
| Security | `<init>` | 28 | 1/1 | — | Yes |
| Security | `passwords` | 37 | 1/1 | — | Yes |
| Security | `contexts` | 40 | 1/1 | — | Yes |
| Security | `securityChain` | 46 | 12/12 | 2/4 | Yes |
| Security | `validSession` | 101 | 1/5 | — | Yes |
| Security | `idleExpired` | 110 | 9/10 | 11/16 | Yes |
| Security | `signIn` | 126 | 7/7 | — | Yes |
| Security | `lambda$securityChain$13` | 65 | 1/1 | — | Yes |
| Security | `lambda$securityChain$12` | 61 | 1/1 | — | Yes |
| Security | `lambda$securityChain$11` | 62 | 3/3 | 2/2 | Yes |
| Security | `lambda$securityChain$10` | 58 | 3/3 | — | Yes |
| Security | `lambda$securityChain$9` | 52 | 5/5 | — | Yes |
| Security | `lambda$securityChain$8` | 57 | 1/1 | — | Yes |
| Security | `lambda$securityChain$7` | 57 | 1/1 | — | Yes |
| Security | `lambda$securityChain$6` | 56 | 1/1 | — | Yes |
| Security | `lambda$securityChain$5` | 55 | 1/1 | — | Yes |
| Security | `lambda$securityChain$4` | 53 | 1/1 | — | Yes |
| Security | `lambda$securityChain$3` | 51 | 1/1 | — | Yes |
| Security | `lambda$securityChain$2` | 50 | 1/1 | — | Yes |
| Security | `lambda$securityChain$1` | 49 | 1/1 | — | Yes |
| Security | `lambda$securityChain$0` | 48 | 1/1 | — | Yes |
| Security$1 | `<init>` | 66 | 1/1 | — | Yes |
| Security$1 | `doFilterInternal` | 70 | 19/21 | 16/20 | Yes |
| Security$Identity | `<init>` | 32 | 2/2 | — | Yes |
| Security$Identity | `<init>` | 30 | 1/1 | — | Yes |
| Settings | `<init>` | 16 | 7/7 | 19/34 | Yes |
| Settings | `<init>` | 10 | 1/1 | — | Yes |
| Simulation | `<init>` | 12 | 1/1 | — | Yes |
| Simulation | `today` | 14 | 1/1 | — | Yes |
| Simulation | `movements` | 17 | 15/15 | 2/2 | Yes |
| Simulation | `balances` | 38 | 2/2 | — | Yes |
| Simulation | `add` | 44 | 6/6 | 3/4 | Yes |
| Simulation | `lambda$movements$0` | 32 | 2/2 | 4/4 | Yes |
| WebhookController | `<init>` | 16 | 5/5 | — | Yes |
| WebhookController | `receive` | 24 | 13/14 | 12/20 | Yes |
| WebhookController | `error` | 41 | 4/7 | 3/6 | Yes |
| Website | `<init>` | 28 | 9/9 | — | Yes |
| Website | `currentView` | 40 | 2/2 | 2/2 | Yes |
| Website | `landing` | 43 | 1/1 | — | Yes |
| Website | `privacy` | 44 | 1/1 | — | Yes |
| Website | `health` | 48 | 2/2 | — | Yes |
| Website | `simulation` | 57 | 1/1 | — | Yes |
| Website | `privateDashboard` | 67 | 20/24 | 13/16 | Yes |
| Website | `dashboard` | 110 | 63/63 | 36/41 | Yes |
| Website | `filterAccount` | 191 | 1/1 | — | Yes |
| Website | `url` | 195 | 3/3 | — | Yes |
| Website | `correct` | 203 | 4/4 | — | Yes |
| Website | `status` | 211 | 7/7 | — | Yes |
| Website | `remaining` | 221 | 1/1 | 2/2 | Yes |
| Website | `connection` | 226 | 2/2 | 1/2 | Yes |
| Website | `configure` | 233 | 6/6 | 5/6 | Yes |
| Website | `connection` | 243 | 3/3 | — | Yes |
| Website | `lambda$filterAccount$7` | 191 | 1/1 | 3/4 | Yes |
| Website | `lambda$dashboard$6` | 171 | 1/1 | 3/4 | Yes |
| Website | `lambda$dashboard$5` | 163 | 1/1 | — | Yes |
| Website | `lambda$dashboard$4` | 157 | 1/1 | — | Yes |
| Website | `lambda$dashboard$3` | 148 | 2/2 | — | Yes |
| Website | `lambda$dashboard$2` | 143 | 2/2 | 4/6 | Yes |
| Website | `lambda$privateDashboard$1` | 91 | 1/1 | — | Yes |
| Website | `lambda$privateDashboard$0` | 86 | 2/2 | — | Yes |
| Website$Chart | `<init>` | 104 | 1/1 | — | Yes |
| Website$Formatting | `<init>` | 184 | 1/1 | — | Yes |
| Website$Formatting | `money` | 185 | 1/1 | — | Yes |
| Website$Formatting | `date` | 186 | 1/1 | — | Yes |
| Website$Formatting | `day` | 187 | 1/1 | — | Yes |
| Website$Option | `<init>` | 103 | 1/1 | — | Yes |
| Website$ReportLink | `<init>` | 102 | 1/1 | — | Yes |
| WeeklyReports | `<init>` | 28 | 9/9 | — | Yes |
| WeeklyReports | `run` | 44 | 3/5 | — | Yes |
| WeeklyReports | `processDueReports` | 51 | 16/16 | 7/8 | Yes |
| WeeklyReports | `generate` | 77 | 12/12 | 11/14 | Yes |
| WeeklyReports | `recompute` | 94 | 12/12 | 7/8 | Yes |
| WeeklyReports | `fingerprint` | 112 | 7/7 | 4/4 | Yes |
| WeeklyReports | `send` | 123 | 15/15 | 5/10 | Yes |
| WeeklyReports | `lambda$send$6` | 127 | 1/1 | — | Yes |
| WeeklyReports | `lambda$recompute$5` | 98 | 1/1 | — | Yes |
| WeeklyReports | `lambda$generate$4` | 86 | 1/1 | — | Yes |
| WeeklyReports | `lambda$processDueReports$3` | 71 | 1/1 | — | Yes |
| WeeklyReports | `lambda$processDueReports$2` | 68 | 1/1 | — | Yes |
| WeeklyReports | `lambda$processDueReports$1` | 61 | 1/1 | — | Yes |
| WeeklyReports | `lambda$processDueReports$0` | 59 | 1/1 | — | Yes |
| WeeklyReports | `<clinit>` | 17 | 1/1 | — | Yes |
| WeeklyReports$Existing | `<init>` | 38 | 1/1 | — | Yes |
| WeeklyReports$Job | `<init>` | 39 | 1/1 | — | Yes |
