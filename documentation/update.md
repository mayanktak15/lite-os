# Build, Release & In-App Update System

This document describes the automated build, GitHub Release publishing, and in-app update workflow for Lite TV (`mayanktak15/lite-os`).

---

## 1. CI/CD Release Workflow (`.github/workflows/release.yml`)

### Triggers
- Every push to `main`
- Every new tag matching `v*` (e.g., `v1.0.1`, `v1.0.2`)
- Manual `workflow_dispatch`

### Pipeline Steps
1. Set up **Java 17** and the **Android SDK**.
2. Build the debug APK using `./gradlew assembleDebug` (output: `app/build/outputs/apk/debug/app-debug.apk`).
3. Upload the generated APK(s) as a GitHub Actions artifact.
4. When triggered by a `v*` tag, create a **GitHub Release** using `GITHUB_TOKEN` with `generate_release_notes: true` and attach the APK asset(s).

### Creating a Release
```bash
git tag v1.0.1
git push origin v1.0.1
```

---

## 2. In-App Update Checker

### Update Check Flow
1. On app launch or when the user opens **Settings → Check for Application Updates**, the app queries the configured update endpoint / GitHub Releases API:
   ```
   https://api.github.com/repos/mayanktak15/lite-os/releases/latest
   ```
2. Parses `tag_name`, `name`, `body` (release notes), and `assets[].browser_download_url`.
3. Compares the remote version against the installed `BuildConfig.VERSION_NAME` / `versionCode`.

### User Confirmation & Download
- **No newer version:** Displays the current installed version and an **Up to date** status.
- **Newer version available:** Displays a TV-friendly dialog with:
  - App name, current version, and latest version
  - Release notes
  - **Download and Install** and **Later** buttons
- **Download & Install:**
  - Downloads the APK over HTTPS into app-specific external storage.
  - Displays a persistent progress bar (determinate when `Content-Length` is known, indeterminate otherwise) with **Downloading**, **Verifying**, and **Ready to install** states, plus a **Cancel** action that cleans up partial files.
  - Verifies SHA-256 checksum if provided.
  - Hands off to Android's standard `PackageInstaller` via `FileProvider` (prompting for *Install unknown apps* permission if needed). Never installs silently.

### Error Handling
Gracefully handles no internet, API rate limits, invalid JSON, download failures, and missing APK assets without crashing or reporting a failed check as "Up to date."

---

## 3. Verification Checklist
- [ ] Push to `main` builds the APK and uploads it as an artifact.
- [ ] Pushing a `v*` tag publishes a GitHub Release with the APK attached.
- [ ] TV app detects the newer version and prompts the user before downloading.
- [ ] TV app downloads the APK with progress UI and launches the system installer.
