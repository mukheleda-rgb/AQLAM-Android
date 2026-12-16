# Android library/index QA

The CI scenario installs a test re-signed rc6 Debug on a disposable Android 35
emulator and scans an original synthetic TXT fixture. It then updates to rc7
Debug using the same disposable key, checks the library row after the Room
migration, and verifies that the Android worker's FTS payload finds a normalized
Arabic term from the fixture. The release job also checks the existing Word/EPUB
reader workflows. The scripts must not run on a user's phone or installed app.

This measures correctness, not battery usage or performance on real hardware.
