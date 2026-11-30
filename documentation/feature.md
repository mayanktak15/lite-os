# Feature Brief: Server Updates and TV-Friendly Settings

## Goal

Make Lite TV's server-provided app updates explicit and trustworthy: check the remote update metadata, tell the user when a newer app version is available, and only download after the user confirms. Show download progress in the app. Improve playlist-source and settings feedback so users can understand what is selected and what the app is doing from a TV remote.

The current app already reads `appUpdate` metadata from the remote SDUI configuration and compares version codes. The update flow should build on that mechanism rather than treating every SDUI/config change as a new APK.

## 1. Server-backed application update flow

### Check and compare

- Check the latest `appUpdate` metadata from the configured remote server when the app performs its existing startup/remote-config check, and when the user selects **Check for Application Updates** in Settings.
- Show a visible checking state while the request is in progress. Do not block channel browsing or interrupt video playback with an update prompt.
- Compare the server's `latestVersionCode` with the installed version. A config, playlist, or release-notes change alone is not an APK update.
- If the server is unreachable or returns invalid/incomplete metadata, report that the check failed and offer retry. Do not describe a failed check as “Up to date.”
- If no newer APK is available, show the current installed version and a clear “Up to date” result.

### Ask before downloading

- When a newer version is available, show a TV-readable confirmation dialog containing the installed and available version, release notes, and actions to **Download and Install** or **Later**.
- Do not begin an APK download or launch the installer until the user chooses the positive action.
- Respect the server's mandatory-update metadata. Explain when an update is required; if the user declines a mandatory update, preserve the existing exit/defer policy and make that consequence explicit.
- After download and verification, hand off to Android's standard package installer. The app must not silently install or bypass Android's user-consent/security prompts.

### Download progress and recovery

- Show a persistent progress surface while downloading rather than relying on a short Toast or log message.
- Show a determinate progress bar and percentage when the server provides a content length. Show an indeterminate bar and a useful status when the total size is unknown.
- Display the downloaded amount and total size when available, and distinguish **Downloading**, **Verifying**, and **Ready to install**.
- Disable duplicate update actions while a download is active. Provide a clear cancel action; cancellation removes the incomplete APK and returns to a retryable state.
- On network, HTTP, storage, integrity, or installer-permission failure, show an actionable message and a retry path. Do not report the update as installed until Android's installer takes over and completes its own flow.
- Preserve HTTPS-only APK downloads, the existing download-size limit, SHA-256 verification when provided by the release metadata, and FileProvider/system-installer use. Never fall back to an unverified binary.

## 2. Playlist-source selection UX

- Show the currently active source persistently, including a custom URL; restore the custom URL in the input when reopening Settings.
- Build each preset's displayed label and selection action from the same configured source entry. Do not let remote source ordering or labels make a row select a different URL from the one it names.
- Before a source switch completes, keep the old catalogue available. Mark the new source Active only after a successful download and parse. On failure, preserve the prior source, channels, and cache, identify the failed source, and offer retry.
- Load or share the authoritative playlist state before displaying channel count, last refresh, and sync summary. Do not show a misleading zero count merely because Settings created a fresh repository instance.
- Show persistent inline progress while switching or refreshing, disable duplicate requests during the operation, and restore controls on both success and failure.
- Report the resulting channel count and concise outcome after a successful source change. Make network errors and empty/invalid playlists distinguishable from a successful empty result.

## 3. Android TV and settings usability

- Organize Settings into clearly titled groups for **Playlist Source**, **Playlist Status**, and **Application Updates**; keep primary choices visible without requiring unnecessary scrolling.
- Make the initial D-pad focus obvious and ensure focus styling remains visible while traversing preset sources, custom URL, Apply, Refresh, and update controls.
- Keep actions and status text readable from couch distance, with adequate focus targets and contrast. Ensure dialogs and progress surfaces can be operated with a D-pad and Back.
- For the custom M3U input, provide a TV-friendly URL entry flow, a clearly focused Apply action, and visible validation feedback. Do not discard the previous active source for an invalid or failed URL.
- Replace transient-only feedback for long operations with inline status/progress. Use concise success, failure, retry, and cancellation states.
- Ensure Settings status remains accurate when returning from another screen and after configuration or playlist synchronization.

## 4. Live player controls and channel browser

Use the attached player screenshot as a visual reference for a familiar, unobtrusive media overlay. Adapt it to Lite TV's Android TV remote-first interface rather than copying browser-specific controls.

### Playback control bar

- Tapping/pressing OK or the remote's media-control key while video is playing reveals an on-video control overlay. It includes a play/pause action, current channel name, live indicator, elapsed/live position where meaningful, and a clear hide/Back action.
- Include a timeline/progress bar. For true live streams without a seekable window, show a **LIVE** state instead of a misleading elapsed/duration slider. If the stream exposes a DVR/seekable window, allow seeking only within the available range and provide a **Go Live** action when behind the live edge.
- Keep the controls visible while they have focus or are being used; auto-hide them after a short idle timeout. Buffering, errors, dialogs, and focused controls must not be hidden under the overlay timeout.
- Preserve existing direct playback key behavior when the overlay is hidden, including play/pause, Back, and channel up/down/previous/next.

### Volume

- Provide a visible volume level control and mute toggle in the overlay.
- Use Android's standard media/music stream volume so remote hardware volume keys, system volume UI, and the in-app control remain synchronized. Do not silently maintain a separate player volume that disagrees with device volume.
- Reflect mute and volume changes immediately, and keep the volume control D-pad accessible. Respect Android TV/device volume limitations.

### Quality and playback settings

- Provide a **Quality** menu with **Auto** as the default and manual choices only for video renditions actually exposed by the current stream/player track information.
- Show the active quality clearly. If a stream is single-quality or does not expose selectable renditions, explain that manual quality selection is unavailable instead of offering choices that do nothing.
- Changing quality must use Media3 track-selection APIs, preserve playback where possible, and show buffering/recovery feedback if the stream needs to rebuffer.
- Provide playback-speed choices only when supported and appropriate for the current media. For live streams, keep normal speed as the default and avoid presenting controls that the stream cannot honor.
- Settings panels should be dismissible with Back, clearly focusable, readable at TV distance, and should not steal or lose playback state when opened or closed.

### Browse and switch channels from playback

- Add a channel-browser strip/panel accessible from the player controls so users can browse and switch without first returning to the home screen.
- Show the current channel selected, with channel name, group/category, and available logo. Keep the current row/selection visible while scrolling.
- Offer channels from the active playlist, with a way to narrow to the current channel's group/category and a clear way to browse the full playlist. If the current channel has no group, provide the full list.
- Support horizontal/vertical D-pad navigation, clear focus/selection states, and OK/Enter to switch to the focused channel. Provide previous/next actions and preserve existing media/channel remote shortcuts.
- On selection, update the playing stream and channel metadata, dismiss the browser, show connection/buffering status, and retain the existing retry/failover behavior.
- Keep the browser bounded and responsive for large catalogues (up to the supported playlist limit); do not eagerly decode/load every channel logo or create a view per channel.
- If the list is empty or the active channel cannot be found, show a useful fallback and keep Back available.

## Acceptance criteria

1. A newer server-reported `latestVersionCode` prompts the user and performs no APK download until the user confirms.
2. Declining a non-mandatory update leaves the app usable and does not start the download.
3. An unchanged/older version reports “Up to date”; a failed metadata request reports an error, not success.
4. A confirmed download displays progress, handles unknown content length, allows cancellation, and reports verification/download errors without installing an incomplete or invalid APK.
5. The final install is handed to Android's system installer and still requires the system's normal user consent.
6. Playlist-source selection displays the correct active preset/custom URL and retains the old working catalogue when a switch fails.
7. Settings shows the actual loaded channel count and D-pad focus/progress states are visible and usable on the Android TV emulator.
8. Add/update tests for version comparison, confirm-before-download behavior, progress/cancel/error states, and playlist-source success/failure status. Verify the flows on the API 28 Android TV emulator as well as with the existing unit suite.
9. Player controls can be shown, navigated, and dismissed with a TV remote without breaking existing play/pause, Back, or channel-switch shortcuts.
10. Live streams show a truthful LIVE state; seek controls appear only for valid seekable/DVR ranges, and Go Live returns playback to the live edge.
11. Volume/mute stays synchronized with Android's media volume, and quality choices correspond only to renditions exposed by the playing stream.
12. The channel browser scrolls the active playlist and group/category, switches to the selected channel, and remains usable with a large catalogue without eagerly loading all logos.
13. Verify quality availability, DVR/no-DVR states, volume, D-pad focus, channel switching, buffering, and overlay auto-hide on the Android TV emulator and with focused unit tests.

Related existing QA findings are recorded in [`bugs.md`](./bugs.md).
