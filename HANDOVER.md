# Handover

_Last updated: 2026-12-22. Version 1.3.0 released, 1.4.0 prepared. Tests pass locally: backend 265, frontend 100, Electron 17._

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
| Backend | Java 21 / Spring Boot 4.2.1 | `backend/` |
| Frontend | Vue 3 + Vite + PrimeVue 3.53 + Pinia | `frontend/` |
| Desktop shell | Electron 45 | `electron/` |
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

- **Released:** 1.3.0 (2026-12-19): sorting by date, name or size (issue #89), no smart
  collection limit, and fixes in collections, Duplicate Detective and Auto-Show Latest.
  `development`, `main` and `release` carry it.
- **Search index (unreleased):** `V5` adds `image_metadata(image_id, key)`. Without it every
  per image metadata lookup scanned the table; the Phase 0 baseline measured search on 5,000
  images at 1.8 s without it and 39 ms with it.
- **Big endian EXIF prompts (unreleased):** JPEG and WebP prompts from A1111 lost their last
  character and garbled characters outside Latin-1. `MetadataService` now decodes them itself.
- **Phase 1 of the fix plan (unreleased)** (`docs/plans/plan-2026-12-20-java-app-fixes.md`,
  local): the shell opens only web and mail links, blocks navigation away from the backend,
  stops on an old `port.txt` it cannot delete and waits for the backend on quit. The startup
  backup survives a quote in the path and a failed run. ComfyUI link loops end. A file that
  throws an `Error` no longer leaves the status at indexing. A newer database is refused.
  The loop fix is also committed in the Rust repo. The newer-database dialog was not seen on
  screen; the refusal and its marker were checked with the jar.
- **Phase 2 of the fix plan (unreleased):** the frontend is the Rust repo's, except
  `vite.config.js`, `stores/browser.js` and its test. It brings the new gallery scrolling, side
  panels that float over the single view, component tests, the design lint, smaller PrimeVue
  overrides, control labels and `npm run visual`. Added on top: a keyboard focus ring,
  `LDialog` closing on Escape when mounted open, and `/?collection=X` opening the collection on
  page load. Checked in Electron with generated images, by script rather than by hand.
- **Phase 3 of the fix plan (unreleased):** folder listings compare paths literally (`_`, `%`,
  `[` and sibling folders), excluded folders match whole names, the search table keeps one row
  per image, tags are stored once, NULL values stay out of the search text, an empty
  `includeAiTags` is ignored and duplicate ties keep the first path. `DataRepairService` cleans
  existing databases at startup (checked with the packaged jar). The listing, exclusion and
  other fixes are not copied to the Rust repo.
- **Phase 4 of the fix plan (unreleased):** `/library/scan` registers the
  files before it answers, metadata is read on cores minus 2 threads with one decode per image,
  decodes share a memory budget, the thumbnail preload stops for a newer folder and thumbnails
  no longer time out. On 5,000 images (9800X3D, `-Xmx2g`): indexed in 32 s (was 232 s), peak
  private 1,190 MB, no warnings. The first scan call takes 4.6 to 6 s (it returned nothing in
  0.04 s before) and a revisit 0.8 s. Checked in the built UI with headless Edge, not Electron.
- **Phase 5 of the fix plan (unreleased):** files that are gone are marked `is_missing`, never
  deleted, at startup (in the background), on a folder scan when they return, and by the folder
  watcher. Listings, search, counts, filter values and duplicate detection leave them out.
  `/images/search` returns a `PagedResponse`, so a short page no longer ends the scrolling.
  Checked with the packaged jar (folder removed, restart, folder back, restart), not Electron.
- **Unreadable subfolders (unreleased):** a recursive scan skips them and indexes the rest,
  where one used to stop the whole scan.
- **Phase 6 of the fix plan (unreleased):** Windows ships as a zip, the backend runs with
  `-Xmx2g` and a class data archive, and `npm run runtime` (`electron/scripts/`) builds the
  runtime folder. With 2,000 images the backend starts in 1.1 s (was 2.2 s) and a revisit shows
  its first thumbnail 1.8 s after launch (was 2.8 s). ONNX Runtime shrank from 87 to 4 MB.
  Checked on Windows: zip unpacked, archive used, tagger run, app closed. **Not checked:**
  Linux and macOS packages, and the release workflow. JVM C1 was not adopted (start 0.4 s
  faster, indexing 30% slower).
- **App start, measured 2026-12-21** (unzipped, 5,000 images, median of 5): first paint 1.55 s,
  first thumbnail 3.1 s. The 1.3.0 portable exe took 13.3 s to its thumbnail (3.6 s unpacked).
- **Electron 45 (unreleased):** also electron-builder 26 and Node 24
  in CI. The preload now gives dropped files their path (`File.path` is gone), and the folder
  dialog remembers its folder for the session. Checked on the packaged Windows app: start,
  blocked navigation, Comparator metadata, quit. **Not checked:** Linux (now native Wayland),
  macOS (now 13 or later), the release workflow, the folder dialog and window dragging.
- **Spring Boot 4.2.1 (unreleased):** web
  JSON is Jackson 3, parsers and `settings.json` stay on Jackson 2 (see `AGENTS.md`). Old and new
  jars gave the same API responses, except that error bodies omit `type` and `instance` (4.1.4
  comparison for the old jar, then 4.1.4 to 4.2.1), and the
  new jar opens a library the old one made. Packaged Windows app starts and quits cleanly.
- **Class data archive (unreleased):** it only loaded on the build machine, because it recorded
  absolute paths. The backend is now started with relative ones; checked on Windows with the
  runtime moved and `-Xshare:on`.
- **AI tagger after the upgrades:** tags an image on Windows (checked by hand).
- **macOS data folder (unreleased):** it was inside the app bundle, so replacing the app
  deleted the library. It is now beside the bundle, or in Application Support if that cannot be
  written (`electron/data-dir.js`). Tested with temporary folders, **not on a Mac**. A release
  note must tell macOS users to copy `Contents/MacOS/data` out before updating.
- **Re-index All (unreleased)** used to wipe the database. It now re-reads every file that is
  there and replaces its metadata (`IndexingService.reindexLibrary()`); checked with the jar.
  This also repairs prompts stored wrongly by earlier versions. Wipe Database now asks first.
- **UI fixes (unreleased),** all checked in the running app: right-click menus stay on screen,
  the single view no longer stays blurry after leaving the grid, and the filter dropdowns reload
  after a scan.
- **CI** (`.github/workflows/ci.yml`, now with an Electron test job) and the release workflow have both run successfully
  end to end. Release notes are set by hand with `gh release edit`; the workflow only
  generates a default.
- **Metadata regexes (unreleased):** long malformed parameter text or unclosed LoRA tags no
  longer cost quadratic time. Parsed values are unchanged (compared on random input).
- **SonarQube fixes (unreleased):** 249 open issues down to 24, with no intended
  change in behaviour (parser output, search SQL, API answers and computed styles compared with
  the old build). The 24 left are false positives or deliberate (see the report in
  `docs/sonarqube/`, local). The gate still fails: coverage (only backend is collected) and new
  issues among those 24. `npm run visual` crashed on the current CSS and works again.
- **ComfyUI prompt joins (unreleased):** `ComfyUIStrategy` honours the per-input switches and delimiter of
  `JPS_DynamicPromptConcatenate`, the delimiter of `Text Concatenate (JPS)`, rgthree `Any Switch` (first input) and
  `StringReplace`. Before, such a workflow showed a note that was switched off and lost the style text behind the
  switch. Joins without these nodes are unchanged (269 recordings identical; of the 20 local images one changed, as
  intended). Other custom join, switch or replace nodes are still read by widget text or input order. A saved
  workflow is the state at queue time: its toggles and links are reliable, but display nodes such as ShowText hold the
  previous run's output, so use them as a hint only. The Rust edition and MetaDataViewer carry the same fix.
- **Local test images:** `LocalImagesTest` decodes the images in `test-images/` and holds their
  metadata to `test-images/recorded.json`. The folder is gitignored (not ours to publish), so
  the test is skipped without it. Record again with `-Dimages.record=true`.
- README screenshots predate the sort dropdown.
- AI setup: eight skills in `.agents/skills/` (vendored ones pinned in `skills-lock.json`).
  `.claude/skills` is a gitignored junction to it; recreate it after a fresh clone
  (`ai-setup-doctor` checks it).

---

## 3. Next steps (in order)

1. **Release 1.4.0:** versions are bumped; the release notes are in `docs/release-notes/`
   (local). PR `development` into `main`, then `main` into `release`, and paste the notes with
   `gh release edit` as soon as the workflow publishes.
2. **Swap more PrimeVue components** for `LSelect`, `LSwitch`, `LInput`, `LSlider`.
   `Dialog`, `Card`, `Button` need DS work (`LDialog` has no focus trap or scroll lock) first.

---

## 4. Open problems

- **Old A1111 PNG prompts keep their `parameters: ` prefix** until Re-index All.
- **Shutting down during indexing logs one error per remaining file** (the database pool closes
  under the indexer threads). Seen while measuring; harmless as far as the log shows.
- **Linux and macOS jar times are unverified:** those packages are read-only, so `main.js`
  cannot restore them. The archive is used only if the packaging keeps the times.
- **The splash can stay open** over a blank window in launches started by an agent; closing
  the window then does not quit. Launches by hand or from the owner's terminal are normal.
  Cause not found.
- **A new file can inherit a deleted one's rating, tags and notes** when it takes the same
  path, because the row is kept. Metadata and hash are read again.
- **A file deleted outside the watched folder while the app runs** stays in folder listings
  until the next start.
- **Opening a large folder waits for registration:** `/library/scan` hashes and inserts new
  files one by one on the request. Hash them in parallel if 5 s is too long.
- **Scrub decodes outside the memory budget**, because refusing a large image there would stop
  it from being scrubbed.
- **Downgrading loses settings:** 1.2.2 cannot parse the new `sort` field in
  `settings.json` and falls back to defaults. Found by reading the code.
- **No test in CI sees layout or CSS.** For CSS changes use `npm run visual`.
- **The settings window ignores Escape** (it has its own modal, not `LDialog`). As before.
- **Several repository tests create their own tables**, which can drift from the Flyway
  migrations. Move them onto the real migrations when touching them.
- **Design-system violations left** (`frontend/lint/baseline.json`): one-off raw `px`. The
  design system's generated `_adherence.oxlintrc.json` does not list the newest tokens.
- **No automated test for the logback data-dir path:** logback initializes before test
  property sources attach. Verified manually (run the packaged jar with a `cwd` different
  from `--app.data.dir` and confirm `app.log` lands under the latter).

---

## 5. Decisions in force

Newest first.

- 2026-12-21: Linux and macOS ship untested, because the maintainer has no such devices. The
  release notes say so and ask users to report problems.
- 2026-12-21: `main` and `release` require the three CI test jobs to pass. They need not be up to
  date with the base branch, because `release` has merge commits that `main` lacks.
- 2026-12-20: Windows ships as a zip, not a portable exe (it unpacked itself on every start) and
  not an installer (an NSIS update would delete the `data/` folder beside the exe).
- 2026-12-20: A file that is gone keeps its row (`is_missing`), so ratings, tags and
  collections survive an unplugged drive. Only deleting or renaming inside the app removes a row.
- 2026-12-20: Cached metadata without a `Model` is still read again on lookup, so a better
  parser reaches existing libraries without clearing the cache (the Rust edition does the
  same). Only the metadata is parsed; the image is not decoded unless a model turns up.
- 2026-12-20: A database migrated past the newest known migration is refused (Flyway would
  accept it), because users may move between versions and editions and old queries would
  write to a schema they do not know.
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
  because the name is already in use. Durable traps live in `AGENTS.md`, not here.
- SonarQube runs locally (Docker `sonarqube:community`, `localhost:9000`), not in the
  Cloud: the repo is private and the free tier caps private LOC. Authenticate with
  `sonar auth login -s http://host.docker.internal:9000`, never `localhost` (the MCP
  server runs in its own container). Docker must be up at session start; check with
  `sonar run mcp --debug`. It is wired in globally, not in this repo. The
  `sonar analyze agentic` fallback does not work on Community Edition. A full scan uses the
  `sonarsource/sonar-scanner-cli` image with `sonar-project.properties` (build steps in it).
- Frontend build output (`backend/src/main/resources/static/`) is committed, because
  Spring serves it from the jar.
- Lint-driven fixes get the same behavioral verification as manual changes, because the
  `CommonStrategy` regression slipped through with a mechanical-sounding commit message.

---

## Build, test, run

```bash
cd frontend && npm run build                      # writes into backend/src/main/resources/static/
cd backend  && ./mvnw test                        # unit + slice tests
cd frontend && npm test                           # Vitest (store tests)
cd electron && npm test                           # node --test (shell helpers)
cd backend  && ./mvnw clean package -DskipTests   # repackage jar after any frontend build
cd electron && npm run runtime && npm run dist     # packaged desktop app (after the jar)
# dev: ./mvnw spring-boot:run | npm run dev | npm start (three terminals)
```

`clean` fails with "Failed to delete backend.jar" while a backend is running; confirm the
jar timestamp moved before trusting what you see on screen.
