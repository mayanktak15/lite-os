# Bugs to Fix

This file records issues found during Android TV testing and code review. Fix each issue and add regression coverage where applicable before considering it resolved.

## 1. Duplicate channel logos can remain as placeholders

- **Severity:** Medium (visual defect; channel playback is unaffected)
- **Observed on:** Android TV API 28 emulator, 1080p, 1 GB RAM
- **Reproduction:** Launch the app and wait for channel logos to load. The same channels appear in both **Featured Channels** and **News**. In the test run, 4TV News and 6 TV Telugu showed their logos in Featured Channels but still showed placeholder icons in News.
- **Likely cause:** In [`ImageCache.kt`](app/src/main/java/com/litetv/app/cache/ImageCache.kt), `loadImage()` returns when a URL is already in `loadingUrls`. The first request updates only its own `ImageView`; any other views waiting for that URL are left with the placeholder when the request completes.
- **Expected:** All currently bound views requesting the same URL display the fetched logo, while recycled views never receive a stale image.
- **Fix and regression criteria:**
  - Keep duplicate URL requests deduplicated and preserve the bounded cache.
  - Notify all waiting views when a shared request succeeds, without retaining views longer than necessary.
  - Add a regression test that requests one URL for multiple views and verifies one fetch updates every view.
  - Verify recycled views do not display a logo for a previous channel, and failed requests leave the placeholder and can be retried.

## Playlist-source settings: Android TV API 28 emulator

The source settings screen was inspected at 1080p on the API 28, 1 GB Android TV emulator. The app launched and rendered the screen; the findings below concern incorrect source status and source-selection usability.

## 2. Playlist status can show zero channels while the catalogue is available

- **Severity:** High (misleading status)
- **Reproduction:** Load channels on the home screen, open Settings, and inspect the channel count and last-sync summary. During testing, Settings displayed `0 channels` alongside a `+5000 added` diff.
- **Likely cause:** [`SettingsActivity.kt`](app/src/main/java/com/litetv/app/SettingsActivity.kt) creates a new `PlaylistRepository` and immediately reads its in-memory `channels` without loading the playlist cache. This screen’s repository instance can therefore report zero even when the app has a cached or previously loaded catalogue.
- **Expected:** Settings displays channel count and sync information for the actual active playlist, including after opening Settings or returning from another screen.
- **Fix and regression criteria:**
  - Load or share the authoritative catalogue state before rendering source status; do not treat an uninitialized repository as an empty playlist.
  - Test opening Settings with a populated cache and verify the channel count and sync summary match that catalogue.
  - Test the empty-cache state separately and present it as not yet loaded rather than implying a successful zero-channel playlist.

## 3. Failed source switches can replace the active source and discard its cache

- **Severity:** High (data loss and misleading selection state)
- **Reproduction:** Select a preset or custom source that cannot be fetched, then inspect the Active indicator and retry or return to the previous source.
- **Likely cause:** [`PlaylistRepository.switchSource()`](app/src/main/java/com/litetv/app/iptv/PlaylistRepository.kt) persists the requested URL and deletes the playlist cache before the fetch succeeds. [`SettingsActivity.selectSource()`](app/src/main/java/com/litetv/app/SettingsActivity.kt) refreshes the source highlights after either success or failure.
- **Expected:** A failed switch leaves the previously working source, catalogue, and cache intact. Only a successfully loaded source is shown as Active.
- **Fix and regression criteria:**
  - Commit the active source and replace its cache only after a successful playlist fetch and parse.
  - Keep the existing in-memory and cached catalogue available if a new source fails.
  - Update the Active indicator only after success, and show a clear failure message with an option to retry.
  - Add tests proving a failed switch preserves the prior source, channels, and cache, while a successful switch updates them.

## 4. Custom playlist source has no persistent Active indication

- **Severity:** Medium (source-selection ambiguity)
- **Reproduction:** Apply a valid custom M3U URL and inspect the source settings. The preset rows are the only rows with status indicators; the custom URL is neither shown as selected nor restored into the input when reopening Settings.
- **Likely cause:** The active-source highlight logic handles only the three preset row IDs, and the custom URL field is not initialized from the repository’s active source.
- **Expected:** The current custom source is identifiable, its URL is visible when Settings opens, and users can distinguish it from presets.
- **Fix and regression criteria:**
  - Restore the active custom URL into the input when it is not one of the presets.
  - Show a persistent Active state for the custom source after a successful switch.
  - Verify the state survives closing and reopening Settings and is not shown for a failed switch.

## 5. Remote-configured source labels can select a different source

- **Severity:** Medium (selection can differ from the displayed choice)
- **Reproduction:** Configure playlist sources remotely with a changed order or labels, then open Settings and select a preset row.
- **Likely cause:** [`SettingsActivity.kt`](app/src/main/java/com/litetv/app/SettingsActivity.kt) maps configured sources to fixed row IDs by list position, while [`activity_settings.xml`](app/src/main/res/layout/activity_settings.xml) keeps the row labels hard-coded.
- **Expected:** The label shown to the user always describes the URL selected by that row.
- **Fix and regression criteria:**
  - Populate each source row’s displayed label and click action from the same source object, or otherwise explicitly constrain and validate the supported configuration.
  - Test reordered, renamed, missing, and additional configured sources so the UI never presents a mismatched label and action.

## 6. Initial D-pad focus is not visually apparent in source settings

- **Severity:** Medium (TV navigation usability)
- **Reproduction:** Open Settings with a remote/D-pad and inspect the source choices before pressing a key. In the emulator capture, none of the preset rows displayed a visible focus state.
- **Likely cause:** The screen requests focus on the first preset row, but the initial focus is not visually apparent in the rendered screen.
- **Expected:** The currently focused source is immediately obvious, and moving between source choices preserves a clear focus indicator.
- **Fix and regression criteria:**
  - Ensure initial focus is applied after layout and the focused row’s background/ring is visible against the screen.
  - Verify focus visibility and D-pad traversal across presets, custom URL controls, Apply, and Refresh on the TV emulator.

## 7. Source loading and refresh feedback disappears before slow requests finish

- **Severity:** Low (unclear operation progress)
- **Reproduction:** Select a slow or unreachable playlist source, or refresh one, and wait for the request to finish.
- **Likely cause:** The UI uses short-lived Toasts for progress and does not keep a loading indicator or disable repeated actions while the request is in flight.
- **Expected:** Users can tell that the request is still running, whether it succeeded, and how to recover from failure.
- **Fix and regression criteria:**
  - Show persistent in-screen progress while switching or refreshing, and prevent duplicate submissions until the operation completes.
  - Report success or failure next to the relevant source/status area and restore controls when finished.
  - Verify the progress state clears on both success and failure.

The app built and unit tests passed with `./gradlew test assembleDebug`. It launched without a fatal exception in the emulator; measured app PSS was 48,649 KB.
