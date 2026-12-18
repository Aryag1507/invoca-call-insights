# CLAUDE.md: operating rules for the build phase

Call Insights Dashboard (Invoca take-home). Design lives elsewhere: `SPEC.md` = what and acceptance criteria (REQ-xx, AC-xx.x); `PLAN.md` = architecture, API, conventions, milestones, REQ to test map; `DECISIONS.md` = choices (don't re-litigate them).

## Principles
- Correctness and trustworthy numbers come before features. If time runs short, cut by the order in PLAN section 6, never by weakening a check.
- If the spec is ambiguous or two rules conflict, stop and ask the human. Don't pick silently, and don't edit an AC to make a test pass.
- Smallest diff that does the job. No features beyond SPEC, no abstractions for a single use, no TODOs left in code.
- Be honest about status: if a test fails, a check was skipped or something is unverified, say so with the output.
- Explain each milestone in plain language: what changed, why, what you'd question about it.
- Document as you write: Javadoc on every Java class and public method, TSDoc on every React component, hook and pure module. Say what it is, which BR/AC it implements, and the non-obvious why. No line-by-line narration. A documentation-only backfill goes in its own commit, separate from behaviour changes.

## Read first
- Work on ONE milestone at a time, in PLAN section 6 order. Say which one you're on.
- Don't read `private/`. It holds the assignment brief and must never be quoted, copied or committed.

## Environment
- Maven runs with JDK 21: `JAVA_HOME=$(/usr/libexec/java_home -v 21)`, via `./mvnw` from `backend/`. The default Maven JDK here is 26; don't use it.
- Node 22 (`.nvmrc`). If `node -v` is below 20, stop and fix that first.

## Commands (repo root unless stated)
- Backend tests: `cd backend && ./mvnw test`. Run backend: `cd backend && ./mvnw spring-boot:run` (8080).
- Frontend: `cd frontend && npm run dev` (5173, proxies `/api`); `npm test`; `npx tsc --noEmit`; `npm run build`.
- Independent numbers: `python3 scripts/profile_data.py data` must end with "All AC checks passed".
- Golden file: `python3 scripts/profile_data.py data --export backend/src/test/resources/golden.json`, then `git diff --exit-code` on it.

## Build loop (every milestone)
1. Write tests first from SPEC numbers; see them fail.
2. Implement the smallest change that passes.
3. Run every command above and report the real output.
4. Run the app, look at it, take a screenshot. Passing tests are not "done".
5. Stop for the human to read the diff.

## Hard rules
- Numbers come from scripts and tests, never from memory. Quote command output.
- Never modify anything in `data/`.
- No git commit, push or branch change without the human's explicit approval in that turn.
- Never stage `docs/workflow.svg`, `private/`, `.idea/` or `.env*`.
- No secrets, tokens or the assignment brief in code, docs, tests or commit messages.
- A behaviour change to SPEC.md goes through the spec-change path: update SPEC.md, add a DECISIONS.md entry if it is consequential, and tell the human.

## Housekeeping
- DECISIONS.md holds only consequential choices (about 15 in total; next id D-14). Small choices go in PLAN.md or the code.
- At the end of each milestone, tell the human to log `/cost`.
- Escalate to Opus only for hard bugs, and say why.
