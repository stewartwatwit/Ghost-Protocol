# Ghost Protocol — Development Roadmap

This roadmap follows the milestone shape from the original project brief, adjusted in two places by this session's Bungie API research (`API_FEASIBILITY.md`): M0 is expanded into a concrete validation checklist for every "Unverified" finding, and M1 gains an explicit manual step the user must perform.

## M0 — Research and API Feasibility *(complete as of 2026-11-19)*

- [x] Review official Bungie API documentation and repository.
- [x] Investigate authentication, scopes, rate limits, ToS.
- [x] Investigate player/character retrieval, cross-save handling, privacy behavior.
- [x] Investigate activity history and PGCR structure, especially weapon-data coverage.
- [x] Investigate manifest/weapon definitions and Phase B item/inventory feasibility.
- [x] Document findings in `API_FEASIBILITY.md`, distinguishing Confirmed / Unverified / Assumption.
- [x] **Build the minimal proof-of-concept** (first actual code written, ahead of full implementation) that:
  1. [x] Completes a real OAuth authorization-code round trip against a registered Bungie application.
  2. [x] Retrieves a linked Destiny account via `GetLinkedProfiles`.
  3. [x] Retrieves Guardian characters via `GetProfile`.
  4. [x] Retrieves recent activity history via `GetActivityHistory` and walks pages far enough to observe whether/where it terminates. Terminated naturally after 23 page fetches / 5,453 activities — no cap encountered.
  5. [x] Retrieves at least one PGCR per activity type sampled: raid, strike, PvP, Gambit, Trials of Osiris, and Dungeon (all six, not just "if accessible").
  6. [x] Parses each PGCR and specifically records whether `extended.weapons` is populated for that mode. All six modes came back populated.
  7. [x] Resolves at least one weapon `referenceId` via the manifest and produces one small sample analytics result. 11/11 target hashes resolved; top weapons: Vex Mythoclast, Positive Outlook, Fighting Lion.
- [x] **Update `API_FEASIBILITY.md` and `PRODUCT_REQUIREMENTS.md`** with the PoC's actual findings. No Unverified item turned out more limited than hoped — all six activity-type samples and the full-history walk came back positive, so Weapon Analytics and Activity Explorer scope are unchanged from the original plan.

**M0 findings reviewed; proceeding to M1.**

## M1 — Architecture and Development Environment *(complete as of 2026-11-30)*

- [x] **Manual step (user-performed): register the Bungie application** at `bungie.net/en/Application` — confidential OAuth client, redirect URI pointing at `https://localhost:8443/callback` for local development, scope `ReadDestinyInventoryAndVault` (basic profile read is automatic). Done 2026-11-09, ahead of schedule as an M0 PoC prerequisite. **Confirmed finding:** Bungie's form rejects `http` redirect URIs outright ("must be a fully qualified URL using any scheme except http") — even for localhost — so the PoC's local callback listener must run over HTTPS via a locally-trusted cert (`mkcert`), not plain HTTP. **Note:** the redirect URI will need to be updated (or a second application registered) once production deployment begins at M9, since Bungie requires an exact match and doesn't support setting it dynamically per request.
- [x] Establish the Spring Boot project structure matching the module boundaries in `SYSTEM_ARCHITECTURE.md`. Done via [PR #11](https://github.com/stewartwatwit/Ghost-Protocol/pull/11), merged 2026-11-22.
- [x] Configure Spring Boot, Spring Security, Spring Data JPA/Hibernate, Maven. Done via [PR #11](https://github.com/stewartwatwit/Ghost-Protocol/pull/11), merged 2026-11-22 — no business logic or DB connection yet, JPA autoconfiguration excluded until step 4 below.
- [x] Configure the React + TypeScript + Vite frontend project, Tailwind CSS. Scaffold written (Vite + React 19 + TS + Tailwind v4, minimal placeholder page, no routing/API calls yet). Done via [PR #12](https://github.com/stewartwatwit/Ghost-Protocol/pull/12), merged 2026-11-22.
- [x] Configure Neon PostgreSQL connection (dev + prod), with HikariCP settings tolerant of free-tier autosuspend cold-resume (see `DEPLOYMENT_PLAN.md`). Backend wires a real `DataSource` (Postgres driver added, the step-4 autoconfiguration exclusion removed, Hikari tuned for cold-resume), reading `SPRING_DATASOURCE_*` from the environment rather than hardcoding them. Provisioned via `neon init`/`neon deploy` against the user's Neon project; verified end-to-end — backend started against the live `production` branch with a successful Hikari connection. See [PR #13](https://github.com/stewartwatwit/Ghost-Protocol/pull/13). **Note:** only the `production` branch exists so far — a separate `dev` branch (`neon checkout dev --create`) is deferred until Docker Compose local dev (step 6 below) or another concrete need for environment separation arrives.
- [x] Configure Flyway and commit `V1__initial_schema.sql` per `DATABASE_DESIGN.md`. All 11 Phase A tables created in dependency order; verified against the live Neon branch (migration v1 applied cleanly). See [PR #14](https://github.com/stewartwatwit/Ghost-Protocol/pull/14).
- [x] Configure Docker Compose for local development, scoped to Postgres only for now (backend/frontend stay native; containerizing them is deferred to M9) — see [issue #16](https://github.com/stewartwatwit/Ghost-Protocol/issues/16). `docker-compose.yml` runs `postgres:17` on host port 5435 (not 5432 — a native Postgres install already uses that port on the dev machine); `backend/run-local-docker.ps1` points the backend at it, verified end-to-end (Flyway applied `V1__initial_schema.sql` cleanly, Hikari connected). The Neon-backed path (`run-local.ps1`/`.env.local`) is unchanged and still works.
- [x] Establish the development workflow: branch strategy, PR review expectations, how `docs/` get updated alongside code changes. Documented in `docs/agents/workflow.md` (branch/PR granularity incl. when to combine tightly-coupled steps, automated PR review via Matt Pocock's `code-review` + `security-review`, doc-update rules). See [PR #18](https://github.com/stewartwatwit/Ghost-Protocol/pull/18).

**M1 complete; proceeding to M2.**

## M2 — Authentication

- [x] Implement the backend OAuth flow exactly as designed in `SYSTEM_ARCHITECTURE.md` (start/callback endpoints, state-nonce validation, confidential-client token exchange, encrypted token storage). Implemented and manually verified against local Docker Compose Postgres (M2 step 1, combined with the account-linking bullet below per `docs/agents/workflow.md`). See [PR #19](https://github.com/stewartwatwit/Ghost-Protocol/pull/19), merged 2026-12-01.
- [x] Implement account linking (`User` creation/lookup by `bungie_membership_id`). Implemented alongside the bullet above. See [PR #19](https://github.com/stewartwatwit/Ghost-Protocol/pull/19), merged 2026-12-01.
- [x] Implement the scheduled refresh-ahead-of-expiry job and the `needs_reauth` fallback path (M2 step 3). `TokenRefreshJob` runs every 5 minutes, refreshing tokens within a 12-minute-to-expiry buffer; a dead refresh token (or Bungie's `invalid_grant`) flags `needs_reauth` instead of retrying. See [PR #21](https://github.com/stewartwatwit/Ghost-Protocol/pull/21), merged 2026-12-02.
- [x] Implement backend session issuance (server-side session, `HttpOnly` cookie) and basic session-based auth on API routes (M2 step 4). Sessions persisted via Spring Session JDBC (30-day sliding expiry, `HttpOnly`/`Secure`/`SameSite=Lax`); `GET /api/auth/me` and `POST /api/auth/logout` added; routes deny-by-default. See [PR #23](https://github.com/stewartwatwit/Ghost-Protocol/pull/23), merged 2026-12-03.
- [x] Tests: full OAuth round-trip against mocked Bungie token endpoints; session issuance/validation; refresh-ahead scheduling logic; `needs_reauth` transition. OAuth round-trip (`AuthControllerTest`) and refresh-ahead/`needs_reauth` scheduling (`BungieOAuthTokenRepositoryTest`, `TokenRefreshJobTest`) landed with PR #19/#21 above; session issuance/validation (login → `/me` → logout round trip, fixation, 401 shape, CORS) landed with PR #23.

## M3 — Guardian Profiles

- [x] Implement `guardian` module: `GetLinkedProfiles` + `GetProfile` integration, cross-save-primary resolution, `LinkedDestinyAccount`/`Character` persistence. `BungieProfileClient`, `LinkedDestinyAccount`/`Character` entities and repositories, and `GuardianSyncService`/`GuardianSyncWriter` (cross-save resolution, cross-user conflict rollback, stale-character cleanup) are implemented, no caller wired up yet. See [PR #24](https://github.com/stewartwatwit/Ghost-Protocol/pull/24), merged 2026-12-05.
- [x] Implement graceful handling of absent/privacy-gated components (no assumption that any component is always present). `CharactersComponentDto` gained a `disabled` field; `BungieProfileClient.fetchProfile` now tells "Bungie withheld this data" (`null`) apart from "confirmed zero" (empty list). `GuardianSyncWriter` persists that via `linked_destiny_account.characters_component_status` (`present`/`absent`/`unknown`), leaving existing `Character` rows untouched on an unavailable fetch and resetting status to `unknown` on demotion. See [PR #25](https://github.com/stewartwatwit/Ghost-Protocol/pull/25), merged.
- [x] Implement Guardian profile REST endpoints, scoped to the requesting session's own account. `GET /api/guardian/profile` (`GuardianProfileController`/`GuardianProfileService`) returns the logged-in user's saved linked accounts, each with `primary` (shared `MainAccountRule`, also used by the sync), `charactersComponentStatus`, and its characters sorted newest-played first. Reads saved data only; never calls Bungie. See [PR #28](https://github.com/stewartwatwit/Ghost-Protocol/pull/28), merged 2026-12-12.
- [x] Tests: cross-save card resolution against representative fixture responses; absent-component handling; authorization (user A cannot read user B's characters). Most landed with PRs #24/#25/#28 above. This step adds `GuardianSyncToProfileTest`, which runs a real sync (WireMock as Bungie, real repositories on H2) and reads the result through `GET /api/guardian/profile`. It also fixes a gap in bullet 2: a `Characters` component returned without `data` now counts as withheld, not as a confirmed zero. See [PR #29](https://github.com/stewartwatwit/Ghost-Protocol/pull/29), merged.

**M3 complete; proceeding to M4.** The Guardian sync had no production caller when M3 closed; M4's first bullet ([PR #31](https://github.com/stewartwatwit/Ghost-Protocol/pull/31)) now runs it after every login.

## M4 — Activity Ingestion

- [x] **Design first, then implement: what runs a new user's first Guardian sync.** `sync_job` requires a character, so the per-character job design can't start a new user off. Agreed direction: start the Guardian sync in the background right after login, so a Bungie failure can't block signing in, with the recurring `ingestion` job refreshing existing users. See `OPEN_QUESTIONS.md` #16; [issue #27](https://github.com/stewartwatwit/Ghost-Protocol/issues/27) is best fixed before or alongside this, because stale rows only build up once syncs run repeatedly. **Done on branch `guardian/login-sync`:** every successful login now starts a background Guardian sync (state saved in the new `guardian_sync` table and returned on `GET /api/guardian/profile`); the recurring `ingestion` job still handles refreshing existing users. [PR #31](https://github.com/stewartwatwit/Ghost-Protocol/pull/31).
- [x] Implement `activity` module's `GetActivityHistory` + `GetPostGameCarnageReport` integration. **Done on branch `activity/history-pgcr-client`:** `bungie`'s activity client fetches one history page and one PGCR, proven with a live check; nothing is saved or calls it yet. [PR #34](https://github.com/stewartwatwit/Ghost-Protocol/pull/34).
- [x] Download the Destiny manifest (download/diff/upsert of `weapon_definition`) before the upsert step below, which needs those rows. See `OPEN_QUESTIONS.md` #17. **Done in [PR #37](https://github.com/stewartwatwit/Ghost-Protocol/pull/37).**
- [x] Implement the idempotent upsert logic (`bungie_instance_id` unique constraint, `ON CONFLICT` handling). **Done:** `activity`'s save service, not yet called by anything. [PR #46](https://github.com/stewartwatwit/Ghost-Protocol/pull/46).
- [x] Implement `weapon_data_status` tracking (`present`/`absent`/`unknown`). **Done** in the same PR, [PR #46](https://github.com/stewartwatwit/Ghost-Protocol/pull/46).
- [ ] Implement the `ingestion` module's checkpoint + worklist pipeline, including the page-by-page checkpoint commit and the PGCR retry/backoff sweep. Also handle the two items deferred from PR #46: `complete` activities where a saved user's row is still slim (`OPEN_QUESTIONS.md` #20) and the size of the history-page transaction (`OPEN_QUESTIONS.md` #21). **In progress, split into two PRs.** Done on branch `ingestion/history-checkpoint`: the history sync after every login, with checkpoints, resume and catch-up, and one transaction per activity (`OPEN_QUESTIONS.md` #21). Left for the second PR: the report worklist, retry/backoff and sweep, `OPEN_QUESTIONS.md` #20, and sync progress in the API.
- [ ] Tests: duplicate-activity prevention under concurrent/re-run syncs; checkpoint resume after a simulated crash; retry/backoff behavior against mocked 429/`ThrottleSeconds` responses; partial-PGCR-failure isolation (one bad activity doesn't block the rest of the backlog). **In progress:** re-run and resume tests are done with the history sync; the throttling and PGCR tests come with the second PR.

## M5 — Historical Data and Analytics

- [ ] Implement the `weapon` module: hash-to-definition lookups (the manifest download moved to M4).
- [ ] Implement `analytics` module's on-demand query services: weapon usage over time, by activity type, by character; performance trends; completion history.
- [ ] Ensure every analytics query explicitly distinguishes "no data" from "zero" per `PRODUCT_REQUIREMENTS.md` §5–6.
- [ ] Tests: analytics calculations against known fixture datasets (known inputs → known expected aggregates); missing-data vs. zero-value rendering logic.

## M6 — Frontend Dashboard

- [ ] Implement navigation shell and the six pages from `PRODUCT_REQUIREMENTS.md`: Dashboard, Guardian Profile, Activity Explorer, Activity Report, Weapon Analytics, Account Settings.
- [ ] Implement loading/error/empty states consistently across all pages.
- [ ] Show a first-sync loading state that tells a new user their first sync may take longer, with progress (reports loaded out of activities found).
- [ ] Implement charts (Recharts or equivalent) with explicit units, time ranges, and accessible color contrast.
- [ ] Implement the "data unavailable" vs. "confirmed zero" distinction in the UI wherever analytics or profile data can be absent.
- [ ] Tests: component rendering for each state (loading/error/empty/populated); API integration tests against a mocked backend; chart rendering with representative fixture data.

## M7 — Synchronization and Reliability

- [ ] Wire the `ingestion` scheduler to its production trigger (the GitHub Actions free-tier workaround from `DEPLOYMENT_PLAN.md`, since Render's free tier has no native cron/background worker).
- [ ] Add monitoring/visibility into `sync_checkpoint`/`sync_job` state (even a simple admin-only status endpoint for Phase A).
- [ ] Harden error handling across the ingestion pipeline based on real-world behavior observed since M4.
- [ ] Add recurring Destiny manifest syncs alongside the startup check, and revisit a lock once runs can overlap (M4 step 3 syncs only at startup, with no lock).
- [ ] Load-test the ingestion pipeline against a larger synthetic history (simulating a long-tenured account) to validate the checkpoint/backoff design under volume, not just unit-test fixtures.

## M8 — Testing and Security

- [ ] Expand unit and integration test coverage across all modules.
- [ ] Introduce Testcontainers-based integration tests against real PostgreSQL (not a developer's local DB, not SQLite-in-memory) for every repository/query that matters.
- [ ] Security review: confirm no token/secret ever appears in logs; confirm every user-data endpoint enforces ownership; confirm account-unlink/delete cascades behave as designed in `DATABASE_DESIGN.md`.
- [ ] Explicitly test failure scenarios: Bungie API outage/timeout, malformed/partial API responses, expired refresh token, database connection failure mid-sync.

## M9 — Deployment

- [ ] **Manual step (user-performed): register a custom domain** and configure `app.<domain>` (Vercel) + `api.<domain>` (Render) per `DEPLOYMENT_PLAN.md`'s Domain Strategy — required so the session cookie is same-site between frontend and backend once they're on separate hosted platforms. Claude cannot purchase a domain on the user's behalf. Not needed before this milestone — local development (M1-M8) runs entirely on `localhost`, where frontend/backend ports are same-site regardless of this step.
- [ ] Update the Bungie application's registered redirect URI (or register a second application) to point at the production callback URL, per the note in M1.
- [ ] Stand up production Neon database, Render backend service, Vercel frontend deployment per `DEPLOYMENT_PLAN.md`.
- [ ] Configure GitHub Actions CI/CD: backend build/test, frontend build/test, Docker image build, deploy on merge to `main`.
- [ ] Implement demo mode with synthetic fixture data, isolated from any real-user code path.
- [ ] Configure health checks, structured logging, and basic error monitoring.
- [ ] Write/finalize user-facing documentation (updated README, any setup docs needed for future contributors).

## M10 — Phase B (not started until Phase A is stable and deployed)

- [ ] Re-run API feasibility research specifically for inventory/item-instance endpoints and loadout-write endpoints before committing to a Phase B scope (this session's research only surveyed these at a high level — see `API_FEASIBILITY.md` §5).
- [ ] Evaluate and prioritize companion functionality: inventory management, loadout creation/comparison, collections/triumphs tracking.
- [ ] Extend the schema/modules per the Phase B extension points already identified in `SYSTEM_ARCHITECTURE.md` and `DATABASE_DESIGN.md` — no speculative tables are built until a specific Phase B feature is approved.

---

**Gate between every milestone:** per the project's own working agreement, each milestone's implementation is reviewed (tests run, code reviewed, docs updated) before moving to the next — this roadmap is a sequence of approval gates, not a schedule to rush through.
