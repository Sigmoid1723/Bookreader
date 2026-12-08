# Bookreader

Bookreader is an Android app for reading DRM-free EPUB, PDF, and plain-text books offline. Read-aloud uses the Android speech engine and continues after you leave the reader.

## Read a book

On an empty shelf, tap **Try a sample book** to open *The Lion and the Mouse* offline. The reader opens with **Read aloud** visible. The sample saves your position and stays off both library tabs. Bookreader’s retelling credits Aesop and the public-domain 1919 edition of *The Aesop for Children*, illustrated by Milo Winter. [Library of Congress source](https://read.gov/aesop/007)

1. Tap **Import book** and pick an EPUB, PDF, or TXT file to add it to **Imported** and open the reader. To import several books, touch and hold a file in the system picker, select the other files, then confirm the selection. Bookreader stays on the shelf, adds the valid files, and lists any files it could not import. To go straight to the reader from your Android file manager, select a PDF or EPUB and choose **Open with → Bookreader**. New files opened this way appear in **Recently opened**. Tap **Add to library** there to move a book to **Imported** with its reading progress. Bookreader keeps a private copy and resumes your saved position when you reopen the file.
2. For EPUB and TXT, open the **Chapters** dropdown to see your current section and jump to another. For PDF, pinch to zoom or tap the page counter to jump.
3. Use Android Back while the reader controls are visible to return to the library and see your reading progress. Reopening a book restores its EPUB or TXT passage, or its PDF page.
4. Reveal the top controls and use the **Read aloud** switch beside the speaker icon to enter full screen and resume your last spoken sentence. If the book has no listening bookmark, narration starts from the visible page. Tap any word on the book page to hear its sentence from the beginning. The reader highlights the spoken sentence and keeps it centered in the viewport (including in landscape continuous scroll and zoomed PDF views). You can browse ahead or back while listening without being interrupted; after 7 seconds of inactivity, the reader returns to and centers the highlighted spoken sentence. Tap the floating **Playback controls** button to pause, resume, jump to the previous or next sentence, or choose a speed from the `0.5×`–`2×` quick presets or **Custom…** (`0.5×` to `5×` in `0.05×` steps). Drag the button anywhere in the reader to move it. Bookreader remembers where you drop it. Tap **Stop** in the floating menu to stop narration and leave full screen. Android Back reveals the reader controls while narration continues. Use **Full screen** in the toolbar to return to the floating controls. Expand Android’s media notification and tap **Close app** to stop narration, dismiss the notification, and remove Bookreader from Recents. An installed Android speech engine and a voice for the book's language are required.

To search the open book, reveal the reader controls and tap **Find in book**. Enter a word or phrase, then tap a snippet to see the highlighted match. Use the arrows to browse matches or **Results** to reopen the list with your query. During read-aloud, search controls the visible page while narration continues. **Close search** returns to the current spoken passage, including when narration is paused. When reading silently, closing search keeps the selected passage. Search works offline in EPUB, TXT, and PDFs with selectable text.

TXT books use the filename as the shelf title. Save text as UTF-8 or as UTF-16 with a byte-order mark. Long files are divided into sections for navigation.

Open **Voice** in the reader toolbar or beside **Speed** in **Playback controls** to browse and preview all installed offline voices from your active Android speech engine. Voices have numbered labels and show their language and region. Search by voice number or language. US English voices come first for English books. The list opens before background checks look for voices that produce identical sample audio. The top match for the book is marked **Recommended**. Bookreader remembers a manual choice for that book. Previewing pauses narration. Tap **Resume** to continue.

If Android has no compatible offline voice, tap **Speech settings** in the reader. In Android’s **Text-to-speech output** settings, choose a speech engine and use **Install voice data** to download a voice for the book’s language. Return to the reader and try **Read aloud** again.

Books open full screen. The floating playback menu appears in full screen while read-aloud is on, including when narration is paused. While reading silently, tap the page once to show the controls and again to hide them. Android Back also reveals hidden controls. The reader and playback controls overlay the book, so showing them or switching Read Aloud on or off preserves the page size and layout. While listening to a reflowable EPUB or TXT book, open **Appearance** in the bottom reader bar to change the font or font size. Narration keeps its place and follows the new page breaks.

While read-aloud is active, open **Sleep timer** from **Playback controls** or the reader toolbar. Choose **15 minutes**, **30 minutes**, or **60 minutes**. Choose **End of chapter** when the EPUB table of contents identifies the next chapter boundary. While a timed sleep timer is running, its live countdown appears in the floating **Playback controls** pill, the expanded playback menu, the reader toolbar, and the **Sleep timer** dialog. Open the timer again to change the selection or choose **Off**. The timer pauses narration with the screen off and saves the current word if the speech engine reports word positions. Engines that report only sentence progress resume from the saved sentence.

During read-aloud, Android’s media notification displays a live progress bar from your current book position to the estimated total book duration, paired with a subtitle showing progress percentage and speed-adjusted time remaining (for example, `34% · 6h 15m left`, or `34% · 4h 10m left · 1.5×` when playback speed is not 1×). The estimate updates immediately when you change speech speed and adapts smoothly to the active voice. Scanned PDFs without embedded text display reading percentage without a duration estimate.

Use **Appearance** in the library or reader to choose **System**, **Light**, or **Dark**. The mode applies to the shelf, controls, dialogs, and reflowable EPUB and TXT pages (when **Page tone** is **Match app**). Pick Pine, Teal, Indigo, Plum, Crimson, Walnut, Olive, or Slate for both **Primary color** and **Secondary color**. The primary color styles actions and selected options. The secondary color changes the read-aloud highlight and shelf details. The dialog previews both settings before you tap **Apply**.

In a reflowable EPUB or TXT book, open **Appearance** to customize page tone and typography with live previews before tapping **Apply**. Choose **Match app** (follows Light/Dark theme) or **Warm paper** (a sepia reading page) under **Page tone** without altering app chrome or accents. Choose **Default**, **Serif** (Noto Serif), **Book serif** (Crimson Text), **Sans serif** (Noto Sans), or **Hyperlegible** (Atkinson Hyperlegible) under **Font**; adjust **Line spacing** (**Auto**, `1.2×`, `1.5×`, or `1.8×`); and choose **Page margins** (**Narrow**, **Standard**, **Wide**, or **Extra**). Default font, Auto line spacing, and Standard margins preserve the book’s original styling. Bundled fonts work offline with Android’s glyph fallback for other characters. Typography and page-tone choices are saved across books and reading modes independently of font size and theme. [Font license](app/src/main/assets/reader-fonts/OFL.txt)

In the PDF reader, use **Invert page colors** to invert the page independently of the app theme. Bookreader remembers the switch across PDFs. Turn it off to restore the original colors for photos and diagrams. Fixed-layout EPUBs retain their original page colors.

Use **Appearance → Reading mode** to choose **Paged** or **Continuous scroll** in PDF, TXT, and EPUB. Swipe sideways to turn pages or vertically to scroll through the book. Bookreader saves each book’s reading position. PDF has its own mode setting, and TXT and EPUB share a mode setting.

Open **Bookmarks** in the reader toolbar and tap **Save this spot** to keep a place in the book. Tap a saved entry to reopen it or use **Remove** to delete it. PDF bookmarks save the page number. EPUB and TXT bookmarks return to the saved passage after changes to font size or reading mode.

Use **Continue reading** to reopen your most recently read book in **Imported**. Search either tab by title or author, or tap **Starred** in **Imported** to see only starred books. Tap the star beside a book to keep it at the top of the library. Tap it again to unstar it. **Sort** orders books within the starred and unstarred groups by **Last read** (the default), **Recently added**, **Title (A–Z)**, **Author (A–Z)**, or **Most read** (highest percentage first). Opening an EPUB or PDF moves it to the top of its group in **Last read**. Books without a recorded reading time follow in import order, newest first. Bookreader remembers your choice when you reopen the app.

The shelf shows embedded EPUB covers when available. For other books, it shows the opening EPUB page, the first PDF page, or the first lines of a TXT file. Bookreader generates and caches these previews on the device for new imports and books already on the shelf.

To remove books from the shelf, tap **Select** or long-press a book, then check the books you want to remove. Tap **Remove** and confirm. Bookreader keeps the original files, its private copies, and saved progress. Importing the same file again restores it to the shelf with its star setting.

For PDFs, read-aloud starts on the current page or the next page with readable text. When a page has no embedded text, Bookreader recognizes Latin-script text on the device. Recognized words support sentence taps and highlighting. Pages where no text is found are skipped. Page geometry helps order a typical two-column page with embedded text. Scan quality, tables, sidebars, and irregular layouts can affect recognition or reading order.

When a call rings, Bookreader pauses at the current passage. If you were listening, it restarts that passage after the call ends. A book you paused stays paused.

Opening another book during a listening session pauses narration and switches Android's media controls to the book you opened. Press **Play** to use that book's listening bookmark, or its reading position if this is your first time listening to it. Returning to the library keeps the current book playing.

## Build and test

Bookreader supports Android 7.0 (API 24) and later. Use JDK 17 and Android SDK 36. Run `./gradlew :app:assembleDebug` to build the debug APK at `app/build/outputs/apk/debug/app-debug.apk`.

Run `./gradlew :app:lintDebug` for static analysis. Run `./gradlew :app:connectedDebugAndroidTest` with an unlocked device or emulator and an installed English voice for the playback test. GitHub Actions runs the full suite on Android 15 (API 35) and the PDF speech and call interruption tests on Android 8.0 (API 26). Both emulators use eSpeak NG. The Android workflow also publishes the APK as the `bookreader-debug` artifact.

## Feature tracker

- [x] **Offline library.** The system picker imports a private copy, validates the file, and stores metadata in Room. Tests cover duplicate and invalid imports, opening a scan after deleting the source, and importing a non-seekable provider stream without a display name.
- [x] **EPUB reader.** Supports chapter navigation, nested contents, and fixed-layout rendering. Reflowable books support 75–200% font size and system, light, and dark display modes. Tests cover EPUB 2 chapter anchors and fixed-layout EPUB 3.
- [x] **PDF reader.** Supports text-based and scanned PDFs, page jumps, pinch zoom, and swipe scrolling.
- [x] **Reading progress.** The shelf shows progress per book. Emulator tests cover PDF page restoration and retaining an EPUB passage after increasing the font size, closing the reader, and reopening the book.
- [x] **EPUB read-aloud.** A foreground Media3 session supports screen-off narration, speed changes, pause, play, stop, and a separate listening position.
- [x] **Switching books during narration.** An on-device test pauses “Harbour walks,” opens “River survey” on page one, and uses the same Android media controller to resume the PDF on its saved listening page three. Back in the EPUB, the **Read aloud** switch uses the EPUB's own bookmark.
- [x] **Android 15 phone checks.** All 15 tests passed on an OPPO CPH2423 with the installed Google speech engine. A separate screen-off check confirmed saved passages advanced before and after system pause/play commands. Speech was audible. The audio-focus test also verified that narration paused when a second media client took focus and resumed on Play.
- [x] **Lock-screen controls.** With lock-screen media controls enabled on the OPPO, the tester paused and resumed audible EPUB narration from the “Harbour walks” media card while the phone stayed locked. The phone's original setting was restored after the test.
- [x] **Incoming calls.** On the OPPO, background EPUB narration held the same passage while a real call rang and while it was connected. After hangup, playback resumed automatically and the listening position advanced again. Automated tests also cover a paused book, a stop during a call, and a request to play during a call.
- [x] **Cloud-backed import.** A PDF selected through Google Drive in the system picker opened on the OPPO. Its app-private copy matched the import digest. With no active network, Bookreader restarted and opened the same PDF from the shelf. The original network settings were restored.
- [x] **PDF read-aloud.** Extracts one page at a time on-device, uses the EPUB background playback controls, and saves a listening position separately from the visual page. Tests cover single-column text, two-column reading order, skipped illustrations, an image-only document, and resuming playback from the shelf.

### Next features for the Play Store launch

1. [x] **Find in book.** Search EPUB, TXT, and PDFs with selectable text. Tap a result snippet to jump to the match. Revisit search in scanned PDFs after measuring OCR performance on large files.
2. [x] **Saved bookmarks.** Save and reopen multiple places in a book. Keep EPUB and TXT bookmarks anchored to the same passage after font-size or layout changes. Save PDF bookmarks by page.
3. [x] **Read-aloud sleep timer.** Offer 15, 30, and 60 minutes, plus an end-of-chapter option where chapter boundaries are available. Pause playback with the screen off and save the listening position.
4. [x] **Sample book and voice setup.** The empty shelf opens a bundled fable for offline reading and listening. The reader explains how to install a compatible offline voice and links to Android’s speech settings.

After these features, review first-time import, search, listening, and resume. Check TalkBack, large files, and screen-off playback performance before preparing the Play Store release.

Candidates for later updates include highlights and notes, more typography controls, collections, backup and restore, and additional formats.

### Next usability features

Prioritized to improve everyday reading and listening without disrupting existing layouts, themes, or controls:

1. [x] **Custom read-aloud speed (0.5×–5×).** Keep the familiar one-tap `0.5×`–`2×` presets in the speed menu, and add a **Custom…** dial with a `0.5×`–`5×` slider, `±0.05×` fine steps, and quick chips (`2.5×`, `3×`, `4×`, `5×`). Works across the toolbar, floating playback dock, voice previews, and media notification duration estimates.
2. [x] **Additional offline reading fonts & typography controls.** Bundle extra high-legibility offline fonts (**Atkinson Hyperlegible** and **Crimson Text** classic book serif, alongside Noto Serif and Noto Sans with live typeface previews) and add **Line spacing** (`Auto`, `1.2×`, `1.5×`, `1.8×`) and **Page margins** (`Narrow`, `Standard`, `Wide`, `Extra`) controls in **Appearance** across paged and continuous reading modes while keeping existing defaults unchanged.
3. [x] **Reader page tone (Sepia / Warm paper) & extra accents.** Add an independent **Page tone** option (*Match app* default, *Warm paper / Sepia*) for reflowable EPUB and TXT pages so sepia reading never alters or clashes with the 50 WCAG-AA verified Light/Dark accent combinations, plus additional verified accent palettes.
4. [ ] **Sleep timer fade-out & smart resume.** Gently fade volume over the final seconds of a timed sleep timer, and optionally rewind one sentence when resuming after a long pause or phone call.
5. [ ] **Interactive progress scrubber & jump history.** Add a draggable progress bar in the reader footer with live estimated time remaining and a one-tap return pill after jumping via Chapters, Search, or links.
6. [ ] **Highlights & notes (with offline export).** Highlight passages in EPUB/TXT and save notes alongside bookmarks, with offline export to Markdown or plain text.
7. [ ] **Collections / shelves & book metadata editing.** Group books into custom shelves, filter by reading status (*Unread*, *Reading*, *Finished*), and edit titles or authors for imported PDFs and TXTs.
8. [ ] **Offline library backup & restore.** Export and import a single `.zip` backup of library metadata, progress, bookmarks, notes, and preferences via Android’s file picker while staying 100% offline.

### Completed reader and library features

The sleep timer passed ten checks on an Android 15 emulator with eSpeak and six checks on an OPPO CPH2423 running Android 15 with Google speech services. The checks covered timer replacement and cancellation, the cutoff before the next chapter, and holding the saved position with the screen off. Playback resumed from the saved sentence on the emulator and the saved word on the OPPO, including after restarting narration. Tests shortened the countdowns and checked the three production durations separately. The OPPO APK was installed over the existing app with `adb install -r`.

Items are ordered from quickest to longest by estimated implementation effort.

1. [x] **PDF dark mode.** Use **Invert page colors** in the PDF reader's **Appearance** dialog to invert pages independently of the app theme or restore their original colors.
2. [x] **Open PDF and EPUB files from Android file managers.** Choose Bookreader in **Open with** to import a book or resume its existing shelf entry. Both formats opened from the Files app on an Android 15 emulator. All five import tests passed on the emulator and on an OPPO CPH2423 running Android 15, including reopening a PDF at its saved page.
3. [x] **Import multiple books.** Select several EPUB, PDF, or TXT files in the system picker. Single imports open the reader. Batches stay on the shelf, add the valid books, and report any files that failed. On an OPPO CPH2423 running Android 15, a batch added a valid PDF and TXT and reported the damaged EPUB by filename.
4. [x] **Offer recommended read-aloud voices.** The **Voice** control offers a searchable catalog of installed offline voices, short previews, and a manual choice saved per book. English books prioritize US English, and the list appears before duplicate checks run.
5. [x] **Show book covers on the shelf.** Use the embedded cover when available. Fall back to the opening EPUB page, the first PDF page, or a thumbnail of the opening TXT lines. Cache thumbnails for new imports and books already on the shelf.
6. [x] **Reading modes.** PDF, TXT, and both reflowable and fixed-layout EPUBs support paged reading and continuous scrolling.

### Completed feature pass

1. [x] **Library removal and multi-select.** Remove one or more books from the shelf and preserve the files and saved positions. All seven library and reader checks passed on an Android 15 emulator and a physical OPPO CPH2423 running Android 15. They cover bulk removal, file preservation, re-import with saved progress, migration, and EPUB/PDF imports and reading.
2. [x] **App logo.** The adaptive launcher icon shows an open book with a gold page on a pine-green background and includes a monochrome layer for themed icons. The original green icon and library launch were verified on the OPPO CPH2423.
3. [x] **Stars and sorting.** Star books to keep them at the top of the shelf. The library defaults to **Last read** within each group and remembers any other sort you choose.
4. [x] **One-tap full screen.** Enter and leave immersive reading in EPUB and PDF.
5. [x] **App-wide appearance.** Choose System default, Light, or Dark from the library or reader. Primary colors include Sepia and apply to in-app accents.
6. [x] **Plain-text books (TXT).** Import UTF-8 and BOM-marked UTF-16 books. On the OPPO CPH2423 running Android 15, a multilingual TXT file opened through the system picker and reopened at the saved section after the source was deleted.
7. [x] **Tap a sentence to listen.** With read-aloud enabled, tap printed text to redirect narration to the beginning of its sentence. The reader highlights the current passage and follows it across pages.
8. [x] **UI polish.** Illustrated library, one-tap reading resume, shelf search and filters, theme previews, and updated reader controls.
9. [x] **OCR for scanned PDFs.** Recognize Latin-script text offline for read-aloud, sentence taps, and highlights.

## Implementation checkpoint

Independent **Page tone** (**Match app** or **Warm paper** sepia reading page) for reflowable EPUB and TXT books, three extra WCAG-AA verified accent palettes (**Teal**, **Crimson**, and **Olive**, expanding to 128 Light/Dark primary–secondary combinations), and version `0.1.4` (`versionCode = 5`) passed `lintDebug` with zero errors and 22 instrumentation checks on a physical OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r`, preserving the original install timestamp and library). Checks covered WCAG AA contrast across all 128 Light/Dark accent combinations and Sepia read-aloud highlights, live switching and persistence of **Warm paper** in paged and continuous modes independently of dark/light chrome, keeping fixed-layout EPUBs and PDFs unaffected, preserving read-aloud highlights and sleep timers during page-tone changes, extra accent selection from the library, reading fonts, appearance/theme regressions, bookmarks, and in-book search.

Additional offline reading fonts (**Crimson Text** book serif and **Atkinson Hyperlegible**), **Line spacing** (`Auto`, `1.2×`, `1.5×`, `1.8×`), **Page margins** (`Narrow`, `Standard`, `Wide`, `Extra`), live typography previews in **Appearance**, and version `0.1.3` (`versionCode = 4`) passed `lintDebug` with zero errors and 14 instrumentation checks on both an Android 15 emulator (eSpeak NG) and a physical OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r`, preserving the original install timestamp and library). Checks covered loading and persisting Crimson Text and Atkinson Hyperlegible in paged and continuous modes, applying and persisting line-spacing ratios and narrow/extra page margins with default restoration, preserving publisher styling, spoken-word highlights, sleep timers, bookmarks across fonts and modes, in-book search, and WCAG AA contrast across all 50 light/dark accent pairs.

Centered read-aloud tracking (including landscape mode), the 7-second manual-browse idle timeout, search-mode isolation with immediate centered return on exit, the compact landscape-safe speed menu (`Custom…` fully on-screen in toolbar and floating playback controls), and Android 7.0 (`minSdk = 24`) compatibility passed `lintDebug` with zero errors and 20 instrumentation checks on a physical OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r`, preserving the original install timestamp and library). Checks covered landscape PDF and EPUB continuous centering, browse-idle deferral and recovery across PDF, EPUB continuous, and EPUB paged modes, zero TTS jumps during in-book search, immediate centered return on closing search, landscape speed menu and custom-speed dialog visibility, sentence taps, mid-sentence page boundaries, and font reflow.

Custom read-aloud speed (`0.5×`–`5×` in `0.05×` steps) and live Media3 speed synchronization passed `lintDebug` with zero errors, 6 instrumentation checks on an Android 15 emulator (eSpeak NG), and 9 instrumentation checks on a physical OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r`, preserving the original install timestamp and library). Checks covered clamping, `0.05×` stepping, notification speed formatting, setting custom speeds (`4.05×` and `5×`) from both the reader toolbar and floating playback dock, immediate Media3 `playbackParameters` updates, restoring `0.5×`–`2×` presets, book completion time estimates, background playback, WCAG AA contrast across all 50 accent pairs, and sleep timer stability.

The in-app sleep timer countdown and book completion time estimate in Android’s media notification passed `lintDebug` with zero errors plus 16 instrumentation checks on both an Android 15 emulator (eSpeak NG) and a physical OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r` to preserve existing app state). Checks covered live countdown updates across the floating playback pill, playback menu, reader toolbar, and sleep timer dialog; timed screen-off pause/resume and chapter cutoffs; EPUB and text-based PDF completion time estimates, pause stability, and 2× speed rescaling; scanned PDF percentage fallback; WCAG AA contrast across all 50 light/dark accent pairs; reading font regressions; notification icon stability; and call-aware playback.

The refreshed reader controls, grouped **Appearance** modal, horizontal floating playback dock, and obsidian/alabaster library UI passed 28 instrumentation checks on an OPPO CPH2423 running Android 15 with Google’s speech engine (installed via `adb install -r` to preserve the original install state), plus `lintDebug` with zero errors. Checks covered WCAG AA contrast across all 50 light/dark accent pairs, shelf covers and selection layout stability, library sorting and removal, bookmarks, in-book search, reading fonts in paged and continuous modes, the sample book and voice setup, PDF/EPUB smoke checks, and background read-aloud playback controls.

Reading fonts passed 23 instrumentation checks on an OPPO CPH2423 running Android 15 with Google’s speech engine, using `adb install -r` to preserve the original install timestamp. Both font tests verified offline Noto Serif and Noto Sans rendering, publisher-default restoration, search highlighting, and keeping the spoken word highlight and sleep timer across font changes in paged and continuous modes. Twenty-one regressions covered bookmarks across font sizes, reading fonts, and modes, in-book search, theme contrast, fixed-layout EPUBs, PDF page inversion, narration reflow across font-size changes, and the sample book and voice setup.

The sample and voice setup passed 12 instrumentation checks on an offline Android 15 emulator. Three checks covered opening and narrating the sample from an empty shelf with eSpeak NG, opening speech settings with speech engines disabled, and opening speech settings when the installed engine had no voice for the book’s language. Nine regressions covered shelf migration, voice selection and preview, EPUB and PDF background playback, and the chapter sleep timer.

The same debug APK passed 11 instrumentation checks on an OPPO CPH2423 running Android 15 with Google’s speech engine. The APK was installed with `adb install -r` and the original install timestamp was preserved. On the existing library, the sample narrated and saved its reading position without changing the shelf rows. An incompatible voice opened Android’s speech settings and the book was still readable on return. Nine regressions covered voice ranking and synthesis, call interruption, library migration, and changing and cancelling the sleep timer.

On an OPPO CPH2423 running Android 15, all three bookmark tests and five search regression tests passed. The bookmark tests covered returning to the same EPUB and TXT passage after font-size and reading-mode changes, and saving, opening, and removing PDF page bookmarks. The database upgrade preserved the existing library.

All three in-book search tests passed on an OPPO CPH2423 running Android 15 and on an Android 15 emulator with networking disabled. They covered jumping to an EPUB passage in paged and continuous modes, case-insensitive TXT search across sections, and searching selectable PDF text while skipping an image-only scan.

On the physical OPPO CPH2423 running Android 15 with Google's speech engine, three instrumentation tests passed. They verified that floating **Stop** ends narration and leaves full screen, the notification's **Close app** action stops background playback and removes Bookreader from Recents, and narration follows the updated page boundary after a font-size change.

All 13 reading-mode tests passed on a physical OPPO CPH2423 running Android 15 with Google's speech engine. They covered switching between paged and continuous reading in reflowable EPUB, fixed-layout EPUB, TXT, and PDF, restoring the current passage or page, chapter and page jumps, internal links, and read-aloud taps and highlights.

On the physical OPPO CPH2423 running Android 15, both sentence controls moved the narration while it stayed paused. The floating button followed the drag, kept its position after reopening the reader, and opened the playback tray on tap. The Android media notification also published both sentence actions.

All 10 shelf and TXT checks passed on the physical OPPO CPH2423 running Android 15. They verified embedded EPUB covers, opening-page previews for EPUB and PDF, opening-line previews for TXT, and consistent row heights in Select mode in both shelf tabs. They also covered removal, sorting, search, and TXT decoding.

All eight PDF speech tests passed on the OPPO CPH2423 running Android 15 with Google's speech engine. The OCR tests verified recognized text and word positions, starting narration on the visible scan, and continuing to the next scanned page after closing the reader. Both OCR tests also passed on an Android 15 emulator with networking disabled.

On the physical OPPO CPH2423 running Android 15, tapping inside the second sentence of an EPUB, TXT, or text-based PDF started speech at that sentence. At 75% and 175% EPUB font size, the page stayed still between visible sentences and turned when the spoken word reached the next page, including mid-sentence. With the reader closed and the screen off, PDF narration skipped an illustration-only page and continued reading the next page.

All 26 instrumentation tests passed on the physical OPPO CPH2423 running Android 15 with TXT support installed. The three TXT checks covered picker import and offline reopening at the saved section, decoding UTF-16 in both byte orders, and rejecting blank, binary, or malformed text.

All eight library and reader checks for **Last read** passed on the physical OPPO CPH2423 running Android 15. Opening an EPUB and then a PDF moved each book to the top of its star group, and the order survived relaunch. The checks also covered all five sort options, migration, removal and re-import, and restoring reading positions.

The build with per-book media controls passed all 15 instrumentation tests on Android 15 and all seven selected tests on Android 8.0, including switching between an EPUB and a PDF. [Emulator results and debug APK](https://github.com/Sigmoid1723/Bookreader/actions/runs/44920841632)

On the OPPO CPH2423 running Android 15, all three PDF narration tests passed with Google speech services. The tester heard the “River survey” sample. A Google Drive PDF reopened offline, and a real incoming call paused and resumed background EPUB narration at the same passage.

To repeat the phone checks, enable USB debugging and authorize the computer. The instrumentation suite uses sample books and an English TTS voice. For screen-off playback, start a sample EPUB, return to the shelf, turn off the display, then pause and play using system media controls. Reopen the book during narration to check that it displays and highlights the current passage.

## References

- [ReadEra](https://readera.org/)
- [Readium Kotlin toolkit](https://github.com/readium/kotlin-toolkit)
- [Readium background playback guide](https://readium.org/kotlin-toolkit/latest/guides/navigator/media-navigator/)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
