# android-folder-pruner

![Kotlin](https://img.shields.io/badge/kotlin-7F52FF?style=flat-square&labelColor=1a1b26&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/jetpack_compose-4285F4?style=flat-square&labelColor=1a1b26&logo=jetpackcompose&logoColor=white)
![Material 3](https://img.shields.io/badge/material_3-757575?style=flat-square&labelColor=1a1b26&logo=materialdesign&logoColor=white)
![Android](https://img.shields.io/badge/android-3DDC84?style=flat-square&labelColor=1a1b26&logo=android&logoColor=white)
![License](https://img.shields.io/badge/license-MIT-7aa2f7?style=flat-square&labelColor=1a1b26)
![Build](https://img.shields.io/github/actions/workflow/status/EggY0lk/android-folder-pruner/android-ci.yml?style=flat-square&labelColor=1a1b26&color=7aa2f7)

Native Android app (Kotlin, Jetpack Compose, Material 3, Coroutines/Flow) that scans any folder for exact duplicate files and older versions of files, lets you review all matches, and safely deletes the selected files.

## Features

- **Folder picker** via Storage Access Framework (`OpenDocumentTree`) — works on modern Android without `MANAGE_EXTERNAL_STORAGE`
- **Include subfolders** toggle — recursive vs top-level scan
- **Pass 1 — Exact byte duplicates**: groups by byte size, then SHA-256 hashes only on size collisions; flags `Exact Duplicate`, keeps the cleanest-named, then newest, copy. Only these extra copies are pre-selected; version matches are left for you to choose, and one file per group always stays
- **Pass 2 — Smart filename version grouping**: normalizes filenames (same directory + extension) by stripping `(1)`, `(2)`, `_v1`, `-v2.1.3`, `_final`, `_copy`, date/timestamp suffixes; groups related versions
- **Pass 3 — APK metadata enrichment**: inspects `packageName` and `longVersionCode` from a temp copy (strict `try/finally` cleanup) so differently-named APKs group by package + version code
- **Ranking rule**: within each group, rank by semantic version / `longVersionCode` descending (when parsed), tie-break by `LAST_MODIFIED` descending; highest-ranked = `Keep`, rest = `Delete`
- **Safe deletion**: filter tabs (`All`, `Exact Duplicates`, `Older Versions`), grouped cards with file-type icons, status badges, checkboxes; bottom confirmation bar shows exact file count and MB/GB to free; confirmation dialog before `DocumentsContract.deleteDocument()`; no auto-delete

## Architecture

```
com.example.folderpruner/
  domain/          # pure Kotlin, zero Android deps — JVM-testable
    model/         # FileEntry, RankedFile, DuplicateGroup, ScanResult, ScanProgress
    pipeline/      # pluggable AnalyzerStage pipeline (Pass 1/2/3), rankGroup, DuplicateEngine
  data/            # Android I/O layer
    uri/           # SAF file tree traversal, persisted URI permissions
    hasher/        # streaming SHA-256 via ContentResolver
    apk/           # temp-copy APK metadata reader (try/finally cleanup)
    deletion/      # DocumentsContract.deleteDocument
  ui/              # Jetpack Compose + Material 3
    screen/        # ScanScreen, ReviewScreen
    component/     # GroupCard, FileRow, FilterTab, DeletionConfirmationBar
    viewmodel/     # ScanViewModel (Flow progress, groups)
    dialog/        # ConfirmDialog
```

## Build & Test

```bash
./gradlew testDebugUnitTest assembleDebug
```

## CI

GitHub Actions runs `testDebugUnitTest assembleDebug` on every push/PR to `main` and uploads `app-debug.apk` as a workflow artifact (`.github/workflows/android-ci.yml`).

## Add to Obtainium

[![Add to Obtainium](https://img.shields.io/badge/Add%20to%20Obtainium-obtainium?style=flat-square&labelColor=1a1b26&color=7aa2f7)](obtainium://app/%7B%22id%22%3A%22com.example.folderpruner%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FEggY0lk%2Fandroid-folder-pruner%22%2C%22author%22%3A%22EggY0lk%22%2C%22name%22%3A%22Folder%20Pruner%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22appName%5C%22%3A%5C%22Folder%20Pruner%5C%22%2C%5C%22appAuthor%5C%22%3A%5C%22EggY0lk%5C%22%2C%5C%22about%5C%22%3A%5C%22Native%20Android%20app%20that%20scans%20folders%20for%20duplicate%20and%20older-version%20files%20and%20deletes%20them%20only%20after%20explicit%20confirmation.%5C%22%7D%22%7D)

Add to Obtainium to track GitHub Releases and auto-update the app.

## Screenshots

<!-- TODO: Add screenshots of ScanScreen, ReviewScreen with grouped cards, deletion confirmation -->

## Git

Clean, atomic commits per milestone. `.gitignore` excludes `.gradle/`, `build/`, `local.properties`, `*.apk`, `*.aab`, `.idea/`.

## License

MIT — use freely, modify, redistribute.
