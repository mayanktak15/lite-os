# Lite TV

A lightweight, high-performance IPTV player engineered for Android TV and low-resource embedded devices (1 GB RAM, Android 9.0+ / API 28). Built with a native Server-Driven UI (SDUI), streaming M3U parser, and Media3 ExoPlayer.

## Quick Start

```bash
# Run unit tests
./gradlew test

# Build debug APK
./gradlew assembleDebug

# Install on Android TV via ADB
adb connect <TV_IP_ADDRESS>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.litetv.app/.MainActivity
```

## Documentation

All detailed project documentation lives in the [`documentation/`](documentation/) folder:

- [Full Project Overview](documentation/README_full.md) — Architecture, SDUI, Media3 ExoPlayer, hardware profile, memory budget, and setup guide
- [How It Works & Workflow](documentation/workflow.md) — Startup, SDUI, M3U parsing, playback, and memory/sync flows
- [Updates & Sync](documentation/update.md) — CI/CD release pipeline and in-app update checker
- [Features](documentation/feature.md) — Feature specifications
- [Bugs](documentation/bugs.md) — Known issues and bug tracking
- [TV Start Guide](documentation/tvstart.md) — Android TV startup and deployment notes
- [Prompts](documentation/prompt.md) — Development prompts and notes
