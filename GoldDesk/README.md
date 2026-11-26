# GoldDesk — Complete Source Code

This folder organizes the complete, self-contained source code for **GoldDesk** across both platforms:

- `GoldDesk/Android/` — Complete native Kotlin + Jetpack Compose Android Studio project (`build.gradle.kts`, `settings.gradle.kts`, `app/`, `gradle/`, `firestore.rules`, `firebase.json`, `firebase-blueprint.json`, `firebase-applet-config.json`, `firestore.test.js`, `docs/`).
- `GoldDesk/Windows/` — Complete Windows Desktop Electron application (`main.js`, `preload.js`, `package.json`, `app/`, `tests/`, `run-desktop.bat`, `build-installer.bat`).

## Quick Start

### Android (`GoldDesk/Android/`)
Open `GoldDesk/Android` in Android Studio (or build from CLI with `gradle assembleDebug`). Ensure Firebase `google-services.json` and Secrets (`.env` if needed) are configured for your target Firebase project.

### Windows PC (`GoldDesk/Windows/`)
1. Install Node.js 18+.
2. Double-click `run-desktop.bat` (or run `npm install && npm start` inside `GoldDesk/Windows`).
3. To package a Windows installer/portable `.exe`, run `build-installer.bat` (or `npm run dist:win`).
