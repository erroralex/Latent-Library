# Agent Instructions

**Contents:** [Project](#project) · [Utilities](#key-utilities-do-not-re-implement) · [Architecture facts](#key-architecture-facts) · [Workflow](#workflow) · [Engineering rules](#engineering-rules) · [Testing](#testing) · [Git](#git) · [Branches & releases](#branches--releases) · [Writing](#writing) · [Security](#security) · [Spring Boot](#spring-boot) · [Databases](#databases--persistence) · [Frontend core](#frontend-core-html--css--javascript) · [Vue](#vue-3x) · [Architecture](#architecture-modular-monolith)

## Project

- **Name:** Latent Library
- **Purpose:** High-performance local-first desktop asset manager for AI image generation ecosystem with SQLite FTS5 search, Smart Collections, and live hot-folder monitoring.
- **Stack:** Java 21 / Spring Boot 4.2 (Backend), Vue 3 + PrimeVue (Frontend), SQLite + Flyway, Electron 45 (Desktop Shell)
- **Build:** Backend: `cd backend && ./mvnw clean package -DskipTests` | Frontend: `cd frontend && npm run build` | Electron: `cd electron && npm run runtime && npm run dist`
- **Test:** Backend: `cd backend && ./mvnw test` | Frontend: `cd frontend && npm test`
  | Electron: `cd electron && npm test`
  (CI runs all three, see `.github/workflows/ci.yml`)
- **Run locally:** Backend: `cd backend && ./mvnw spring-boot:run` | Frontend: `cd frontend && npm run dev` | Electron: `cd electron && npm start`
- **Status:** `HANDOVER.md` (current state, next steps, decisions in force).

## Key utilities (do not re-implement)

- **`ImageController.requireReadableFile()`**: guard for any endpoint that streams a file.
- **`ImageSort`** (`model/ImageSort.java`): the only source of `ORDER BY` for image
  listings; each value matches an index from the `V3` or `V4` migration.
- **`PathService.isExcluded()`**: the only check for excluded folders (whole names, not prefixes).
- **`DataRepairService`**: startup repair of rows an earlier version wrote wrongly (rows only,
  never the schema). Keep each repair a no-op on a sound database.
- **`PagedResponse<T>`** (`model/PagedResponse.java`): return type for every paginated endpoint.
- **`resolveAppDataDir()`** (`electron/main.js`): the only way to find the app/data directory.
  On macOS it uses `macDataRoot()` (`electron/data-dir.js`), never a folder inside the bundle.
- **`isWebLink()` / `isAppUrl()`** (`electron/links.js`): check any URL before it is opened
  externally or loaded in the window.
- **`APP_DATA_DIR`** (`logback-spring.xml`): base for any log path inside the data directory.
- **`frontend/src/components/ds/*`** (`LButton`, `LInput`, `LSwitch`, `LDialog`, ...): Latent
  Design System primitives; prefer them over raw PrimeVue.
- **`UserDataManager.recordFileStats(file)`**: stores a file's modified time and size.
  Call it wherever a file is registered or seen changed, or date and size sorts go stale.
- **`ImageDecoder.decode()`** (`service/ImageDecoder.java`): decode whole images for hashing,
  thumbnails or tagging through it, so they share one memory budget (half the heap). Never call
  it from inside its own callback.
- **`galleryWindow()` / `menuPosition()`** (`frontend/src/composables/`): which gallery rows to
  render, and where a context menu goes so that it stays on screen.
- **`mountWithApp()`** (`frontend/src/test/mount.js`): mounts a component with Pinia and PrimeVue
  in tests; the test file needs `// @vitest-environment happy-dom`.
- **`frontend/visual/compare.mjs`** (`npm run visual`): shows what a CSS change did to the app
  (computed styles of the screens in `visual/scenes.mjs`, fake backend, headless Edge). It reads
  the built bundle, so run `npm run build` first. Component tests cannot see CSS.
- **`store.refreshNav()`** (`stores/browser.js`): refreshes the sidebar folder/collection tree.

## Key architecture facts

- **Two Jacksons:** the web layer and `CollectionRepository` use Jackson 3 (`tools.jackson`,
  inject `JsonMapper`, with `spring.jackson.use-jackson2-defaults=true`). The metadata parsers
  and `JsonSettingsService` stay on Jackson 2 (`com.fasterxml`): in 3, reading a node as the
  wrong type throws, which would silently lose metadata. Never pass one's types to the other.
- **Stale JAR:** `backend/target/backend.jar` bundles the frontend as of the last
  `mvn package`. After `npm run build`, run `cd backend && ./mvnw clean package -DskipTests`
  or Electron serves the old UI. `backend/src/main/resources/static/` is the built frontend
  and is committed.
- **Backend port and auth:** random port per launch plus a handshake token (`data/port.txt`,
  `port:token`). To debug in a plain browser, run with
  `--spring.profiles.active=test --server.port=8099` (skips the handshake interceptor).
- **New files in `electron/`** must be added to `build.files` in `electron/package.json`, or
  the packaged app will not start (`scripts/` only builds the package).
- **Class data archive:** `electron/scripts/build-runtime.js` makes `runtime/app/app.jsa`.
  Java silently skips it if a jar's modification time differs, so the script and `main.js`
  both set jars to `JAR_TIMESTAMP` (unzipping shifts times). The archive also records the jar
  path, so `jvmArgs` passes paths relative to the working folder: absolute ones make it load
  only on the build machine, silently. Check with the build folder renamed and `-Xshare:on`.
- **No Windows installer:** `data/` sits beside the exe, and an NSIS update empties the
  install folder. Windows ships as a zip.
- **`DATABASE_TOO_NEW`** in the backend output (`DatabaseConfig`) is what `electron/main.js`
  looks for to explain a refused database. Change both together.
- **`metadata_fts`** has no unique columns: write it with `rowid = image_id`, and delete its row
  wherever an image row is deleted (no foreign key does it). `image_tags` has no unique
  constraint either.
- **Missing files keep their rows** (`images.is_missing`): every new listing, count or
  duplicate query must leave them out. Only an explicit delete or rename in the app removes a
  row. `IndexingService.reconcileLibrary()` marks and unmarks them at startup.
- **Never trust `File.exists()`:** it is a stat, not proof the file opens. Never commit a
  response before you know the body can be produced.
- **Indexing:** `IndexingService.indexFolder()` registers the files and sets the status before
  it returns, then reads metadata in the background. A page listed right after `/library/scan`
  has the files but not yet their models, so filter values need a reload when the scan ends.
- **Mocked `synchronized` methods:** a Mockito `timeout()` verification of one holds the mock's
  monitor, so the call it waits for blocks. Lock inside the method body instead
  (`IndexingStatusTracker`).
- **`InterruptedException`:** restore the interrupt flag and break; `ClosedWatchServiceException`
  is the stop signal. `startWatching`/`stopWatching` stay `synchronized` (two overlapping scans
  fire per navigation).
- **Multiple constructors on a Spring bean:** annotate the DI constructor with `@Autowired`,
  or Spring picks the no-arg one and leaves dependencies null.
- **Lint-driven refactors of parsing code** need behavioral verification (diff the logic and
  add a test for the changed branch); a rule ID is not proof a change was mechanical.
- **Unobservable failures** (thumbnail generation, etc.) log at `WARN` with the file, never
  `trace`.
- **Thumbnailator `toFile()`** renames a destination whose extension does not match
  `.outputFormat(...)`; give temp files the matching extension up front.
- **Data paths:** never use a bare relative path or `app.getPath('exe')` for anything inside
  the data directory (breaks every packaged build, notably AppImage).
- **CSS tokens:** `assets/css/latent/tokens/*` are vendored from the Latent Design System. Fix
  gaps upstream, then re-vendor; never patch the local copy. Always write
  `var(--token, current-value)`; an undefined custom property fails silently.
- **Design system adherence** is checked by `frontend/lint/adherence.js` inside `npm test`
  (raw colors, fonts, unknown tokens, missing fallbacks, and raw `px` on spacing, radius, font
  size and borders). `lint/baseline.json` holds the existing violations per file; counts may only
  go down. After fixing some, run `npm run lint:baseline`. Never regenerate it to let a new
  violation through.
- **Keyboard focus:** the ring is set in `primevue-overrides.css` for buttons, links, sliders and
  dropdowns. Text fields and the tree draw their own. Never remove outlines on bare `*:focus`.
- **Page load:** components mount before the router has read the address. Await
  `router.isReady()` before using `route.query`. `store.initialize(collection)` (called by
  `App.vue`) opens that collection instead of the last folder.
- **Lucide icons** must keep `.lucide { flex: 0 0 auto; }` in `base.css`, or flex padding
  shrinks them.
- **Pinia has no compile-time check** on action names (no TypeScript). After renaming an
  action, grep `views/` and `components/` for the old name; a `catch` that only logs hides
  the typo.
- **`store.listVersion`** (`stores/browser.js`): every reload of the image list increments
  it. Capture it before an `await` and drop the response if it changed.
- **Toolbar dropdown focus:** PrimeVue refocuses a `Dropdown` when it closes, and the
  gallery ignores keys from a `combobox`. Wire `@hide="releaseFocus"` on new ones.
- **Locale:** `FileSize` metadata is formatted in the machine's locale (decimal comma
  possible). Compare or sort on `images.file_size`, not the text.
- **`electron/splash.html`** carries its own copy of the brand mark and gets the version
  injected from `main.js`; update both when branding changes.
- **PrimeVue/Vue:** `v-tooltip` on a non-editable `Dropdown` throws (wrap it);
  `backdrop-filter` breaks `position: fixed` descendants (use `<Teleport to="body">`);
  virtualized cards are recycled (reset per-item state on a key `watch`); PrimeFlex utilities
  lose specificity to the theme (verify computed style).
- **Release uploads:** `electron-builder` uploads the release assets itself (its `publish`
  config is active whenever `GH_TOKEN` is set). Do not add a second upload step to
  `build.yml` (422 `already_exists`). Release flow: see Branches & releases.

## Workflow

- At the start of each session, read `HANDOVER.md` at the project root if it
  exists; it holds the current state, next steps, and decisions in force.
- Before non-trivial changes (3+ steps), write the plan as a task list using your
  tool's built-in todo/task list; if it has none, post a Markdown checklist in
  chat. Keep it current: one item in progress at a time, tick items off once
  verified, add newly discovered work as items. Skip it for one-step tasks.
  If requirements are ambiguous, ask; don't guess.
- Work in small, verifiable steps. One logical change at a time.
- Write or update the test for a behavior change **before** the code (TDD); see
  Testing below.
- Before claiming anything works: run the test/build command and show the result.
  "Should work" is not done; verified is done.
- When a task touches unfamiliar code, read the surrounding files first and follow
  the patterns already there.
- Check `.agents/skills/` for an applicable skill before starting specialized work
  (framework setup, UI design, reviews); use it if its description matches the task.
- Newly found issues that affect only the Java or Electron app, not the Rust version, go in
  `docs/issues/java-only-issues.md` (local, gitignored: never commit it). Say whether each was
  measured, confirmed by a test, or only read from code.
- Scratch documents (plans, code-review reports, SonarQube findings, design notes)
  go under `docs/<type>/` (e.g. `docs/plans/`, `docs/reviews/`, `docs/sonarqube/`);
  gitignored, never committed. Name each file `<type>-<date>-<slug>.md` with a
  YYYY-MM-DD date (e.g. `docs/plans/plan-2026-08-24-auth-rewrite.md`).

## Engineering rules

- **YAGNI:** build what the task needs, nothing speculative. No extra config options,
  abstraction layers, or "flexibility" that wasn't asked for.
- **DRY, but not premature:** extract shared code on the third occurrence, not the
  second. Duplication is cheaper than the wrong abstraction.
- **Single responsibility:** one reason to change per class/module/function. If a file
  needs "and" to describe what it does, split it.
- **Depend on interfaces at boundaries** (service ↔ persistence, domain ↔ external
  APIs); don't interface-ify everything else.
- Keep functions short and files focused. A file approaching ~300 lines is a signal
  to split.
- Prefer boring, idiomatic solutions over clever ones. Optimize only with a
  measurement in hand.
- Fail fast: validate inputs at system boundaries, throw early with specific messages,
  never swallow exceptions silently.

## Testing

- Write the test before the implementation: red, then green, then refactor.
- Every bugfix gets a regression test that fails before the fix and passes after.
- Test behavior through public interfaces, not implementation details.
- Never delete, skip, or weaken a test to make a change pass. If a test seems wrong,
  say so and ask.
- Tests must be deterministic: no sleeps for synchronization, no order dependence,
  no shared mutable state between tests.

## Git

- Small commits, one logical change each. Imperative subject line ≤ 72 chars;
  body explains *why* when it isn't obvious.
- Before committing: update `HANDOVER.md` at the project root to the new state.
  Rewrite "Where we are" and "Next steps", add any new decision with its reason,
  delete finished or superseded items, refresh the date and test counts. It is
  not a change log (history goes in commit bodies); keep it under ~150 lines.
  If the change adds a shared utility or a non-obvious architecture fact, add it to
  the matching section above; a new `##` section also gets a **Contents** link.
- **No AI attribution anywhere in git:** no `Co-Authored-By` trailers naming an AI,
  no "Generated with ..." lines in commit messages, PR descriptions, or code
  comments. Commits carry the human author's identity only.
- Never commit secrets, credentials, or generated artifacts.
- Never force-push or rewrite history on shared branches.

## Branches & releases

| Branch | Role | Changes only by |
|---|---|---|
| `development` | Default branch; all day-to-day work | Direct push |
| `main` | Reviewed, release-ready code | PR from `development` |
| `release` | Every push publishes a public GitHub release | PR from `main` |

- Commit and push to `development` only. To promote work, open a PR from
  `development` into `main`.
- `main` and `release` are protected (PR required, no force-push or deletion). The
  repository owner can bypass the PR rule; an agent never does, even when its
  credentials would allow it.
- Never open or merge a PR into `release` unless the user explicitly asks for a
  release in this conversation: the merge publishes a public release.
- Never create or push `v*` tags by hand; the release workflow creates them.
- Releasing (full steps in `Packaging.md`):
  1. On `development`, bump the version in `electron/package.json` (the source of
     truth), `frontend/package.json`, and `backend/pom.xml`; rebuild the frontend
     (`cd frontend && npm run build`) so the committed bundle matches; commit.
  2. PR `development` into `main`, then PR `main` into `release`.
  3. The push to `release` runs `.github/workflows/build.yml`: **test** (`ci.yml`) runs
     first, so a failure tags nothing; **prepare** fails if tag `v<version>` already
     exists, otherwise tags the commit and creates a draft;
     **build** runs on Windows, Linux, macOS; **publish** makes the release public
     only if all three builds passed, so a failed build leaves a draft.

## Writing

- No em dashes (—) in code, comments, commit messages, or prose. Use a period,
  comma, or parentheses instead.

## Security

- No secrets in code or config files; use environment variables or a secret manager.
- All user input is untrusted: validate at the boundary, use parameterized
  queries/bound parameters, escape output in templates.
- Don't add dependencies for trivial tasks; when adding one, prefer well-maintained,
  widely-used libraries.

## Spring Boot

> Skill: `.agents/skills/java-springboot/` covers these rules in depth; invoke it for
> non-trivial Spring work.

- Spring Boot **4.x**: imports are `jakarta.*`, never `javax.*`. Tests use `@MockitoBean`,
  not `@MockBean`. Don't apply Boot 2
  idioms (e.g. `WebSecurityConfigurerAdapter` is gone; use a `SecurityFilterChain` bean).
- Package by feature (`com.app.order`, `com.app.user`), not by layer.
- Constructor injection only, dependencies `private final`. No `@Autowired` on fields.
- Controllers are thin: validate, delegate to a service, map to DTO. Never expose JPA
  entities in request/response bodies; use DTOs (Java `record`s) with Bean Validation
  annotations and `@Valid`.
- Business logic lives in `@Service` classes; services are stateless;
  `@Transactional` on the service method that forms the unit of work (note: it only
  applies to calls that cross a proxy boundary; self-invocation is not transactional).
- One global exception handler: `@RestControllerAdvice` returning RFC 9457
  `ProblemDetail`. No try/catch-and-log-and-rethrow noise in controllers/services.
- Configuration: `application.yml` + `@ConfigurationProperties` records; profiles for
  environment differences; secrets only via environment variables.
- Set `spring.jpa.open-in-view: false`; load what the use case needs explicitly.
- Logging via SLF4J with parameterized messages (`log.info("user {}", id)`); never
  log secrets or full request bodies.
- Tests: unit-test services with JUnit 5 + Mockito; slice tests `@WebMvcTest` /
  `@DataJpaTest` for the edges; Testcontainers for integration tests against the real
  database engine; never test JPA mappings against H2 when production is
  Postgres/MySQL. Reserve full `@SpringBootTest` for a few end-to-end paths.

## Databases & persistence

- **Schema changes only via versioned migrations** (Flyway or Liquibase). Never edit a
  migration that has been applied anywhere; write a new one. Never let JPA
  `ddl-auto` manage schema beyond `validate` outside local experiments.
- Parameterized queries / bound parameters everywhere. String-concatenated SQL is
  forbidden; including in `@Query(nativeQuery = true)` and JDBC templates.
- Every foreign key gets an index; every query pattern in the code should have a
  matching index strategy. When adding a query, state which index serves it.
- Pagination is mandatory for any list endpoint/query; no unbounded `findAll()`.
- JPA specifics:
  - Associations `LAZY` by default; load eagerly per use case with `JOIN FETCH` or
    `@EntityGraph`. Watch for N+1: a loop that triggers a query per row is a bug.
  - Use DTO projections for read-heavy queries; don't hydrate entities to copy
    three fields.
  - Optimistic locking (`@Version`) on entities that are concurrently edited.
  - `equals`/`hashCode` on entities: based on ID with care, or business key; never
    on all fields.

### PostgreSQL
- Prefer `identity` or UUID primary keys; `timestamptz` for timestamps; `text` over
  `varchar(n)` unless a real constraint exists; `jsonb` for genuinely schemaless data
  (not as an excuse to skip modeling).

### MySQL
- `utf8mb4` charset everywhere (plain `utf8` is broken for emoji/4-byte chars);
  InnoDB engine; mind index length limits on long varchar columns; `TIMESTAMP` vs
  `DATETIME` semantics differ; store UTC and be explicit.

### SQLite
- For local dev, embedded, and single-writer use only; not a concurrent-writes
  production server.
- Run with `PRAGMA foreign_keys = ON` (off by default).
- `ALTER TABLE` is limited (no drop/modify column before 3.35); write migrations as
  create-new-table / copy / rename when needed.
- Don't fight its dynamic typing: declare sensible column types and validate in the app.

## Frontend core (HTML / CSS / JavaScript)

> Skills: `.agents/skills/frontend-design/` for building distinctive UI;
> `.agents/skills/web-design-guidelines/` for auditing existing UI.

- Semantic HTML first: native elements (`button`, `nav`, `dialog`, `details`) before
  div+JS reimplementations. Heading levels in order; one `h1` per page.
- Accessibility is not optional: every input has a `label`; interactive elements are
  keyboard-reachable with visible focus; images have meaningful `alt` (or empty for
  decorative); color contrast ≥ WCAG AA; ARIA only when no native element fits.
- Responsive = mobile-first: base styles for small screens, `min-width` media queries
  upward; relative units (`rem`, `%`) over fixed px for layout; test at 320px,
  768px, 1280px.
- CSS: design tokens as custom properties (colors, spacing, type scale) defined once;
  prefer flexbox/grid over floats and absolute positioning; avoid `!important` and
  deep selector chains; co-locate component styles.
- JavaScript: ES modules; `const`/`let`, never `var`; `async/await` with explicit
  error handling over raw promise chains; `fetch` with status checks (a 404 does not
  reject); no jQuery in new code.
- Forms: validate client-side for UX, **always** revalidate server-side; disable the
  submit button while a request is in flight; show field-level errors.
- Escape user content rendered into the DOM: `textContent` over `innerHTML`;
  if HTML insertion is unavoidable, sanitize.
- Performance basics: `defer` scripts; set width/height (or aspect-ratio) on images;
  lazy-load below-the-fold images; don't ship a framework for a static page.

## Vue (3.x)

> Skill: `.agents/skills/vue/` (Anthony Fu, generated from the official Vue docs)
> has detailed references for script-setup macros, reactivity, and built-in
> components; consult it for non-trivial Vue work.

- Composition API with `<script setup>` in Single-File Components. No Options API in
  new code; don't mix the two styles in one component.
- Don't apply Vue 2 idioms: no `this`, no mixins (use composables), no event bus,
  no `Vue.set` (reactivity is proxy-based now), filters are gone.
- State: component-local with `ref`/`reactive`; shared app state in Pinia stores,
  not prop-drilled five levels, not a global reactive object.
- Data flow: props down, `emit` up. Never mutate a prop; declare props/emits with
  types (`defineProps<...>()` / `defineEmits<...>()`).
- Derived state is `computed`, not a method, not a watcher copying values. Watchers
  are a last resort for side effects (e.g. fetch on param change).
- `v-for` always with a stable `:key` (not the index when the list reorders).
  Don't pair `v-if` with `v-for` on the same element.
- Extract reuse into composables (`useThing()`), one concern per composable.
- Router: lazy-load route components; guard auth in navigation guards, not in
  components.
- Tests: Vitest + Vue Test Utils; test rendered behavior and emitted events, not
  internal refs.
- Never use `v-html` with user-provided content.

## Architecture: modular monolith

- One deployable, but strict internal module boundaries: each feature package
  (`order`, `user`, `billing`) is a module with an explicit API (public services,
  events, DTOs) and private internals (entities, repositories, helpers).
- Modules talk through each other's **API only**; never import another module's
  entity, repository, or internal class. Cross-module reads return DTOs.
- For side effects across modules, prefer application events
  (`ApplicationEventPublisher` / `@EventListener` or Spring Modulith) over direct
  service-to-service call chains.
- Keep the shared kernel (`common/`) minimal: truly generic utilities and base types
  only. If a "common" class knows about a feature, it belongs to that feature.
- Enforce boundaries with tooling when the project grows: ArchUnit tests or Spring
  Modulith verification; a convention nobody checks will erode.
- One database is fine; keep each module's tables owned by that module. No cross-module
  joins in application queries; go through the owning module's API.
- Don't split into microservices speculatively. A well-modularized monolith can be
  split later along these same boundaries if scale ever demands it.
