# Development Progress

Read this first when resuming in a new conversation. Full design: [ARCHITECTURE.md](ARCHITECTURE.md).

## Working agreement
- One task at a time. The user tests each task and reports back before the next one starts.
- Windows (PowerShell) commands. Complete code with exact paths, no placeholders.
- Correctness and DB consistency before performance. Tests are written alongside the code.
- No fabricated data, APIs, versions or test results.

## Environment (checked 2026-12-08)
| Tool | Status |
|---|---|
| Java | Temurin **21.0.13** installed, JAVA_HOME set (machine). `java` on PATH still resolves to Oracle 1.8 (system PATH order, needs admin to fix). Maven Wrapper uses JAVA_HOME, so builds are fine |
| k6 | **2.4.0** installed (`C:\Program Files\k6\k6.exe`) |
| Maven | not installed. Use Maven Wrapper |
| Node | v24.11.0 |
| Docker | CLI 29.3.1, Docker Desktop 4.68 (4.102 available). **Daemon was not running**, so start Docker Desktop before Task 1.3 |
| Versions | Pinned in ARCHITECTURE.md §2 |
| Git | 2.45.1. Repo not initialised yet |

## Key architectural decisions (summary)
1. Modular monolith, Spring Boot, package-per-module under `com.berthline`, boundaries verified by Spring Modulith.
2. Segment inventory: one `seat_allocation` row per passenger with `[from_seq, to_seq)`. A PostgreSQL **GiST exclusion constraint** on (run, seat, slot, range) over `HELD`/`CONFIRMED` rows is the final authority against double booking.
3. Holds are `HELD` rows in PostgreSQL with `expires_at` (DB time). Redis is only cache, pub/sub (SSE fanout) and rate limiting.
4. READ COMMITTED + constraints + `FOR UPDATE` on `run_class_quota` (auto/Tatkal serialisation) and `booking` + atomic conditional updates. Lock order: run_class_quota → booking → seat_allocation (asc) → payment.
5. General vs Tatkal separated by `composition_seat.quota`. Tatkal is auto-only. Same HoldService.
6. Payment via a simulated gateway module with signed, possibly duplicated callbacks. Idempotency keys stored in the same transaction.
7. Route and composition versions are frozen per train run.

## Decisions (answered 2026-12-08)
- D1 name **Berthline** (`com.berthline`) · D2 **JDK 21** · D3 data source: evaluated and picked in Task 2.4 (user has no preference) · D4 **Spring Boot 4.1.3** · D5 **Redis** (free, self-hosted in Docker; user: no paid services) · D6 **BCrypt** · D7 **60-day** reservation window · D8 Flyway, MapStruct, Spring Modulith, OpenPDF accepted.
- Local ports: Postgres container on **5433** (a native Postgres uses 5432), backend on **8081** (Steam uses 8080), Redis 6379.
- Oracle Java 8 uninstalled by user; `java` now resolves to Temurin 21.

## Status
| Phase | Task | Status |
|---|---|---|
| 0 | Architecture document | Done, approved with decisions above |
| 1 | 1.1 Toolchain, versions, repo files, `git init` | Done |
| 1 | 1.2 + 1.3 Backend skeleton + dev compose (merged: the skeleton can't boot without a DB) | **Built and verified 2026-12-08**: 4/4 tests pass; app starts on 8081, health UP (db + redis), Swagger 200, protected path 401. Committed and pushed (7af9327) |
| 1 | 1.4 Flyway baseline + Testcontainers | Done (delivered as part of 1.2) |
| 1 | 1.5 Shared kernel (errors, request id, logging, clock) | **Built and verified**: 13/13 tests; live 401 problem response + ECS log with requestId. Awaiting user test, not committed |
| 1 | 1.6 Auth (register, login, refresh, logout, /me, roles, rate limit, admin bootstrap) | **Built and verified**: 28/28 tests, live flow OK. Awaiting user test, not committed |
| 1 | 1.7 OpenAPI / Swagger with bearer auth | **Built and verified**: 29/29 tests; login + Authorize + /me checked in a browser. Not committed |
| 1 | 1.8 Frontend skeleton (React 19, TS 7, Vite 8, Tailwind 4, Router 8, TanStack Query, RHF + Zod; home, sign in, register, account) | **Built and verified**: 9/9 frontend tests, typecheck, lint, build; full browser flow + screenshots. Not committed |
| 2 | 2.1 Railway schema (V3 migration: data_source, import_job, station, train, route_version, route_stop) | **Built and verified**: 57/57 tests (28 schema-constraint tests). Not committed |
| 2 | 2.2 Admin stations and trains + audit log (V4 migration, `shared/audit`, `railway` module, `admin` module) | **Built and verified**: 74/74 tests (17 new); V3+V4 applied to the dev database. Not committed |
| 2 | 2.3 Timetables: draft, validate, publish, retire, copy (V5) | **Built and verified** |
| 2 | 2.4 Data source evaluation | **Done**: datameet/railways (CC0, 2016, pinned commit e0c538a1 + SHA-256); data.gov.in rejected (blocks automated access). See data/README.md |
| 2 | 2.5 Import pipeline (validate, then apply in one transaction) | **Built and verified**; full dataset imported into the dev DB: 8,958 stations, 4,441 trains with timetables |
| 2 | 2.6 Public search, station autocomplete, train details | **Built and verified**: 112/112 backend tests; real searches checked (NDLS-BPL, BCT-NDLS, HWH-NDLS, SBC-MAS) |
| 3 | 3.1-3.3 Travel classes, coach layouts (6 templates), compositions, seat quotas, RAC berths (V6) | **Built and verified** |
| 4 | 4.1 Train runs + daily generation (V7) | **Built and verified**: 117,608 runs in the dev DB |
| 4 | 4.2 seat_allocation + exclusion constraint, proved by DB-level tests (incl. 20-thread race) | **Built and verified** |
| 4 | 4.3-4.4 Availability, coach strip, seat map (public) + standard compositions | **Built and verified**: 166/166 tests; real queries ~170-290 ms |
| 5 | 5.1 Fare engine: rule sets, slabs, Tatkal, GST, child share; seeded simulated set (V8) | **Built and verified** |
| 5 | 5.2 Bookings, status machine, manual seat holds (V9) | **Built and verified** |
| 5 | 5.3 Automatic allocation (one coach, fewest bays, preferences, seniors on lower berths) | **Built and verified** |
| 5 | 5.4 Idempotency-Key on POST /bookings | **Built and verified** |
| 5 | 5.5 Booking history, detail, release hold | **Built and verified**: 201/201 tests; real bookings on the dev DB |
| 6 | 6.1 Hold expiry sweeper (every 15 s, SKIP LOCKED) + confirmation with revalidation (simulated endpoint) | **Built and verified** |
| 6 | 6.2 Concurrency suite: scenarios 1-5, 9, 10a/b (500-request rush, killed connection) | **Built and verified** |
| 6 | 6.3 Redis availability cache (per-run version) + after-commit events, Redis pub/sub, SSE stream | **Built and verified** |
| 6 | 6.4 RAC places and waiting list with gapless numbering, limit, current position (V10) | **Built and verified**: 226/226 tests; live check on the dev DB |
| 7 | 7.1 Tatkal policies (AC / NON_AC: opening day and time, max passengers, verified-only, active), admin edit + audit (V11) | **Built and verified** |
| 7 | 7.2 Tatkal booking: auto only, Tatkal seats only, own waiting list, no child concession, per-user rate limit | **Built and verified** |
| 7 | 7.3 Opening-rush test: 300 simultaneous requests, 24 Tatkal berths | **Built and verified**: 235/235 tests; real Tatkal booking on the dev DB |
| 8 | 8.1 Simulated payment gateway: sessions, chosen outcome (success / failure / pending / timeout), HMAC-signed async callbacks (duplicates, delays, lost) (V12) | **Built and verified** |
| 8 | 8.2 Payments: start payment (Idempotency-Key, hold extended once), signed callback endpoint, real confirmation path | **Built and verified** |
| 8 | 8.3 Reconciler (lost callbacks, abandoned checkouts) + automatic refund of money taken after the hold ran out | **Built and verified** |
| 8 | 8.4 Refund processing (idempotent per refund ref, retries, FAILED after 5) | **Built and verified**: 247/247 tests; live payment on the dev DB |
| 9 | 9.1 PNR: random 10-digit number on confirmation, public masked status `GET /api/v1/pnr/{pnr}` (V13) | **Built and verified** |
| 9 | 9.2 PDF ticket (OpenPDF), simulation notice on every page | **Built and verified** |
| 9 | 9.3 Cancellation (full / per passenger), simulated charges, refund via gateway, RAC/WL promotion, scenario 12 | **Built and verified** |
| 9 | 9.4 Notifications: in-app + simulated email log (never sent) | **Built and verified**: 274/274 tests. Also run live on the dev DB (V13 applied 2026-12-10): register, hold, pay via the gateway, PNR, PDF ticket, partial cancel, refund, notifications all worked |
| 10 | 10.1 Customer web app: search, results, booking with seat map, simulated checkout, booking history/detail, ticket download, cancellation, PNR status, notifications | **Built**: typecheck, lint, build clean; 16 frontend tests pass; full flow also exercised against the live API. Not checked visually in a browser yet |
| 10 | 10.2 Admin screens (stations, trains, routes, fleet, fares, Tatkal, audit) and reports | Not started (the admin API exists; no UI yet) |

Gotchas fixed in 1.2: JVM forced to UTC (`TimeZone.setDefault` in main + `-Duser.timezone=UTC` for surefire/spring-boot:run) because Windows JVM reports `Asia/Calcutta`, which PostgreSQL 18 rejects. Mockito runs as a `-javaagent`. Security 401/403 responses are written by `ProblemSecurityHandler`. Avoid PowerShell `Set-Content -Encoding utf8` for source files (it adds a BOM that breaks javac).

Files from 1.2/1.3: `backend/pom.xml`, `mvnw(.cmd)`, `.mvn/wrapper`, `BerthlineApplication`, `shared/config/SecurityConfig`, `application.yml`, `application-local.yml` (imports `../.env`), `db/migration/V1__extensions.sql`, tests `ApplicationContextTests`, `ModularityTests`, `TestcontainersConfiguration`. Also `infra/docker-compose.dev.yml`, `.env.example` (local `.env` generated with a random password, git-ignored).

Task 1.5 conventions: business failures throw `ApiException(ErrorCode, detail)`; each module declares its own `ErrorCode` enum. `shared` is an OPEN Modulith module and must not depend on business modules.
Repo: https://github.com/manaansh25/ticket-book (branch `main`). No attribution lines in commit messages. Commit only when the user asks.

Task 1.6 notes: user said **don't commit** (1.5 and 1.6 are uncommitted) and move on. JWT HS256 via `JWT_SECRET` in `.env`; access 15 min, refresh 7 days (HttpOnly cookie, rotated, reuse revokes the session). `sub` = user id, claim `role`. Tests get a dummy secret from `src/test/resources/config/application.yml`. Dev DB holds a throwaway account demo@example.com.
Deferred: audit_log rows for auth events (infrastructure arrives in 2.2); client IP behind nginx needs forwarded headers (Phase 12); cleanup job for expired refresh tokens.
Tooling: very long multi-file shell commands are rejected on Windows, so write files in batches.

Task 1.8 notes: frontend in `frontend/`, dev server 5173 proxies `/api` to 8081 (same-origin, so the refresh cookie works). Access token in memory only; session restored on load via `/auth/refresh`, which is single-flight and serialised across tabs with the Web Locks API (refresh tokens are single-use). Design tokens in `src/styles/index.css` (paper/ink neutrals, brand #0e5a4c, IBM Plex Sans/Mono self-hosted via @fontsource). UI primitives: `Button`/`buttonClass(variant, size)`, `TextField`, `Notice`. Forms: RHF + Zod schemas mirroring backend DTO rules; server field errors mapped with `applyServerErrors`.
Gotcha: writing files with `cat >` while Vite runs can cache a half-written module; restart `npm run dev` if HMR reports missing exports.

Task 2.1 notes: schema in `V3__railway_reference_data.sql`. Deviations from the first design, now reflected in ARCHITECTURE.md: separate `arrival_day`/`departure_day` per stop (halts can cross midnight); one stop per station per route; published route versions of a train cannot overlap in dates (DB exclusion constraint, not a service check). Cross-row rules still left to the service in 2.3: seq contiguous from 0, distance non-decreasing, first stop no arrival, last stop no departure. No JPA entities yet (added in 2.2 with the admin code). Docker Desktop must be running for tests; it does not auto-start after a reboot.

Task 2.2 notes: admin API under `/api/v1/admin/{stations,trains,audit-logs}`. Station code and train number are immutable after creation. Updates send the `version` they loaded (stale -> 409). Delete is refused with 409 when routes reference the row (deactivate instead). Audit: `shared/audit/AuditService.record(...)` is `Propagation.MANDATORY`, so an audit row commits or rolls back with its change; `audit_log` is append-only via DB triggers (also blocks TRUNCATE). Because of that, an app_user who has made audited changes can never be deleted (FK is RESTRICT): disable accounts instead. Admin controllers are `public` with class-level `@PreAuthorize("hasRole('ADMIN')")` (plus the URL rule); a test calls the controller directly to prove the method check works. To get an admin account locally, set ADMIN_EMAIL and ADMIN_PASSWORD (12+ chars) in `.env`, restart the backend. MapStruct is still not added (records and `from()` methods are enough so far).

Phase 2 notes (2.3 to 2.6, done in one go at the user's request; none committed):
- Timetables: `RouteAdminService` (draft -> published -> retired; to change a published one, copy it into a new draft). Cross-stop rules in `RouteRules` (listed as `issues` on drafts, enforced on publish). The train row is locked while numbering versions. V5 adds route_version.source_id, distances_estimated, running_days_assumed, and import kind FULL.
- Data: datameet/railways only. Interpretations checked against the data: `day` = arrival day; rows with arrival == departure are pass-through points (used for distance estimation, then dropped); untimed intermediate rows dropped; per-stop distances estimated (straight-line, scaled to the published total; within ~1-2% of real for 12951 and SBC-MAS); running days assumed daily. Both flags are stored, returned by the API, and must be shown in the UI (Phase 10).
- Import: `data\fetch-datameet.ps1` downloads and verifies the files into data/raw/datameet (git-ignored). `POST /api/v1/admin/imports/datameet` (dry run), then `POST /api/v1/admin/imports/{id}/apply` (one transaction, job row locked). Re-runs update rows owned by the source, never admin-owned rows, and never touch trains that already have timetables.
- Search lives in the railway module for now (`PublicRailwayController`, public GETs: /api/v1/stations, /api/v1/search/trains, /api/v1/trains/{number}). Journey date is the date at the boarding station; train start date = journey date - departure_day. Up to 60 days ahead (`berthline.search.max-days-ahead`). Availability is added in Phase 4.
- Local admin: ADMIN_EMAIL=admin@berthline.local with a random ADMIN_PASSWORD in `.env` (git-ignored).
- Gotcha: Spring binds a `Path` config property like a resource location and rejects "../", so bind it as a String.

Phase 3-4 notes (done in one go at the user's request; not committed):
- Fleet module: `TravelClass` enum serialised by code ("3A"); layouts DRAFT -> ACTIVE (frozen) -> RETIRED; compositions DRAFT -> PUBLISHED (frozen) -> RETIRED. DB enforces: coach class = layout class; seat comes from its coach's layout and composition; RAC berth only on side lowers and only in General quota; no overlapping published compositions. Composition seats are written with set-based SQL (`CompositionSeatStore`).
- Standard compositions (`POST /api/v1/admin/compositions/standard`): simulated rakes per category (Rajdhani H1+A1-3+B1-8; Duronto A1-2+B1-6+S1-4; Shatabdi E1+C1-8; others A1+B1-4+S1-8; passenger trains skipped). Tatkal = first third of the last coach of a class with 2+ coaches; RAC = side lowers of the first SL/3A/2A coach. Dev DB: 1,928 trains, 1.73M seats.
- Inventory module: `train_run` (frozen route + composition per origin date; DB keys force both to be the train's own), generated daily 02:00 IST for 4 days back to 60 days ahead (`berthline.inventory.*`). `seat_allocation` carries composition_id, quota and rac_berth so composite FKs prove the seat belongs to the run and matches its quota/RAC flag; the exclusion constraint covers (run, seat, slot, [from_seq, to_seq)) for HELD+CONFIRMED. booking_id / booking_passenger_id FKs come with Phase 5. `run_class_quota` rows are created lazily (Phase 5/6).
- Inventory reads railway/fleet tables directly in SQL (documented exception in inventory/package-info.java). Expired holds count as free immediately (`clock_timestamp()`), before any clean-up job.
- Public endpoints: GET /api/v1/availability?train&from&to&date&quota, /api/v1/runs/{id}/coaches, /api/v1/runs/{id}/coaches/{code}/seat-map. Class status AVAILABLE -> RAC -> WAITLIST.
- `berthline.scheduling.enabled=false` in tests.

Phase 5 notes (not committed):
- Fare module: `FareApi` (base package) -> `FareCalculator` (pure). Seeded rule set "Simulated fares 2026" (illustrative, NOT IRCTC). One ACTIVE set per date (DB exclusion constraint). Admin: read-only list/get + `/preview`; editing rule sets is Phase 10. Superfast charge for SUPERFAST, RAJDHANI, SHATABDI, DURONTO.
- Inventory now exposes `InventoryApi` (journey, seatsByLabel, freeSeats, lockClassQuota, hold, release, occupied, databaseNow) and `SeatConflictException` (from SQLSTATE 23P01). Only inventory writes seat_allocation. Holds are inserted in seat-id order in one statement; stale expired holds on the same seats are expired first (lazy reclaim).
- V9: booking (public_ref UUID, journey snapshot, fare_breakdown jsonb), booking_passenger (age 5-125; under-5 not booked), booking_status_history, idempotency_record. seat_allocation gets FKs to booking (id, run_id, from_seq, to_seq) and booking_passenger (id, booking_id), plus a partial unique index: one active allocation per passenger.
- Reservation module: `BookingFacade` owns transactions: idempotency claim + booking in one transaction; AUTO retries up to 3x on SeatConflict; deadlock retried once; manual conflicts report the taken seats after rollback. `BookingService` (MANDATORY tx) validates window (opens_at <= DB now < departure), quota (GENERAL only until Phase 7), seats; holds for `berthline.booking.hold-duration` (5 min). Status changes go through `BookingStatus.canMoveTo`. Release = LOCKED -> EXPIRED (reason RELEASED_BY_USER).
- AutoAllocator ranking: one coach > fewest bays > preference matches > tightest bay > coach order. (Preference moved above tightness after a real Rajdhani booking showed a side-lower request losing to a tighter bay.)
- Not yet: RAC/WL when seats run out (6.4: currently 409 NOT_ENOUGH_SEATS), sweeper (6.1), payment/confirm (6.1 stub, Phase 8), Tatkal (7).
- Hibernate: char(n) columns need `@JdbcTypeCode(SqlTypes.CHAR)` to pass schema validation.

Phase 6 notes (not committed):
- Confirmation: `BookingService.confirm(booking, reason, actor)` locks the booking, moves LOCKED -> PAYMENT_PENDING, then confirms allocations with one conditional UPDATE (HELD and expires_at > clock_timestamp()). If fewer rows than seated passengers, the booking EXPIRES instead (that commits; the caller gets 409 HOLD_EXPIRED). Bug found by test and fixed: expiring an unconfirmed booking must also end CONFIRMED rows created by that failed attempt (AllocationStore.endHolds covers HELD and CONFIRMED).
- `POST /api/v1/bookings/{ref}/confirm-without-payment` exists only when `berthline.booking.simulated-confirmation=true` (local profile and tests); otherwise 404. Replaced by payments in Phase 8.
- Sweeper: `HoldExpiryService` (fixed delay `berthline.booking.sweep-interval`, PT15S) locks lapsed bookings with FOR UPDATE SKIP LOCKED in batches of 200.
- RAC/WL: auto allocation gives CNF while seats last (passenger order), then RAC places (slots on RAC berths, half-used first), then WL numbers from run_class_quota (locked row: no duplicates or gaps), up to `berthline.booking.waitlist-limit` (100). `confirmedOnly` refuses anything less than all CNF. booking_passenger has booked_status, rac_no, wl_no; waitlist_entry holds the queue; current position = rank among WAITING. Promotion on cancellation is Phase 9.
- Redis: `AvailabilityCache` (15 s TTL, key includes the run's version; `runver:{runId}` incremented after commit). `SeatChangeRelay` (@TransactionalEventListener AFTER_COMMIT) bumps the version and publishes on `seats:{runId}`; every instance relays to its SSE listeners (`GET /api/v1/runs/{id}/events`, public, events "subscribed" and "seats-changed", no seat data). Redis down: no cache, local broadcast only.
- Measured in-process (MockMvc, Testcontainers): 500 simultaneous requests on one 72-berth coach in ~4.5 s; 63 CNF + 18 RAC + 100 WL, 0 overlaps. Proper load testing with k6 is Phase 11.
- Dev DB: demo user has one confirmed Shatabdi 12002 booking (C5-11) from the live check; cancellation arrives in Phase 9.

Phase 7 notes (not committed):
- Tatkal module: `TatkalApi` (policyFor, opensAt). Opening = (origin date - opens_days_before) at opens_at_time India time; seeded AC D-1 10:00, NON_AC D-1 11:00, max 4 (simulation settings). Public GET /api/v1/tatkal/policies; admin PUT /api/v1/admin/tatkal-policies/{AC|NON_AC} with version.
- Booking: TATKAL replaces the general opening check with the Tatkal one (409 TATKAL_NOT_OPEN with opensAt); MANUAL -> 400 TATKAL_AUTO_ONLY; verified-only uses the new auth `AccountApi.isTatkalVerified`. Tatkal seats have no RAC berths, so a full Tatkal quota goes straight to its own waiting list.
- Fare: no child concession in Tatkal (FareCalculator).
- New check for both quotas: a class/quota with no seats on the train is refused (422 CLASS_NOT_ON_TRAIN) instead of being waitlisted (pre-existing bug).
- Rate limit: shared `RateLimiter` (Redis, fails open); Tatkal attempts per user per minute = `berthline.booking.tatkal-attempts-per-minute` (10), checked before any transaction.
- Opening rush (in-process): 300 requests in ~4.5 s -> 24 confirmed, WL 1-100 without gaps, 176 refused, no general seat touched, 0 overlaps.

Phase 8 notes (not committed):
- simgateway module (SIMULATED, stands in for another company's system): `SimGatewayApi` (createSession, status, refund) runs in its own transactions (REQUIRES_NEW); checkout `GET/POST /api/v1/sim-gateway/sessions/{id}[/outcome]` (public, the random session id is the key). Callbacks are sent after the gateway commits, over HTTP, signed HMAC-SHA256 over "timestamp.body" (`X-Gateway-Timestamp`, `X-Gateway-Signature`); `copies` 1-5, `delayMs`, `deliverCallback=false` simulate duplicates, delays and loss. Refunds are idempotent per merchant refund ref.
- payment module: POST /api/v1/bookings/{ref}/payments (Idempotency-Key; LOCKED -> PAYMENT_PENDING, hold extended once to now + 3 min; an open payment is reused). GET same path = payments + refunds. POST /api/v1/payments/callback: signature + 5-minute freshness checked before parsing (else 401); event id stored once (duplicate = no-op); lock order booking then payment.
- SUCCESS confirms through `ReservationApi.confirmPaid` (revalidates holds); if the booking can no longer be confirmed, the money is refunded (one PAYMENT_AFTER_EXPIRY refund per payment, unique index), paid out right after commit and by a 1-minute job. FAILED -> PAYMENT_FAILED, seats released. Reconciler (every 30 s) asks the gateway about open payments with no news for 1 min; TIMED_OUT -> booking EXPIRED.
- One payment confirms a booking at most (`payment.confirmed_booking` partial unique index).
- Config: `GATEWAY_SECRET` in .env (added, random) and .env.example; `berthline.payment.*`, `berthline.gateway.*`. Local profile now has `simulated-confirmation: false` (pay through the gateway); tests keep it on.
- Gotcha fixed: `spring.profiles.default: local` made the tests load application-local.yml (and .env). Tests now run with their own `test` profile.
- Live check (dev DB at V12): 12002 NDLS-BPL CC booked, paid, 3 duplicate callbacks -> 1 event, CONFIRMED; a failed payment -> PAYMENT_FAILED; forged callback -> 401.

Phase 9 notes (not committed):
- V13: `booking.pnr` format + required once confirmed (old confirmed rows get one); `cancellation`, `cancellation_passenger` (a passenger is cancelled once), `refund.cancellation_id` (one refund per cancellation), `notification`, `email_log`; `seat_allocation.status` gains PROMOTED. **Applying V13 to the dev DB while an older backend build runs makes that build fail to confirm bookings (no PNR), so restart the backend after pulling.**
- PNR: `PnrGenerator` draws random numbers until unused (unique constraint is the final guard). Public status masks names ("A*** R***"), shows booking status like `CNF/S1/4/LB`, `RAC/1`, `WL/3` and the current status; rate limited per client address (`berthline.pnr.enquiries-per-minute`); unknown, malformed and unconfirmed PNRs are all 404.
- Ticket: OpenPDF **3.0.7** (4.0.0 is compiled for Java 25, we run 21). Built-in Latin fonts only, so non-Latin names would not render (known limitation); "Rs." is used for the rupee sign.
- Cancellation: `POST /api/v1/bookings/{ref}/cancellations` (Idempotency-Key; body `{"passengers":[1,2]}` or empty = everyone left). Lock order: class/quota row, booking, allocations. Charges are `CancellationPolicy` (pure, simulated, `berthline.cancellation.*`): RAC/WL lose a clerkage fee; confirmed Tatkal gets nothing; confirmed: flat charge by class (48 h+), 25% (12-48 h), 50% (under 12 h), nothing under 4 h; never above the fare. Refund is queued in the same transaction (`CancellationRefunds`) and paid after commit by `RefundService`. After departure: 409 TRAIN_DEPARTED.
- Promotion (`PromotionService`): runs under the class/quota lock inside a cancellation, and after expiry, release or failed payment (after commit, own transaction). RAC passengers first, then the waiting list by number; a passenger moves only if a place is free for their whole journey, and one who cannot move does not block a later shorter journey. Only passengers of paid bookings move. The WL number given is never changed.
- Notifications: `NotificationListener` writes in the transaction that raised the event (`BookingConfirmed`, `BookingCancelled`, `PassengerPromoted`, `RefundProcessed`); `/api/v1/notifications` (list, unread-count, read, read-all). Emails are only rows in `email_log`.
- Bug found while testing: Spring Modulith's Moments auto-configuration silently turned on `@Scheduled` jobs in tests (and bypassed `berthline.scheduling.enabled`); it is excluded in application.yml.

Phase 10 notes (not committed):
- Routes: `/` search, `/trains` results (class tiles with live availability), `/book` (passengers, auto or seat-map choice, RAC/WL notices), `/bookings` and `/bookings/:ref` (hold countdown, pay, release, PDF download, per-passenger cancellation, charges and refunds), `/pay/:sessionId` (simulated bank: success, decline, pending, timeout, duplicate callbacks), `/pnr`, `/notifications` (header shows unread count).
- State-changing calls send an `Idempotency-Key`; the booking form reuses the key only while the request body is unchanged.
- The ticket download goes through `fetch` with the bearer token (a plain link cannot carry it).
- The results page shows the "est." and "assumed" flags for estimated distances and assumed running days, as required in Task 2.4.
- Seat map listens to the run's SSE stream (`seats-changed`) and reloads.
- Tests must be run from PowerShell: under Git Bash, vitest fails with "failed to find the current suite" (path case on Windows).
- Dev DB now holds one live-check user (live*@example.com) with one partly cancelled booking.

