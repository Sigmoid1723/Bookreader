# Bookreader

[![Android CI](https://github.com/Sigmoid1723/Bookreader/actions/workflows/android.yml/badge.svg)](https://github.com/Sigmoid1723/Bookreader/actions/workflows/android.yml)
![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--36)-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1-7F52FF)
![Offline](https://img.shields.io/badge/network%20permissions-none-brightgreen)
![License: MIT](https://img.shields.io/badge/license-MIT-green)

**Bookreader** is a 100% offline Android reader for DRM-free ebooks, comics, and documents—featuring background read-aloud narration, on-device neural TTS with multi-character **Live Cast**, and offline OCR for scanned PDFs.

`android.permission.INTERNET` is explicitly stripped from the merged manifest (`tools:node="remove"`). There are no accounts, no ads, no analytics, and no telemetry—your library, notes, and voice models stay completely on your device.

## Key Features

### Offline Library & Multi-Format Reading

Bookreader opens EPUB (including DRM-free Kobo `.kepub.epub`) and PDF directly, builds local reflowable reading copies for text/document formats, and keeps original files in app-private storage for offline access and backups.

| Format | Extensions | Behavior |
| --- | --- | --- |
| **EPUB & KEPUB** | `.epub`, `.kepub.epub` | Reflowable and fixed-layout rendering, nested chapters, search, highlights, bookmarks, and read-aloud. |
| **PDF** | `.pdf` | Text-based and scanned PDFs (on-device Latin-script OCR), pinch zoom, page jump, color inversion, highlights, and read-aloud. |
| **Plain text** | `.txt` | UTF-8 and BOM-marked UTF-16. Long files are divided into numbered sections. |
| **Markdown & HTML** | `.md`, `.markdown`, `.html`, `.htm`, `.xhtml` | Headings become chapters. Scripts and remote resources are stripped (up to 2 MiB per file). |
| **Documents & FictionBook** | `.docx`, `.odt`, `.fb2` | Extracts paragraphs, headings, and available title/author metadata (up to 16 MiB per XML part). |
| **Kindle & Mobipocket** | `.mobi`, `.azw`, `.azw3`, `.prc` | DRM-free MOBI and KF8 with uncompressed or PalmDOC-compressed text (up to 8 MiB). |
| **PalmDOC & Rich Text** | `.pdb`, `.prc`, `.rtf` | PalmDOC (Windows-1252) and RTF text extraction (up to 8 MiB). |
| **Compressed ebooks** | `.fbz`, `.fb2.zip`, `.txtz`, `.htmlz` | Single-book archives (up to 16 MiB extracted for FB2/TXT, 2 MiB for HTML). |
| **Comics & manga** | `.cbz`, `.cbr`, `.cb7`, `.cbt` | Unencrypted ZIP/RAR/7z/TAR archives with JPEG/PNG/WebP/GIF pages (up to 3,000 pages / 512 MiB extracted). |

- **Seamless imports**: Single and batch import via the Android system file picker, plus direct **Open with → Bookreader** from file managers.
- **Library organization**: Automatic embedded covers and rendered first-page previews, stars, custom **Shelves**, reading status filters (**All**, **Starred**, **Unread**, **Reading**, **Finished**), sort modes (**Last read**, **Recently added**, **Title**, **Author**, **Most read**), per-book metadata editing, and multi-select bulk actions.
- **Quick play & sample book**: Jump straight back into listening with the Now Playing mini-bar, or open the bundled offline sample book (*The Lion and the Mouse*, adapted from Aesop's public-domain 1919 edition of *The Aesop for Children* via the [Library of Congress](https://read.gov/aesop/007)) on an empty shelf.

> Encrypted/DRM-protected ebooks, KFX, and HUFF/CDIC-compressed Kindle files are not supported.

### Background Read-Aloud, Offline Neural TTS & Live Cast

- **Media3 foreground playback**: Continues narrating with the screen off or while switching apps, with lock-screen controls, per-book listening bookmarks, automatic pause/resume for incoming phone calls, and a live notification showing progress percentage and speed-adjusted ETA.
- **System TTS + offline neural voice packs**: Use any installed Android offline speech engine, or import custom offline neural TTS models via bundled **Sherpa-ONNX (`2.0.4`)**—supporting **Kokoro-82M**, **Supertonic**, **KittenTTS**, and multi-speaker **Piper/VITS** packs (`.tar.bz2`, `.tar.gz`, `.zip`, or loose `.onnx` + `tokens.txt` / `.onnx.json`).
  - Every voice package is checked for archive path safety, ONNX protobuf structure, and companion files, then verified with a live smoke synthesis in an isolated `:voice_validator` process so corrupt models cannot crash the app.
  - Browse, search, preview individual speaker profiles, and save a preferred voice per book.
- **Live Cast (multi-character narration)**:
  - Offline book scanning detects characters, dialogue attribution (quoted speech, em-dash/guillemet dialogue, speaker tags, aliases, gender hints, and turn-taking), and persists an editable per-book cast.
  - **Auto-cast** assigns distinct gender-matched neural speaker IDs from multi-speaker packs (falling back to distinct system voices with gentle pitch differentiation when needed), while keeping narration and unattributed lines on your chosen **Narrator (fallback)** voice.
  - Switches speaker IDs in-place inside a single loaded neural model with lookahead PCM buffering and live active-speaker display.
- **Listener ergonomics**: Tap any word on the page to start from its sentence with centered highlighting, automatic browse-idle recovery after 7 seconds, `0.5×`–`2×` quick speed presets plus **Custom…** (`0.5×`–`5×` in `0.05×` steps), and a **Sleep timer** (15/30/60 min or **End of chapter**) with optional volume fade-out and **Smart resume** rewind.
- **Context-aware resume**: Starting read-aloud begins from the visible page (or resumes the saved sentence if on screen), with a one-tap **Resume · …** pill whenever a listening bookmark sits elsewhere.

### Typography, Themes & Study Tools

- **Reading modes**: **Paged** or **Continuous scroll** across all formats (with independent mode persistence for PDFs vs. reflowable books).
- **Themes & accents**: **System**, **Light** (default), or **Dark** mode, 8 WCAG-AA verified **Primary** and **Secondary** accent palettes (**Pine**, **Teal**, **Indigo**, **Plum**, **Crimson**, **Walnut**, **Olive**, **Slate**), and matching theme-aware launcher icons.
- **Page tone & PDF inversion**: Independent reflowable **Page tone** (**Light**, **Dark**, or **Warm** sepia) and independent **Invert page colors** for PDFs.
- **Offline typography**: Bundled **Noto Serif**, **Crimson Text**, **Noto Sans**, and **Atkinson Hyperlegible** fonts (see [OFL.txt](app/src/main/assets/reader-fonts/OFL.txt)), plus validated custom `.ttf`/`.otf` font imports, `75%`–`200%` scaling, **Line spacing** (`Auto`, `1.2×`, `1.5×`, `1.8×`), and **Page margins** (`Narrow`, `Standard`, `Wide`, `Extra`).
- **Find, bookmarks, highlights & notes**:
  - Offline **Find in book** across text formats and selectable PDFs.
  - Anchored bookmarks that survive font-size and reading-mode changes.
  - 5-color highlights and optional notes across EPUB, TXT, and PDF (including OCR-recognized scanned pages), with note filtering and offline **Markdown (`.md`)** / **Plain text (`.txt`)** export.
- **Progress scrubber & jump history**: Smooth footer scrubber with live chapter/page preview, speed-aware time remaining, and a multi-step **Back to …** return pill after jumps via chapters, search, links, bookmarks, or scrubbing.
- **Offline Translate & Dictionary handoff**: Select text (with **Sentence** expansion on PDFs) to hand off to Google Translate, ColorDict-compatible apps, or your browser without granting Bookreader network permissions.
- **Offline backup & restore**: Export and merge-restore a single `.zip` backup containing metadata, progress, listening bookmarks, shelves, highlights, notes, and preferences—with optional bundled book files and SHA-256 integrity checks.

## Architecture & Tech Stack

| Layer | Technologies |
| --- | --- |
| **Language & UI** | Kotlin 2.1, Jetpack Compose (Material 3), AndroidX Activity/Fragment/Lifecycle |
| **Persistence** | Room 2.7 (KSP), SharedPreferences, app-private file storage |
| **Ebook & PDF Rendering** | Readium Kotlin Toolkit 3.1.2, AndroidPdfViewer 3.2.8, PDFBox-Android 2.0.27 |
| **Document & Comic Import** | CommonMark 0.24, Jsoup 1.18, libarchive-android 1.1.6, custom XML/MOBI/PalmDOC/RTF parsers |
| **Offline OCR** | Google ML Kit Text Recognition 16.0.1 (bundled on-device model; init provider removed from launch path) |
| **Audio & Neural TTS** | AndroidX Media3 Session 1.7.1, Sherpa-ONNX 2.0.4 (static-linked ONNX Runtime), isolated `:voice_validator` service process |
| **Build & Optimization** | Gradle 8.10.1 AGP, JDK 17, R8 minification & resource shrinking, core library desugaring, Baseline Profile |

## Build & Test

**Requirements:** JDK 17, Android SDK 36, Android 7.0+ (`minSdk = 24`, `targetSdk = 36`).

```bash
# Build debug APK (includes x86/x86_64 for emulator testing)
./gradlew :app:assembleDebug

# Build ARM release APK and Play App Bundle (configure optional keystore.properties for signing)
./gradlew :app:assembleRelease :app:bundleRelease

# Build per-ABI split release APKs + universal ARM APK
./gradlew -PsplitApks=true :app:assembleRelease

# Run JVM unit tests and static analysis
./gradlew :app:testDebugUnitTest :app:lintDebug

# Run instrumentation tests on a connected unlocked device or emulator (with an offline English TTS voice)
./gradlew :app:connectedDebugAndroidTest
```

GitHub Actions (`.github/workflows/android.yml`) runs sharded instrumentation tests across **Android 15 (API 35, 5 shards)** and targeted compatibility suites on **Android 8.0 (API 26)** using offline eSpeak NG.

## Privacy & License

- **Privacy Policy:** [docs/privacy-policy.html](docs/privacy-policy.html) — zero network permissions, zero data collection.
- **Bundled Font License:** [app/src/main/assets/reader-fonts/OFL.txt](app/src/main/assets/reader-fonts/OFL.txt) (SIL Open Font License).
- **Source License:** Released under the [MIT License](LICENSE).
