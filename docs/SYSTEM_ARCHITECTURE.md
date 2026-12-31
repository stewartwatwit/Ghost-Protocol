# Ghost Protocol — System Architecture (Phase A)

## Architecture Overview

Ghost Protocol Phase A is a **modular monolith**: a single Spring Boot (Java 21) deployable unit, organized into Java packages that act as modules with an enforced, one-directional dependency graph, paired with a React/TypeScript/Vite frontend. One database (PostgreSQL via Neon). No microservices, no message broker — both are explicitly avoided per the project's own constraints, since nothing about Phase A's scale justifies that complexity yet.

The architecture exists to solve one recurring risk surfaced throughout `API_FEASIBILITY.md`: Bungie's API shapes are loosely-typed, change over time, and are only partially documented. Every module boundary below is designed so that a Bungie API surprise is a one-module fix, not a system-wide one.

## Module Boundaries

```
        shared
          ^
          |
   +------+------+------+-----------+
   |      |      |      |           |
 auth  bungie  guardian activity  weapon
          ^        ^       ^         ^
          |        |       |         |
          +--------+-------+---------+
                       |
                  ingestion
                       |
                   analytics
```

A module may depend only on a module below/beside it in this diagram, never one that depends back on it.

### `shared`
Cross-cutting value types (`BungieMembershipType` enum, UTC `Instant` wrappers), common exceptions, pagination/result wrappers, the `ExternalId` pattern used by every entity that mirrors a Bungie ID. Contains **no** domain entities, **no** HTTP client code, **no** business logic. Depends on nothing internal.

### `bungie`
The **only** module permitted to speak HTTP to `bungie.net`. Owns:
- OAuth token exchange/refresh HTTP calls.
- `X-API-Key` header injection on every outbound request.
- PGCR (`GetPostGameCarnageReport`) fetches: targets `stats.bungie.net` directly over HTTPS by default. `www.bungie.net` 301-redirects this endpoint to a plain-HTTP `stats.bungie.net` URL, which TLS-downgrade-safe clients won't follow.
- All raw request/response DTOs (Jackson-annotated, mirroring Bungie's JSON exactly — including every nullable/optional component field). This includes the generic `values` stat dicts on activity/PGCR entries: every entry comes back as a JSON floating-point number regardless of semantic type (confirmed via the M0 PoC's gap-closure pass — int/bool-semantic stats like `kills`/`completed` still arrive as e.g. `475.0`/`1.0`), so these DTOs expose `BigDecimal` (not doubles: `fireteamId` is a 64-bit ID that a double can't hold exactly) and leave rounding/casting to the mapper rather than assuming an integral JSON type from Bungie.
- Generic retry/backoff logic keyed off HTTP 429 and the `ThrottleSeconds` envelope field.
- Manifest file download/parsing.

Exposes a small set of **mapper-producing service methods** (e.g. `BungieProfileClient.fetchProfile(destinyMembershipId, components) -> ProfileSnapshot`) that return internal-shaped, already-translated records — never the raw DTO. Every Bungie DTO class stays package-private to `bungie.dto`. This is the single most important seam in the system: a Bungie schema change is a one-module fix, and our persisted schema is never dictated by Bungie's JSON shape.

Must not know about our `User` entity, our database, or domain concepts like "Character" vs. "Guardian" — it only knows Bungie's vocabulary. Depends on `shared` only.

### `auth`
Spring Security configuration, the `User` entity, our own session/cookie issuance, OAuth authorization-code exchange *orchestration* (decides when to call `bungie`'s token-exchange method), encrypted-at-rest storage of the Bungie token pair, the refresh-ahead-of-expiry scheduler, and the Bungie-identity-to-internal-`User` mapping. Must not contain activity/weapon/analytics logic or expose raw Bungie tokens to any controller response. Depends on `bungie`, `shared`.

### `guardian`
The account/character domain: `LinkedDestinyAccount` (cross-save-aware platform cards) and `Character` entities, plus the service that calls `bungie` for `GetLinkedProfiles`/`GetProfile` and maps snapshots into these entities — including "component may be absent" handling (every optional-component field is nullable in the domain model, never assumed present, per `API_FEASIBILITY.md` §2). Must not fetch/store activity or weapon data. Depends on `auth` (to know which `User` owns the account), `bungie`, `shared`.

### `activity`
`Activity` and `ActivityParticipant` entities; the service that saves the history activities and reports `ingestion` fetches from `bungie`; per-activity idempotent upsert logic; `ActivityWeaponUsage` persistence (resolving a weapon hash to a display name is delegated to `weapon`). Must not compute trends/rollups (that's `analytics`) or parse manifest files itself. Depends on `guardian` (FK to `Character`), `weapon` (hash resolution — a one-directional read dependency), `bungie`, `shared`.

### `weapon`
`WeaponDefinition` (manifest-cached item definitions) and the manifest sync job (download `jsonWorldContentPaths`, diff version, upsert definitions — per `API_FEASIBILITY.md` §5's finding that this path is the stable one, unlike `jsonWorldComponentContentPaths`). Exposes lookup-by-hash and a weapon-usage-aggregation read API that `analytics` consumes. Must not fetch activity history or depend on `activity`'s write path — `activity` reads from `weapon`, never the reverse; the one write it causes is the lookup adding a placeholder row, inside `weapon`, for a hash a report mentions before the manifest does. Depends on `bungie`, `shared`.

### `ingestion`
Scheduling (job-queue model, not a bare `@Scheduled` call straight into business logic), per-character sync orchestration, the `SyncCheckpoint` entity and resume logic, job-level retry/backoff, and the call sequence: refresh characters → pull new activity-history pages → fetch PGCRs for new instance IDs → ensure weapon definitions exist. This is the one module allowed to call across `guardian`, `activity`, and `weapon` as an orchestrator — it contains no domain logic of its own. Depends on `auth` (for a user's current access token), `guardian`, `activity`, `weapon`, `bungie`, `shared`.

### `analytics`
Derived/rollup read models (weapon-usage-over-time, win-rate trends, K/D and KAD — (kills + assists) / deaths — by mode), computed on-demand via queries against `activity`/`weapon` tables. K/D and KAD are never stored columns — they're calculated from the promoted `kills`/`deaths`/`assists` columns on `activity_participant` at query time, per `DATABASE_DESIGN.md`. **Never writes** to `activity` or `weapon` tables. Depends on `activity`, `weapon`, `shared`.

**Phase A decision:** analytics are pure on-demand queries — no precomputed/materialized rollup tables yet. Premature caching of derived stats would add invalidation complexity before real query patterns are known; defer materialized rollups to Phase B.

## Authentication Flow

**Decision: scheduled refresh-ahead-of-expiry, not lazy-on-401.** Bungie's documented ~1-hour access-token lifetime means a background scheduler refreshing at ~80% of the stored expiry keeps the unattended `ingestion` scheduler from ever hitting a stale token mid-run, when there's no user present to retry. Lazy-on-401 is kept only as a defensive fallback (one forced-refresh retry) — never the primary mechanism.

1. **Frontend initiates:** the browser is redirected to `https://www.bungie.net/en/OAuth/Authorize?client_id=...&response_type=code&state=<csrf-nonce>&redirect_uri=...`. The `state` nonce is generated and stored server-side by a backend endpoint the frontend calls first (`POST /api/auth/oauth/start`) — never generated in JS, so it can't be tampered with.
2. **Bungie redirects back** to a **backend** callback endpoint (`GET /callback?code=...&state=...` — not `/api/auth/oauth/callback`; the path must match the redirect URI already registered with Bungie exactly) — never a frontend route, so the authorization code is never exposed to browser JS.
3. **Backend validates** `state`, then exchanges the code at `https://www.bungie.net/Platform/App/OAuth/token/` using `client_id` + `client_secret` (confidential client) + `X-API-Key`. This HTTP call lives in `bungie`; `auth` calls it.
4. **Backend receives** `access_token`, `refresh_token`, `expires_in`. Both tokens are encrypted (AES-GCM) and stored in a backend-only table, keyed to the internal `User`. **Tokens never leave the backend process boundary** — not in a cookie, not in a response body, not in a JWT claim.
5. **Identity mapping:** backend calls `GetMembershipDataForCurrentUser` via `bungie` to get the Bungie membership ID + `primaryMembershipId`. `auth` looks up (or creates) the internal `User` by `bungie_membership_id` — our `User.id` is always our own surrogate key.
6. **Backend issues its own session:** a server-side session (opaque session ID, `HttpOnly`/`Secure`/`SameSite=Lax` cookie) — chosen over a stateless JWT because a server-side session can be revoked immediately on logout/unlink, whereas a JWT would need its own server-side blocklist anyway, reintroducing the same state. The cookie carries zero Bungie data.
7. **Backend redirects** the browser to the frontend app, which never sees a Bungie token — only its own session cookie, used against our own REST API.
8. **Scheduled refresh:** a background job scans the token table for rows nearing expiry and refreshes each via the refresh-token grant. If a refresh fails because the refresh token itself is expired/revoked, the account is flagged `needs_reauth = true` and surfaced to the frontend (per `PRODUCT_REQUIREMENTS.md` §7) — it never silently retries forever.
9. **Every outbound Bungie call** attaches the current valid access token (Bearer) **and** the `X-API-Key` header unconditionally — the API key is required regardless of endpoint auth requirements.

## Login-Triggered Guardian Sync

A new user has no characters, so the per-character activity sync below can't start them off. Instead, every successful login starts a Guardian sync (`GetLinkedProfiles` + `GetProfile`) in the background; the activity history sync follows it (below).

1. Login saves the user and token, flushes the user update, then publishes a user-logged-in event (user ID only, never a token) inside the login transaction. `auth` knows nothing about `guardian`.
2. A `guardian` listener runs in that same transaction. If the user's `guardian_sync` row is `pending` and under 5 minutes old, it stops (the running sync is enough). Otherwise it sets the row to `pending` with a new start time and requests a sync. A rolled-back login writes no row and starts nothing.
3. After commit, a background thread (Spring's built-in executor, 2 threads, queue of 100) gets the access token from `auth`'s `AccessTokenService` and runs the existing Guardian sync. No database transaction is held open across the Bungie calls, and Bungie profile calls time out (5s connect, 10s read).
4. The outcome is saved as `succeeded` or `failed` with a finish time. Zero linked accounts and characters Bungie withholds are `succeeded`; a Bungie error or timeout, an account owned by another user, or a missing token is `failed`, logged with the cause and user ID. A failed sync leaves previously saved data as it was. There are no automatic retries: the next login is the retry. After saving `succeeded`, `guardian` publishes an event (user ID only) that starts the activity history sync.
5. `GET /api/guardian/profile` returns `sync: { status, startedAt, finishedAt }` (or `null` for a user with no row) so the UI can tell loading, ready and failed apart. A `pending` row 5 or more minutes old is reported as `failed`, so a sync lost to a restart doesn't look like it's loading forever.

Two logins in quick succession for the same user are serialised by the user-row lock the flush takes, so the second sees the first's `pending` row and starts no second sync.

## Data Ingestion / Sync Flow

1. **Trigger:** when a login's Guardian sync succeeds, `guardian` publishes an event and `ingestion` syncs that user's main-account characters in the background, one after another, on its own single thread. A user who stays logged in gets no new activities until the next login. M7 adds the recurring trigger, which enqueues a `sync_job` row per character on a tunable interval so job execution is observable and retryable independently of the trigger; `sync_job` is unused until then. (On the chosen free-tier deployment, that trigger is an external GitHub Actions ping — see `DEPLOYMENT_PLAN.md`.)
2. **Checkpoint load:** the sync loads (or creates) the `SyncCheckpoint` row for that character — the last page saved, the newest `period` seen, whether the first full sync (the backfill) has finished, and a `status` (`idle`/`in_progress`/`error`). A row left `in_progress` by a restart is resumed like any other.
3. **Fetch activity pages:** until the backfill has finished, walk `GetActivityHistory` from the last page saved to the end of the history. After that, each run is a catch-up: walk from `page=0` until a page has an activity at or before the newest `period` seen. An already-saved `instanceId` never stops the walk: an interrupted sync, or another user's sync of a shared activity, would make it stop early and leave a gap. The newest `period` is set at the start of a backfill, and a catch-up moves it forward only when it finishes, so activities played during a backfill are picked up afterwards and a failed catch-up leaves no gap. *(Flagged sensitive to the PoC's findings: if the API has a hard depth cap, the backfill simply never reaches older activities — that's a product-copy constraint, not a code bug.)*
4. **Checkpoint update per page, before PGCR fetch:** during a backfill the page number is committed right after that page's activities, so a crash mid-run resumes from the last durably-recorded page (which is read again) rather than page 0.
5. **Enqueue PGCR fetch per new instanceId:** every newly discovered activity is inserted immediately as a lightweight `Activity` row (`pgcr_status = summary_only`), each in its own transaction, before any PGCR call — so a downstream PGCR failure never causes re-walking already-captured history pages. An activity whose own data can't be saved is skipped with a warning; any other failure ends that character's run.
6. **PGCR fetch loop (one call per instanceId — no batch endpoint exists):** on success, `activity` saves the report in one transaction: add the `Activity` row if missing, lock it, write a row for **every** participant in that match, then mark `pgcr_status = complete`. Ghost Protocol users get full stats and weapons; everyone else gets a slim row with enough to show who was in the match (see `DATABASE_DESIGN.md`). No transaction is open during a Bungie call.
7. **Partial/missing weapon data:** `weapon_data_status` is set on Ghost Protocol users' rows only. It is `present` if Bungie listed a weapon, or listed none and the player's kills are 0 (a confirmed zero, with no weapon rows), and `absent` if it listed none and kills are above 0 or missing. This operationalizes the "no data vs. zero" requirement from `PRODUCT_REQUIREMENTS.md` §5.
8. **Idempotency:** `Activity.bungie_instance_id` is unique, `ActivityParticipant` is unique on `(activity_id, bungie_character_id)` and `ActivityWeaponUsage` on `(activity_participant_id, weapon_definition_id)`. Saves of one activity run one at a time behind a lock on its row, and only add or update: a stat or weapon missing from a later reply keeps its saved value. A history page never overwrites report data.
9. **Retry/backoff:** the `bungie` HTTP client wraps every call with exponential backoff + jitter, triggered by HTTP 429 or a non-zero `ThrottleSeconds`, with the actual delay being `max(computed_backoff, ThrottleSeconds)`. At the `ingestion` level, a PGCR fetch that exhausts low-level retries marks that one activity `pgcr_status = retry_pending` (with an attempt counter) and moves on — one bad activity never blocks the rest of a character's backlog. A separate sweep job retries `retry_pending` activities on its own schedule, capping at a max-attempts threshold after which it's marked `failed`.
10. **Analytics:** no synchronous rollup call at the end of a job — `analytics` queries `activity`/`weapon` tables on demand (see module description above).
11. **Checkpoint completion:** on success, `status = 'idle'`, `last_synced_at = now()` (UTC) and the error count is reset. On failure, `status = 'error'` with the error recorded and counted, but the already-committed page/period cursor is left intact so the next run resumes correctly, and the user's other characters still sync.

**Phase B extensibility:** this checkpoint + worklist + idempotent-upsert pattern generalizes directly to inventory/loadout polling (a different endpoint, same shape) without restructuring `ingestion`'s job model.

## Database Interactions

Full schema in `DATABASE_DESIGN.md`. In summary: every Bungie-external ID is stored in its own `UNIQUE`-constrained column, never as the sole primary key; all timestamps are `TIMESTAMPTZ` in UTC; static manifest-derived tables are physically separate from user-specific tables so a manifest refresh never touches user data.

## External Dependencies

- **Bungie.net API** — the sole external data source. Treated as unreliable-by-design: outages, undocumented rate limits, and schema drift are all expected and handled via the `bungie` module's isolation + retry logic, never assumed away.
- **Neon (PostgreSQL)** — primary datastore. Free-tier autosuspend behavior (5 min idle) requires connection-pool configuration tolerant of cold-resume latency (see `DEPLOYMENT_PLAN.md`).
- **Render** — backend hosting. Free-tier sleep-on-idle behavior directly shapes the ingestion trigger design (external ping, not a pure in-process cron — see `DEPLOYMENT_PLAN.md`).

## Security Boundaries

- **Authorization:** every controller endpoint under `/api/characters/**`, `/api/activities/**`, `/api/weapons/usage/**` resolves the acting `User` from the session (never from a client-supplied ID) and verifies ownership (`character.linked_destiny_account.user_id == session.userId`, checked transitively for nested resources) in a shared service-layer guard — not only at the controller, so it can't be bypassed by a future internal caller. Other participants' rows (teammates/opponents present because they were in the same match) are only ever readable in that limited "who else was in this activity" context, never as a route into browsing a stranger's full history.
- **`Activity` is a shared resource, not an owned one.** Unlike `Character`, an `Activity` row is referenced by every participant's match, including users who never linked a Ghost Protocol account. The authorization guard for `/api/activities/{id}` must specifically check "does the requesting user have an `ActivityParticipant` row for this activity" (existence of that join row), **not** "does this activity exist" — an existence-only check is an easy accidental IDOR (any authenticated user could read any other user's activity report by guessing/incrementing an ID). An unauthorized or nonexistent ID must return the same response (404), so the endpoint never discloses which IDs are valid to a user who doesn't own them.
- **Never logged:** Bungie access/refresh tokens (even their encrypted form), the `X-API-Key`, session cookie values, and encryption key material. Structured logging scrubs field names matching `*token*`/`*secret*`/`*apiKey*`; full request/response bodies for `bungie`-module calls are never logged above TRACE, and TRACE is disabled outside local development.
- **Unlink/delete cascade:** unlinking a `LinkedDestinyAccount` cascades to its `Character` rows, which cascades to their `ActivityParticipant`/`ActivityWeaponUsage`/`SyncCheckpoint` rows. The shared `Activity` row itself is only removed once it has zero remaining participants (an explicit cleanup step, not a blind cascade, since other users' legitimate references must survive). Full user deletion cascades the same way down the chain and revokes the session.
- **CORS:** explicit origin allow-list containing only the known frontend domain (see `DEPLOYMENT_PLAN.md`'s Domain Strategy) with credentials enabled — never a wildcard (`*`) origin, which would be incompatible with credentialed requests anyway.
- **State-changing endpoints use non-`GET` HTTP verbs**, always — this is what lets `SameSite=Lax` actually block cross-site forgery: `Lax`'s top-level-navigation exception only ever applies to safe (`GET`) requests, so an account-disconnect or manual-sync-trigger action exposed as `GET` would defeat that protection entirely.
- **Spring Boot Actuator** exposes only `/actuator/health` publicly. Every other Actuator endpoint (`/env`, `/beans`, `/heapdump`, `/mappings`, `/configprops`, etc.) is disabled or requires admin-level authentication — left at defaults, Actuator is a well-known source of accidental secret/environment-variable disclosure.
- **No internal error detail in responses:** Spring Boot's default error page/stack-trace behavior is disabled in production (`server.error.include-stacktrace=never`, a custom error-body mapper) so an unhandled exception never leaks class names, SQL, or file paths to the client.
- **Baseline response headers** (`Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Strict-Transport-Security`) are set on every backend response and at the Vercel edge for the frontend — not left to framework defaults.
- **Untrusted display-name rendering:** Bungie-sourced display names — both the user's own and other players' from PGCR data — are untrusted strings. The frontend renders them only through normal JSX text interpolation (which auto-escapes); `dangerouslySetInnerHTML` or any raw-HTML path is never used for this data.
- **Manifest download hardening:** the `weapon` module's manifest fetch from Bungie's CDN (`jsonWorldContentPaths`) enforces HTTPS, a byte-size cap, and a request timeout — it's an unauthenticated bulk download, and nothing today bounds an unexpectedly large or slow response.

## Phase B Extension Points

- **`weapon` module:** generalizes to a broader `item_definition` table (armor, mods, ornaments) using the same hash-as-external-key pattern; a future `ItemInstance` table would FK into it exactly as `ActivityWeaponUsage` FKs into `WeaponDefinition` today.
- **`guardian` module:** `Character` already anchors a future loadout table; Phase B inventory sync reuses the same `ingestion` checkpoint/worklist pattern as a new job type.
- **`activity` module:** the `pgcr_status` state machine and retry-sweep pattern generalizes to any other "one-call-per-instance, no-batch-endpoint" Bungie resource Phase B might add.
- **`analytics` module:** Phase B materialized-rollup tables would live entirely inside `analytics`, reading from `activity_weapon_usage`/`weapon_definition` without requiring any change to how those tables are written.
