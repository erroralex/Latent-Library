# Packaging & Release Guide (GitHub Actions)

This guide explains how **Latent Library** is built and released for Windows, Linux, and macOS
using GitHub Actions. To build an executable on your own machine instead, see
[BUILDING.md](BUILDING.md).

## Branches

| Branch | Role | How it changes |
|---|---|---|
| `development` | Default branch; all day-to-day work | Direct pushes |
| `main` | Reviewed, release-ready code | Pull request from `development` only |
| `release` | Every push cuts a release | Pull request from `main` only |

`main` and `release` are protected: direct pushes are rejected and a PR is required. Repository
admins (the owner) can bypass this to push directly or merge without the PR rules; use it
sparingly, since a direct push to `release` cuts a release immediately. Force-pushes and
branch deletion are blocked for everyone.

---

## Dry run

Builds the packages on all three systems without releasing: nothing is tagged, no release is
created, and the version does not need a bump.

```bash
gh workflow run build.yml --ref development
gh run list --workflow build.yml --limit 1     # find the run id
gh run watch <run-id>
gh run download <run-id> --dir <empty folder>
```

The packages are also listed under **Artifacts** on the run's page, and are kept for 7 days.
The run does not exercise tagging, the upload to a release or publishing.

---

## 1. Bump the version (on `development`)

The release version is read from `electron/package.json`. Keep all three in step:

*   `"version"` in `electron/package.json`
*   `"version"` in `frontend/package.json`
*   the project `<version>` in `backend/pom.xml`

Then rebuild the frontend so the committed bundle carries the new version, and push:

```bash
cd frontend && npm run build && cd ..
git commit -am "Bump version to 1.2.3"
git push
```

## 2. Promote `development` to `main`

Open a pull request from `development` into `main`, review it, and merge it:

```bash
gh pr create --base main --head development --title "Release 1.2.3"
```

## 3. Release: promote `main` to `release`

Open a pull request from `main` into `release` and merge it. The merge starts the
**Build and Release** workflow:

```bash
gh pr create --base release --head main --title "Release 1.2.3"
```

The workflow:

1.  **Tag and create draft release:** reads the version, **fails if tag `v<version>` already
    exists** (you forgot step 1), otherwise tags the merge commit and creates a draft release
    with generated notes.
2.  **Build on windows / ubuntu / macos:** builds the backend, frontend, and the runtime folder
    (`npm run runtime` in `electron/`, see [BUILDING.md](BUILDING.md)), and uploads the packages
    to the draft release.
3.  **Publish release:** runs only when all three builds succeed, and makes the release public
    and marks it as latest. If any build fails, the release stays a draft.

No tags are pushed by hand; the workflow creates them. Pushing a `v*` tag yourself does not
trigger a build.

---

## 4. Monitor the build

```bash
gh run watch
```

Or on GitHub: **Actions** tab, **Build and Release** workflow.

## 5. Download artifacts

Once the run is green, the release is public under **Releases** with these assets:

*   `.zip` (Windows)
*   `.AppImage` (Linux)
*   `.dmg` (macOS)

Edit the generated release notes there if you want a hand-written summary.

---

## Retrying a failed release

A failed build leaves a draft release and a pushed tag behind. Either:

*   **Ship it as the next patch version (simplest):** fix the problem on `development`, bump the
    version again (e.g. `1.2.3` to `1.2.4`), and go through steps 2 and 3. Delete the abandoned
    draft from the Releases page.
*   **Retry the same version:** delete the draft release and its tag, then push the fix through
    steps 2 and 3:

    ```bash
    gh release delete v1.2.3 --cleanup-tag --yes
    git tag -d v1.2.3   # if you fetched it locally
    ```

If the failure was a transient GitHub outage (e.g. `503` on upload), check
[githubstatus.com](https://www.githubstatus.com) and re-run the failed jobs from the Actions
tab instead; the tag and draft are reused.
