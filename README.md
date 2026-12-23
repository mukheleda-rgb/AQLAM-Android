# AQLAM | أقلام

Native Arabic-first Android e-book library and reader. Kotlin, Jetpack Compose, Room and WorkManager; no account is required for local reading.

## Features
- PDF (page-on-demand via Android PdfRenderer), EPUB, TXT, MOBI, AZW, AZW3, FB2, DOC and DOCX. Some protected or unsupported variants require another reader; DJVU uses an external reader.
- Local library, custom shelves, favorites, recent books, covers, saved reading position, bookmarks, notes, highlights, text-to-speech for supported text formats and reading statistics.
- Reader zoom, page navigation, search (PDF text search requires Android 15+), night colors, typography and reading settings.
- Open supported files from Android's Files app via explicit content URI intents. Import folders with the Storage Access Framework; optional broad storage access is used only for full-device scans.
- Local backups and optional internet downloads. The app has no cloud progress sync.

## Build and test
- Android 8+ (API 26); compile SDK 37.1 and JDK 17 with Gradle Wrapper 9.6.0.
- Install Android SDK platform android-37.1, build-tools 36.0.0 and platform-tools.
- Run `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug` (Windows: `gradlew.bat`).
- For optimized QA APKs: `./gradlew -PphoneSplits=true :app:assembleQa`. Choose ARM64, ARMv7 or x86_64 as appropriate.
- Production builds require all four existing signing variables `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. No private keys belong in source. With them configured, run `./gradlew -PphoneSplits=true :app:assembleRelease`.
- GitHub Actions runs lint, unit tests, APK certificate/ABI checks and Android 35 emulator regression checks. Debug/QA signatures may differ between runs; do not uninstall existing copies before backing up data if Android rejects an update.

## Structure
`app/` houses the Android application and JVM tests; `qa/` contains automated emulator fixtures and smoke checks for formats, external opening, migration, reader UI and library performance. `.github/workflows/android.yml` defines CI. Dependabot monitors Gradle and Actions dependencies. 

## Contributing
Open an issue describing the Android version, file format, reproduction steps and expected behavior. Use synthetic or public-domain test files rather than private books and preserve existing user data and settings. Include regression tests for behavior changes.
