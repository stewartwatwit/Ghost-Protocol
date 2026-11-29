Behavioral guidelines to reduce common LLM coding mistakes. Merge with project-specific instructions as needed.

Tradeoff: These guidelines bias toward caution over speed. For trivial tasks, use judgment.

1. Think Before Coding

Don't assume. Don't hide confusion. Surface tradeoffs.

Before implementing:

State your assumptions explicitly. If uncertain, ask.

If multiple interpretations exist, present them - don't pick silently.

If a simpler approach exists, say so. Push back when warranted.

If something is unclear, stop. Name what's confusing. Ask.

2. Simplicity First

Minimum code that solves the problem. Nothing speculative.

No features beyond what was asked.

No abstractions for single-use code.

No "flexibility" or "configurability" that wasn't requested.

No error handling for impossible scenarios.

If you write 200 lines and it could be 50, rewrite it.

Ask yourself: "Would a senior engineer say this is overcomplicated?" If yes, simplify.

3. Surgical Changes

Touch only what you must. Clean up only your own mess.

When editing existing code:

Don't "improve" adjacent code, comments, or formatting.

Don't refactor things that aren't broken.

Match existing style, even if you'd do it differently.

If you notice unrelated dead code, mention it - don't delete it.

When your changes create orphans:

Remove imports/variables/functions that YOUR changes made unused.

Don't remove pre-existing dead code unless asked.

The test: Every changed line should trace directly to the user's request.

4. Goal-Driven Execution

Define success criteria. Loop until verified.

Transform tasks into verifiable goals:

"Add validation" → "Write tests for invalid inputs, then make them pass"

"Fix the bug" → "Write a test that reproduces it, then make it pass"

"Refactor X" → "Ensure tests pass before and after"

For multi-step tasks, state a brief plan:

1. [Step] → verify: [check]
2. [Step] → verify: [check]
3. [Step] → verify: [check]
Strong success criteria let you loop independently. Weak criteria ("make it work") require constant clarification.

These guidelines are working if: fewer unnecessary changes in diffs, fewer rewrites due to overcomplication, and clarifying questions come before implementation rather than after mistakes.

## Project workflow rules

- **PR per step**: each implementation step gets its own branch + PR. Never commit straight to `main` (applies from 2026-11-09 onward).
- **Write → run → review**: Claude writes the code, the user runs it, then the user manually spins up a review agent to check edge cases/vulnerabilities before opening the PR. This is not something the active working agent triggers on its own.
- **PR closing comments**: skip the standard `.env`/`tokens.json`-gitignore boilerplate unless the PR actually touched that area.
- **Routine git/nav commands**: run unasked (`git status`, `git log`, `cd`, etc.). Still confirm before risky operations (force-push, `reset --hard`, etc.).
- **Obsidian vault**: once this repo has a `.gitignore`, add `Ghost Protocol/` (the vault folder) to it.
- **Keep the roadmap current**: after each step lands (PR opened/merged), update `docs/DEVELOPMENT_ROADMAP.md` to check off the completed item(s) and note in-progress ones (PR link + what's left), so the doc always reflects the actual step the project is on.

## Agent skills

### Issue tracker

Issues are tracked as GitHub Issues on `stewartwatwit/Ghost-Protocol`, via the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Domain docs

Single-context layout: `GLOSSARY.md` + `docs/adr/` at the repo root. See `docs/agents/domain.md`.