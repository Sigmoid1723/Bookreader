# Bookreader

An Android app for reading local EPUB and PDF files, with background read-aloud. ReadEra is a reference for the reading workflow. Bookreader will have its own interface.

## MVP roadmap

All features are **Planned**. Check a feature off once its acceptance check passes. During implementation, add the issue or commit, verification result, and next unfinished step to the relevant item so work can resume across usage limits.

- [ ] **Foundation and CI** — Create the Kotlin and Jetpack Compose project, pin the Gradle toolchain, and build a debug APK in GitHub Actions. Prototype Readium with one DRM-free EPUB and one PDF before committing to the reader integration.
- [ ] **Local library** — Import EPUB and PDF through Android’s system file picker. List imported books offline and handle duplicate imports and unreadable files. Use Room for book metadata and saved positions.
- [ ] **EPUB reader** — Open EPUB 2 and 3, navigate chapters through the table of contents, and support font size and theme controls for reflowable books. Check fixed-layout rendering with a sample.
- [ ] **PDF reader** — Scroll, zoom, jump to a page, and show the current page and page count. Verify both text-based and scanned PDFs open.
- [ ] **Reading progress** — Save a Readium locator for EPUB and a page position for PDF. Show progress in the library and restore the position after reopening the app. Verify that an EPUB still resumes at the same passage after a font-size change.
- [ ] **Background EPUB read-aloud** — Use Readium TTS with Android’s speech engine and a Media3 media session. Provide play/pause, speech speed, and media notification controls. Save the listening position. Verify screen-off playback, lock-screen controls, and recovery after an audio interruption on a physical device.
- [ ] **Text-based PDF read-aloud feasibility** — Test extraction and reading order on representative PDFs, including multi-column documents. If the output is usable, connect it to background playback. Show a clear unavailable state for scanned PDFs. OCR is deferred.
- [ ] **Release verification** — Build an installable APK and run the import, render, resume, and background playback checks on an emulator and a physical device.

Keep the first release focused on DRM-free EPUB and PDF. Consider TXT as the first extra format if it can reuse the import, location, and speech flows with minimal work. Other formats stay in the backlog.

## Next session

Start with the foundation milestone and a small EPUB/PDF smoke test. Confirm Android SDK compatibility and the Readium PDF adapter before building the library and full readers.

## References

- [ReadEra](https://readera.org/)
- [Readium Kotlin toolkit](https://github.com/readium/kotlin-toolkit)
- [Readium background playback guide](https://readium.org/kotlin-toolkit/latest/guides/navigator/media-navigator/)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
