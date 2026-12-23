# Google Play Store Listing — Bookreader (Pineshelf Press)

## App Identity
- **Developer / Publisher Name:** Pineshelf Press
- **Package Name (`applicationId`):** `com.sigmoid1723.bookreader`
- **App Name (30 chars max):** `Bookreader` *(or `Bookreader: EPUB, PDF & Audio` — 29 chars)*
- **Category:** Books & Reference
- **Tags:** Books & Reference, E-Book Reader, Offline
- **Free / Paid:** Free (No ads, no in-app purchases)

## Short Description (75 / 80 chars)
Offline DRM-free EPUB, PDF & TXT reader with background read-aloud and OCR.

## Full Description (under 4,000 chars)
Bookreader is a calm, private, 100% offline Android reader for your DRM-free books and documents—with background read-aloud narration and on-device OCR for scanned PDFs.

Built with zero internet permission, no accounts, no ads, and no tracking. Your library stays entirely on your device.

READ YOUR BOOKS OFFLINE
• Supports reflowable and fixed-layout EPUB, text and scanned PDFs, and UTF-8 / UTF-16 TXT files
• Read text from Markdown, HTML, DOCX, ODT, RTF, FictionBook, HTMLZ, TXTZ and FBZ files offline
• Import DRM-free MOBI, AZW, AZW3, PRC and PalmDOC books using uncompressed or PalmDOC-compressed text
• Read CBZ, CBR, CB7 and CBT comics with full-page artwork and bookmarks
• Import one or many books at once from your device or cloud document providers, or open supported files directly from Android file managers
• Automatic cover previews on the shelf, stars, custom shelves, reading status filters, metadata editing, sorting (Last read, Recently added, Title, Author, Most read), Quick play, and library search
• Try the bundled offline sample book (The Lion and the Mouse) right away on an empty shelf

LISTEN WITH BACKGROUND READ-ALOUD, NEURAL TTS & LIVE CAST
• Uses your device's installed Android offline speech engine or custom offline neural TTS packs (Kokoro-82M, Supertonic, KittenTTS, and Piper/VITS via Sherpa-ONNX)
• Continues reading with the screen off or while using other apps
• Live Cast scans books offline to detect characters and assigns unique per-character voices with a narrator fallback
• Tap any word on the page to start listening from its sentence, with centered live sentence highlighting that follows across pages
• Floating playback dock with pause/resume, previous/next sentence controls, 0.5×–2× quick presets, and custom speed up to 5×
• Browse, search, and preview installed offline voices and speaker profiles, and save a voice per book
• Sleep timer (15, 30, or 60 minutes, plus End of chapter) with volume fade-out and smart resume rewind
• Automatically pauses for incoming phone calls and resumes afterward
• Full lock-screen and media notification controls with live progress/ETA and a one-tap Close app action

SCANNED PDF OCR (ON-DEVICE)
• Automatically recognizes Latin-script text on scanned PDF pages offline so you can listen, tap sentences, and highlight passages without uploading anything

COMFORTABLE READING CONTROLS
• Paged or Continuous scroll modes for all formats
• System, Light, and Dark modes plus 8 WCAG-AA verified Primary and Secondary accent palettes (Pine, Teal, Indigo, Plum, Crimson, Walnut, Olive, Slate) with theme-aware launcher icons
• Independent Light, Dark, or Warm (sepia) page tone for reflowable books and "Invert page colors" for PDFs
• Publisher default, bundled offline Noto Serif, Crimson Text, Noto Sans, and Atkinson Hyperlegible fonts, plus custom .ttf/.otf fonts, line spacing, margins, and 75%–200% scaling
• Offline Find in book search, anchored bookmarks, 5-color highlights & notes (with Markdown/TXT export), progress scrubber with jump history, and offline .zip backup & restore

## Store Assets Checklist
- **App Icon (512 × 512 PNG):** `playstore/icon-512x512.png`
- **Feature Graphic (1024 × 500 PNG):** `playstore/feature-graphic-1024x500.png`
- **Phone Screenshots (at least 2, 16:9 or 9:16):** Capture from your Android phone or emulator (Library shelf + Reader + Read-aloud controls + Appearance modal)
- **Privacy Policy URL:** Enable GitHub Pages on `/docs` in repo settings to publish `docs/privacy-policy.html` at `https://sigmoid1723.github.io/Bookreader/privacy-policy.html` (or host `docs/privacy-policy.html` on your own domain)

## Play Console Questionnaire Quick Answers
- **Data Safety:**
  - Does your app collect or share any of the required user data types? → **No**
- **Ads:**
  - Does your app contain ads? → **No**
- **App Access:**
  - All functionality is available without special access (no login required).
- **Content Rating (IARC):**
  - Utility / Productivity / Books & Reference, no violence/sexual content/gambling/user-generated online sharing → **Everyone / PEGI 3**
- **Target Audience:**
  - Select appropriate age groups (e.g., 13+ or General Audience if you don't want Google Play Families Policy extra review requirements).
- **Foreground Service Permission Declaration (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`):**
  - Justification: Bookreader runs a Media3 foreground playback service to narrate books and documents aloud via Android's Text-to-Speech engine while the screen is off or the user switches apps, displaying persistent playback controls (play/pause, sentence navigation, close) in the Android media notification.
