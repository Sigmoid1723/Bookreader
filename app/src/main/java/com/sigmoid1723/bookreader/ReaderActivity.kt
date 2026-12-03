package com.sigmoid1723.bookreader

import android.os.Bundle
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import android.graphics.Paint
import androidx.lifecycle.repeatOnLifecycle
import org.readium.r2.navigator.Decoration
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.core.view.isVisible
import androidx.core.view.descendants
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commitNow
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import com.github.barteksc.pdfviewer.link.DefaultLinkHandler
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.Url
import kotlin.math.roundToInt

@OptIn(ExperimentalReadiumApi::class)
class ReaderActivity : FragmentActivity() {
    private enum class VoiceDialogSource { TOOLBAR, PLAYBACK }

    companion object {
        const val BOOK_ID = "book_id"
        private const val FULL_SCREEN = "full_screen"
        private const val SWITCHING_READING_MODE = "switching_reading_mode"
        private const val PLAYBACK_X = "floating_playback_x"
        private const val PLAYBACK_Y = "floating_playback_y"
    }

    private val library get() = (application as BookreaderApp).library
    private var book: Book? = null
    private var publication: Publication? = null
    private val speechScript by lazy { resources.openRawResource(R.raw.speech_page).bufferedReader().use { it.readText() } }
    private var positionJob: Job? = null
    private var epub: EpubNavigatorFragment? = null
    private var fixedScroll: FixedEpubScrollView? = null
    private var pdf: PdfReadingView? = null
    private var tapJob: Job? = null
    private var pdfLayout: Pair<Int, PdfPageText>? = null
    private var listening by mutableStateOf(false)
    private var decorated: Locator? = null
    private var speechPageSession = 0L
    private var highlightedPage = 0
    private var highlight = emptyList<RectF>()
    private val highlightPaint = Paint()
    private lateinit var root: FrameLayout
    private lateinit var header: ComposeView
    private lateinit var footer: ComposeView
    private lateinit var playbackControls: PlaybackOverlay
    private var playbackPosition = Offset(1f, 1f)
    private var playbackInsets = Insets.NONE
    private lateinit var container: FrameLayout
    private lateinit var fullScreenBack: OnBackPressedCallback
    private var title by mutableStateOf("Opening book…")
    private var readingProgress by mutableStateOf<Double?>(null)
    private var readingLocation by mutableStateOf<Locator?>(null)
    private var error by mutableStateOf<String?>(null)
    private var page by mutableIntStateOf(1)
    private var pages by mutableIntStateOf(0)
    private var ready by mutableStateOf(false)
    private var fullScreen = true
    private var switchingReadingMode = false
    private var skipInitialSpeechAlignment = false
    private var speechSpeed by mutableFloatStateOf(1f)
    private var voiceDialogSource by mutableStateOf<VoiceDialogSource?>(null)
    private var appearance by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        // Navigator fragments require an open publication. Rebuild them from the saved book and locator.
        super.onCreate(null)
        enableEdgeToEdge()
        root = FrameLayout(this)
        container = ReadingSurface()
        root.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val speechSettings = ReadAloudService.settings(this)
        speechSpeed = speechSettings.getFloat("speed", 1f)
        playbackPosition = Offset(speechSettings.getFloat(PLAYBACK_X, 1f), speechSettings.getFloat(PLAYBACK_Y, 1f))
        header = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { Header() } }
        }
        footer = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { ReadingFooter() } }
        }
        playbackControls = PlaybackOverlay().apply {
            isVisible = false
            addView(ComposeView(this@ReaderActivity).apply {
                setContent {
                    BookreaderTheme(appearance) {
                        if (ready && listening) book?.let { PlaybackControls(it) }
                    }
                }
            }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        root.addView(header, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        root.addView(playbackControls, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(footer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePlaybackButton() }
        playbackControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePlaybackButton() }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.captionBar()
            )
            container.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            header.setPadding(bars.left, bars.top, bars.right, 0)
            playbackInsets = bars
            placePlaybackButton()
            footer.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
        fullScreenBack = onBackPressedDispatcher.addCallback(this, enabled = true) { updateFullScreen(false) }
        setContentView(root)
        applyAppearance(Appearance.load(this))
        skipInitialSpeechAlignment = savedInstanceState?.getBoolean(SWITCHING_READING_MODE) == true
        updateFullScreen(savedInstanceState?.getBoolean(FULL_SCREEN, true) ?: true)

        lifecycleScope.launch {
            var opening: Publication? = null
            try {
                val selected = intent.getStringExtra(BOOK_ID)?.let { library.books.find(it) }
                    ?: throw IllegalStateException("This book is unavailable.")
                book = selected
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) ReadAloudService.selectBook(this@ReaderActivity, selected)
                title = selected.title
                if (selected.format != "PDF") {
                    withContext(Dispatchers.IO) { opening = library.open(selected) }
                    publication = opening
                    opening = null
                }
                attachReader()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Could not open this book. Return to the library and import it again."
                if (fullScreen) updateFullScreen(false)
            } finally {
                opening?.close()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(FULL_SCREEN, fullScreen)
        outState.putBoolean(SWITCHING_READING_MODE, switchingReadingMode)
    }

    private fun onPageTap() {
        if (ready && error == null) updateFullScreen(!fullScreen)
    }

    private fun updateFullScreen(enabled: Boolean) {
        fullScreen = enabled
        updateReaderBackground()
        if (!enabled && !header.isVisible && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            for (bar in listOf(header, footer)) {
                bar.alpha = 0f
                bar.animate().alpha(1f).setDuration(160).start()
            }
        }
        header.isVisible = !enabled
        footer.isVisible = !enabled
        playbackControls.isVisible = enabled && ready && listening
        fullScreenBack.isEnabled = enabled
        val controller = WindowCompat.getInsetsController(window, root)
        if (enabled) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun handleTap(target: suspend () -> Locator?) {
        tapJob?.cancel()
        if (!listening) { onPageTap(); return }
        val selected = book ?: return
        tapJob = lifecycleScope.launch {
            val locator = target()
            if (listening && locator != null) ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.START, locator)
            else onPageTap()
        }
    }

    private suspend fun pdfText(selected: Book, page: Int): PdfPageText? {
        pdfLayout?.takeIf { it.first == page }?.let { return it.second }
        val extracted = withContext(Dispatchers.IO) {
            try { PdfSpeech.layout(this@ReaderActivity, library.file(selected), page) }
            catch (_: java.io.IOException) { null }
        } ?: return null
        pdfLayout = page to extracted
        return extracted
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        book?.let { ReadAloudService.selectBook(this, it) }
        attachReader()
    }

    private fun attachReader() {
        val selected = book ?: return
        if (supportFragmentManager.isStateSaved || isFinishing || isDestroyed ||
            pdf != null || epub != null || fixedScroll != null) return
        updateListening(ReadAloudService.state.value.isListeningTo(selected))
        if (selected.format == "PDF") {
            val viewer = PdfReadingView(this, appearance.pdfMode)
            viewer.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            pdf = viewer
            container.addView(viewer)
            var tap: Pair<Int, android.graphics.PointF>? = null
            val pageTap = Runnable {
                val hit = tap
                handleTap { hit?.let { (number, point) -> pdfText(selected, number)?.sentenceAt(number, point.x, point.y) } }
            }
            val links = DefaultLinkHandler(viewer)
            viewer.configure(viewer.fromFile(library.file(selected)))
                .defaultPage((selected.locator?.toIntOrNull() ?: 1) - 1)
                .nightMode(appearance.invertPdfColors)
                .onDrawAll { canvas, width, height, index ->
                    if (index + 1 == highlightedPage) {
                        val offset = viewer.highlightOffset(index)
                        for (rect in highlight) canvas.drawRect(
                            offset.x + rect.left * width, offset.y + rect.top * height,
                            offset.x + rect.right * width, offset.y + rect.bottom * height, highlightPaint,
                        )
                    }
                }
                .onTap {
                    // AndroidPdfViewer checks for a link immediately after its confirmed-tap callback.
                    tap = if (listening) viewer.pagePoint(it.x, it.y) else null
                    viewer.post(pageTap)
                    true
                }
                .linkHandler { event ->
                    viewer.removeCallbacks(pageTap)
                    links.handleLinkEvent(event)
                }
                .onLoad { count -> pages = count; readerReady(selected) }
                .onPageChange { index, count ->
                    pages = count
                    page = index + 1
                    viewer.contentDescription = "PDF page $page of $count"
                    if (count > 0) save(selected, page.toString(), page.toDouble() / count)
                }
                .onError {
                    error = "The PDF could not be displayed."
                    if (fullScreen) updateFullScreen(false)
                }
                .load()
        } else {
            val opened = publication ?: return
            val layout = layoutKey(appearance)
            val initial = selected.locator?.let { json ->
                val saved = JSONObject(json)
                val locator = Locator.fromJSON(saved)
                if (saved.optString("displayLayout") == layout && locator?.locations?.progression != null) {
                    // A paragraph that spans two screens can begin on the preceding screen.
                    // Within the same layout, Readium's page progression restores the exact screen.
                    locator.copy(text = Locator.Text(), locations = locator.locations.copy(fragments = emptyList()))
                } else locator
            }
            if (opened.metadata.presentation.layout == EpubLayout.FIXED && appearance.textMode == ReadingMode.CONTINUOUS) {
                val reader = FixedEpubScrollView(this, opened, initial, speechScript,
                    onTap = { locator -> handleTap { locator } },
                    onReady = { if (!isDestroyed) readerReady(selected) },
                )
                fixedScroll = reader
                container.addView(reader, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                positionJob = lifecycleScope.launch {
                    reader.currentLocator.collect { locator ->
                        if (locator != null) {
                            readingLocation = locator
                            readingProgress = locator.locations.totalProgression
                            library.books.savePosition(selected.id, locator.toJSON().toString(), readingProgress)
                        }
                    }
                }
                reader.open()
                return
            }
            val host = FragmentContainerView(this).apply { id = R.id.reader_container }
            container.addView(host)
            val factory = EpubNavigatorFactory(opened).createFragmentFactory(
                initial, initialPreferences = appearance.preferences(resources.configuration),
                configuration = EpubNavigatorFragment.Configuration(shouldApplyInsetsPadding = false)
            )
            val fragment = factory.instantiate(classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
            fragment.addInputListener(object : InputListener {
                override fun onTap(event: TapEvent): Boolean {
                    handleTap { fragment.sentenceAt(opened, speechScript, event.point.x, event.point.y) }
                    return true
                }
            })
            epub = fragment
            supportFragmentManager.commitNow { add(host.id, fragment) }
            readerReady(selected)
            positionJob = lifecycleScope.launch {
                var first = true
                fragment.currentLocator.collect { locator ->
                    val restoring = first && initial != null && locator == initial
                    first = false
                    val progress = locator.locations.totalProgression
                    readingLocation = locator
                    readingProgress = progress
                    if (!restoring) {
                        val visible = fragment.readingAnchor(speechScript, locator)
                        val saved = visible.toJSON()
                        saved.put("displayLayout", layout)
                        library.books.savePosition(selected.id, saved.toString(), progress)
                    }
                }
            }
        }
    }

    private fun readerReady(selected: Book) {
        if (ready) return
        updateReaderBackground()
        ready = true
        playbackControls.isVisible = fullScreen && listening
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { followSpeech(selected) }
        }
        val openedAt = System.currentTimeMillis()
        lifecycleScope.launch { library.books.markRead(selected.id, openedAt) }
    }

    private suspend fun followSpeech(selected: Book) {
        var spokenHref: Url? = null
        var decoratedAccent: Accent? = null
        ReadAloudService.state.map { state ->
            updateListening(state.isListeningTo(selected))
            if (state.bookId == selected.id && state.status == SpeechStatus.ERROR && fullScreen) updateFullScreen(false)
            if (state.bookId == selected.id && state.status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED))
                state.passage to state.wordOffset else null to 0
        }.distinctUntilChanged().combine(snapshotFlow { appearance.secondary }) { (passage, offset), accent ->
            Triple(passage, offset, accent)
        }.collect { (passage, offset, accent) ->
            val changedResource = passage?.href != spokenHref
            val align = changedResource && !skipInitialSpeechAlignment
            skipInitialSpeechAlignment = false
            if (changedResource) {
                spokenHref = passage?.href
                speechPageSession++
            }
            epub?.let { reader ->
                if (passage != null) {
                    if (align && passage.href != reader.currentLocator.value.href) {
                        reader.go(passage, animated = false)
                    } else if (publication?.metadata?.presentation?.layout != EpubLayout.FIXED) {
                        reader.followSentence(speechScript, passage, offset, speechPageSession, align = align)
                    }
                }
            }
            fixedScroll?.let { reader ->
                if (align && passage != null && !passage.href.isEquivalent(reader.currentLocator.value?.href)) {
                    reader.go(passage)
                }
            }
            if (decorated != passage || decoratedAccent != accent) {
                updateSpeechDecoration(passage, accent)
                decoratedAccent = accent
            }
            pdf?.let { viewer ->
                val spokenPage = passage?.href?.toString()?.removePrefix("page-")?.removeSuffix(".html")?.toIntOrNull()
                if (spokenPage != null && spokenPage in 1..pages) {
                    if (align && page != spokenPage) viewer.jumpTo(spokenPage - 1, false)
                    if (decorated != passage) {
                        highlightedPage = spokenPage
                        highlight = pdfText(selected, spokenPage)?.rectangles(requireNotNull(passage)).orEmpty()
                        viewer.invalidate()
                    }
                } else {
                    highlight = emptyList()
                    viewer.invalidate()
                }
            }
            decorated = passage
        }
    }

    private suspend fun updateSpeechDecoration(passage: Locator?, accent: Accent) {
        val color = accent.highlight.toArgb()
        epub?.applyDecorations(listOfNotNull(passage?.let {
            // The resource-specific ID lets Readium clear the previous chapter's decoration.
            Decoration("speech-$speechPageSession", it, Decoration.Style.Highlight(color))
        }), "speech")
        fixedScroll?.decorate(passage, color)
        highlightPaint.color = ColorUtils.setAlphaComponent(color, SPEECH_HIGHLIGHT_ALPHA)
        pdf?.invalidate()
    }

    private fun SpeechState.isListeningTo(selected: Book): Boolean =
        bookId == selected.id && status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED, SpeechStatus.LOADING)

    private fun updateListening(active: Boolean) {
        listening = active
        if (!active && voiceDialogSource == VoiceDialogSource.PLAYBACK) voiceDialogSource = null
        playbackControls.isVisible = fullScreen && ready && active
    }

    private fun playbackTravelBounds(): Rect {
        val left = playbackInsets.left
        val top = playbackInsets.top
        return Rect(left, top,
            (root.width - playbackInsets.right - playbackControls.width).coerceAtLeast(left),
            (root.height - playbackInsets.bottom - playbackControls.height).coerceAtLeast(top))
    }

    private fun placePlaybackButton() {
        val bounds = playbackTravelBounds()
        playbackControls.x = bounds.left + bounds.width() * playbackPosition.x
        playbackControls.y = bounds.top + bounds.height() * playbackPosition.y
    }

    private fun movePlaybackButton(position: Offset) {
        val bounds = playbackTravelBounds()
        val horizontal = if (bounds.width() == 0) playbackPosition.x
            else ((position.x - bounds.left) / bounds.width()).coerceIn(0f, 1f)
        val vertical = if (bounds.height() == 0) playbackPosition.y
            else ((position.y - bounds.top) / bounds.height()).coerceIn(0f, 1f)
        playbackPosition = Offset(horizontal, vertical)
        placePlaybackButton()
    }

    private fun savePlaybackPosition() {
        ReadAloudService.settings(this).edit()
            .putFloat(PLAYBACK_X, playbackPosition.x).putFloat(PLAYBACK_Y, playbackPosition.y).apply()
    }

    private inner class PlaybackOverlay : FrameLayout(this@ReaderActivity) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var touchOrigin = Offset.Zero
        private var buttonOrigin = Offset.Zero
        private var dragging = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    touchOrigin = Offset(event.rawX, event.rawY)
                    buttonOrigin = Offset(x, y)
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = Offset(event.rawX, event.rawY) - touchOrigin
                    if (delta.getDistance() > touchSlop) {
                        dragging = true
                        movePlaybackButton(buttonOrigin + delta)
                        return true
                    }
                }
            }
            return false
        }

        // The child FAB handles clicks, including accessibility clicks.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!dragging) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP ->
                    movePlaybackButton(buttonOrigin + Offset(event.rawX, event.rawY) - touchOrigin)
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                dragging = false
                savePlaybackPosition()
            }
            return true
        }
    }

    private inner class ReadingSurface : FrameLayout(this@ReaderActivity) {
        private val swipeDistance = ViewConfiguration.get(context).scaledTouchSlop * 4
        private var origin = Offset.Zero
        private var edgeWebView: WebView? = null
        private var atStart = false
        private var atEnd = false

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            val navigator = epub ?: return super.dispatchTouchEvent(event)
            val overflow = navigator.overflow.value
            if (!overflow.scroll || overflow.axis != Axis.VERTICAL) {
                return super.dispatchTouchEvent(event)
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    origin = Offset(event.x, event.y)
                    val screen = IntArray(2).also(::getLocationOnScreen)
                    val bounds = Rect()
                    edgeWebView = descendants.filterIsInstance<WebView>().firstOrNull {
                        it.isShown && it.getGlobalVisibleRect(bounds) &&
                            bounds.contains(screen[0] + event.x.toInt(), screen[1] + event.y.toInt())
                    }
                    atStart = edgeWebView?.canScrollVertically(-1) == false
                    atEnd = edgeWebView?.canScrollVertically(1) == false
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> edgeWebView = null
                MotionEvent.ACTION_UP -> {
                    val web = edgeWebView
                    edgeWebView = null
                    val dx = kotlin.math.abs(event.x - origin.x)
                    val dy = event.y - origin.y
                    val distance = maxOf(dx, swipeDistance.toFloat())
                    val direction = when {
                        dy < -distance && atEnd && web?.canScrollVertically(1) == false -> 1
                        dy > distance && atStart && web?.canScrollVertically(-1) == false -> -1
                        else -> 0
                    }
                    val handled = super.dispatchTouchEvent(event)
                    if (direction != 0) {
                        val opened = publication ?: return handled
                        val index = opened.readingOrder.indexOfFirst { it.url() == navigator.currentLocator.value.href }
                        val link = opened.readingOrder.getOrNull(index + direction)
                        if (index >= 0 && link != null) {
                            val target = opened.locatorFromLink(link)
                            if (target != null) {
                                return navigator.go(target.copy(locations = Locator.Locations(
                                    progression = if (direction > 0) 0.0 else 1.0,
                                )), animated = false)
                            }
                        }
                    }
                    return handled
                }
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private fun layoutKey(appearance: Appearance): String = resources.configuration.run {
        val textLayout = if (appearance.textMode == ReadingMode.CONTINUOUS) "scroll" else "overlay"
        "$screenWidthDp/$screenHeightDp/$fontScale/${appearance.percent}/$textLayout"
    }

    private fun save(selected: Book, locator: String, progress: Double) {
        lifecycleScope.launch { library.books.savePosition(selected.id, locator, progress) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (appearance.theme == DisplayMode.SYSTEM) {
            applyAppearance(appearance)
            submitPageAppearance()
        }
    }

    private fun submitPageAppearance() {
        val navigator = epub ?: return
        if (publication?.metadata?.presentation?.layout == EpubLayout.FIXED) return
        val preferences = appearance.preferences(resources.configuration)
        if (navigator.settings.value.theme != preferences.theme) {
            navigator.submitPreferences(preferences)
        }
    }

    private fun applyAppearance(choice: Appearance) {
        if (choice.invertPdfColors != appearance.invertPdfColors) {
            pdf?.apply {
                setNightMode(choice.invertPdfColors)
                invalidate()
            }
        }
        appearance = choice
        val configuration = resources.configuration
        val colors = choice.colors(configuration)
        val chrome = colors.surfaceContainer.toArgb()
        header.setBackgroundColor(chrome)
        footer.setBackgroundColor(chrome)
        updateReaderBackground()
        choice.applyWindowAppearance(window)
    }

    private fun updateReaderBackground() {
        // The root shows through the padding reserved for the camera cutout.
        val color = when {
            !fullScreen -> appearance.colors(resources.configuration).background.toArgb()
            pdf != null -> if (appearance.invertPdfColors) Color.BLACK else Color.WHITE
            fixedScroll != null -> Color.WHITE
            publication?.metadata?.presentation?.layout == EpubLayout.FIXED ->
                epub?.settings?.value?.theme?.backgroundColor ?: Color.WHITE
            else -> appearance.pageTheme(resources.configuration).backgroundColor
        }
        root.setBackgroundColor(color)
        pdf?.setBackgroundColor(color)
    }

    private fun changeAppearance(choice: Appearance) {
        if (choice == appearance) return
        val selected = book ?: return
        val navigator = epub
        val changeTextMode = (navigator != null || fixedScroll != null) && choice.textMode != appearance.textMode
        val reflow = navigator != null && choice.percent != appearance.percent
        val repagePdf = pdf != null && choice.pdfMode != appearance.pdfMode
        if (changeTextMode || reflow || repagePdf) {
            lifecycleScope.launch {
                positionJob?.cancelAndJoin()
                val locator = navigator?.readingAnchor(speechScript) ?: fixedScroll?.currentLocator?.value
                if (locator != null) {
                    library.books.savePosition(selected.id, locator.toJSON().toString(), locator.locations.totalProgression)
                } else if (pages > 0) {
                    library.books.savePosition(selected.id, page.toString(), page.toDouble() / pages)
                }
                choice.save(this@ReaderActivity)
                switchingReadingMode = repagePdf || changeTextMode
                recreate()
            }
        } else {
            choice.save(this)
            applyAppearance(choice)
            submitPageAppearance()
        }
    }

    @Composable
    private fun Header() {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { finish() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to library")
                }
                Text(title, Modifier.weight(1f).padding(vertical = 12.dp), fontFamily = FontFamily.Serif,
                    fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (ready) {
                    AppearanceButton(appearance, ::changeAppearance,
                        showFontSize = epub != null && publication?.metadata?.presentation?.layout != EpubLayout.FIXED,
                        showPdfInversion = pdf != null, showReadingMode = true)
                    IconButton(onClick = { updateFullScreen(true) }) {
                        Icon(painterResource(R.drawable.fullscreen), "Full screen")
                    }
                }
            }
            if (ready) book?.let { SpeechControls(it) }
            HorizontalDivider()
            error?.let { Text(it, Modifier.padding(16.dp)) }
        }
    }

    @Composable
    private fun SpeechControls(selected: Book) {
        val state by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) it.status to it.message else SpeechStatus.IDLE to null
        }.distinctUntilChanged() }.collectAsState(initial = SpeechStatus.IDLE to null)
        val status = state.first
        val enabled = status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED, SpeechStatus.LOADING)
        val colors = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(4.dp)
        val panel = colors.surfaceContainerLow
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            .background(panel, shape).padding(horizontal = 8.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(R.drawable.speaker), contentDescription = null)
                Switch(
                    checked = enabled,
                    onCheckedChange = { on -> if (on) startNarration(selected) else stopNarration(selected) },
                    modifier = Modifier.semantics { contentDescription = "Read aloud" },
                )
                Text("Read aloud", style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clearAndSetSemantics {}.padding(start = 2.dp).widthIn(max = 82.dp))
            }
            Spacer(Modifier.weight(1f))
            var speedOpen by remember { mutableStateOf(false) }
            Box {
                TextButton(
                    shape = shape,
                    onClick = { speedOpen = true },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Speech speed" },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(speedLabel(speechSpeed))
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
                }
                DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                    SpeedOptions(selected, status) { speedOpen = false }
                }
            }
            Spacer(Modifier.width(4.dp))
            TextButton(
                shape = shape,
                onClick = { voiceDialogSource = VoiceDialogSource.TOOLBAR },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("Voice") }
        }
        if (status == SpeechStatus.ERROR) state.second?.let {
            Text(it, Modifier.fillMaxWidth().padding(12.dp).background(colors.errorContainer, shape).padding(12.dp),
                color = colors.onErrorContainer)
        }
        if (voiceDialogSource == VoiceDialogSource.TOOLBAR) BookVoiceDialog(selected)
    }

    @Composable
    private fun PlaybackControls(selected: Book) {
        val status by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) it.status else SpeechStatus.IDLE
        }.distinctUntilChanged() }.collectAsState(initial = SpeechStatus.LOADING)
        var menuOpen by remember { mutableStateOf(false) }
        var choosingSpeed by remember { mutableStateOf(false) }
        val canNavigate = status == SpeechStatus.PLAYING || status == SpeechStatus.PAUSED
        val colors = MaterialTheme.colorScheme
        val statusLabel = when (status) {
            SpeechStatus.LOADING -> "Starting"
            SpeechStatus.PLAYING -> "Playing"
            else -> "Paused"
        }
        Box(Modifier.padding(10.dp)) {
            Surface(
                onClick = {
                    choosingSpeed = false
                    menuOpen = !menuOpen
                },
                modifier = Modifier.semantics {
                    contentDescription = "Playback controls"
                    stateDescription = if (menuOpen) "Expanded" else "Collapsed"
                },
                shape = CircleShape,
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
                border = BorderStroke(1.dp, colors.primary),
                shadowElevation = 5.dp,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(start = 6.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Surface(shape = CircleShape, color = colors.primary, contentColor = colors.onPrimary) {
                        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.speaker), null, Modifier.size(18.dp))
                        }
                    }
                    Text(statusLabel, style = MaterialTheme.typography.labelLarge)
                    Icon(
                        if (menuOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        null,
                        Modifier.size(16.dp),
                    )
                }
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.width(296.dp),
                shape = RoundedCornerShape(10.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Read aloud", style = MaterialTheme.typography.titleMedium)
                        Text(statusLabel, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = {
                        menuOpen = false
                        updateFullScreen(false)
                    }) {
                        Icon(painterResource(R.drawable.exit_fullscreen), "Exit full screen")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, end = 8.dp, bottom = 2.dp),
                ) {
                    PlaybackMenuButton(
                        label = stringResource(R.string.previous_sentence),
                        caption = stringResource(R.string.previous_sentence_caption),
                        enabled = canNavigate,
                        modifier = Modifier.weight(1f),
                        onClick = { ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.PREVIOUS_SENTENCE) },
                    ) {
                        Icon(
                            painterResource(R.drawable.sentence_chevron_back),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    PlaybackMenuButton(
                        label = playbackLabel(status),
                        enabled = canNavigate,
                        modifier = Modifier.weight(1f),
                        primary = true,
                        onClick = {
                            togglePlayback(selected, status)
                            menuOpen = false
                        },
                    ) {
                        PlaybackIcon(status)
                    }
                    PlaybackMenuButton(
                        label = stringResource(R.string.next_sentence),
                        caption = stringResource(R.string.next_sentence_caption),
                        enabled = canNavigate,
                        modifier = Modifier.weight(1f),
                        onClick = { ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.NEXT_SENTENCE) },
                    ) {
                        Icon(
                            painterResource(R.drawable.sentence_chevron_forward),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        OutlinedButton(
                            onClick = { choosingSpeed = !choosingSpeed },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Speech speed" },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) {
                            Text(speedLabel(speechSpeed))
                            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
                        }
                    }
                    PlaybackMenuButton(
                        label = stringResource(R.string.stop_narration),
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        primary = true,
                        useTonalColors = true,
                        onClick = {
                            menuOpen = false
                            stopNarration(selected)
                            updateFullScreen(false)
                        },
                    ) {
                        Icon(painterResource(R.drawable.stop), null)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        OutlinedButton(
                            enabled = status != SpeechStatus.LOADING,
                            onClick = {
                                menuOpen = false
                                voiceDialogSource = VoiceDialogSource.PLAYBACK
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { Text("Voice") }
                    }
                }
                if (choosingSpeed) {
                    HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
                    SpeechSpeedGrid(selected, status) { menuOpen = false }
                }
            }
            if (voiceDialogSource == VoiceDialogSource.PLAYBACK) BookVoiceDialog(selected)
        }
    }

    @Composable
    private fun PlaybackMenuButton(
        label: String,
        enabled: Boolean,
        modifier: Modifier,
        caption: String = label,
        primary: Boolean = false,
        useTonalColors: Boolean = false,
        onClick: () -> Unit,
        icon: @Composable () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        val iconBackground = when {
            !enabled -> colors.onSurface.copy(alpha = .12f)
            primary && !useTonalColors -> colors.primary
            else -> colors.secondaryContainer
        }
        val iconColor = when {
            !enabled -> colors.onSurface.copy(alpha = .38f)
            primary && !useTonalColors -> colors.onPrimary
            else -> colors.onSecondaryContainer
        }
        TextButton(
            onClick = onClick,
            modifier = modifier.semantics { contentDescription = label },
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                    Surface(
                        shape = if (primary) CircleShape else RoundedCornerShape(10.dp),
                        color = iconBackground,
                        contentColor = iconColor,
                    ) {
                        Box(Modifier.size(if (primary) 44.dp else 36.dp), contentAlignment = Alignment.Center) {
                            icon()
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    caption,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                )
            }
        }
    }

    @Composable
    private fun BookVoiceDialog(selected: Book) {
        val speech = ReadAloudService.state
        val initialSpeech = remember(selected.id) { speech.value.takeIf { it.bookId == selected.id } }
        val prefs = remember { ReadAloudService.settings(this) }
        val key = speechVoiceKey(selected.id)
        val sample = remember(selected.id) {
            val text = initialSpeech?.passage?.text?.highlight?.trim()?.takeIf(String::isNotEmpty) ?: selected.title
            val excerpt = text.take(100)
            if (excerpt.length < text.length) excerpt.substringBeforeLast(' ') else excerpt
        }
        SpeechVoiceDialog(
            preferred = prefs.getString(key, null), sample = sample, speed = speechSpeed,
            initialLanguage = initialSpeech?.language ?: publication?.metadata?.language?.locale ?: Locale.getDefault(),
            bookLanguage = {
                if (selected.format == "PDF" && initialSpeech?.language == null) {
                    withContext(Dispatchers.IO) {
                        runCatching { PdfSpeech.language(this@ReaderActivity, library.file(selected)) }.getOrNull()
                    }?.let { Locale.forLanguageTag(it.replace('_', '-')) }
                } else null
            },
            onClose = { voiceDialogSource = null },
            onSelect = { voice ->
                prefs.edit().putString(key, voice).apply()
                if (speech.value.bookId == selected.id) ReadAloudService.send(this, selected.id, SpeechCommand.VOICE)
                voiceDialogSource = null
            },
            pauseNarration = {
                val state = ReadAloudService.state
                val current = state.value
                if (current.bookId == selected.id && current.status == SpeechStatus.PLAYING) {
                    ReadAloudService.send(this, selected.id, SpeechCommand.PAUSE)
                    withTimeoutOrNull(3_000) {
                        state.first { it.bookId != selected.id || it.status != SpeechStatus.PLAYING }
                    } != null
                } else true
            },
        )
    }

    @Composable
    private fun SpeechSpeedGrid(selected: Book, status: SpeechStatus, onSelected: () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            for (row in (2..8).chunked(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (step in row) {
                        val value = step * .25f
                        val active = value == speechSpeed
                        TextButton(
                            onClick = {
                                setSpeechSpeed(selected, status, value)
                                onSelected()
                            },
                            modifier = Modifier.weight(1f).semantics { this.selected = active },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = if (active) {
                                ButtonDefaults.textButtonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            } else ButtonDefaults.textButtonColors(),
                        ) { Text(speedLabel(value)) }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

    @Composable
    private fun SpeedOptions(selected: Book, status: SpeechStatus, onSelected: () -> Unit) {
        for (step in 2..8) {
            val value = step * .25f
            DropdownMenuItem(text = { Text(speedLabel(value)) }, onClick = {
                setSpeechSpeed(selected, status, value)
                onSelected()
            })
        }
    }

    private fun setSpeechSpeed(selected: Book, status: SpeechStatus, value: Float) {
        speechSpeed = value
        ReadAloudService.settings(this).edit().putFloat("speed", value).apply()
        if (status != SpeechStatus.IDLE && status != SpeechStatus.ERROR) {
            ReadAloudService.send(this, selected.id, SpeechCommand.SPEED)
        }
    }

    private fun startNarration(selected: Book) {
        tapJob?.cancel()
        updateFullScreen(true)
        tapJob = lifecycleScope.launch {
            val prefs = ReadAloudService.settings(this@ReaderActivity)
            val start = if (prefs.contains(selected.id)) null else
                epub?.visiblePassage() ?: fixedScroll?.currentLocator?.value ?: PdfSpeech.locator(page)
            ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.START, start)
        }
    }

    private fun stopNarration(selected: Book) {
        tapJob?.cancel()
        ReadAloudService.send(this, selected.id, SpeechCommand.STOP)
    }

    private fun togglePlayback(selected: Book, status: SpeechStatus) {
        tapJob?.cancel()
        val command = if (status == SpeechStatus.PLAYING) SpeechCommand.PAUSE else SpeechCommand.PLAY
        ReadAloudService.send(this, selected.id, command)
    }

    @Composable
    private fun PlaybackIcon(status: SpeechStatus) {
        if (status == SpeechStatus.PLAYING) {
            Icon(painterResource(R.drawable.pause), contentDescription = null)
        } else {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
        }
    }

    private fun playbackLabel(status: SpeechStatus): String = when (status) {
        SpeechStatus.LOADING -> "Starting…"
        SpeechStatus.PLAYING -> "Pause"
        else -> "Resume"
    }

    private fun speedLabel(speed: Float): String = speed.toString().removeSuffix(".0") + "×"

    @Composable
    private fun ReadingFooter() {
        var jumping by remember { mutableStateOf(false) }
        if (jumping) {
            var input by remember { mutableStateOf("") }
            val target = input.toIntOrNull()?.takeIf { it in 1..pages }
            AlertDialog(onDismissRequest = { jumping = false }, title = { Text("Go to page") },
                text = { OutlinedTextField(input, { input = it }, singleLine = true,
                    label = { Text("Page (1–$pages)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
                confirmButton = { TextButton(enabled = target != null, onClick = {
                    target?.let { pdf?.jumpTo(it - 1, false) }
                    jumping = false
                }) { Text("Go") } },
                dismissButton = { TextButton(onClick = { jumping = false }) { Text("Cancel") } })
        }
        val opened = publication
        val fragment = epub
        val fraction = if (pages > 0) page.toDouble() / pages else readingProgress
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                if (fraction != null) LinearProgressIndicator(progress = { fraction.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), trackColor = colors.surfaceContainerHighest)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (pages > 0) {
                        OutlinedButton({ jumping = true }, Modifier.heightIn(min = 48.dp)) {
                            Text("$page / $pages")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
                        }
                    } else if (ready && opened != null) {
                        ChaptersButton(opened, readingLocation) { link ->
                            if (fragment != null) fragment.go(link) else fixedScroll?.go(link)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    fraction?.let {
                        Text("${(it * 100).roundToInt()}% read", Modifier.padding(start = 8.dp),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        pdf?.recycle()
        fixedScroll?.let {
            container.removeView(it)
            it.release()
        }
        super.onDestroy()
        publication?.close()
    }

    override fun onStop() {
        voiceDialogSource = null
        super.onStop()
    }
}
