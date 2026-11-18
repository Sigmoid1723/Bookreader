# Bookreader

An Android app for reading local EPUB and PDF files, with background read-aloud. ReadEra is a reference for the reading workflow. Bookreader will have its own interface.

## Run the Android app

Bookreader runs on Android 8.0 (API 26) and later. Open the project in Android Studio with JDK 17 and Android SDK 36, or run `./gradlew :app:assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Tap **Import book**, select a DRM-free EPUB or PDF in the system picker, and use **Library** to return to the shelf. Bookreader keeps a private offline copy. In a PDF, tap the page counter to jump to a page.

## Feature tracker

Check a milestone when its acceptance checks pass. Record the latest verification and the next unfinished check here before ending an implementation session.

- [x] **Foundation and CI** — Kotlin, Compose, Readium 3.1.2, and the Gradle wrapper are in place. Both debug APKs build locally and in GitHub Actions. Three instrumentation tests passed on an API 35 emulator, including EPUB text rendering and PDF page restoration. [Verified run and APK](https://github.com/Sigmoid1723/Bookreader/actions/runs/44338030677)
- [ ] **Local library** — The system file picker opens EPUB and PDF. Import validates the document, copies it to app storage, and records its metadata in Room. Emulator tests verified duplicate imports reuse the existing entry and an unreadable file leaves the shelf unchanged. The system picker still needs an end-to-end device check.
- [ ] **EPUB reader** — The Readium navigator displays EPUB content and supports page turns. Chapter selection, font size, themes, and tests with EPUB 2 and fixed-layout books are next.
- [ ] **PDF reader** — Readium’s PDFium adapter parses metadata. AndroidPdfViewer renders the file and provides scrolling, pinch zoom, page navigation, and a page counter. Verify scanned documents and gestures on a device.
- [ ] **Reading progress** — Room stores the EPUB locator or PDF page, and the shelf shows reading progress. Verify EPUB resume after reflow when font controls are available.
- [ ] **Background EPUB read-aloud** — Planned. Start with the installed Android speech engine, Readium TTS, and a Media3 session. Add play/pause, speed, listening-position resume, and lock-screen controls. Test screen-off playback and audio interruptions on a physical device.
- [ ] **Text-based PDF read-aloud** — Planned. Check extraction and reading order on ordinary and multi-column PDFs before enabling speech. For scanned pages, explain that speech requires a text layer. OCR is deferred.
- [ ] **Release verification** — A signed debug APK builds locally. Run the import, render, resume, and playback checks on an emulator and a physical device before release.

Keep extra formats in the backlog. Consider TXT if it can reuse import, location, and speech with minimal work.

## Implementation checkpoint

Implementation commits `d4218bf` and `4e6bd29` contain the first reader build and smoke tests. Run `./gradlew :app:connectedDebugAndroidTest` with a connected emulator to repeat the smoke tests.

Next, verify the system picker with local and cloud-backed files, then add EPUB chapter navigation and reading preferences. The next audio milestone is background EPUB speech and lock-screen playback controls.

## References

- [ReadEra](https://readera.org/)
- [Readium Kotlin toolkit](https://github.com/readium/kotlin-toolkit)
- [Readium background playback guide](https://readium.org/kotlin-toolkit/latest/guides/navigator/media-navigator/)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
