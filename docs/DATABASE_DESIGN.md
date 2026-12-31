# Ghost Protocol — Database Design (Phase A)

Target: PostgreSQL (Neon, managed). Migrations via Flyway.

## Conventions

- Every table has an internal surrogate primary key (`BIGSERIAL`), **never** a Bungie-supplied ID as the sole PK — Bungie IDs are numeric/string values we don't control the issuance or uniqueness guarantees of across contexts.
- Every Bungie-external ID is stored in its own column with a `UNIQUE` constraint.
- Every timestamp column is `TIMESTAMPTZ`, stored in UTC (`created_at`/`updated_at` on every table, plus domain timestamps like `period`).
- Static, manifest-derived tables (`weapon_definition`, `manifest_version`) are physically separate from user-specific tables, so a manifest refresh is a bulk operation untangled from user-data lifecycle.
- No table stores raw, unprocessed Bungie JSON payloads indefinitely — only the normalized minimum actually queried. Full PGCR/activity-history JSON is discarded after mapping; it's re-fetchable from Bungie by `bungie_instance_id` on demand (modulo the PGCR-retention risk noted in `API_FEASIBILITY.md` §4 — no official retention guarantee exists even though a ~9-year lower bound is now PoC-confirmed; mitigated by prompt ingestion, not by raw-payload hoarding).

## Entity Relationship Overview

```
app_user 1───1 bungie_oauth_token
app_user 1───N linked_destiny_account
app_user 1───1 guardian_sync
linked_destiny_account 1───N character
character 1───N activity_participant N───1 activity
activity_participant 1───N activity_weapon_usage N───1 weapon_definition
character 1───1 sync_checkpoint
character 1───N sync_job
manifest_version (standalone, versions weapon_definition as a set)
```

`activity` is shared across all participants — one row per Bungie activity instance, never duplicated per user.

## Tables

### `app_user`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `bungie_membership_id` | `VARCHAR UNIQUE NOT NULL` | Bungie.net membership ID — the identity anchor |
| `display_name` | `VARCHAR` | |
| `status` | `VARCHAR` | `active`, `deactivated` |
| `created_at`, `updated_at`, `last_login_at` | `TIMESTAMPTZ` | |

### `bungie_oauth_token`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `user_id` | `BIGINT UNIQUE NOT NULL FK -> app_user.id` | 1:1 with `app_user`, kept as its own table so token data can have tighter row-level access/audit controls and be trivially excluded from general `app_user` reads |
| `access_token_encrypted` | `BYTEA NOT NULL` | AES-GCM encrypted |
| `refresh_token_encrypted` | `BYTEA NOT NULL` | AES-GCM encrypted |
| `access_token_expires_at` | `TIMESTAMPTZ NOT NULL` | |
| `refresh_token_expires_at` | `TIMESTAMPTZ` | nullable — docs give an example-only ~90-day figure, not a guarantee |
| `needs_reauth` | `BOOLEAN DEFAULT false` | set when a refresh attempt fails because the refresh token itself is dead |

Index: `access_token_expires_at` (supports the refresh-ahead scheduler's scan query).

### `linked_destiny_account`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `user_id` | `BIGINT NOT NULL FK -> app_user.id` | |
| `destiny_membership_id` | `VARCHAR NOT NULL` | Bungie's per-platform membership ID |
| `membership_type` | `SMALLINT NOT NULL` | `BungieMembershipType` enum int (Xbox/PSN/Steam/etc.) |
| `is_cross_save_primary` | `BOOLEAN NOT NULL DEFAULT false` | mirrors `GetLinkedProfiles`' `isCrossSavePrimary` |
| `is_overridden` | `BOOLEAN NOT NULL DEFAULT false` | mirrors `isOverridden` |
| `cross_save_override_type` | `SMALLINT` | nullable, mirrors `crossSaveOverride` |
| `applicable_membership_types` | `SMALLINT[]` | Postgres array — small fixed-shape list, not worth normalizing into its own table |
| `last_profile_sync_at` | `TIMESTAMPTZ` | |
| `characters_component_status` | `VARCHAR NOT NULL DEFAULT 'unknown'` | `present`, `absent`, `unknown` — same vocabulary as `activity_participant.weapon_data_status`; only this account's primary-flagged sync run updates it, to null-vs-empty-tell-apart an unavailable `Characters` (200) component from a confirmed-zero one |

Constraint: `UNIQUE (destiny_membership_id, membership_type)` — the idempotent-upsert key; also prevents two internal users both claiming the same Destiny account.
Index: `(user_id, is_cross_save_primary)` for the "get this user's primary account" query.

**Why store every card, not just the primary:** `PRODUCT_REQUIREMENTS.md` §1 requires surfacing merged/inactive platforms in the UI; storing every `GetLinkedProfiles` card (with the primary flagged) lets the frontend render that without an extra Bungie call.

### `character`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `linked_destiny_account_id` | `BIGINT NOT NULL FK -> linked_destiny_account.id` | |
| `destiny_character_id` | `VARCHAR NOT NULL` | Bungie character ID |
| `class_type`, `race_type`, `gender_type` | `SMALLINT` | |
| `light_level` | `INT` | |
| `last_played_at` | `TIMESTAMPTZ` | |
| `minutes_played_total` | `INT` | |
| `emblem_path` | `VARCHAR` | nullable — optional component |
| `profile_minted_at` | `TIMESTAMPTZ` | mirrors `responseMintedTimestamp`, used for the "data as of" staleness display required by `PRODUCT_REQUIREMENTS.md` §2 |

Constraint: `UNIQUE (linked_destiny_account_id, destiny_character_id)`.
Index: `destiny_character_id` (constant ingestion join key).

### `guardian_sync`
State of each user's latest Guardian sync (the login-triggered sync described in `SYSTEM_ARCHITECTURE.md`). Owned by the `guardian` module; its own table rather than columns on `app_user`, so Guardian data stays out of the `auth` entity and a login's `app_user` save can't overwrite a fresh status. `sync_job` can't hold it because that requires a character.
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `user_id` | `BIGINT UNIQUE NOT NULL FK -> app_user.id ON DELETE CASCADE` | one row per user |
| `status` | `VARCHAR NOT NULL` | `pending`, `succeeded`, `failed` (CHECK constraint). A `pending` row 5 or more minutes old is *reported* as `failed` when read; the stored value is not rewritten |
| `started_at` | `TIMESTAMPTZ NOT NULL` | when the latest sync was requested |
| `finished_at` | `TIMESTAMPTZ` | null while pending, and for a sync that never recorded a finish |
| `created_at`, `updated_at` | `TIMESTAMPTZ` | |

### `activity`
One row per **Bungie activity instance**, shared across all participants.
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `bungie_instance_id` | `BIGINT NOT NULL UNIQUE` | the idempotency key for this table |
| `activity_hash` | `BIGINT NOT NULL` | director activity definition hash, manifest-resolvable |
| `mode` | `SMALLINT NOT NULL` | primary `DestinyActivityModeType` |
| `modes` | `SMALLINT[]` | full modes array Bungie returns |
| `period` | `TIMESTAMPTZ NOT NULL` | activity start time, UTC |
| `is_private` | `BOOLEAN NOT NULL DEFAULT false` | |
| `reference_id` | `BIGINT` | the second activity definition hash Bungie sends (`referenceId`); nullable |
| `was_started_from_beginning` | `BOOLEAN` | from the PGCR; nullable |
| `pgcr_status` | `VARCHAR NOT NULL DEFAULT 'summary_only'` | `summary_only`, `complete`, `retry_pending`, `failed` |
| `pgcr_fetch_attempts` | `SMALLINT NOT NULL DEFAULT 0` | |

Indexes: `(mode, period DESC)` for mode-filtered recent-activity queries; `pgcr_status` for the retry sweep job.

**Trials of Osiris filtering note:** Bungie tags Trials of Osiris activities with both `mode=5` and `mode=84` in the `modes[]` array simultaneously, per a dual-tagging finding from M0 development work. (The `AllPvP`/`TrialsOfOsiris` names for 5/84 carry the same "Unverified against an official source" caveat as `OPEN_QUESTIONS.md` #14 — this note is about the dual-tagging *behavior*, not a fresh confirmation of the integer→name mapping.) Filtering logic must inspect `modes[]` — not just the singular `mode` column — so Trials activities stay independently filterable without being excluded from general AllPvP views. Which value the singular `mode` column ends up storing for a Trials match is an implementation detail to confirm when the `bungie`→`activity` mapper is built in M2, not before.

### `activity_participant`
Per-player-per-activity stats.
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `activity_id` | `BIGINT NOT NULL FK -> activity.id` | |
| `bungie_character_id` | `VARCHAR NOT NULL` | Bungie's character ID, for every participant |
| `character_id` | `BIGINT FK -> character.id` | nullable — set only for a Ghost Protocol user's saved character |
| `bungie_destiny_user_info` | `JSONB` | minimal denormalized snapshot (membership ID, platform, display name) from the report, so match context ("vs. PlayerX") renders without forcing a full account-link for every opponent — see `OPEN_QUESTIONS.md` #1 |
| `standing` | `SMALLINT` | win/loss/placement; nullable until PGCR fetched |
| `completed` | `BOOLEAN` | |
| `kills`, `deaths`, `assists`, `score` | `INT` | promoted, indexable columns for the common cross-mode stats |
| `values` | `JSONB NOT NULL` | the full per-character stat dict beyond the promoted columns |
| `extended_values` | `JSONB` | the full `extended.values` stat dict (grenade, melee, super, ability kills, medals); full rows only |
| `weapon_data_status` | `VARCHAR NOT NULL DEFAULT 'unknown'` | `present`, `absent`, `unknown` — the explicit "no data vs. zero" flag required by `PRODUCT_REQUIREMENTS.md` §5 |

Constraint: `UNIQUE (activity_id, bungie_character_id)` — idempotency key for this table, so one player on two characters keeps two rows.
Index: `character_id` (drives most analytics reads).

**Full and slim rows:** a Ghost Protocol user's row is full: linked character, identity snapshot, standing, promoted stats, `values`, `extended_values`, weapon usage and a `weapon_data_status`. Everyone else's row is slim: identity snapshot, standing, `completed`, `kills`, `deaths`, `assists` and `score`, with an empty `values`, no weapon rows and status `unknown`. A slim row becomes full on the same row when the report is saved again after that character is saved. A row that came from activity history alone has no identity snapshot or standing.

**`weapon_data_status`:**

| Status | Meaning |
|---|---|
| `present` | Bungie listed at least one weapon, or listed none and the player's kills are 0 (a confirmed zero, with no weapon rows) |
| `absent` | Bungie listed no weapons, and kills are above 0 or missing |
| `unknown` | this person's full report hasn't been saved yet, so it is still needed even if the activity is `complete` |

`present` never drops back to `absent`. With `present` and no weapon rows, there were no weapon kills, but which weapons were carried is not known.

**Why JSONB + promoted columns, not a fully normalized stats table:** Bungie's per-character `values` dict is a loosely-typed, mode-dependent bag that has grown over time without a versioned contract (`API_FEASIBILITY.md` §4). Fully normalizing every possible key into columns means a schema migration every time Bungie adds a stat, with most columns null for most modes. JSONB keeps ingestion simple and future-proof; the handful of stats that genuinely need fast/indexable cross-mode queries (kills, deaths, assists, score) are *also* promoted to typed columns, giving the best of both: no migration churn for the long tail, and real indexes for the common dashboard path.

**Confirmed field sourcing (gap-closure PoC step 8, 2026-11-21):** `kills`/`deaths`/`assists`/`score`/`completed` all come from `values.<key>.basic.value` in the raw PGCR entry, not from any top-level entry field — and Bungie returns every one of these as a JSON floating-point number even though they're semantically integer/boolean (`kills: 475.0`, `completed: 1.0`), so the `activity` module's mapping layer must round/cast explicitly rather than assume an integral JSON type. `standing` is the one exception: it's genuinely a top-level entry field, confirmed present (defaulting to `0`) even for solo Raid/Strike/Dungeon activities with no opponent to stand against — a same-named `values.standing` key also exists, but only in team-based modes (PvP/Gambit/Trials), and should be ignored in favor of the always-present top-level field.

### `weapon_definition`
Manifest-derived, static game data — physically separate from user data.
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `item_hash` | `BIGINT NOT NULL UNIQUE` | `DestinyInventoryItemDefinition` hash — the natural key |
| `display_name` | `VARCHAR NOT NULL` | |
| `icon_path` | `VARCHAR` | |
| `item_type` | `VARCHAR` | |
| `damage_type` | `SMALLINT` | |
| `tier_type` | `SMALLINT` | |
| `manifest_version` | `VARCHAR NOT NULL` | version this row was last refreshed from; `placeholder` for a weapon seen in a report before the manifest listed it (blank name, inactive) |
| `is_active` | `BOOLEAN NOT NULL DEFAULT true` | soft-flag if a hash disappears from a newer manifest — historical `activity_weapon_usage` rows still reference it, so it's never hard-deleted |

### `manifest_version`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `version` | `VARCHAR UNIQUE NOT NULL` | |
| `locale` | `VARCHAR NOT NULL DEFAULT 'en'` | |
| `synced_at` | `TIMESTAMPTZ NOT NULL` | |

Tracks which manifest version is currently applied, so the manifest sync job can diff "current Bungie version" vs. "our stored version" before re-downloading (manifest size/cadence is undocumented per `API_FEASIBILITY.md` §5, so avoiding unnecessary re-downloads matters).

### `activity_weapon_usage`
Per-participant per-weapon stats.
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `activity_participant_id` | `BIGINT NOT NULL FK -> activity_participant.id` | |
| `weapon_definition_id` | `BIGINT NOT NULL FK -> weapon_definition.id` | |
| `kills`, `precision_kills` | `INT` | promoted columns |
| `values` | `JSONB` | the full per-weapon stat dict beyond the promoted columns, same rationale as `activity_participant.values` |

Constraint: `UNIQUE (activity_participant_id, weapon_definition_id)` — idempotency key for this table.
Index: `weapon_definition_id` (drives the "usage of weapon X over time" analytics query — the core Weapon Analytics feature).

### `sync_checkpoint`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `character_id` | `BIGINT NOT NULL UNIQUE FK -> character.id` | |
| `status` | `VARCHAR NOT NULL DEFAULT 'idle'` | `idle`, `in_progress`, `error` |
| `last_synced_at` | `TIMESTAMPTZ` | |
| `newest_period_seen` | `TIMESTAMPTZ` | where a catch-up stops; set once at the start of the backfill, then moved forward only when a catch-up finishes |
| `furthest_page_scanned` | `INT NOT NULL DEFAULT 0` | last page the backfill saved, where it resumes; not changed by a catch-up |
| `backfill_complete` | `BOOLEAN NOT NULL DEFAULT false` | whether the first full history sync has finished; added in V6 |
| `last_error` | `TEXT` | |
| `consecutive_error_count` | `SMALLINT NOT NULL DEFAULT 0` | |

This is the exact per-character cursor/state the ingestion pipeline (`SYSTEM_ARCHITECTURE.md`, step 4) reads/writes to resume after a restart.

### `sync_job`
| Column | Type | Notes |
|---|---|---|
| `id` | `BIGSERIAL PK` | |
| `character_id` | `BIGINT NOT NULL FK -> character.id` | |
| `job_type` | `VARCHAR NOT NULL` | `activity_sync`, `pgcr_retry_sweep`, ... |
| `status` | `VARCHAR NOT NULL DEFAULT 'queued'` | `queued`, `running`, `succeeded`, `failed` |
| `enqueued_at`, `started_at`, `finished_at` | `TIMESTAMPTZ` | |

Index: `(status, enqueued_at)` for the worker's "next job to pick up" query.

## Migration Strategy

- Flyway, versioned SQL migrations under `src/main/resources/db/migration/`.
- `V1__initial_schema.sql` creates all tables above in dependency order.
- Manifest-derived tables (`weapon_definition`, `manifest_version`) are seeded by the application's manifest-sync job at runtime, not by migration scripts — migrations only create structure, never game-content data.
- Every future schema change is a new versioned migration; no editing of already-applied migrations.

## Security & Lifecycle

- **Authorization:** enforced at the service layer per `SYSTEM_ARCHITECTURE.md`'s Security Boundaries section — every query touching `character`/`activity_participant`/`activity_weapon_usage` is scoped to the requesting session's own `linked_destiny_account`.
- **Unlink cascade:** `ON DELETE CASCADE` from `linked_destiny_account` → `character` → `activity_participant`/`sync_checkpoint` → `activity_weapon_usage`. `activity` rows are **not** cascade-deleted (other users' participants may still reference them); an explicit cleanup job removes an `activity` row only once it has zero remaining `activity_participant` rows.
- **Full account deletion:** cascades `app_user` → `bungie_oauth_token`, `linked_destiny_account` → ... down the same chain, and revokes the active session.
- **What's never persisted:** Bungie passwords (never collected at all), raw unprocessed API JSON payloads (discarded after mapping), and plaintext OAuth tokens (always encrypted at rest).
