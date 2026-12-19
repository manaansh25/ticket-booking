# Berthline: Railway Reservation Simulation System — Technical Architecture

> Status: **Draft v1 — awaiting review** (2026-12-08)
> Working product name: **Berthline** (placeholder; see Decision D1). The product must not use Indian Railways / IRCTC names, logos or branding as its own identity.

This is a simulation. Train, station and schedule reference data may come from public datasets, and each record shows its source and date. Inventory, fares, quotas, RAC/WL, payments and tickets are all simulated. None of them are real Indian Railways reservations.

---

## 0. Contents

1. High-level system architecture
2. Technology stack and versions
3. Backend module breakdown
4. Frontend architecture and design direction
5. Database design (entities and relationships)
6. Journey-segment inventory design
7. Concurrency-control strategy
8. Seat-hold (temporary lock) lifecycle
9. Booking state machine
10. General vs Tatkal inventory
11. RAC / Waiting List simulation
12. Fare, payment, cancellation and refunds
13. API endpoint plan
14. Security architecture
15. Observability, audit and recovery
16. Testing strategy
17. Implementation roadmap and task dependencies
18. Git repository structure
19. Risks and mitigations
20. Decisions that need your input

---

## 1. High-Level System Architecture

```
                    ┌──────────────────────────────────────────────┐
  Browser           │  React + TS + Tailwind SPA (Vite build)       │
  (user / admin)    │  served by nginx container                    │
                    └───────────────┬──────────────────────────────┘
                                    │ HTTPS  /api/v1/**  (JSON, JWT)
                                    │ SSE    /api/v1/runs/{id}/events
                    ┌───────────────▼──────────────────────────────┐
                    │  Spring Boot modular monolith (1 deployable)  │
                    │                                              │
                    │  auth · railway · fleet · inventory · search │
                    │  reservation · tatkal · fare · payment        │
                    │  cancellation · ticketing · notification      │
                    │  admin · simgateway · shared                  │
                    └──────┬──────────────────────┬────────────────┘
                           │ JDBC (HikariCP)      │ Lettuce
                ┌──────────▼─────────┐   ┌────────▼─────────────┐
                │ PostgreSQL         │   │ Redis                 │
                │ SOURCE OF TRUTH    │   │ cache · pub/sub fanout│
                │ constraints, txns  │   │ rate limiting         │
                └────────────────────┘   └───────────────────────┘
```

**Principles**

- **PostgreSQL is the only authority** for whether a seat is free. Every guarantee against double booking is enforced *inside the database* by a constraint, so it holds whatever the application, Redis or the frontend do.
- **Redis is used only where losing it costs speed, not correctness.** With Redis down, the system is slower and live updates degrade to polling, but no booking is ever wrong.
- **One deployable, strict module boundaries.** Modules talk through public service interfaces and domain events, never through each other's repositories. Boundaries are checked by a test (Spring Modulith `verify()`).
- **The simulated payment gateway is a separate module that pretends to be external.** It is only reachable over HTTP-style calls and callbacks, so the reservation code is written exactly as it would be for a real gateway (async callbacks, duplicates, timeouts).

---

## 2. Technology Stack and Versions

**Verified 2026-12-08** against Maven Central, the npm registry and endoflife.date:

| Component | Latest available | **Pinned for project** | Reason |
|---|---|---|---|
| JDK | Temurin 21.0.13.1 (installed) | **21.0.13 LTS** | |
| Spring Boot | 4.2.0 (new), 4.1.3 | **4.1.3** | Mature patch line. Upgrade to 4.2.x once its ecosystem catches up |
| Spring Modulith | 2.2.0, 2.1.3 | **2.1.3** | Matches Boot 4.1 |
| springdoc-openapi | 3.2.1 | **3.x confirmed at first build** (Task 1.2) | |
| Testcontainers | 2.0.5 | **2.0.5** | |
| Flyway | 13.13.0 (Boot-managed version used) | Boot-managed | |
| MapStruct | 1.6.3 (1.7 is beta) | **1.6.3** | No betas |
| OpenPDF | 4.0.0 | **3.0.7** (chosen in Task 9.2: 4.0.0 needs Java 25) | |
| JWT | Spring Security OAuth2 Resource Server (Nimbus, Boot-managed) | Boot-managed | No separate jjwt dependency needed |
| Maven | 3.10.2 (4.0 is RC) | **3.9.x/3.10.x via wrapper** | |
| PostgreSQL | 19.0 (3 weeks old), 18.7 | **18** | Avoid a .0 major |
| Redis | 8.12.1 | **8.12** | |
| k6 | 2.4.0 (installed) | **2.4.0** | |
| React / Vite / Tailwind | 19.3.1 / 8.4.2 / 4.3.5 | same | |
| TypeScript | 7.0.2 (new native compiler) | **Decided in Task 1.8** after checking Vite/ESLint compatibility, 5.9 fallback | |
| TanStack Query / React Router / RHF / Zod / Vitest | 5.108 / 8.5 / 7.93 / 4.6 / 5.1 | same | |

The table below is the original target list. Where the two disagree, the pins above win.

| Area | Choice | Target line | Notes |
|---|---|---|---|
| JDK | Eclipse Temurin | **21 LTS** | You have Java 8 installed; JDK 21 must be installed (Task 1.1). Java 25 LTS is a viable alternative (D2). |
| Framework | Spring Boot | 4.0.x (fall back to latest 3.5.x if any required library lacks Boot 4 support) | Brings Spring Framework 7, Spring Security 7, Hibernate 7 |
| Build | Maven via **Maven Wrapper** (`mvnw.cmd`) | 3.9.x | No global Maven install needed |
| DB | PostgreSQL | 17 | Needs the `btree_gist` extension (ships with Postgres) |
| Migrations | **Flyway** | 11.x | *Additional tech.* Versioned, reviewable SQL schema. Required because constraints are hand-written SQL that Hibernate cannot generate. |
| Cache | Redis | 7.4 / 8.x | See D5 on Redis licensing vs Valkey |
| Mapping | **MapStruct** | 1.6.x | *Additional tech.* Compile-time DTO mappers, no reflection. |
| Module checks / events | **Spring Modulith** | matching Boot line | *Additional tech.* Verifies module boundaries in a test and provides a transactional event-publication registry (outbox). Replaces a hand-written outbox. |
| API docs | springdoc-openapi | line matching Boot | Swagger UI at `/swagger-ui.html` |
| PDF | **OpenPDF** | 2.x | *Additional tech.* LGPL/MPL licensed. iText 7 avoided because of AGPL. |
| Tests | JUnit 5, Mockito, AssertJ, Testcontainers | Testcontainers 1.21+/2.x | Requires Docker Desktop (installed) |
| Load | k6 | 1.x | Installed via winget or run from Docker |
| Frontend | React 19, TypeScript 5.x, Vite, Tailwind CSS 4 | current stable | |
| Frontend libs | React Router, TanStack Query, React Hook Form + Zod | current stable | *Additional tech*, justified in §4 |
| Containers | Docker, Docker Compose v2 | installed (29.3.1) | |

Deliberately **not used**: Lombok (Java records cover DTOs, explicit code is easier to read), Kafka/RabbitMQ (no need inside a monolith), Redisson/Redlock (Redis is not the lock authority), Kubernetes.

---

## 3. Backend Module Breakdown

Root package `com.berthline`. Each module is a top-level package and follows the same internal layout:

```
com.berthline.<module>
 ├── api/            REST controllers + request/response DTOs (records)
 ├── application/    services (use cases, transactions live here)
 ├── domain/         JPA entities, enums, domain rules, domain events
 ├── infrastructure/ repositories, native queries, Redis adapters
 └── <Module>Api.java  public interface other modules may call (optional)
```

Only `api` DTOs, `*Api` interfaces and events are visible to other modules. Spring Modulith's `ApplicationModules.of(...).verify()` fails the build on violations.

| Module | Responsibility | Key collaborators |
|---|---|---|
| `shared` | Error model (RFC 9457 `ProblemDetail`), global exception handler, clock, ID/PNR utilities, pagination, base audit fields, idempotency filter/store | all |
| `auth` | Registration, login, JWT issue/validation, refresh-token rotation, password hashing, roles, `/me` profile | `shared` |
| `railway` | Stations, trains, route versions, route stops, running days, data sources, **import pipeline** with validation and reports | `admin` |
| `fleet` | Travel classes, coach layout templates, layout seats, train compositions, composition seats, quota assignment per seat | `railway` |
| `inventory` | Train runs (date-specific instances), run class/quota control rows, **seat_allocation** (the segment inventory), availability and seat-map queries, run generation job | `railway`, `fleet` |
| `search` | Train search by from/to/date, filters, class-wise availability (cached) | `railway`, `inventory` |
| `reservation` | Booking aggregate, passengers, **manual and auto allocation strategies**, hold creation/release/confirmation, hold-expiry sweeper, booking history | `inventory`, `fare`, `tatkal` |
| `tatkal` | Tatkal policy, opening-window checks, eligibility rules, Tatkal-specific validation (auto only, max passengers) | `reservation` uses it |
| `waitlist` (inside `reservation`) | RAC/WL numbering, promotion on cancellation | `inventory` |
| `fare` | Fare rule sets, distance slabs, class rates, surcharges, Tatkal charges, GST, cancellation charge rules; produces an immutable `FareQuote` | `railway` |
| `payment` | Payment records, initiation, callback handling (idempotent), status reconciliation, refund execution | `simgateway`, `reservation` (via events) |
| `simgateway` | Simulated external gateway: checkout sessions, scenario selection (success/fail/pending/timeout), signed callbacks (optionally duplicated/delayed), status query API | standalone |
| `cancellation` | Full/partial cancellation, refund calculation, inventory release, history | `reservation`, `fare`, `payment` |
| `ticketing` | PNR generation, PNR enquiry, PDF ticket rendering (with simulation disclaimer) | `reservation` |
| `notification` | In-app notifications and simulated email (logged), consuming domain events | events |
| `admin` | Admin endpoints that orchestrate other modules, audit log, reports/analytics, user management | most modules |

**Cross-cutting rules**

- Transactions are opened only in `application` services (`@Transactional`), never in controllers or repositories.
- Controllers stay thin: validate (Bean Validation), map, delegate.
- Money is `BigDecimal` in Java and `numeric(12,2)` in SQL. Never `double`.
- Time is `Instant`/`timestamptz` for events, `LocalDate` for journey dates and `LocalTime` + a day counter (`arrival_day`, `departure_day`) for timetables. Expiry comparisons use **database time** (`clock_timestamp()`) so that clocks on different app instances cannot disagree.
- An injectable `java.time.Clock` keeps time-dependent rules (Tatkal windows, cancellation charges) testable.

---

## 4. Frontend Architecture and Design Direction

### 4.1 Structure (feature-based)

```
frontend/src
 ├── app/            router, providers (QueryClient, Auth), layouts, error boundary
 ├── features/
 │    ├── auth/        login, register, profile
 │    ├── search/      search form, results list, filters, class availability
 │    ├── seatmap/     coach strip, coach layout renderer, seat, legend, SSE hook
 │    ├── booking/     passenger form, review, hold timer, checkout, confirmation
 │    ├── payment/     simulated gateway page
 │    ├── bookings/    history, booking detail, cancellation, refunds
 │    ├── pnr/         PNR enquiry
 │    └── admin/       stations, trains, routes, layouts, compositions, fares,
 │                     tatkal, bookings, users, reports, audit, imports
 ├── components/ui/  design-system primitives (Button, Input, Select, Table,
 │                    Dialog, Tabs, Badge, Toast, EmptyState, Skeleton)
 ├── lib/            api client (fetch wrapper, error mapping), auth token store,
 │                    formatters (₹, dates, durations), zod schemas
 └── styles/         Tailwind theme tokens
```

Each feature owns its `api.ts` (TanStack Query hooks), `components/`, `pages/` and `types.ts`. Features do not import from each other's internals. Shared code is promoted to `components/ui` or `lib`.

**Why the extra libraries:** React Router for routing. TanStack Query for server-state caching, refetch and invalidation; seat maps and availability need correct invalidation, which hand-written `useEffect` fetching gets wrong. React Hook Form + Zod for the multi-passenger forms, with validation rules that mirror the backend. No global state library: server state lives in TanStack Query and the little client state left (auth, selected seats) lives in context or local state.

### 4.2 Design direction (to be refined in Phase 10)

- **Reference point:** functional transport and booking products (airline seat pickers, European rail operators' journey planners), not SaaS dashboards. The content is the design: times, stations, durations, seat states.
- **Typography:** IBM Plex Sans for UI and IBM Plex Mono for train numbers, PNRs, times and seat numbers (tabular figures keep times aligned in result lists). Clear size scale, few weights.
- **Colour:** neutral warm-grey surfaces, near-black ink text and one deep, restrained primary (dark teal/green, to be decided with a contrast check). Seat states use a fixed semantic set: available, selected, held-by-others, booked. Colour is always paired with a **shape or pattern** (outline / filled / hatched / crossed) for colour-blind users and in print.
- **No** gradients, glass, glow, decorative blobs or card-wrapping of everything. Search results are a dense, scannable list, not cards. Small border radii (2–6 px), hairline borders, shadows only on overlays.
- **The seat map is the signature component.** It renders each coach as a horizontal schematic that follows its layout grid (bays, side berths, aisle, doors and toilets marked). The coach strip shows the whole rake with availability per coach. It is keyboard navigable (arrow keys, roving tabindex) and each seat has an accessible name such as "B1 seat 25, side lower, available".
- Breakpoints: on mobile the coach rotates to a vertical layout instead of shrinking.

---

## 5. Database Design

All tables have `id bigint generated always as identity` (unless noted), `created_at timestamptz`, `updated_at timestamptz`. Mutable aggregates also have `version int` for optimistic locking.

### 5.1 Entity-relationship overview

```
app_user 1─* refresh_token
app_user 1─* booking

station 1─* route_stop *─1 route_version *─1 train
train 1─* composition 1─* composition_coach *─1 coach_layout 1─* layout_seat
composition_coach 1─* composition_seat *─1 layout_seat
travel_class 1─* coach_layout

train_run *─1 train, *─1 route_version (frozen), *─1 composition (frozen)
train_run 1─* run_class_quota          (control row per class+quota)
train_run 1─* seat_allocation *─1 composition_seat
seat_allocation *─1 booking_passenger

booking 1─* booking_passenger
booking 1─* payment 1─* payment_callback_event
booking 1─* cancellation 1─* refund
booking 1─* booking_status_history
booking_passenger 0..1─1 waitlist_entry

fare_rule_set 1─* fare_class_rate, fare_distance_slab, tatkal_fare_rule, cancellation_rule
tatkal_policy
data_source 1─* import_job
idempotency_record · audit_log · notification · event_publication (Modulith)
```

### 5.2 Tables

**Identity**

| Table | Key columns | Constraints / notes |
|---|---|---|
| `app_user` | email, password_hash, full_name, phone, role (`USER`/`ADMIN`), status (`ACTIVE`/`LOCKED`/`DISABLED`), tatkal_verified bool | unique index on `lower(email)` |
| `refresh_token` | user_id, token_hash, family_id, expires_at, revoked_at, replaced_by_id | unique(token_hash). Reuse of a revoked token revokes its whole family |

**Railway reference data**

| Table | Key columns | Constraints / notes |
|---|---|---|
| `data_source` | name, url, license, retrieved_at, notes | Provenance for every imported row |
| `import_job` | source_id, kind, status, started_at, finished_at, stats jsonb, errors jsonb | Validation report per import |
| `station` | code varchar(8), name, state, latitude, longitude, source_id | unique(code) |
| `train` | number varchar(5), name, category (e.g. `SUPERFAST`, `MAIL_EXPRESS`, `RAJDHANI`), active, source_id | unique(number) |
| `route_version` | train_id, version_no, status (`DRAFT`/`PUBLISHED`/`RETIRED`), running_days smallint bitmask (Mon=1…Sun=64, relative to **origin** departure), effective_from, effective_to | unique(train_id, version_no). Published versions of one train cannot overlap in date: enforced by the database (`route_version_published_no_overlap` exclusion constraint) |
| `route_stop` | route_version_id, seq smallint, station_id, arrival_time time null, arrival_day smallint null, departure_time time null, departure_day smallint null, distance_km int, boarding_allowed, deboarding_allowed | unique(route_version_id, seq). check(seq >= 0). Arrival and departure have separate days because a halt can cross midnight. unique(route_version_id, station_id): a station appears once per route (circular routes are not modelled). First stop has no arrival and last has no departure (checked in the service). Departure cannot precede arrival (CHECK). Distance is non-decreasing (validated) |

**Fleet**

| Table | Key columns | Constraints / notes |
|---|---|---|
| `travel_class` | code PK (`SL`,`3A`,`2A`,`1A`,`CC`,`EC`), name, is_ac, coach_prefix (`S`,`B`,`A`,`H`,`C`,`E`), sort_order | seed data |
| `coach_layout` | code (e.g. `SL-72-STD`), travel_class, name, grid_rows, grid_cols, status (`DRAFT`/`ACTIVE`/`RETIRED`) | unique(code). Immutable once used by a composition in use (new version instead) |
| `layout_seat` | layout_id, seat_no smallint, berth_type (`LB`,`MB`,`UB`,`SL`,`SU`,`WS`,`MS`,`AS`, `CABIN_LB`/`CABIN_UB` for 1A), bay_no, cabin_code, grid_row, grid_col, rac_capable bool | unique(layout_id, seat_no), unique(layout_id, grid_row, grid_col) |
| `composition` | train_id, version_no, status, effective_from | unique(train_id, version_no) |
| `composition_coach` | composition_id, coach_code (`B1`), travel_class, layout_id, position smallint | unique(composition_id, coach_code), unique(composition_id, position). Class must equal layout class |
| `composition_seat` | composition_coach_id, layout_seat_id, seat_no, quota (`GENERAL`/`TATKAL`), rac_berth bool | unique(composition_coach_id, seat_no). **This row is the physical seat identity used by inventory** |

Layout templates are **independently configured simulations** (for example a 72-berth sleeper in bays of 8, a 48-berth 2A in bays of 6, a 78-seat 3+2 chair car). They are not claimed to match any specific real coach.

**Inventory**

| Table | Key columns | Constraints / notes |
|---|---|---|
| `train_run` | train_id, origin_date date, route_version_id, composition_id, status (`SCHEDULED`/`CHARTED`/`CANCELLED`/`DEPARTED`), booking_opens_at | unique(train_id, origin_date). Route and composition are **frozen** per run |
| `run_class_quota` | run_id, travel_class, quota, wl_next_no int, rac_next_no int, opens_at timestamptz, closes_at timestamptz | PK(run_id, travel_class, quota). The **serialization row** for auto-allocation and WL numbering (§7) |
| `seat_allocation` | run_id, composition_seat_id, slot smallint (1, or 1–2 for RAC berths), from_seq, to_seq, booking_id, booking_passenger_id, quota, kind (`CNF`/`RAC`), status (`HELD`/`CONFIRMED`/`RELEASED`/`EXPIRED`/`CANCELLED`), expires_at | see §6 for the exclusion constraint |

**Reservation, payment, cancellation**

| Table | Key columns | Constraints / notes |
|---|---|---|
| `booking` | public_ref uuid, pnr char(10) null, user_id, run_id, from_seq, to_seq, boarding_station_id, destination_station_id, journey_date, travel_class, quota, allocation_mode (`MANUAL`/`AUTO`), status, hold_expires_at, fare_total, fare_breakdown jsonb, confirmed_at, cancelled_at, version | unique(pnr), unique(public_ref). check(from_seq < to_seq). Index (user_id, created_at desc), (status, hold_expires_at) |
| `booking_passenger` | booking_id, ordinal, name, age, gender, berth_preference, status (`CNF`/`RAC`/`WL`/`CAN`), current_allocation_id, wl_no, rac_no, coach_code, seat_no (denormalised for tickets) | unique(booking_id, ordinal). check(age between 0 and 125) |
| `waitlist_entry` | run_id, travel_class, quota, from_seq, to_seq, booking_passenger_id, wl_no, status (`WAITING`/`PROMOTED_RAC`/`PROMOTED_CNF`/`CANCELLED`) | unique(run_id, travel_class, quota, wl_no) |
| `booking_status_history` | booking_id, from_status, to_status, reason, actor, at | append-only |
| `payment` | booking_id, amount, currency, status (`INITIATED`/`PENDING`/`SUCCESS`/`FAILED`/`TIMED_OUT`/`REFUND_PENDING`/`REFUNDED`), gateway_session_id, gateway_txn_ref, version | unique(gateway_session_id). **Partial unique: one `SUCCESS` payment per booking** |
| `payment_callback_event` | gateway_event_id, gateway_session_id, payload jsonb, signature_valid, outcome, received_at | unique(gateway_event_id). Duplicates are recorded and ignored |
| `cancellation` | booking_id, requested_by, cancelled_at, charges, refund_amount, reason | |
| `cancellation_passenger` | cancellation_id, booking_passenger_id | unique(booking_passenger_id): a passenger can be cancelled only once |
| `refund` | booking_id, payment_id, cancellation_id null, amount, status (`PENDING`/`PROCESSED`/`FAILED`), reason (`CANCELLATION`/`PAYMENT_AFTER_EXPIRY`/`DUPLICATE_PAYMENT`), gateway_refund_ref | |

**Fare and Tatkal configuration**

| Table | Key columns |
|---|---|
| `fare_rule_set` | name, status, effective_from, effective_to |
| `fare_class_rate` | rule_set_id, travel_class, min_chargeable_km, reservation_charge, superfast_charge, gst_pct |
| `fare_distance_slab` | rule_set_id, travel_class, from_km, to_km, rate_per_km (tapering slabs) |
| `tatkal_fare_rule` | rule_set_id, travel_class, pct_of_base, min_charge, max_charge, min_distance_km |
| `cancellation_rule` | rule_set_id, travel_class, quota, hours_before_from, hours_before_to, flat_charge, pct_of_fare, refundable bool |
| `tatkal_policy` | class_group (`AC`/`NON_AC`), opens_days_before, opens_at_time, closes_at (relative), max_passengers_per_booking, refund_on_confirmed_cancel bool, requires_verified_user bool, active |

**Cross-cutting**

| Table | Purpose |
|---|---|
| `idempotency_record` | (user_id, operation, idem_key) unique; request_hash, state, response_status, response_body jsonb, expires_at |
| `audit_log` | actor_id, action, entity_type, entity_id, before jsonb, after jsonb, ip, at. Append-only (no UPDATE/DELETE grant for the app role in Phase 12) |
| `notification` | user_id, type, title, body, read_at |
| `event_publication` | Spring Modulith outbox (managed by the library) |

---

## 6. Journey-Segment Inventory Design

### 6.1 Model

A route is an ordered list of stops `0..n-1`. A journey from stop `i` to stop `j` (`i < j`) occupies the **half-open segment interval `[i, j)`**, the track segments between those stops.

```
Stops:      0 NDLS ── 1 AGC ── 2 GWL ── 3 VGLJ ── 4 BPL
Segments:        s0       s1       s2        s3
Booking A  NDLS→GWL  = [0,2)  occupies s0,s1
Booking B  GWL→BPL   = [2,4)  occupies s2,s3     → no overlap with A ✔
Booking C  AGC→VGLJ  = [1,3)  occupies s1,s2     → overlaps A and B ✘
```

Two journeys on the same seat conflict exactly when `a.from < b.to AND b.from < a.to`. The half-open interval is what makes "A gets off at GWL, B boards at GWL" fit together.

### 6.2 How the database enforces it

```sql
CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE seat_allocation
  ADD CONSTRAINT seat_allocation_no_overlap
  EXCLUDE USING gist (
      run_id              WITH =,
      composition_seat_id WITH =,
      slot                WITH =,
      int4range(from_seq, to_seq, '[)') WITH &&
  ) WHERE (status IN ('HELD', 'CONFIRMED'));
```

The constraint reads: *no two active (held or confirmed) allocations may exist for the same run, same physical seat and same slot with overlapping segment ranges.* PostgreSQL checks this atomically, including against transactions running at the same moment. If a conflicting transaction has not committed yet, the second inserter **waits** and then either fails (`23P01 exclusion_violation`) or goes ahead if the first one rolled back. No application code path can get around it.

### 6.3 Alternatives considered

| Approach | Description | Verdict |
|---|---|---|
| Boolean seat status per run | `seat.booked = true` | Rejected: cannot express segments |
| Per-segment rows | One row per (run, seat, segment) with a unique constraint, updated `FREE→BOOKED` | Works and is DB-enforced, but stores seats × segments rows per run (for example 1,400 × 30 = 42k rows per run × 60 days × trains), needs bulk materialisation and multi-row updates per booking |
| Bitmask per (run, seat) | One `bigint` bitmask of occupied segments, updated with `WHERE mask & :req = 0` | Compact and fast, but limited to 63 segments, needs a pre-materialised row per seat-run and is hard to audit (who holds which bit?) |
| **Range rows + exclusion constraint** | One row per passenger allocation, conflict checked by a GiST exclusion constraint | **Chosen.** Storage grows with bookings, not capacity. Native DB guarantee. Each row says who holds what and why, so auditing is easy. Allocation history is preserved via status transitions |

### 6.4 Supporting indexes and queries

- The exclusion constraint creates a GiST index on (run_id, composition_seat_id, slot, range). Overlap lookups use it.
- Extra B-tree index: `(booking_id)` and partial `(expires_at) WHERE status = 'HELD'` for the sweeper.

**Seat map for a coach and segment** (one query, no N+1):

```sql
SELECT cs.id, cs.seat_no, ls.berth_type, ls.grid_row, ls.grid_col, cs.quota, cs.rac_berth,
       sa.status, sa.booking_id, sa.expires_at
FROM composition_seat cs
JOIN layout_seat ls ON ls.id = cs.layout_seat_id
LEFT JOIN seat_allocation sa
       ON sa.run_id = :runId AND sa.composition_seat_id = cs.id
      AND int4range(sa.from_seq, sa.to_seq) && int4range(:from, :to)
      AND (sa.status = 'CONFIRMED' OR (sa.status = 'HELD' AND sa.expires_at > clock_timestamp()))
WHERE cs.composition_coach_id = :coachId;
```

The service folds the rows into one state per seat: `AVAILABLE`, `BOOKED`, `HELD_BY_OTHERS`, `HELD_BY_YOU`, `NOT_IN_QUOTA`.

**Class availability count** is the same idea with `NOT EXISTS` and `count(*)`, grouped by class. It is cached in Redis for a few seconds (§7.6).

### 6.5 Dates

The user's journey date is the date **at the boarding station**. `origin_date = journey_date − boarding_stop.departure_day`. The run is found by `(train_id, origin_date)` and must fall on `route_version.running_days`. This avoids the common bug where overnight trains disappear from search for intermediate stations.

### 6.7 As built (Phase 4)

- `seat_allocation` also stores `composition_id`, `quota` and `rac_berth`. Composite foreign keys to `train_run (id, composition_id)` and `composition_seat (id, composition_id, quota, rac_berth)` make the database refuse a seat from another composition, a General booking on a Tatkal seat, or a confirmed passenger on an RAC berth. `CHECK ((kind = 'RAC') = rac_berth)` and `CHECK (slot = 1 OR kind = 'RAC')` complete the rules.
- `train_run` references its route version and composition through `(id, train_id)` keys, so a run cannot mix another train's timetable or coaches.
- `run_class_quota` rows are created on first use rather than for every run.
- The inventory module reads railway and fleet tables in SQL for availability and seat maps (one query each); it never writes them.

### 6.6 Run generation

A daily scheduled job creates `train_run` rows (plus their `run_class_quota` rows) for every published train/route/composition across the configurable advance reservation period (default **60 days**, configurable). It is idempotent through `unique(train_id, origin_date)` with `INSERT … ON CONFLICT DO NOTHING`. Admins can also trigger it per train.

---

## 7. Concurrency-Control Strategy

### 7.1 Primer (the concepts we rely on)

- **Transaction:** a unit of work that commits fully or not at all. A multi-passenger hold runs inside one transaction, so either every passenger's seat is held or none is.
- **Isolation level:** what one transaction can see of others running at the same time. PostgreSQL defaults to **READ COMMITTED**: each statement sees data committed before that statement began. `SERIALIZABLE` would detect every anomaly but makes conflicting transactions abort with errors that the code must retry. Under a Tatkal-style rush that means retry storms.
- **Constraints as concurrency control:** unique and exclusion constraints are checked against *uncommitted* rows of other transactions too. That makes them the strongest and simplest guard against double booking, whatever the isolation level.
- **Row-level locks:** `SELECT … FOR UPDATE` makes other writers of the same row wait. `FOR UPDATE SKIP LOCKED` lets background workers take rows that no one else is processing.
- **Atomic conditional update:** `UPDATE … SET status='CONFIRMED' WHERE id IN (…) AND status='HELD' AND expires_at > clock_timestamp()`. Check and change happen in one statement. If the affected row count differs from what we expected, the operation fails as a whole.

### 7.2 Chosen strategy

**READ COMMITTED, with correctness enforced by constraints, explicit row locks on aggregate roots and atomic conditional updates.** SERIALIZABLE is not used globally.

| Concern | Mechanism |
|---|---|
| Same seat, overlapping segment | `seat_allocation_no_overlap` exclusion constraint (final authority) |
| All-or-nothing multi-seat hold | Single transaction. Any violation rolls back everything and the API returns `409` with the conflicting seats |
| Deadlocks between multi-seat holds | Seats inserted in **ascending `composition_seat_id` order** in one multi-row `INSERT`. Any remaining `40P01` is caught and retried once, then reported as a conflict |
| Auto-allocation and Tatkal contention | `SELECT … FROM run_class_quota WHERE … FOR UPDATE` serialises auto-allocators for one (run, class, quota). Inside that lock: find free seats, then insert. The exclusion constraint still guards against concurrent *manual* holds, and on a violation the allocator retries with fresh candidates (bounded, max 3) |
| WL / RAC numbering | Incremented on the locked `run_class_quota` row, so there are no gaps or duplicates under concurrency |
| Confirm vs expiry race | Confirm: `UPDATE … WHERE status='HELD' AND expires_at > clock_timestamp()`. Sweeper: `… WHERE status='HELD' AND expires_at <= clock_timestamp()`. Row locks serialise them and READ COMMITTED re-checks the `WHERE` after waiting, so exactly one wins |
| Booking state transitions | `SELECT booking FOR UPDATE` at the start of confirm / cancel / expire / payment-callback flows. Plus `@Version` optimistic locking for admin edits |
| Duplicate client requests | `Idempotency-Key` header + `idempotency_record` written **in the same transaction** as the business change |
| Duplicate payment callbacks | `unique(gateway_event_id)` + payment row `FOR UPDATE` + terminal-state check + partial unique "one SUCCESS per booking" |
| Background jobs on several instances | `FOR UPDATE SKIP LOCKED` batches, so two instances never process the same row |

**Lock ordering rule** (prevents deadlocks across flows): `run_class_quota` → `booking` → `seat_allocation` (ascending id) → `payment`. Every flow takes locks in this order.

### 7.3 Manual hold transaction (sketch)

```
BEGIN (READ COMMITTED)
  validate: run open, segment valid, seats belong to run's composition, class & quota match,
            quota = GENERAL (manual not allowed for TATKAL), passenger count = seat count
  reclaim:  UPDATE seat_allocation SET status='EXPIRED'
            WHERE run_id=:run AND composition_seat_id = ANY(:seats)
              AND status='HELD' AND expires_at <= clock_timestamp()        -- lazy cleanup
  INSERT booking (status=LOCKED, hold_expires_at = clock_timestamp() + :holdDuration)
  INSERT booking_passenger ×N
  INSERT seat_allocation ×N (status=HELD, sorted by seat id)  -- exclusion constraint checks here
  INSERT idempotency_record
COMMIT  → publish SeatsHeld event (after commit) → Redis pub/sub → SSE to seat-map viewers
on 23P01 → ROLLBACK → 409 SEAT_UNAVAILABLE {conflictingSeats}
```

### 7.4 Auto-allocation (general and Tatkal)

1. Lock `run_class_quota(run, class, quota)` `FOR UPDATE`.
2. Query free candidate seats for `[from, to)` in the quota (non-RAC berths).
3. Rank candidates: preference match (lower/upper/side), **group adjacency** (same coach, then same bay/cabin, then nearest positions), lower berths for age ≥ 60 when preference allows, and a fragmentation score that prefers seats whose free gap closely fits the request, keeping long free ranges for long journeys.
4. Insert allocations. If not enough CNF seats: allocate RAC (slots on RAC berths) and then WL entries, numbered on the locked row.
5. Commit. The lock is held for the duration of one short transaction (target < 20 ms).

Manual and auto allocation share the same `HoldService.placeHolds(booking, List<SeatClaim>)`. The strategies only differ in how they *choose* seats.

### 7.5 Why Redis is not the lock authority

Redis locks (`SET NX PX`, Redlock) are not part of the PostgreSQL transaction. A process can lose its Redis lease (GC pause, network split, TTL drift) and still commit to PostgreSQL. Two stores means two sources of truth that can disagree. Holds therefore live in PostgreSQL as `HELD` rows covered by the same exclusion constraint as confirmed bookings, so holds and bookings can never conflict.

### 7.6 What Redis does

| Use | Detail | If Redis is down |
|---|---|---|
| Availability cache | Key `avail:{run}:{class}:{quota}:{from}:{to}`, TTL 5–15 s, evicted on hold/confirm/release events | Queries go straight to PostgreSQL |
| Live updates fanout | `SeatsHeld/Released/Confirmed` events are published on channel `run:{runId}`. Every app instance relays them to its SSE clients, so this works with more than one instance | Frontend falls back to polling every 10 s |
| Rate limiting | Login attempts and Tatkal hold requests per user (fixed-window counters) | Rate limiting is skipped (fail-open, logged) |

### 7.7 Verification

Every concurrency test and k6 run ends by executing this **invariant query**. It must return 0 rows:

```sql
SELECT a.id, b.id FROM seat_allocation a JOIN seat_allocation b
  ON a.run_id = b.run_id AND a.composition_seat_id = b.composition_seat_id AND a.slot = b.slot
 AND a.id < b.id
 AND int4range(a.from_seq,a.to_seq) && int4range(b.from_seq,b.to_seq)
WHERE a.status = 'CONFIRMED' AND b.status = 'CONFIRMED';
```

There are also consistency queries: no `CONFIRMED` booking without a `SUCCESS` payment, every CNF passenger has exactly one active allocation, and no `HELD` allocation belongs to a non-`LOCKED/PAYMENT_PENDING` booking after the sweeper has run.

---

## 8. Seat-Hold (Temporary Lock) Lifecycle

```
          select seats / auto
                │
                ▼
   ┌──────── HELD (expires_at = now + holdDuration, default 5 min) ────────┐
   │            │                       │                     │           │
   │ user       │ payment initiated     │ expiry passes       │ payment   │
   │ abandons   │ → expires_at extended │ (sweeper or lazy    │ FAILED    │
   │ (DELETE)   │ once by paymentGrace  │ reclaim)            │           │
   ▼            ▼ (default 3 min)       ▼                     ▼           │
 RELEASED    CONFIRMED ←─ callback SUCCESS with           EXPIRED     RELEASED
             (expires_at cleared)   hold still valid
                │
                ▼ cancellation
             CANCELLED
```

| Rule | Implementation |
|---|---|
| Configurable duration | `berthline.hold.duration=PT5M`, `berthline.hold.payment-grace=PT3M`, `berthline.hold.max-extensions=1` |
| Ownership | Every hold operation loads the booking `FOR UPDATE` and checks `booking.user_id = principal`. Allocations are reached only through their booking |
| Expiry timestamps | DB time (`clock_timestamp()`), returned to the client so the UI timer matches the server |
| Automatic cleanup | Sweeper every 15 s: `SELECT id FROM booking WHERE status IN ('LOCKED','PAYMENT_PENDING') AND hold_expires_at <= clock_timestamp() FOR UPDATE SKIP LOCKED LIMIT 200`. For each: allocations → `EXPIRED`, booking → `EXPIRED`, event published. Plus lazy reclaim in the hold transaction (§7.3) so an expired hold never blocks a new user while waiting for the sweeper |
| Release on payment failure | The callback handler for `FAILED` releases allocations in the same transaction as recording the failure |
| Release on abandon | `DELETE /bookings/{id}/hold`, plus the frontend calls it on "Change seats" / leaving checkout (best effort, the sweeper is the backstop) |
| Revalidation before confirm | Confirm does the atomic conditional update (§7.2). `updated rows ≠ passenger count` ⇒ rollback |
| Expired-lock confirmation | Rejected. If the payment had already succeeded, the booking becomes `EXPIRED`, a `refund(reason=PAYMENT_AFTER_EXPIRY)` is created and the user is notified. **Seats are never re-acquired silently** |
| Atomic multi-seat | One transaction for all of a booking's allocations |

---

## 9. Booking State Machine

Booking-level status (one per booking):

```
            ┌───────────── abandon/fail ─────────────┐
            │                                        ▼
  (create) LOCKED ──pay──► PAYMENT_PENDING ──fail──► PAYMENT_FAILED
            │                    │    │
            │ expiry             │    └─ expiry/timeout ─► EXPIRED (+refund if money arrived later)
            ▼                    ▼ success (holds valid)
          EXPIRED            CONFIRMED ──cancel some──► PARTIALLY_CANCELLED ──cancel rest──► CANCELLED
                                 └──────────── cancel all ───────────────────────────────────►
```

`PENDING` in the requirements means **`PAYMENT_PENDING`** (gateway has not given a final answer). "Temporarily Locked" is **`LOCKED`**. A booking made entirely on the waiting list still goes through LOCKED → payment → CONFIRMED (the *booking* is confirmed). Each passenger then carries **CNF / RAC / WL / CAN**, as on real tickets. All transitions are guarded by a single `BookingStateMachine` class (a transition table, unit-tested exhaustively) and recorded in `booking_status_history`.

---

## 10. General vs Tatkal Inventory

**Separation is physical:** every `composition_seat` has a `quota` (`GENERAL` or `TATKAL`), set by admins per composition (for example "B3 seats 1–24 are Tatkal"). Allocations record their quota and the allocator only searches seats of the requested quota. A check in the hold service rejects any seat whose quota does not match the booking. General and Tatkal therefore never compete for the same seat, while both go through the same `HoldService` and exclusion constraint.

| Aspect | General | Tatkal |
|---|---|---|
| Seat selection | Manual **or** auto | **Auto only** (manual requests rejected with `400`) |
| Opens | Run `booking_opens_at` (ARP) | Policy: e.g. AC classes D-1 10:00, non-AC D-1 11:00, relative to **origin** date (configurable, not claimed as current official rules) |
| Closes | Chart time (configurable) | Policy window end / chart time |
| Max passengers | 6 (configurable) | 4 (configurable) |
| Eligibility | Logged-in user | Policy flags: `requires_verified_user`, no concessions, per-user rate limit |
| Fare | Base + charges | Base + Tatkal charge (pct of base with min/max per class) |
| Cancellation | Time-based charges | Configurable; default no refund on CNF Tatkal cancellation |
| Waiting list | RAC/WL | Separate TQWL numbering (own `run_class_quota` row) |
| Contention control | Exclusion constraint (+ row lock for auto) | Same, plus the per-(run, class, TATKAL) row lock serialises the opening-minute burst |

Unsold Tatkal seats stay in Tatkal quota (releasing them to General at chart time is a documented future option).

---

## 11. RAC / Waiting List (Simulated)

Simplified rules, stated as simulation policy in the UI:

- Admins mark specific berths as `rac_berth` (typically side lowers, but it is configurable). An RAC berth has **two slots**. An RAC passenger occupies one slot for its segment; the exclusion constraint includes `slot`, so two RAC passengers can share a berth. RAC berths are not offered for CNF allocation.
- If no CNF seat is free for the segment → try RAC slots → else WL with the next `wl_no`.
- **Promotion** runs after any cancellation or expiry that frees inventory, in the same transaction-scoped event handler under the `run_class_quota` lock: WL entries are processed in `wl_no` order. A passenger is promoted only if a CNF seat (or RAC slot) is free for their **entire** segment. Promotion chains RAC→CNF first, then WL→RAC/CNF. Passengers are notified.
- WL-only bookings are charged. If a booking is still fully WL at chart time, all passengers are auto-cancelled with a full refund minus a clerkage fee (configurable).
- Limitation, stated in the docs: no pooled/remote-location quotas and no partial-segment promotion optimisation.

---

## 12. Fare, Payment, Cancellation and Refunds

### 12.1 Fare engine

`FareCalculator.quote(FareRequest) → FareQuote` is a pure function (easy to unit-test) over the active `fare_rule_set`:

```
chargeable_km   = max(distance(to) - distance(from), min_chargeable_km[class])
base            = Σ slabs(chargeable_km) × rate_per_km[class]    (tapering slabs)
+ reservation_charge[class]
+ superfast_charge[class]      if train.category is superfast-type
+ tatkal_charge                if quota=TATKAL: clamp(base × pct, min, max)
+ GST                          gst_pct × (taxable components) for AC classes
per passenger; child (5–11) / infant (<5) rules configurable; total rounded to ₹1 (configurable)
```

The quote is stored as `booking.fare_breakdown` (jsonb) **at hold time**, so later fare changes never alter an existing booking. All fare values are configurable simulation data and are labelled "simulated fare" in the UI.

### 12.2 Payment flow (simulated gateway)

```
Client ── POST /bookings/{id}/payments (Idempotency-Key) ──► payment: INITIATED, booking: PAYMENT_PENDING,
                                                             hold extended once; returns gatewayCheckoutUrl
Client ── opens simulated gateway page, chooses outcome: SUCCESS | FAILURE | PENDING | TIMEOUT
simgateway ── POST /api/v1/payments/callback (HMAC-SHA256 signed, event id) ──► payment module
             (configurable: delay N s, send duplicate, send out-of-order)
payment module: verify signature → insert payment_callback_event (unique event id; duplicate → 200 no-op)
             → lock booking → lock payment → apply transition → confirm/release → commit
Reconciler job: payments PENDING > N min → GET simgateway status → apply same handler
```

- **Duplicate callbacks:** the unique event id plus the terminal-state check make the second one a no-op that still returns `200` (so the gateway stops retrying).
- **Timeouts:** if the gateway never answers, the hold expires, the reconciler eventually marks the payment `TIMED_OUT`, and a late `SUCCESS` triggers an automatic refund.
- The client never confirms a booking. Only the server-side callback or reconciler does.

### 12.3 Cancellation and refunds

- `POST /bookings/{id}/cancellations {passengerIds?}`, idempotent. Locks the booking, validates that each passenger is not already cancelled, computes charges from `cancellation_rule` (hours before departure *from the boarding station*, class, quota) and creates `cancellation` + `refund(PENDING)`.
- Inventory: only **that passenger's** allocation rows move to `CANCELLED`. Because allocations are per-passenger range rows, other passengers' segments on the same seat are untouched by construction, and the freed range becomes available.
- Triggers WL/RAC promotion (§11), then refund processing via the simulated gateway (`PROCESSED`/`FAILED` with retry).

---

## 13. API Endpoint Plan

Base path `/api/v1`. Errors are `application/problem+json` with a stable `code` (e.g. `SEAT_UNAVAILABLE`, `HOLD_EXPIRED`, `TATKAL_NOT_OPEN`). Lists are paginated (`page`, `size`, `sort`). `Idempotency-Key` is **required** on the endpoints marked ⓘ.

**Auth and profile**

| Method | Path | Auth |
|---|---|---|
| POST | `/auth/register` | public |
| POST | `/auth/login` | public (rate-limited) |
| POST | `/auth/refresh` | refresh cookie |
| POST | `/auth/logout` | user |
| GET/PATCH | `/me` | user |
| POST | `/me/password` | user |

**Reference data and search**

| Method | Path | Notes |
|---|---|---|
| GET | `/stations?query=` | autocomplete (code/name prefix) |
| GET | `/trains/{number}` | train details, route, classes, running days, data source |
| GET | `/search/trains?from=&to=&date=&classes=&departAfter=&departBefore=&sort=` | results, no availability (fast) |
| GET | `/runs/{runId}/availability?from=&to=&class=&quota=` | class availability + fare quote preview |
| GET | `/runs/{runId}/coaches?class=&from=&to=&quota=` | coach strip with free counts |
| GET | `/runs/{runId}/coaches/{coachCode}/seat-map?from=&to=&quota=` | full layout + per-seat state |
| GET | `/runs/{runId}/events` | SSE stream of seat changes |

**Booking**

| Method | Path | Notes |
|---|---|---|
| POST | `/bookings` ⓘ | create booking + holds (manual seats or auto) → `201` LOCKED with `holdExpiresAt`, fare, allocations / RAC / WL |
| GET | `/bookings` | my history (filters: status, upcoming/past) |
| GET | `/bookings/{ref}` | detail |
| DELETE | `/bookings/{ref}/hold` | release (abandon) |
| POST | `/bookings/{ref}/payments` ⓘ | initiate payment |
| GET | `/bookings/{ref}/ticket.pdf` | confirmed bookings only |
| POST | `/bookings/{ref}/cancellations` ⓘ | full or per-passenger |
| GET | `/bookings/{ref}/refunds` | refund status |
| GET | `/pnr/{pnr}` | public enquiry, names masked (`R*** K***`), no payment details |

**Payment / simulated gateway**

| Method | Path | Notes |
|---|---|---|
| POST | `/payments/callback` | gateway → app, HMAC signed, public but signature-verified |
| GET | `/sim-gateway/sessions/{id}` | checkout page data |
| POST | `/sim-gateway/sessions/{id}/outcome` | user picks outcome (`SUCCESS`/`FAILURE`/`PENDING`/`TIMEOUT`, duplicate flag) |
| GET | `/sim-gateway/sessions/{id}/status` | used by reconciler |

**Admin** (`ROLE_ADMIN`, every mutation is audited)

| Area | Endpoints |
|---|---|
| Stations | `GET/POST /admin/stations`, `GET/PUT/DELETE /admin/stations/{id}` |
| Trains | `GET/POST /admin/trains`, `GET/PUT /admin/trains/{id}` |
| Routes | `GET/POST /admin/trains/{id}/routes`, `PUT /admin/routes/{id}` (draft only), `POST /admin/routes/{id}/publish`, `/retire` |
| Layouts | `GET/POST /admin/layouts`, `GET/PUT /admin/layouts/{id}`, `POST /admin/layouts/{id}/activate` |
| Compositions | `GET/POST /admin/trains/{id}/compositions`, `PUT /admin/compositions/{id}/coaches`, `PUT /admin/compositions/{id}/seat-quotas` (bulk ranges), `POST /admin/compositions/{id}/publish` |
| Runs | `POST /admin/runs/generate`, `GET /admin/runs`, `POST /admin/runs/{id}/cancel`, `POST /admin/runs/{id}/chart` |
| Fares | `GET/POST /admin/fare-rule-sets`, `PUT /admin/fare-rule-sets/{id}`, `POST /admin/fare-rule-sets/{id}/activate`, `POST /admin/fare-rule-sets/{id}/preview` |
| Tatkal | `GET/PUT /admin/tatkal-policies` |
| Imports | `POST /admin/imports` (multipart), `GET /admin/imports/{id}` (validation report), `POST /admin/imports/{id}/apply` |
| Bookings | `GET /admin/bookings?pnr=&user=&run=&status=`, `GET /admin/bookings/{ref}`, `POST /admin/bookings/{ref}/cancel` |
| Users | `GET /admin/users`, `PATCH /admin/users/{id}` (role, status, tatkal_verified) |
| Reports | `GET /admin/reports/occupancy?run=`, `/revenue?from=&to=`, `/tatkal?date=`, `/booking-funnel` |
| Audit | `GET /admin/audit-logs` |

---

## 14. Security Architecture

- **Authentication:** email + password, hashed with **Argon2id** (Spring Security `Argon2PasswordEncoder`; BCrypt as fallback if we want to avoid the extra Bouncy Castle dependency, see D6).
- **Tokens:** short-lived **access JWT** (15 min, HS256 with a 256-bit secret from environment variables, claims `sub`, `role`, `jti`) sent as `Authorization: Bearer`. It is kept **in memory** in the SPA, not in localStorage. The **refresh token** is opaque random, stored hashed in PostgreSQL, sent as an `HttpOnly; Secure; SameSite=Strict` cookie scoped to `/api/v1/auth`, and **rotated on every use** (reuse detection revokes the family).
- **CSRF:** the API is stateless with bearer tokens, so CSRF protection is disabled for bearer endpoints. The cookie-based `/auth/refresh` relies on `SameSite=Strict` plus an `Origin` header check.
- **Authorization:** URL rules (`/admin/**` → ADMIN) **and** method-level `@PreAuthorize` on admin services. Resource ownership (`booking.user_id = principal`) is checked in the service layer. Requests for someone else's booking return `404`, not `403`, so booking references cannot be enumerated.
- **Input validation:** Bean Validation on all DTOs, plus domain validation in services. Native queries are parameterised only. Upload size limits on imports.
- **Gateway callbacks:** HMAC-SHA256 over the raw body with a shared secret and a timestamp (rejected if older than 5 min) to block forged confirmations and replays.
- **Rate limiting:** login (per IP + email) and booking/Tatkal holds (per user), using Redis counters.
- **Headers/CORS:** strict CORS allow-list (frontend origin), security headers set by nginx (CSP, X-Content-Type-Options, Referrer-Policy).
- **Secrets:** `.env` (git-ignored) for Compose, with a committed `.env.example`. Nothing secret is committed.
- **Audit:** all admin mutations, role changes, login failures and lockouts go to `audit_log`.

---

## 15. Observability, Audit and Recovery

- **Logging:** Spring Boot built-in structured JSON logging (ECS format) in Docker, readable text locally. A request id goes into MDC (`X-Request-Id`) along with `userId`, `bookingRef` and `runId` where known. No passwords or tokens are ever logged.
- **Metrics:** Actuator + Micrometer: `booking.hold.success`, `booking.hold.conflict`, `booking.confirm`, `hold.expired`, `payment.callback.duplicate`, timers on hold/confirm. These are used in load-test reports.
- **Recovery from interruption:** every state change is a single DB transaction. A crash mid-transaction rolls back automatically. What survives a crash is designed to converge:
  - leftover holds → expire (sweeper)
  - payments stuck `PENDING` → reconciler queries the gateway
  - domain events → Spring Modulith event publication registry re-delivers incomplete events on restart
  - idempotency records left `IN_PROGRESS` past a timeout → reset so the client can retry
- Health checks (`/actuator/health` with DB and Redis) are used by Docker Compose `healthcheck`.

---

## 16. Testing Strategy

| Level | Tooling | What | When |
|---|---|---|---|
| Unit | JUnit 5, Mockito, AssertJ | Fare calculator, booking state machine, allocation ranking, segment math, Tatkal window rules, refund calculation, validators | Written with each service |
| Slice | `@WebMvcTest`, `@DataJpaTest` + Testcontainers | Controllers (validation, error mapping, security rules), repositories and native queries | Each module |
| Integration | `@SpringBootTest` + Testcontainers (PostgreSQL + Redis), reused containers | End-to-end flows over HTTP against a real DB: search → hold → pay → confirm → cancel | From Phase 5 |
| Concurrency | Integration tests using `ExecutorService` + `CountDownLatch` to release N threads at once, followed by the invariant queries in §7.7 | See the list below | Phase 6 onward |
| Architecture | Spring Modulith `verify()` | Module boundaries | Phase 1 onward |
| Load | k6 scenarios + post-run SQL invariant check | Throughput, latency, conflicts, violations | Phase 11 |
| Frontend | Vitest + React Testing Library (*additional tech*, the standard Vite test runner) | Seat-map state rendering, form validation, hold timer | Phase 10 |

**Mandatory concurrency scenarios** (each asserts zero overlap violations):

1. 2 users lock the same seat, same segment → exactly 1 success, 1 `SEAT_UNAVAILABLE`.
2. 100 users book one seat → exactly 1 success.
3. 500 simultaneous requests across a coach (mixed manual/auto) → successes ≤ capacity, 0 violations.
4. Overlapping segments on the same seat (`[0,2)` vs `[1,3)`) → 1 success.
5. Non-overlapping segments (`[0,2)` and `[2,4)`) → both succeed.
6. Payment failure → seats immediately available again.
7. Duplicate payment callbacks (10 parallel identical) → one confirmation, nine no-ops.
8. Confirm after hold expiry → rejected, refund created.
9. Multi-seat booking where 1 of 4 seats is taken → 0 seats held (atomicity).
10. Interruption: a forced exception after partial inserts, then `pg_terminate_backend` on a live booking connection → nothing persisted. Plus kill the app container mid-k6 run, restart, sweeper/reconciler converge, invariants hold.
11. Tatkal opening burst: 500 auto requests at window open → CNF count = Tatkal capacity, then contiguous WL numbers with no duplicates.
12. Promotion race: cancellations concurrent with new bookings → no double allocation.

**Load-test report** (k6 summary + SQL): total requests, successful bookings, failed requests by reason, p50/p95/p99 latency, throughput (req/s), lock conflicts (`409` count + metric), double-booking violations (invariant query, must be 0). Results are recorded as measured. Nothing is estimated or invented.

---

## 17. Implementation Roadmap

Each task is small and testable on its own, and **you confirm each one before we continue**. `→` marks dependencies.

### Phase 1: Foundation
- **1.1** Toolchain: install Temurin JDK 21 (winget), verify Docker Desktop, set `JAVA_HOME`. Verify and pin every library version (§2). Create repo structure, `.gitignore`, `.editorconfig`, `git init`.
- **1.2** → 1.1 Backend skeleton: Spring Boot project with the Maven Wrapper, dependencies, package layout, `application.yml` profiles (`local`, `test`, `docker`), Actuator.
- **1.3** → 1.1 `docker-compose.dev.yml`: PostgreSQL + Redis with health checks, volumes, `.env.example`.
- **1.4** → 1.2, 1.3 Flyway baseline (`V1__extensions.sql` with `btree_gist`), Testcontainers base test class, first green integration test.
- **1.5** → 1.2 Shared kernel: ProblemDetail error model, global exception handler, request-id filter, structured logging, `Clock` bean, Modulith `verify()` test.
- **1.6** → 1.4, 1.5 Auth: user schema, register/login/refresh/logout, JWT filter, roles, security config, tests.
- **1.7** → 1.6 OpenAPI/Swagger with JWT auth scheme.
- **1.8** → 1.1 Frontend skeleton: Vite + React + TS + Tailwind, router, query client, API client, design tokens, base layout, login/register pages.

### Phase 2: Railway data
- **2.1** → 1.4 Schema: station, train, route_version, route_stop, data_source, import_job.
- **2.2** → 2.1 Admin CRUD for stations and trains (+ audit log infrastructure).
- **2.3** → 2.2 Route versions: draft editing, validation (ordering, times, day offsets, distances), publish/retire.
- **2.4** → 2.1 **Data source evaluation** (D3): license, freshness and coverage report. No data is used before you approve it.
- **2.5** → 2.3, 2.4 Import pipeline: parse, validate, dry-run report, apply, provenance.
- **2.6** → 2.3 Search: by from/to/date with the day-offset logic, running days, filters. Plus a station autocomplete endpoint.

### Phase 3: Coaches and seats
- **3.1** → 1.4 travel_class seed, coach_layout, layout_seat schema. Layout generator for the standard templates + admin CRUD.
- **3.2** → 3.1, 2.1 Compositions, composition coaches, composition seats (materialised on publish), quota assignment.
- **3.3** → 3.2 Validation: class/layout consistency, unique coach codes, immutability once in use.

### Phase 4: Segment inventory (design checkpoint)
- **4.1** → 2.3, 3.2 train_run, run_class_quota schema, run generation job.
- **4.2** → 4.1 seat_allocation + **exclusion constraint**. Constraint-level tests written directly in SQL/JPA (overlap, touching ranges, statuses, slots) **before** any service exists.
- **4.3** → 4.2 Availability and seat-map queries, with tests for the segment edge cases.
- **4.4** → 4.3 Search with class-wise availability. Coach strip and seat-map endpoints.

### Phase 5: Reservation engine
- **5.1** → 4.2 Fare engine core (rule-set schema, `FareCalculator`, unit tests). It comes here because bookings snapshot fares.
- **5.2** → 4.3, 5.1 Booking aggregate, state machine, `HoldService.placeHolds`, manual allocation.
- **5.3** → 5.2 Auto allocation strategy (ranking, adjacency, preferences).
- **5.4** → 5.2 Idempotency infrastructure applied to `POST /bookings`.
- **5.5** → 5.2 Booking history and detail endpoints.

### Phase 6: Concurrency and holds
- **6.1** → 5.2 Hold expiry: sweeper, lazy reclaim, release-on-abandon, confirmation revalidation (with a stub payment confirm for now).
- **6.2** → 6.1 Concurrency test suite: scenarios 1–5, 9, 10.
- **6.3** → 6.1 Redis: availability cache with event-based invalidation. Pub/sub + SSE endpoint.
- **6.4** → 5.3 RAC/WL allocation and numbering (promotion comes in 9.3).

### Phase 7: Tatkal
- **7.1** → 5.3 Tatkal policy schema/admin, window and eligibility rules, Tatkal fare rules.
- **7.2** → 7.1 Tatkal booking path (auto only, TQ quota, TQWL) + rate limiting.
- **7.3** → 7.2 Tatkal burst concurrency test (scenario 11).

### Phase 8: Payment and refunds
- **8.1** → 1.5 simgateway module (sessions, outcomes, signed callbacks, duplicates/delays, status API).
- **8.2** → 8.1, 6.1 Payment module: initiate, callback handler, real confirm path, hold extension.
- **8.3** → 8.2 Reconciler, late-success auto-refund, duplicate-callback tests (scenarios 6–8).
- **8.4** → 8.2 Refund processing.

### Phase 9: PNR, tickets, cancellation
- **9.1** → 8.2 PNR generation (10-digit, random, unique with retry) and PNR enquiry.
- **9.2** → 9.1 PDF ticket (OpenPDF) with the simulation disclaimer on every page.
- **9.3** → 8.4 Cancellation (full/partial), charges, inventory release, WL/RAC promotion, scenario 12.
- **9.4** → 9.3 Notifications (in-app + simulated email log) via domain events.

### Phase 10: Frontend applications
- **10.1** → 1.8 Design system primitives + style guide page.
- **10.2** → 2.6, 4.4 Search and results, train details, class availability.
- **10.3** → 10.2, 6.3 Seat map (coach strip, layouts, live updates, keyboard access).
- **10.4** → 10.3, 8.2 Passenger details, hold timer, checkout, simulated gateway page, confirmation.
- **10.5** → 9.x Booking history, detail, ticket download, cancellation, refunds, PNR enquiry, profile.
- **10.6** → 2.x–7.x Admin: data management, layouts/compositions editor, fares, Tatkal, bookings, users.
- **10.7** → 10.6 Reports and audit views.

### Phase 11: Integration and load testing
- **11.1** Full end-to-end integration suite review and coverage gaps.
- **11.2** k6 scenarios (single-seat contention, coach rush, Tatkal burst, mixed browse/book) + seeding script + invariant check script.
- **11.3** Run, record and analyse results. Tune only after correctness is proven (pool sizes, indexes, `EXPLAIN ANALYZE`).

### Phase 12: Deployment and docs
- **12.1** Multi-stage Dockerfiles (backend: JDK build → JRE runtime, non-root. Frontend: Node build → nginx).
- **12.2** `docker-compose.yml` for the full stack, health checks, restart policies, DB role with least privilege.
- **12.3** README, runbook, API docs, ADRs, final verification checklist.

---

## 18. Git Repository Structure

```
train-booking/                       (repo root)
├── backend/
│   ├── .mvn/wrapper/  mvnw  mvnw.cmd  pom.xml
│   └── src/
│       ├── main/java/com/berthline/
│       │   ├── BerthlineApplication.java
│       │   ├── shared/  auth/  railway/  fleet/  inventory/  search/
│       │   ├── reservation/  tatkal/  fare/  payment/  simgateway/
│       │   ├── cancellation/  ticketing/  notification/  admin/
│       ├── main/resources/
│       │   ├── application.yml  application-local.yml  application-docker.yml
│       │   └── db/migration/      V1__extensions.sql, V2__auth.sql, …
│       └── test/java/com/berthline/…   (mirrors main; concurrency/ package for race tests)
├── frontend/
│   ├── package.json  vite.config.ts  tsconfig.json  index.html
│   └── src/  (see §4.1)
├── load-tests/
│   ├── k6/  single-seat.js  coach-rush.js  tatkal-burst.js  mixed.js
│   └── sql/ invariants.sql  seed-load-test.sql
├── data/
│   ├── README.md          (sources, licenses, retrieval dates)
│   └── raw/               (git-ignored downloads)
├── infra/
│   ├── docker-compose.dev.yml   (Postgres + Redis for local dev)
│   ├── docker-compose.yml       (full stack)
│   └── nginx/nginx.conf
├── docs/
│   ├── ARCHITECTURE.md   PROGRESS.md
│   ├── adr/              0001-segment-inventory-exclusion-constraint.md, …
│   └── load-test-results/
├── .gitignore  .editorconfig  .gitattributes (LF for *.sh, CRLF-safe for *.cmd)  .env.example
└── README.md
```

Branching: `main` is always green. One branch per task (`feature/1.2-backend-skeleton`), conventional commit messages.

---

## 19. Risks and Mitigations

| # | Risk | Mitigation |
|---|---|---|
| R1 | **Real railway data** (resolved in Task 2.4, see data/README.md): public datasets may be outdated, incomplete or restrictively licensed. Scraping IRCTC/NTES would breach their terms | Task 2.4 evaluates candidates (e.g. community datasets such as datameet's Indian railways data, and government open-data timetables on data.gov.in) for license, date and coverage. Every row carries `data_source` and the UI shows "Timetable data from X as of date Y". If coverage is thin, we use a small verified subset rather than inventing trains |
| R2 | Coach compositions and fares are not available as reliable open data | Explicitly simulated and admin-configured. Labelled in the UI and on tickets |
| R3 | Hot-row contention on `run_class_quota` during Tatkal bursts | Short transactions (no I/O, no fare recomputation inside the lock), measured in 7.3/11.x. If needed: pre-compute candidates outside the lock and only verify + insert inside |
| R4 | Exclusion-constraint performance under heavy load | GiST index is scoped by run+seat. Checked with `EXPLAIN ANALYZE` and k6. Old runs can be partitioned/archived later (not initially) |
| R5 | Route/composition edits after bookings exist would corrupt `from_seq`/seat references | Versioning + immutability: runs freeze `route_version_id` and `composition_id`, published versions cannot be edited, changes create new versions that apply only to runs not yet generated or with no bookings |
| R6 | Clock disagreement between app instances / DB | All expiry checks use DB `clock_timestamp()`. The client timer is derived from the server-returned `holdExpiresAt` |
| R7 | Payment success arriving after hold expiry | Defined behaviour: no silent re-acquire, auto-refund, notification (§8) |
| R8 | Redis outage | Correctness doesn't depend on Redis. Fallbacks defined (§7.6) |
| R9 | Scope size (12 phases) | Strict task order. RAC promotion and reports are the first candidates to trim if needed |
| R10 | Windows dev environment: line endings, Testcontainers on Docker Desktop, PowerShell syntax | `.gitattributes`, Maven Wrapper `.cmd`, PowerShell commands in every task, a Testcontainers smoke test in 1.4 |
| R11 | Brand/legal confusion with Indian Railways/IRCTC | Independent name and visual identity, disclaimers in footer, PNR enquiry and PDF tickets |

---

## 20. Decisions That Need Your Input

| ID | Decision | Recommendation |
|---|---|---|
| D1 | Product name / Java package (`Berthline`, `com.berthline`) | Keep unless you prefer another. Must not imitate IR/IRCTC |
| D2 | JDK 21 LTS vs JDK 25 LTS | **21**: widest tool compatibility today. Moving later is cheap |
| D3 | Railway data source | Decide after Task 2.4's evaluation report |
| D4 | Spring Boot 4.0.x vs 3.5.x | **4.0.x** if springdoc/Testcontainers/Modulith compatibility checks pass in 1.1 |
| D5 | Redis vs Valkey (Redis 8 licensing is AGPL/RSAL/SSPL; Valkey is BSD and protocol-compatible) | Either works for a non-distributed personal project. **Redis**, as specified |
| D6 | Argon2id (adds Bouncy Castle) vs BCrypt | **BCrypt** (cost 12) to avoid an extra dependency. Argon2id if you prefer the stronger KDF |
| D7 | Advance reservation period default | 60 days, configurable |
| D8 | Spring Modulith, MapStruct, OpenPDF, Flyway as additional dependencies | Accept (justified in §2) |
