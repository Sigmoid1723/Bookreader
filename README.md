# Bookreader

Bookreader is an Android app for reading DRM-free EPUB and PDF books offline. EPUB read-aloud uses the Android speech engine and continues after you leave the reader.

## Read a book

1. Tap **Import book** and pick an EPUB or PDF. Bookreader keeps a private copy. Opening the same file again returns you to its shelf entry.
2. For EPUB, use **Chapters** to jump to a section. In a reflowable book, use **Appearance** to change the font size or theme. For PDF, pinch to zoom, swipe to scroll, or tap the page counter to jump.
3. Return to **Library** to see your reading progress. Reopening a book restores its EPUB passage or PDF page.
4. To listen to an EPUB, open **Read aloud** and choose **Read from this page**. Playback speed ranges from 0.5× to 2×. Use Android's media controls to pause or play while using another app. **Resume listening** starts at the saved passage, independently of your reading position. An installed Android speech engine and a voice for the book's language are required.

## Build and test

Bookreader supports Android 8.0 (API 26) and later. Use JDK 17 and Android SDK 36. Run `./gradlew :app:assembleDebug` to build the debug APK at `app/build/outputs/apk/debug/app-debug.apk`.

Run `./gradlew :app:lintDebug` for static analysis. Run `./gradlew :app:connectedDebugAndroidTest` with an unlocked device or emulator and an installed English voice for the playback test. On GitHub Actions, the API 35 emulator uses eSpeak NG. The Android workflow also publishes the APK as the `bookreader-debug` artifact.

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
- [ ] **PDF read-aloud.** Check text extraction and reading order on single-column and multi-column PDFs across supported Android versions. Image-only scans would require OCR. Extra formats, including TXT, remain in the backlog.

## Implementation checkpoint

All eight instrumentation tests passed on the Android 15 emulator and again on the OPPO with previously imported books on its shelf. The debug APK builds with JDK 17 and passes APK signature verification. [Emulator run and debug APK](https://github.com/Sigmoid1723/Bookreader/actions/runs/44445615507)

When work resumes, start with text extraction and reading order for PDF read-aloud. A live cloud import and an incoming-call check are the remaining phone checks.

To repeat the phone checks, enable USB debugging and authorize the computer. The instrumentation suite uses sample books and an English TTS voice. For screen-off playback, start a sample EPUB, return to the shelf, turn off the display, then pause and play using system media controls. Reopen the book to check its reading and listening positions separately.

## References

- [ReadEra](https://readera.org/)
- [Readium Kotlin toolkit](https://github.com/readium/kotlin-toolkit)
- [Readium background playback guide](https://readium.org/kotlin-toolkit/latest/guides/navigator/media-navigator/)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
