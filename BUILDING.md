# Building Latent Library from Source

This document describes how to build a fully self-contained Latent Library from source. The output mirrors the official releases: a package with a bundled Java runtime that requires no system-wide Java installation.

Official releases are not built by hand: merging into the `release` branch builds and publishes them through GitHub Actions. See [Packaging.md](Packaging.md).

---

## Prerequisites

Before you begin, ensure the following are installed and available on your `PATH`:

| Tool | Version | Notes |
|---|---|---|
| **JDK** | 21 (Temurin recommended) | Must include `jlink` — full JDK, not just a JRE |
| **Maven** | 3.9+ | For building the Spring Boot backend |
| **Node.js** | 22.12 or later (CI uses 24) | For building the Vue frontend and Electron shell |
| **npm** | Bundled with Node.js | Used for all frontend/Electron dependency management |

> **Temurin JDK 21** is recommended as it is what the official CI pipeline uses.
> Download it from [adoptium.net](https://adoptium.net).

---

## Project Structure

```
Latent-Library/
├── backend/        # Spring Boot 4.1 / Java 21 (Maven)
├── frontend/       # Vue 3 + Vite
└── electron/       # Electron 45 shell and packaging config
```

---

## Step 1 — Build the Backend

```bash
cd backend
mvn clean package -DskipTests
```

This produces `backend/target/backend.jar` — the self-contained Spring Boot fat JAR.

> Omitting `-DskipTests` will run the full test suite, which is recommended but takes longer.

---

## Step 2 — Build the Frontend

```bash
cd frontend
npm ci
npm run build
```

This compiles the Vue 3 app into static assets that Electron will serve locally.

---

## Step 3 — Install Electron Dependencies

```bash
cd electron
npm ci
```

---

## Step 4 — Build the Runtime Directory

```bash
cd electron
npm run runtime
```

`scripts/build-runtime.js` replaces `electron/runtime/`, which `electron-builder` ships. It needs the
jar from step 1 and takes the JDK from `JAVA_HOME` (or `PATH`):

1. A custom Java runtime made with `jlink`, with these modules:
   - `java.se`: the full standard Java SE API, which prevents `ClassNotFoundException` from transitive dependencies
   - `jdk.unsupported`: required by some Spring Boot internals (`sun.misc.Unsafe`)
   - `jdk.crypto.ec`: elliptic curve cryptography for TLS connections
2. The backend jar, extracted into `runtime/app/` with its libraries in `lib/`.
3. ONNX Runtime without debug symbols and without other platforms' native libraries.
4. A class data archive (`app.jsa`) from one start of the backend, which shortens later starts.

The result only works on the platform it was built on.

---

## Step 5 — Package the Electron App

```bash
cd electron
npm run dist
```

`electron-builder` produces a package for your platform in `electron/dist/`:

| Platform | Output |
|---|---|
| Windows | `Latent Library-X.X.X-win.zip` (unpack and run, no installer) |
| Linux | `Latent Library-X.X.X.AppImage` |
| macOS | `Latent Library-X.X.X.dmg` |

---

## macOS Note

Because the app is not signed with an Apple Developer Certificate, macOS will block it on first launch. To clear the quarantine attribute after moving the `.app` to your Applications folder:

```bash
sudo xattr -cr "/Applications/Latent Library.app"
```

---

## Full Build — Copy/Paste Summary

For convenience, the complete sequence from project root (Linux/macOS):

```bash
# 1. Backend
cd backend && mvn clean package -DskipTests && cd ..

# 2. Frontend
cd frontend && npm ci && npm run build && cd ..

# 3. Electron dependencies
cd electron && npm ci && cd ..

# 4. Runtime directory
cd electron && npm run runtime

# 5. Package
npm run dist
```

---

## Troubleshooting

**`jlink` not found**
Ensure you have a full JDK 21 installed, not just a JRE. Verify with `$JAVA_HOME/bin/jlink --version`.

**`ClassNotFoundException` at runtime**
A dependency requires a module not included in the custom JRE. Re-run `jlink` and add the missing module to `--add-modules`.

**Electron packaging fails on Linux**
Some distributions require `fuse` for AppImage creation. Install with `sudo apt install fuse` or equivalent.

**Frontend assets not found by Electron**
Ensure `npm run build` completed successfully in the `frontend/` directory before running `npm run dist` in `electron/`.