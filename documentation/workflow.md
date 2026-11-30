# How Lite TV Works — Architecture & Workflow

Lite TV is engineered for low-resource Android TV devices (1 GB RAM, Android 9.0+ / API 28) with a strict `< 60 MB` operational RAM budget.

---

## 1. App Startup & SDUI Workflow

```
MainActivity.onCreate()
  │
  ├──► SduiConfigRepository.getConfig()
  │      1. In-memory cache
  │      2. DiskCache (atomic file + .bak rollback)
  │      3. Bundled fallback (res/raw/default_config.json)
  │      4. Background conditional HTTP fetch (ETag / If-Modified-Since)
  │
  └──► SduiRenderer + SduiComponentFactory
         └──► Builds native Android Views (Hero rows, Category rows, Channel cards)
              No WebViews; zero third-party JSON libraries (uses native org.json)
```

---

## 2. M3U Playlist & Catalogue Workflow

```
PlaylistRepository.load()
  │
  ├──► DiskCache (offline-first startup)
  │
  └──► HttpClient (conditional GET with ETag / Last-Modified; 304 Not Modified skips parse)
         │
         ▼
       M3uParser (streaming BufferedReader, line-by-line)
         ├── Strips UTF-8 BOM
         ├── Extracts #EXTINF, tvg-id, tvg-name, tvg-logo, group-title
         ├── Filters HTTP/HTTPS URLs only & deduplicates by stream URL
         └── Auto-categorizes (News, Sports, Entertainment, Movies, Music, Kids, Regional)
         │
         ▼
       CatalogueDiff + ChannelSearchIndex
         └── Computes diffs (+added / -removed) and updates the live search token index
```

- **Source Switching (`SettingsActivity`):** Atomic — the active source and cache are only replaced after the new playlist downloads and parses successfully. Failed switches preserve the previous working catalogue.

---

## 3. Video Playback Workflow (`PlayerActivity` + `PlayerManager`)

- **Single-Player Instance:** `PlayerManager` wraps AndroidX Media3 ExoPlayer with HLS support (`media3-exoplayer-hls`) and a tuned `DefaultLoadControl` (5s min buffer, 15s max buffer, ~10 MB RAM budget).
- **Binder IPC Safety:** `SduiActionHandler` caps serialized channel lists at 200 items to avoid `TransactionTooLargeException`; `PlayerActivity` falls back to `PlaylistRepository.loadFromCache()` for full playlists.
- **TV Remote Controls:**
  - `DPAD_CENTER` / `ENTER`: Show controls or toggle Play/Pause
  - `DPAD_LEFT` / `DPAD_RIGHT`: Previous / Next channel
  - `DPAD_UP` / `DPAD_DOWN`: Show / Dismiss channel info OSD
  - `BACK`: Return to home screen (restores focus to the last-played channel card)
- **Resilience:** Exponential backoff auto-retry on flaky streams, key-repeat debouncing (`repeatCount > 0`), and automatic resource release on exit/background.

---

## 4. Memory & Background Sync

- **Image Cache (`ImageCache`):** Bounded LRU cache of 20 channel logos, downsampled to `96×96` in `RGB_565` (~0.4 MB total), with `ImageLoadCoordinator` deduplicating in-flight requests.
- **Background Sync (`UpdateSyncScheduler` / `UpdateSyncJobService`):** Uses Android's native `JobScheduler` for periodic config/playlist checks and pauses updates while video playback is active.
