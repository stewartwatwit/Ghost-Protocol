# Development workflow

How implementation steps turn into branches, PRs, and doc updates for this repo. Finalized as the last M1 item in `docs/DEVELOPMENT_ROADMAP.md`; expect this doc itself to change as the workflow proves out (see **Changing this doc** below).

## Branch & PR granularity

- One roadmap step = one branch + one PR, by default. Never commit straight to `main`.
- At the start of each new step, look ahead at the rest of the *current milestone's* remaining checklist items. Fold the next item into the same PR only when it's tightly coupled to the one just starting — same module, and splitting them would leave one half not independently meaningful or testable. Being in the same module alone isn't enough to combine. If nothing ahead is tightly coupled, the step stays its own PR.
- Branch prefix: the module name once a step lives squarely in one module (`auth/`, `guardian/`, `activity/`, `weapon/`, `ingestion/`, `analytics/`, matching `SYSTEM_ARCHITECTURE.md`'s module boundaries). Use `infra/`/`docs/` for cross-cutting work. (`poc/` was M0-only.)
- Merge every PR as a regular merge commit — no squash, no rebase.

## Flow per step

1. **Plan** (Opus, main session): agree the approach with the user and write the spec. The user will often then run `to-tickets` to split it into tickets.
2. **Implement** (Sonnet, fresh subagent): once the user approves the plan, the main session hands the work to the `implementer` subagent (`.claude/agents/implementer.md`), which writes the code and tests and reports back. With tickets, use a fresh implementer for each one, one at a time, blockers first. Without tickets, hand it the whole spec.
3. **Run** (user): the user runs it locally and confirms it works.
4. **Review** (fresh subagents): the main session runs both review skills, before the PR opens. See **PR review** below.
5. **Triage** (Opus, main session): handle the findings (see **Findings handling** below), then open the PR.

### Where the spec and tickets live

- Roadmap step: the "Current Spec" and "Current Tickets" notes in the Obsidian vault.
- Work that starts from a GitHub issue: the spec is a comment on that issue, and any tickets are its sub-issues.

The implementer sees only what it is handed. Pass it the text, or the note's absolute path (or issue number). For a ticket, name which one to build and include the spec as background. The vault is gitignored and therefore missing from git worktrees, so a relative path to a note won't work there.

### Exceptions

- One-line changes: the main session makes them itself, with no handoff.
- Work the user wants to watch or steer: the user starts a separate Sonnet session instead of using the subagent. Review, triage and the PR still happen in the main Opus session.

## PR review — automated

Reviews are done by subagents with fresh context, never by the agent that wrote the code. The main session starts both skills directly, and each runs its checks in its own subagents:

1. **`mattpocock-skills:code-review`** — Standards axis against this repo's documented conventions, Spec axis against the approved spec and its tickets, if any (see **Where the spec and tickets live**), plus the `DEVELOPMENT_ROADMAP.md` bullet(s) or issue it came from (and whichever design doc, e.g. `SYSTEM_ARCHITECTURE.md`/`DATABASE_DESIGN.md`, is relevant).
2. **`security-review`** — vulnerability/security pass over the pending changes.

No third review skill is run — these two cover correctness, standards, spec-match, and security between them.

Findings handling: fix clear-cut findings automatically and open the PR already clean. Surface genuinely ambiguous findings to the user and get a call before fixing/opening.

This replaces the earlier rule that review was user-triggered only; the main session now triggers it itself as a normal part of finishing a step.

### PR body

- **Test plan** checklist once the step adds automated tests to report. Non-testable changes (pure docs/config) stay prose-only — no empty checklist.
- No requirement to file a GitHub issue per step; the roadmap line is the ticket. File a real issue only for something worth tracking independently (a bug, a deferred follow-up).
- Running Matt Pocock's `to-spec` skill against a non-issue item (a roadmap step, etc.) writes the resulting spec into the "Current Spec" note in the Obsidian vault instead of opening a GitHub issue. If that note already holds a spec, overwrite it — it's left over from the previous step.
- Likewise, running Matt Pocock's `to-tickets` skill against a roadmap step writes the tickets into a single "Current Tickets" note in the Obsidian vault (one section per ticket, with its blockers and acceptance criteria) instead of opening GitHub issues. Overwrite it at each new step.
- Closing comments skip the standard `.env`/`tokens.json`-gitignore boilerplate unless the PR actually touched that area.

## Docs updated alongside code

- **Roadmap**: at the start of every new step, check `docs/DEVELOPMENT_ROADMAP.md` for the item(s) it covers. Every time a step lands, check off the completed item(s) with a link to its PR, and note in-progress ones (PR link + what's left).
- **Design docs** (`SYSTEM_ARCHITECTURE.md`, `DATABASE_DESIGN.md`, etc.): left as-is by default. Update only when a step makes a substantial, deliberate deviation from them worth recording — not proactively on every touch.
- **`docs/CHANGELOG.md`**: appended once per milestone closeout, not per-PR.
- **CI**: intentionally deferred to M9. Until then, "tests pass" means the local run during the implement → run → review flow, not a CI gate.

## Changing this doc

These rules are expected to change as the project learns what works. A change to this file rides along in whatever branch/PR is already open for other work — it never needs its own dedicated branch or PR.
