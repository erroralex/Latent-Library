# Handover

_Last updated: 2026-12-19. Version 1.2.2 on `main`. Tests pass locally: backend 188, frontend 10._

**Contents:** [Goal](#1-goal) · [Where we are](#2-where-we-are) · [Next steps](#3-next-steps-in-order) · [Open problems](#4-open-problems) · [Decisions in force](#5-decisions-in-force)

This file is the current state and what to do next; rewrite it, don't append to
it. History lives in `git log` (the *why* in commit bodies); plans, reviews, and
research live in `docs/` (local only). Keep it under ~150 lines. Durable
invariants and traps live in `AGENTS.md` ("Key utilities", "Key architecture
facts"). The long-form write-ups of each trap are in the git history of this file
(last long version: commit `21ef563`).

---

## 1. Goal

**Latent Library** is a high-performance, local-first desktop asset manager for the
AI image generation ecosystem: SQLite FTS5 search, dynamic Smart Collections, live
hot-folder monitoring, and an ONNX-powered WD14 auto-tagger.

| Layer | Stack | Location |
|---|---|---|
| Backend | Java 21 / Spring Boot 3.3.2 | `backend/` |
| Frontend | Vue 3 + Vite + PrimeVue 3.53 + Pinia | `frontend/` |
| Desktop shell | Electron 31 | `electron/` |
| Database | SQLite + Flyway migrations | `backend/data/` |

Repository map:

- `backend/src/main/java/com/nilsson/backend/`: `controller/` (thin REST),
  `service/` (load-bearing: `IndexingService`, `ThumbnailService`, `UserDataManager`,
  `CollectionService`, `MetadataService`, `PathService`), `repository/` (JdbcClient;
  `SearchRepository` owns FTS5 query building), `strategy/` (per-generator metadata
  parsers behind `MetadataStrategy`: ComfyUI, Common/A1111, InvokeAI, NovelAI, SwarmUI).
- `frontend/src/`: `components/ds/` (Latent Design System primitives), `views/`,
  `stores/browser.js` (central Pinia store), `assets/css/` (vendored tokens plus
  `base.css`, `layout.css`, `buttons.css`, `primevue-overrides.css`).
- `electron/main.js` spawns `backend/target/backend.jar`, reads `data/port.txt`.

Part of the Latent suite (Library, Model Organizer, Tools) sharing only the Latent
Design System tokens and logo SVGs. Siblings are reference, not dependencies. The DS
repo is not checked out inside this one; ask where it lives before touching it.
Token files and the four vendored skills should be re-vendored as a suite.

---

## 2. Where we are

- On `development`, pushed but unreleased: gallery and collection sorting by date,
  name (issue #89) or file size, with the V3 and V4 migrations and a startup backfill. Same work removed the
  2,000 limit on smart collections and fixed blacklisted images reappearing in them.
  Confirmed working in the desktop app.
- Released 1.2.2. Recent work: SonarQube Tier 1 cleanups (merged nested ifs, explicit
  `Clock`, default `case`), and a restored Steps-parsing fallback in `CommonStrategy`
  after a lint refactor silently dropped it (regression tests added).
- README screenshots are current (eight, in `frontend/src/assets/screenshots/`).
- AI setup aligned with the drop-in-brain kit (2026-12-19): `AGENTS.md` is the rulebook,
  `CLAUDE.md` and `GEMINI.md` are `@AGENTS.md` shims, `.claude/settings.json` holds the
  allowlist, `.agents/skills/` holds eight skills (custom: `ai-setup-doctor`, `api-design`,
  `spring-security`, `sql-migrations`; vendored and pinned in `skills-lock.json`:
  `java-springboot`, `frontend-design`, `web-design-guidelines`, `vue`).
  `.claude/skills` is a gitignored junction to `.agents/skills`; recreate it after a
  fresh clone (`ai-setup-doctor` checks it).
- Branch and release flow set up (2026-12-19): `development` (default) -> `main` ->
  `release`, with `main` and `release` protected and a release workflow on `release`.
  Documented in `AGENTS.md` (Branches & releases), `Packaging.md`, `CONTRIBUTING.md`.
  Merged to `main` in PR #90; `release` itself has not been updated yet.

- CI added (`.github/workflows/ci.yml`): backend tests, frontend tests and build, on pushes
  to `development` and `main`, PRs into `main` and `release`, and before every release.
  First run on `development` passed, both jobs. The release gate has not run yet.

---

## 3. Next steps (in order)

1. **Next release** (includes sorting, issue #89): bump the version first (see `Packaging.md`), then PR `main` into
   `release`. With `v1.2.2` already tagged, merging before a bump fails at prepare
   (intended guard). This first run is also the first end-to-end test of the workflow.
2. **Component tests:** add Vue Test Utils before any large component refactor. Vitest is
   set up, but only `stores/browser.js` is covered.
3. **Wire the DS adherence lint:** add an npm script running `_adherence.oxlintrc.json`
   and fold it into `npm run lint`.
4. **Shrink `primevue-overrides.css`** by swapping PrimeVue components for `LSelect`,
   `LSwitch`, `LInput`, `LSlider`. Needs step 2 first. `Dialog`, `Card`, `Button` need
   DS work (`LDialog` has no focus trap or scroll lock) before they can be swapped.
5. **Add `sonar-project.properties`** so the SonarQube MCP tools have a default project key.

---

## 4. Open problems

- **Scrolling can stop early:** `findFilesWithFilters` drops files that no longer exist
  after paging, and the frontend treats a short page as the last. Found by reading the
  code, not reproduced.
- **A direct page load of `/?collection=X` ends on the last folder.** The view likely mounts
  before the router has the query. In-app navigation works. Not checked against 1.2.2.
- **Downgrading loses settings:** 1.2.2 cannot parse the new `sort` field in
  `settings.json` and falls back to defaults. Found by reading the code.
- **No component tests.** UI changes are still verified by eye against a rebuilt jar.
- **Several repository tests create their own tables**, which can drift from the Flyway
  migrations. Move them onto the real migrations when touching them.
- **Design-system adherence is not enforced.** Raw hex and magic-px violations keep
  reappearing.
- **`primevue-overrides.css`:** 385 lines, 212 `!important`. The slider-handle `#FFFFFF`
  border is a deliberate raw value (decorative contrast ring, no DS token to adopt).
- **No automated test for the logback data-dir path:** logback initializes before test
  property sources attach. Verified manually (run the packaged jar with a `cwd` different
  from `--app.data.dir` and confirm `app.log` lands under the latter).

---

## 5. Decisions in force

Newest first.

- 2026-12-19: CI is one reusable workflow that `build.yml` calls before tagging, so a
  failing test cannot leave a tag or draft release behind.
- 2026-12-19: Sorting by size uses its own numeric `images.file_size`. The `FileSize`
  metadata value (used by Duplicate Detective) is rounded display text, unfit to sort on.
- 2026-12-19: Sort "date" means file modified time, and one sort choice applies to every
  view, so an edited file moves to the top under Newest.
- 2026-12-19: Releases are cut by merging `main` into `release`; the workflow tags,
  builds, and auto-publishes (draft only if a build fails). Replaces manual tag pushes,
  because hand-made tags and the manual un-draft step were both easy to get wrong.
- 2026-12-19: `development` is the default branch and takes all pushes; `main` is
  updated only by PR from `development`, so it only receives reviewed changes.
  `main` and `release` are protected (PR required, 0 approvals so a solo maintainer
  can merge, no force-push or deletion). Admins may bypass, so the owner can override
  in an emergency.
- 2026-12-19: Handover file stays `HANDOVER.md` (the kit's template says `Handover.md`),
  because the name is already in use here and in commit history. `AGENTS.md` refers to it
  by this name.
- 2026-12-19: Hard-won traps moved from this file into `AGENTS.md` "Key architecture
  facts", because that file is loaded every session and this one is meant to stay short.
- SonarQube runs locally (Docker `sonarqube:community`, console `localhost:9000`), not
  SonarQube Cloud, because the repo is private and the Cloud free tier caps private LOC.
  The CLI is authenticated per machine with
  `sonar auth login -s http://host.docker.internal:9000`. Use `host.docker.internal`,
  never `localhost`: the MCP server runs in its own container, where `localhost` is
  itself, so it can never reach the server (`Connection refused`, deterministic).
  Verify with `sonar run mcp --debug` before burning a session restart. The MCP tools
  need Docker running at session start. `sonar integrate claude --global` wired them
  into `~/.claude.json` and `~/.claude/settings.json` (all projects on this machine,
  deliberately), not this repo. The `sonar analyze agentic` CLI fallback needs a
  Vortex-eligible org, which Community Edition is not.
- Frontend build output (`backend/src/main/resources/static/`) is committed, because
  Spring serves it from the jar.
- Lint-driven fixes get the same behavioral verification as manual changes, because the
  `CommonStrategy` regression slipped through with a mechanical-sounding commit message.

---

## Build, test, run

```bash
cd frontend && npm run build                      # writes into backend/src/main/resources/static/
cd backend  && ./mvnw test                        # unit + slice tests
cd backend  && ./mvnw clean package -DskipTests   # repackage jar after any frontend build
cd electron && npm run dist                       # packaged desktop app
# dev: ./mvnw spring-boot:run | npm run dev | npm start (three terminals)
```

`clean` fails with "Failed to delete backend.jar" while a backend is running; confirm the
jar timestamp moved before trusting what you see on screen.
