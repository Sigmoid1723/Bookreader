# Bookreader

Bookreader is an Android app for reading DRM-free EPUB and PDF books offline. Read-aloud for EPUB and text-based PDF uses the Android speech engine and continues after you leave the reader.

## Read a book

1. Tap **Import book** and pick an EPUB or PDF. Bookreader keeps a private copy. Opening the same file again returns you to its shelf entry.
2. For EPUB, use **Chapters** to jump to a section. In a reflowable book, use **Appearance** to change the font size or theme. For PDF, pinch to zoom, swipe to scroll, or tap the page counter to jump.
3. Return to **Library** to see your reading progress. Reopening a book restores its EPUB passage or PDF page.
4. To listen to an EPUB or PDF, open **Read aloud** and choose **Read from this page**. Playback speed ranges from 0.5× to 2×. Use Android's media controls to pause or play while using another app. **Resume listening** starts at the saved passage, independently of your reading position. An installed Android speech engine and a voice for the book's language are required.

For PDFs, narration starts on the current page and skips pages without extractable text. A scan needs a text layer from OCR before Bookreader can speak it. Page geometry helps order a typical two-column page. Tables, sidebars, and irregular layouts can still read out of sequence.

## Build and test

Bookreader supports Android 8.0 (API 26) and later. Use JDK 17 and Android SDK 36. Run `./gradlew :app:assembleDebug` to build the debug APK at `app/build/outputs/apk/debug/app-debug.apk`.

Run `./gradlew :app:lintDebug` for static analysis. Run `./gradlew :app:connectedDebugAndroidTest` with an unlocked device or emulator and an installed English voice for the playback test. GitHub Actions runs the full suite on Android 15 (API 35) and the PDF speech tests on Android 8.0 (API 26). Both emulators use eSpeak NG. The Android workflow also publishes the APK as the `bookreader-debug` artifact.

## Feature tracker

- [x] **Offline library.** The system picker imports a private copy, validates the file, and stores metadata in Room. Tests cover duplicate and invalid imports, opening a scan after deleting the source, and importing a non-seekable provider stream without a display name.
- [x] **EPUB reader.** Supports chapter navigation, nested contents, and fixed-layout rendering. Reflowable books support 75–200% font size and light, dark, and sepia themes. Tests cover EPUB 2 chapter anchors and fixed-layout EPUB 3.
- [x] **PDF reader.** Supports text-based and scanned PDFs, page jumps, pinch zoom, and swipe scrolling.
- [x] **Reading progress.** The shelf shows progress per book. Emulator tests cover PDF page restoration and retaining an EPUB passage after increasing the font size, closing the reader, and reopening the book.
- [x] **EPUB read-aloud.** A foreground Media3 session supports screen-off narration, speed changes, pause, play, stop, and a separate listening position.
- [x] **Android 15 phone checks.** On an OPPO CPH2423, all eight tests passed with the installed Google speech engine. A separate screen-off check confirmed saved passages advanced before and after system pause/play commands. Speech was audible. The audio-focus test also verified that narration paused when a second media client took focus and resumed on Play.
- [x] **Lock-screen controls.** With lock-screen media controls enabled on the OPPO, the tester paused and resumed audible EPUB narration from the “Harbour walks” media card while the phone stayed locked. The phone's original setting was restored after the test.
- [ ] **Incoming calls.** Verify how narration behaves during and after a real incoming call. The automated audio-focus test covers another media client taking focus.
- [ ] **Cloud-backed import.** The provider-stream test passed. Import from a live cloud provider through the system picker and reopen the book offline.
- [x] **PDF read-aloud.** Extracts one page at a time on-device, uses the EPUB background playback controls, and saves a listening position separately from the visual page. Tests cover single-column text, two-column reading order, skipped illustrations, an image-only document, and resuming playback from the shelf. OCR and extra formats, including TXT, remain in the backlog.

## Implementation checkpoint

The PDF read-aloud build passed all 11 instrumentation tests on Android 15 and all three PDF narration tests on Android 8.0. The new tests use the Android speech engine and a PDF whose left and right text blocks alternate in the file. The debug APK builds with JDK 17 and passes signature verification. [Emulator results and debug APK](https://github.com/Sigmoid1723/Bookreader/actions/runs/44660040443)

The next phone checks are a live cloud import followed by an offline reopen, and narration during an incoming call. PDF narration is also ready for a physical listening check.

To repeat the phone checks, enable USB debugging and authorize the computer. The instrumentation suite uses sample books and an English TTS voice. For screen-off playback, start a sample EPUB, return to the shelf, turn off the display, then pause and play using system media controls. Reopen the book to check its reading and listening positions separately.

## References

- [ReadEra](https://readera.org/)
- [Readium Kotlin toolkit](https://github.com/readium/kotlin-toolkit)
- [Readium background playback guide](https://readium.org/kotlin-toolkit/latest/guides/navigator/media-navigator/)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
