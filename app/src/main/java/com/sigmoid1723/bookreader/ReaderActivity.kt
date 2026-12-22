package com.sigmoid1723.bookreader

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import android.graphics.Paint
import android.graphics.Path
import androidx.lifecycle.repeatOnLifecycle
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.core.view.isVisible
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.FontFamily as EpubFontFamily
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import kotlin.math.roundToInt

@OptIn(ExperimentalReadiumApi::class)
class ReaderActivity : FragmentActivity() {
    private enum class VoiceDialogSource { TOOLBAR, PLAYBACK }
    private data class SpeechFollowUpdate(
        val status: SpeechStatus,
        val passage: Locator?,
        val wordOffset: Int,
        val accent: Accent,
    )

    companion object {
        const val BOOK_ID = "book_id"
        internal const val DEFAULT_SPEECH_BROWSE_IDLE_MS = 7_000L
        // Instrumentation can shorten the idle timeout while exercising real browsing recovery.
        internal var speechBrowseIdleTimeoutMs = DEFAULT_SPEECH_BROWSE_IDLE_MS
        private const val FULL_SCREEN = "full_screen"
        private const val SWITCHING_READING_MODE = "switching_reading_mode"
        private const val JUMP_HISTORY = "jump_history"
        private const val PLAYBACK_X = "floating_playback_x"
        private const val PLAYBACK_Y = "floating_playback_y"
    }

    private val library get() = (application as BookreaderApp).library
    private var book: Book? = null
    private var publication: Publication? = null
    private var navigation: BookNavigation? = null
    private val speechScript by lazy { resources.openRawResource(R.raw.speech_page).bufferedReader().use { it.readText() } }
    private var positionJob: Job? = null
    private var epub: EpubNavigatorFragment? = null
    private var epubScroll: EpubScrollView? = null
    private var pdf: PdfReadingView? = null
    private var tapJob: Job? = null
    private var pdfSearchJump: Job? = null
    private var pdfLayout: Pair<Int, PdfPageText>? = null
    private var listening by mutableStateOf(false)
    private var decorated: Locator? = null
    private var speechPageSession = 0L
    private var highlightedPage = 0
    private var highlight = emptyList<RectF>()
    private val highlightPaint = Paint()
    private var pdfSelection: PdfTextSelection? = null
    private var pdfActionMode: ActionMode? = null
    private var pdfSelectionJob: Job? = null
    private val pdfSelectionPaint = Paint()
    private var pdfHighlightsByPage: Map<Int, List<PdfHighlightGeometry>> = emptyMap()
    private val pdfHighlightLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pdfHighlightCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pdfHighlightSpinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pdfNoteSignetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pdfNoteSignetStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val pdfHighlightPath = Path()
    private val pdfHighlightRect = RectF()
    private lateinit var root: FrameLayout
    private lateinit var header: ComposeView
    private lateinit var footer: ComposeView
    private lateinit var headerShadow: View
    private lateinit var footerShadow: View
    private lateinit var jumpReturnOverlay: ComposeView
    private lateinit var dialogHost: ComposeView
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
    private var headerVisible by mutableStateOf(false)
    private var switchingReadingMode = false
    private var skipInitialSpeechAlignment = false
    private var speechFollowDeferred by mutableStateOf(false)
    private var userInteracting = false
    private var forceSpeechAlign = false
    private var browseResumeJob: Job? = null
    private var recenterJob: Job? = null
    private var latestSpeechStatus by mutableStateOf(SpeechStatus.IDLE)
    private var latestSpeechPassage by mutableStateOf<Locator?>(null)
    private var latestSpeechWordOffset = 0
    private var savedListeningBookmarkRaw by mutableStateOf<String?>(null)
    private var resumeListeningTarget by mutableStateOf<SavedListeningTarget?>(null)
    private val speechPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        val id = book?.id ?: return@OnSharedPreferenceChangeListener
        if (key == id || key == null) savedListeningBookmarkRaw = prefs.getString(id, null)
    }
    private var lastPdfOffsetX = Float.NaN
    private var lastPdfOffsetY = Float.NaN
    private var pendingProgrammaticEpubTarget: Locator? = null
    private var programmaticEpubUntilMs = 0L
    private var speechSpeed by mutableFloatStateOf(SpeechSpeed.DEFAULT)
    private var searchActive by mutableStateOf(false)
    private var searchSelection by mutableIntStateOf(0)
    private var searchMatch by mutableStateOf<BookSearchMatch?>(null)
    private var pdfMatchRects = emptyList<RectF>()
    private val searchPaint = Paint().apply { color = 0x88ffb300.toInt() }
    private var finding by mutableStateOf(false)
    private var showingBookmarks by mutableStateOf(false)
    private var savingBookmark by mutableStateOf(false)
    private var bookmarkMessage by mutableStateOf<String?>(null)
    private var bookmarkJump: Job? = null
    private var bookHighlights by mutableStateOf<List<Highlight>>(emptyList())
    private var highlightEditor by mutableStateOf<HighlightEditorState?>(null)
    private var showingExportDialog by mutableStateOf(false)
    private var pendingExportContent: String? = null
    private var highlightsJob: Job? = null
    private var highlightSelectionJob: Job? = null
    private val exportMarkdownLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.MARKDOWN.mimeType)
    ) { uri -> finishExportToUri(uri, ExportFormat.MARKDOWN) }
    private val exportTextLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.PLAIN_TEXT.mimeType)
    ) { uri -> finishExportToUri(uri, ExportFormat.PLAIN_TEXT) }
    private var voiceDialogSource by mutableStateOf<VoiceDialogSource?>(null)
    private var liveCastDialogOpen by mutableStateOf(false)
    private var pickingCustomVoice by mutableStateOf(false)
    private var appearance by mutableStateOf(Appearance())
    private var bookLength by mutableStateOf<BookReadingLength?>(null)
    private val jumpHistory = JumpHistory()
    private var preSearchOrigin: JumpOrigin? = null
    private var searchJumpPushed = false
    private var scrubFraction by mutableStateOf<Float?>(null)
    private var settlingScrubFraction by mutableStateOf<Float?>(null)
    private var awaitingScrubLocator = false
    private var scrubJob: Job? = null
    private var settlingScrubJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Navigator fragments require an open publication. Rebuild them from the saved book and locator.
        super.onCreate(null)
        enableEdgeToEdge()
        root = FrameLayout(this)
        container = ReaderContainer()
        root.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val speechSettings = ReadAloudService.settings(this)
        speechSpeed = SpeechSpeed.sanitize(speechSettings.getFloat("speed", SpeechSpeed.DEFAULT))
        playbackPosition = Offset(speechSettings.getFloat(PLAYBACK_X, 1f), speechSettings.getFloat(PLAYBACK_Y, 1f))
        speechSettings.registerOnSharedPreferenceChangeListener(speechPrefsListener)
        header = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { Header() } }
        }
        footer = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { ReadingFooter() } }
        }
        jumpReturnOverlay = ComposeView(this).apply {
            setContent { BookreaderTheme(appearance) { JumpReturnBar() } }
        }
        dialogHost = ComposeView(this).apply {
            setContent { BookreaderTheme(appearance) { ReaderDialogs() } }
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
        headerShadow = View(this).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        footerShadow = View(this).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val shadowHeight = (12f * resources.displayMetrics.density).roundToInt()
        root.addView(headerShadow, FrameLayout.LayoutParams(MATCH_PARENT, shadowHeight, Gravity.TOP))
        root.addView(footerShadow, FrameLayout.LayoutParams(MATCH_PARENT, shadowHeight, Gravity.BOTTOM))
        root.addView(header, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        root.addView(playbackControls, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(footer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(
            jumpReturnOverlay,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )
        root.addView(dialogHost, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePlaybackButton() }
        playbackControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePlaybackButton() }
        header.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeChromeShadows() }
        footer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            placeJumpReturnOverlay()
            placeChromeShadows()
        }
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
            placeJumpReturnOverlay()
            placeChromeShadows()
            insets
        }
        fullScreenBack = onBackPressedDispatcher.addCallback(this, enabled = true) {
            if (pdfActionMode != null) clearPdfSelection() else updateFullScreen(false)
        }
        setContentView(root)
        applyAppearance(Appearance.load(this))
        skipInitialSpeechAlignment = savedInstanceState?.getBoolean(SWITCHING_READING_MODE) == true
        jumpHistory.restoreFromJson(savedInstanceState?.getString(JUMP_HISTORY))
        val bookId = intent.getStringExtra(BOOK_ID)
        updateFullScreen(savedInstanceState?.getBoolean(FULL_SCREEN, true) ?: (bookId != SAMPLE_BOOK_ID))

        lifecycleScope.launch {
            var opening: Publication? = null
            try {
                val selected = if (bookId == SAMPLE_BOOK_ID) library.openSample() else bookId?.let { library.books.find(it) }
                    ?: throw IllegalStateException("This book is unavailable.")
                book = selected
                savedListeningBookmarkRaw = ReadAloudService.settings(this@ReaderActivity).getString(selected.id, null)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) ReadAloudService.selectBook(this@ReaderActivity, selected)
                title = selected.title
                if (selected.format != "PDF") {
                    navigation = withContext(Dispatchers.IO) {
                        val opened = library.open(selected)
                        opening = opened
                        BookNavigation(opened)
                    }
                    publication = opening
                    opening = null
                }
                attachReader()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (bookId == SAMPLE_BOOK_ID) "Could not open the sample. Return to the library and try again."
                    else "Could not open this book. Return to the library and import it again."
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
        outState.putString(JUMP_HISTORY, jumpHistory.toJsonString())
    }

    private fun onPageTap() {
        if (ready && error == null) updateFullScreen(!fullScreen)
    }

    private fun animatorsEnabled(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.animation.ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }

    private fun updateFullScreen(enabled: Boolean) {
        if (enabled && searchActive) closeSearch()
        fullScreen = enabled
        headerVisible = !enabled
        updateReaderBackground()
        val chromeViews = listOf(header, footer, headerShadow, footerShadow)
        if (enabled) {
            for (bar in chromeViews) {
                bar.animate().cancel()
                bar.alpha = 1f
                bar.translationY = 0f
            }
        } else if (!header.isVisible && animatorsEnabled()) {
            val interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            for (bar in chromeViews) {
                bar.animate().cancel()
                bar.alpha = .65f
                bar.animate()
                    .alpha(1f)
                    .setDuration(85)
                    .setInterpolator(interpolator)
                    .start()
            }
        }
        header.isVisible = !enabled
        footer.isVisible = !enabled
        placeChromeShadows()
        playbackControls.isVisible = enabled && ready && listening
        placeJumpReturnOverlay()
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
        if (searchActive) return
        if (!listening) { onPageTap(); return }
        val selected = book ?: return
        tapJob = lifecycleScope.launch {
            val locator = target()
            if (listening && locator != null) {
                clearBrowseDeferral()
                forceSpeechAlign = true
                ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.START, locator)
            } else onPageTap()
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
        book?.let {
            savedListeningBookmarkRaw = ReadAloudService.settings(this).getString(it.id, null)
            ReadAloudService.selectBook(this, it)
        }
        attachReader()
    }

    private fun attachReader() {
        val selected = book ?: return
        if (supportFragmentManager.isStateSaved || isFinishing || isDestroyed ||
            pdf != null || epub != null || epubScroll != null) return
        updateListening(ReadAloudService.state.value.isListeningTo(selected))
        if (selected.format == "PDF") {
            observeBookHighlights(selected)
            val viewer = PdfReadingView(this, appearance.pdfMode)
            viewer.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            pdf = viewer
            container.addView(viewer)
            var tap: Pair<Int, android.graphics.PointF>? = null
            val pageTap = Runnable {
                val hit = tap
                if (!listening) {
                    val tappedHighlight = hit?.let { (number, point) ->
                        PdfHighlights.hitTest(pdfHighlightsByPage[number].orEmpty(), point.x, point.y)
                    }
                    if (tappedHighlight != null && openHighlightEditorById(tappedHighlight.id)) {
                        return@Runnable
                    }
                }
                handleTap {
                    if (listening) hit?.let { (number, point) -> pdfText(selected, number)?.sentenceAt(number, point.x, point.y) }
                    else null
                }
            }
            val links = DefaultLinkHandler(viewer)
            viewer.configure(viewer.fromFile(library.file(selected)))
                .defaultPage((selected.locator?.toIntOrNull() ?: 1) - 1)
                .nightMode(appearance.invertPdfColors)
                .onDrawAll { canvas, width, height, index ->
                    if (index + 1 == searchMatch?.pdfMatch?.page) {
                        val offset = viewer.highlightOffset(index)
                        for (rect in pdfMatchRects) canvas.drawRect(
                            offset.x + rect.left * width, offset.y + rect.top * height,
                            offset.x + rect.right * width, offset.y + rect.bottom * height, searchPaint,
                        )
                    }
                    if (!searchActive && index + 1 == highlightedPage) {
                        val offset = viewer.highlightOffset(index)
                        for (rect in highlight) canvas.drawRect(
                            offset.x + rect.left * width, offset.y + rect.top * height,
                            offset.x + rect.right * width, offset.y + rect.bottom * height, highlightPaint,
                        )
                    }
                    pdfHighlightsByPage[index + 1]?.let { pageHighlights ->
                        val offset = viewer.highlightOffset(index)
                        val darkPage = appearance.invertPdfColors
                        val pageBg = if (darkPage) Color.rgb(18, 18, 18) else Color.WHITE
                        val density = resources.displayMetrics.density
                        val padX = 2f * density
                        val padY = 1f * density
                        val baseRadius = 4f * density
                        val signetHalf = 3.2f * density
                        pdfHighlightLinePaint.strokeWidth = 1.15f * density
                        pdfHighlightCapPaint.strokeWidth = 1.5f * density
                        pdfHighlightSpinePaint.strokeWidth = 2.5f * density
                        pdfNoteSignetStrokePaint.strokeWidth = 1f * density
                        pdfNoteSignetStrokePaint.color = pageBg
                        for (geo in pageHighlights) {
                            val color = HighlightColor.fromName(geo.highlight.color)
                            val inkArgb = color.inkArgb(darkPage)
                            pdfHighlightLinePaint.color = color.lineArgb(darkPage)
                            pdfHighlightCapPaint.color = color.capArgb(darkPage)
                            pdfHighlightSpinePaint.color = inkArgb
                            pdfNoteSignetFillPaint.color = inkArgb
                            val hasNote = geo.highlight.note.isNotBlank()
                            val lastIdx = geo.rects.lastIndex
                            for (i in geo.rects.indices) {
                                val rect = geo.rects[i]
                                val l = offset.x + rect.left * width - padX
                                val t = offset.y + rect.top * height - padY
                                val ri = offset.x + rect.right * width + padX
                                val b = offset.y + rect.bottom * height + padY
                                val isStart = i == 0
                                val isEnd = i == lastIdx
                                val cr = minOf(baseRadius, (b - t) * 0.45f, (ri - l) * 0.45f)
                                val topStart = if (isStart) l + cr else l
                                val topEnd = if (isEnd) ri - cr else ri
                                if (topEnd > topStart) {
                                    canvas.drawLine(topStart, t, topEnd, t, pdfHighlightLinePaint)
                                    canvas.drawLine(topStart, b, topEnd, b, pdfHighlightLinePaint)
                                }
                                if (isStart) {
                                    pdfHighlightPath.reset()
                                    pdfHighlightPath.moveTo(l + cr, t)
                                    pdfHighlightRect.set(l, t, l + 2f * cr, t + 2f * cr)
                                    pdfHighlightPath.arcTo(pdfHighlightRect, -90f, -90f, false)
                                    pdfHighlightPath.lineTo(l, b - cr)
                                    pdfHighlightRect.set(l, b - 2f * cr, l + 2f * cr, b)
                                    pdfHighlightPath.arcTo(pdfHighlightRect, 180f, -90f, false)
                                    canvas.drawPath(pdfHighlightPath, pdfHighlightSpinePaint)
                                }
                                if (isEnd) {
                                    pdfHighlightPath.reset()
                                    pdfHighlightPath.moveTo(ri - cr, t)
                                    pdfHighlightRect.set(ri - 2f * cr, t, ri, t + 2f * cr)
                                    pdfHighlightPath.arcTo(pdfHighlightRect, -90f, 90f, false)
                                    pdfHighlightPath.lineTo(ri, b - cr)
                                    pdfHighlightRect.set(ri - 2f * cr, b - 2f * cr, ri, b)
                                    pdfHighlightPath.arcTo(pdfHighlightRect, 0f, 90f, false)
                                    canvas.drawPath(pdfHighlightPath, pdfHighlightCapPaint)
                                    if (hasNote) {
                                        pdfHighlightPath.reset()
                                        pdfHighlightPath.moveTo(ri, t - signetHalf)
                                        pdfHighlightPath.lineTo(ri + signetHalf, t)
                                        pdfHighlightPath.lineTo(ri, t + signetHalf)
                                        pdfHighlightPath.lineTo(ri - signetHalf, t)
                                        pdfHighlightPath.close()
                                        canvas.drawPath(pdfHighlightPath, pdfNoteSignetFillPaint)
                                        canvas.drawPath(pdfHighlightPath, pdfNoteSignetStrokePaint)
                                    }
                                }
                            }
                        }
                    }
                    pdfSelection?.takeIf { it.page == index + 1 }?.let { activeSelection ->
                        val offset = viewer.highlightOffset(index)
                        for (rect in activeSelection.rects) canvas.drawRect(
                            offset.x + rect.left * width, offset.y + rect.top * height,
                            offset.x + rect.right * width, offset.y + rect.bottom * height, pdfSelectionPaint,
                        )
                    }
                }
                .onTap {
                    if (pdfSelection != null) {
                        clearPdfSelection()
                        return@onTap true
                    }
                    // AndroidPdfViewer checks for a link immediately after its confirmed-tap callback.
                    tap = viewer.pagePoint(it.x, it.y)
                    viewer.post(pageTap)
                    true
                }
                .onLongPress { event ->
                    val hit = viewer.pagePoint(event.x, event.y) ?: return@onLongPress
                    pdfSelectionJob?.cancel()
                    pdfSelectionJob = lifecycleScope.launch {
                        val selection = pdfText(selected, hit.first)?.wordAt(hit.first, hit.second.x, hit.second.y)
                        if (selection != null) {
                            showPdfSelection(viewer, selected, selection)
                        } else {
                            clearPdfSelection()
                        }
                    }
                }
                .linkHandler { event ->
                    viewer.removeCallbacks(pageTap)
                    val dest = event.link?.destPageIdx
                    if (dest != null && dest + 1 != page) {
                        recordJumpOrigin()
                        onUserBrowsed()
                    }
                    links.handleLinkEvent(event)
                }
                .onLoad { count -> pages = count; readerReady(selected) }
                .onPageScroll { _, _ ->
                    if (pdfSelection != null) pdfActionMode?.invalidateContentRect()
                    val x = viewer.currentXOffset
                    val y = viewer.currentYOffset
                    if (viewer.programmaticMove || !ready) {
                        lastPdfOffsetX = x
                        lastPdfOffsetY = y
                    } else if (lastPdfOffsetX.isNaN() ||
                        kotlin.math.abs(x - lastPdfOffsetX) > 2f ||
                        kotlin.math.abs(y - lastPdfOffsetY) > 2f
                    ) {
                        lastPdfOffsetX = x
                        lastPdfOffsetY = y
                        onUserBrowsed()
                    }
                }
                .onPageChange { index, count ->
                    val previousPage = page
                    pages = count
                    page = index + 1
                    if (pdfSelection != null && pdfSelection?.page != page) clearPdfSelection()
                    clearSettlingScrub()
                    viewer.contentDescription = "PDF page $page of $count"
                    if (ready && !viewer.programmaticMove && page != previousPage) onUserBrowsed()
                    if (count > 0) save(selected, page.toString(), page.toDouble() / count)
                }
                .onError {
                    error = "The PDF could not be displayed."
                    if (fullScreen) updateFullScreen(false)
                }
                .load()
        } else {
            val opened = publication ?: return
            val index = requireNotNull(navigation)
            val continuous = appearance.textMode == ReadingMode.CONTINUOUS
            val fixedLayout = opened.metadata.presentation.layout == EpubLayout.FIXED
            val layout = layoutKey(appearance, continuous, fixedLayout)
            val initial = selected.locator?.let { json ->
                val saved = JSONObject(json)
                val locator = Locator.fromJSON(saved)
                if (!continuous && saved.optString("displayLayout") == layout &&
                    locator?.locations?.progression != null
                ) {
                    // A paragraph that spans two screens can begin on the preceding screen.
                    // Within the same layout, Readium's page progression restores the exact screen.
                    locator.copy(text = Locator.Text(), locations = locator.locations.copy(fragments = emptyList()))
                } else locator
            }
            if (continuous) {
                val reader = EpubScrollView(this, opened, index, initial, speechScript, appearance,
                    onTap = { locator, highlightId ->
                        if (!listening && !searchActive && highlightId != null) {
                            openHighlightEditorById(highlightId)
                        } else {
                            handleTap { locator }
                        }
                    },
                    onReady = { if (!isDestroyed) readerReady(selected) },
                    onUserScroll = ::onUserBrowsed,
                    onInternalLink = { origin ->
                        val anchor = origin ?: readingLocation
                        if (anchor != null) {
                            recordJumpOrigin(jumpOriginForLocator(anchor, fixedLayout))
                        }
                    },
                )
                reader.setListening(listening)
                epubScroll = reader
                container.addView(reader, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                positionJob = lifecycleScope.launch {
                    reader.currentLocator.collect { locator ->
                        if (locator != null) {
                            if (fixedLayout || locator.locations.progression != null) {
                                clearSettlingScrub()
                            }
                            readingLocation = locator
                            readingProgress = locator.locations.totalProgression
                            cacheReadingSection(selected, locator = locator)
                            library.books.savePosition(selected.id, locator.toJSON().toString(), readingProgress)
                        }
                    }
                }
                reader.open()
                return
            }
            val host = FragmentContainerView(this).apply { id = R.id.reader_container }
            container.addView(host)
            val exactAnchor = initial?.takeIf { !fixedLayout && it.locations["bookmarkOffset"] != null }
            val navigatorInitial = if (exactAnchor == null) initial else exactAnchor.copy(
                locations = Locator.Locations(progression = exactAnchor.locations.progression), text = Locator.Text(),
            )
            val navigatorConfig = EpubNavigatorFragment.Configuration(
                shouldApplyInsetsPadding = false,
                decorationTemplates = HtmlDecorationTemplates.defaultTemplates().apply {
                    set(EditorialHighlightStyle::class, editorialHighlightTemplate())
                },
            )
            val customFont = appearance.activeCustomFont(this)
            val font = appearance.font
            if (!fixedLayout) {
                if (customFont != null) {
                    val customUrl = Url("https://readium/publication/${customFont.publicationPath}")
                    if (customUrl != null) {
                        navigatorConfig.addFontFamilyDeclaration(EpubFontFamily(customFont.cssFamily)) {
                            addFontFace { addSource(customUrl, true) }
                        }
                    }
                } else if (font.cssFamily != null && font.asset != null) {
                    navigatorConfig.servedAssets += font.asset
                    navigatorConfig.addFontFamilyDeclaration(EpubFontFamily(font.cssFamily)) {
                        addFontFace { addSource(font.asset, true) }
                    }
                }
            }
            val epubListener = object : EpubNavigatorFragment.Listener {
                override fun shouldFollowInternalLink(
                    link: Link,
                    context: HyperlinkNavigator.LinkContext?,
                ): Boolean {
                    val current = epub?.currentLocator?.value ?: readingLocation
                    if (current != null) {
                        val targetHref = link.url().removeFragment()
                        val hasFragment = link.url().toString().substringAfter('#', "").isNotEmpty()
                        if (!current.href.removeFragment().isEquivalent(targetHref) || hasFragment) {
                            recordJumpOrigin(jumpOriginForLocator(current, fixedLayout))
                        }
                    }
                    onUserBrowsed()
                    return true
                }

                override fun onExternalLinkActivated(url: AbsoluteUrl) {
                    val uri = Uri.parse(url.toString())
                    if (uri.scheme == "http" || uri.scheme == "https") {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                        } catch (_: ActivityNotFoundException) {
                            // No browser available for external links.
                        }
                    }
                }
            }
            val factory = EpubNavigatorFactory(opened).createFragmentFactory(
                navigatorInitial,
                initialPreferences = appearance.preferences(resources.configuration, fixedLayout, customFont),
                listener = epubListener,
                configuration = navigatorConfig,
            )
            val fragment = factory.instantiate(classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
            fragment.addInputListener(object : InputListener {
                override fun onTap(event: TapEvent): Boolean {
                    handleTap { fragment.sentenceAt(opened, speechScript, event.point.x, event.point.y) }
                    return true
                }
            })
            epub = fragment
            supportFragmentManager.disablePagedOverscroll(fragment)
            supportFragmentManager.commitNow { add(host.id, fragment) }
            fragment.addDecorationListener("highlights", object : DecorableNavigator.Listener {
                override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                    if (listening || searchActive) return false
                    val id = (event.decoration.extras["highlightId"] as? Number)?.toLong()
                        ?: event.decoration.id.removePrefix("highlight-").toLongOrNull()
                        ?: return false
                    return openHighlightEditorById(id)
                }
            })
            positionJob = lifecycleScope.launch {
                exactAnchor?.let { fragment.goToBookmark(speechScript, it) }
                readerReady(selected)
                var first = true
                fragment.currentLocator.collect { locator ->
                    val restoring = first && navigatorInitial != null && locator == navigatorInitial
                    val previousLocation = readingLocation
                    first = false
                    readingLocation = locator
                    if (restoring) {
                        val progress = if (fixedLayout) fragment.readingProgress(opened, locator, index)
                            else selected.progress ?: locator.locations.totalProgression
                        readingProgress = progress
                        val savedPosition = selected.locator
                        if (fixedLayout && progress != selected.progress && savedPosition != null) {
                            library.books.savePosition(selected.id, savedPosition, progress)
                        }
                    } else {
                        if (awaitingScrubLocator) {
                            awaitingScrubLocator = false
                            clearSettlingScrub()
                        }
                        if (previousLocation != null && previousLocation != locator && !consumeProgrammaticEpubNavigation(locator)) {
                            onUserBrowsed()
                        }
                        val progress = fragment.readingProgress(opened, locator, index)
                        if (fragment.currentLocator.value != locator) return@collect
                        readingProgress = progress
                        val visible = fragment.readingAnchor(speechScript, locator)
                        val saved = visible.toJSON()
                        saved.put("displayLayout", layout)
                        cacheReadingSection(selected, locator = visible)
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
        observeBookHighlights(selected)
        val openedAt = System.currentTimeMillis()
        lifecycleScope.launch { library.books.markRead(selected.id, openedAt) }
        if (selected.format !in BookFormats.comics) {
            lifecycleScope.launch {
                val measured = if (selected.format == "PDF") {
                    ListeningEstimate.measurePdf(this@ReaderActivity, library, selected)
                } else {
                    publication?.let { ListeningEstimate.measure(this@ReaderActivity, library, selected, it) }
                }
                if (!isDestroyed && book?.id == selected.id) {
                    bookLength = measured
                }
            }
            lifecycleScope.launch(Dispatchers.IO) {
                SpeechVoiceCache.getOrLoad(applicationContext)
            }
        }
        if (selected.format == "PDF" && page in 1..pages) {
            val openingPage = page
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { PdfSpeech.layout(applicationContext, library.file(selected), openingPage) }
            }
        }
        placeJumpReturnOverlay()
    }

    private fun currentTopInset(): Int =
        if (header.isVisible) (header.bottom - container.top - container.paddingTop).coerceAtLeast(0) else 0

    private fun currentBottomInset(): Int =
        if (footer.isVisible) (container.bottom - container.paddingBottom - footer.top).coerceAtLeast(0) else 0

    private fun clearBrowseDeferral() {
        browseResumeJob?.cancel()
        browseResumeJob = null
        recenterJob?.cancel()
        recenterJob = null
        userInteracting = false
        speechFollowDeferred = false
    }

    private fun onUserInteractionStart() {
        pdf?.cancelAutoCenter()
        epubScroll?.cancelAutoScroll()
        pendingProgrammaticEpubTarget = null
        programmaticEpubUntilMs = 0L
        if (!ready || !listening || searchActive) return
        userInteracting = true
        speechFollowDeferred = true
        browseResumeJob?.cancel()
        browseResumeJob = null
        recenterJob?.cancel()
        recenterJob = null
    }

    private fun onUserInteractionEnd() {
        if (!userInteracting) return
        userInteracting = false
        scheduleBrowseResume()
    }

    private fun onUserBrowsed() {
        if (!ready || !listening || searchActive) return
        pdf?.cancelAutoCenter()
        epubScroll?.cancelAutoScroll()
        pendingProgrammaticEpubTarget = null
        programmaticEpubUntilMs = 0L
        speechFollowDeferred = true
        recenterJob?.cancel()
        recenterJob = null
        scheduleBrowseResume()
    }

    private fun scheduleBrowseResume() {
        browseResumeJob?.cancel()
        browseResumeJob = null
        if (!speechFollowDeferred || searchActive || userInteracting || !listening) return
        if (latestSpeechStatus != SpeechStatus.PLAYING) return
        browseResumeJob = lifecycleScope.launch {
            delay(speechBrowseIdleTimeoutMs)
            if (!speechFollowDeferred || searchActive || userInteracting || !listening) return@launch
            if (latestSpeechStatus != SpeechStatus.PLAYING) return@launch
            speechFollowDeferred = false
            recenterOnSpeech(animate = animatorsEnabled())
        }
    }

    private fun markProgrammaticEpubNavigation(target: Locator) {
        pendingProgrammaticEpubTarget = target
        programmaticEpubUntilMs = SystemClock.elapsedRealtime() + 1_000L
    }

    private fun consumeProgrammaticEpubNavigation(locator: Locator): Boolean {
        val expected = pendingProgrammaticEpubTarget ?: return false
        if (SystemClock.elapsedRealtime() > programmaticEpubUntilMs) {
            pendingProgrammaticEpubTarget = null
            programmaticEpubUntilMs = 0L
            return false
        }
        if (!locator.href.removeFragment().isEquivalent(expected.href.removeFragment())) return false
        val expectedProg = expected.locations.progression
        val actualProg = locator.locations.progression
        if (expectedProg != null && actualProg != null && kotlin.math.abs(actualProg - expectedProg) > 0.025) {
            return false
        }
        if (expectedProg != null) {
            pendingProgrammaticEpubTarget = null
            programmaticEpubUntilMs = 0L
        }
        return true
    }

    private fun speechTargetLocator(passage: Locator, wordOffset: Int): Locator {
        val quote = passage.text.highlight.orEmpty()
        if (quote.isEmpty()) return passage
        val offset = wordOffset.coerceIn(0, (quote.length - 1).coerceAtLeast(0))
        return passage.copy(text = Locator.Text(
            before = passage.text.before.orEmpty() + quote.take(offset),
            highlight = quote.drop(offset).take(32),
            after = quote.drop(offset + 32) + passage.text.after.orEmpty(),
        ))
    }

    private suspend fun centerPdfOnSpeech(
        selected: Book,
        viewer: PdfReadingView,
        passage: Locator,
        spokenPage: Int,
        wordOffset: Int,
        animate: Boolean,
    ) {
        val layout = pdfText(selected, spokenPage)
        val rects = if (highlightedPage == spokenPage && decorated == passage && highlight.isNotEmpty()) highlight
            else layout?.rectangles(passage).orEmpty()
        highlightedPage = spokenPage
        highlight = rects
        viewer.invalidate()
        if (searchActive || speechFollowDeferred) return
        val topInset = currentTopInset()
        val bottomInset = currentBottomInset()
        val wordRect = if (viewer.isHighlightTallerThanViewport(spokenPage, rects, topInset, bottomInset)) {
            layout?.wordRectangle(passage, wordOffset)
        } else null
        val applied = viewer.centerOnHighlight(spokenPage, rects, wordRect, topInset, bottomInset, animate)
        if (!applied) {
            viewer.post {
                if (!isDestroyed && !searchActive && !speechFollowDeferred && highlightedPage == spokenPage) {
                    viewer.centerOnHighlight(
                        spokenPage, highlight, wordRect,
                        currentTopInset(), currentBottomInset(), animate = false,
                    )
                }
            }
        }
    }

    private fun recenterOnSpeech(animate: Boolean) {
        val selected = book ?: return
        val passage = latestSpeechPassage ?: return
        if (searchActive || !listening) return
        val offset = latestSpeechWordOffset
        val accentColor = appearance.secondary.highlight.toArgb()
        epubScroll?.follow(
            passage, offset, align = true, color = accentColor,
            follow = true, animate = animate,
            topInsetPx = currentTopInset(), bottomInsetPx = currentBottomInset(),
        )
        epub?.let { reader ->
            speechPageSession++
            val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
            if (fixed) {
                if (passage.href != reader.currentLocator.value.href) {
                    markProgrammaticEpubNavigation(passage)
                    reader.go(passage, animated = false)
                }
            } else if (passage.href != reader.currentLocator.value.href) {
                val target = speechTargetLocator(passage, offset)
                markProgrammaticEpubNavigation(target)
                reader.go(target, animated = false)
            } else {
                recenterJob?.cancel()
                recenterJob = lifecycleScope.launch {
                    reader.followSentence(
                        speechScript, passage, offset, speechPageSession, align = true,
                        canTurnPage = { !searchActive && !speechFollowDeferred },
                        onNavigate = ::markProgrammaticEpubNavigation,
                    )
                }
            }
        }
        pdf?.let { viewer ->
            val spokenPage = passage.href.toString().removePrefix("page-").removeSuffix(".html").toIntOrNull()
            if (spokenPage != null && spokenPage in 1..pages) {
                recenterJob?.cancel()
                recenterJob = lifecycleScope.launch {
                    centerPdfOnSpeech(selected, viewer, passage, spokenPage, offset, animate)
                }
            }
        }
    }

    private suspend fun followSpeech(selected: Book) {
        var spokenHref: Url? = null
        var decoratedAccent: Accent? = null
        ReadAloudService.state.map { state ->
            updateListening(state.isListeningTo(selected))
            if (state.bookId == selected.id && state.status == SpeechStatus.ERROR && fullScreen) updateFullScreen(false)
            val status = if (state.bookId == selected.id) state.status else SpeechStatus.IDLE
            val active = status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED)
            val passage = when {
                active -> state.passage
                status == SpeechStatus.LOADING -> state.pendingPassage
                else -> null
            }
            Triple(status, passage, if (active) state.wordOffset else 0)
        }.distinctUntilChanged().combine(snapshotFlow { appearance.secondary }) { (status, passage, offset), accent ->
            SpeechFollowUpdate(status, passage, offset, accent)
        }.collect { (status, passage, offset, accent) ->
            val previousStatus = latestSpeechStatus
            latestSpeechStatus = status
            latestSpeechPassage = passage
            latestSpeechWordOffset = offset

            if (status !in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED)) {
                clearBrowseDeferral()
            } else if (status == SpeechStatus.PAUSED) {
                browseResumeJob?.cancel()
                browseResumeJob = null
            }

            val resumedPlayback = status == SpeechStatus.PLAYING && previousStatus == SpeechStatus.PAUSED && !searchActive
            if (resumedPlayback && speechFollowDeferred) {
                clearBrowseDeferral()
            }

            val changedResource = passage?.href != spokenHref
            val skippedInitial = changedResource && skipInitialSpeechAlignment
            if (skippedInitial) {
                skipInitialSpeechAlignment = false
                speechFollowDeferred = true
                scheduleBrowseResume()
            }
            val align = (changedResource && !skippedInitial) || resumedPlayback || forceSpeechAlign
            forceSpeechAlign = false
            if (changedResource) {
                spokenHref = passage?.href
                speechPageSession++
            }
            val canFollow = !searchActive && !speechFollowDeferred
            val animate = animatorsEnabled() && !align
            epub?.let { reader ->
                if (passage != null && canFollow) {
                    if (align && passage.href != reader.currentLocator.value.href) {
                        val target = if (publication?.metadata?.presentation?.layout == EpubLayout.FIXED) passage
                            else speechTargetLocator(passage, offset)
                        markProgrammaticEpubNavigation(target)
                        reader.go(target, animated = false)
                    } else if (publication?.metadata?.presentation?.layout != EpubLayout.FIXED) {
                        reader.followSentence(
                            speechScript, passage, offset, speechPageSession, align = align,
                            canTurnPage = { !searchActive && !speechFollowDeferred },
                            onNavigate = ::markProgrammaticEpubNavigation,
                        )
                    }
                }
            }
            epubScroll?.follow(
                passage, offset, align = align, color = accent.highlight.toArgb(),
                follow = canFollow, animate = animate,
                topInsetPx = currentTopInset(), bottomInsetPx = currentBottomInset(),
            )
            if (decorated != passage || decoratedAccent != accent) {
                updateSpeechDecoration(passage, accent)
                decoratedAccent = accent
            }
            pdf?.let { viewer ->
                val spokenPage = passage?.href?.toString()?.removePrefix("page-")?.removeSuffix(".html")?.toIntOrNull()
                if (spokenPage != null && spokenPage in 1..pages) {
                    val sentenceChanged = decorated != passage || highlightedPage != spokenPage
                    if (sentenceChanged) {
                        highlightedPage = spokenPage
                        highlight = pdfText(selected, spokenPage)?.rectangles(requireNotNull(passage)).orEmpty()
                        viewer.invalidate()
                    }
                    if (canFollow) {
                        val topInset = currentTopInset()
                        val bottomInset = currentBottomInset()
                        val tall = viewer.isHighlightTallerThanViewport(spokenPage, highlight, topInset, bottomInset)
                        if (align || sentenceChanged || tall) {
                            val wordRect = if (tall) pdfText(selected, spokenPage)?.wordRectangle(requireNotNull(passage), offset)
                                else null
                            val applied = viewer.centerOnHighlight(
                                spokenPage, highlight, wordRect, topInset, bottomInset,
                                animate = animate,
                            )
                            if (!applied) {
                                viewer.post {
                                    if (!isDestroyed && !searchActive && !speechFollowDeferred && highlightedPage == spokenPage) {
                                        viewer.centerOnHighlight(
                                            spokenPage, highlight, wordRect,
                                            currentTopInset(), currentBottomInset(), animate = false,
                                        )
                                    }
                                }
                            }
                        }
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
        epub?.applyDecorations(listOfNotNull(passage?.takeUnless { searchActive }?.let {
            // The resource-specific ID lets Readium clear the previous chapter's decoration.
            Decoration("speech-$speechPageSession", it, Decoration.Style.Highlight(color))
        }), "speech")
        highlightPaint.color = ColorUtils.setAlphaComponent(color, SPEECH_HIGHLIGHT_ALPHA)
        pdf?.invalidate()
    }

    private fun SpeechState.isListeningTo(selected: Book): Boolean =
        bookId == selected.id && status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED, SpeechStatus.LOADING)

    private fun updateListening(active: Boolean) {
        if (listening != active) epubScroll?.setListening(active)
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

    private inner class ReaderContainer : FrameLayout(this@ReaderActivity) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        override fun startActionModeForChild(originalView: View, callback: ActionMode.Callback?): ActionMode? =
            super.startActionModeForChild(
                originalView,
                wrapSelectionActionMode(originalView, callback),
            )

        override fun startActionModeForChild(
            originalView: View,
            callback: ActionMode.Callback?,
            type: Int,
        ): ActionMode? = super.startActionModeForChild(
            originalView,
            wrapSelectionActionMode(originalView, callback),
            type,
        )

        private fun wrapSelectionActionMode(originalView: View, callback: ActionMode.Callback?): ActionMode.Callback? {
            if (callback == null || originalView !is WebView) return callback
            return WebSelectionActionModeCallback(originalView, callback)
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    downX = ev.x
                    downY = ev.y
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!dragging) {
                        dragging = true
                        onUserInteractionStart()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (dx * dx + dy * dy > touchSlop * touchSlop) {
                            dragging = true
                            onUserInteractionStart()
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        onUserInteractionEnd()
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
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

    private fun layoutKey(appearance: Appearance, continuous: Boolean, fixed: Boolean): String = resources.configuration.run {
        val textLayout = if (continuous) "scroll" else "overlay"
        val typography = if (fixed) "" else buildString {
            (appearance.activeCustomFont(this@ReaderActivity)?.cssFamily ?: appearance.font.cssFamily)?.let { append("/$it") }
            appearance.lineSpacing.cssLineHeight?.let { append("/lh$it") }
            appearance.pageMargins.readiumFactor?.let { append("/pm$it") }
        }
        "$screenWidthDp/$screenHeightDp/$fontScale/${appearance.percent}/$textLayout$typography"
    }

    private fun cacheReadingSection(selected: Book, locator: Locator? = null, pdfPage: Int? = null) {
        if (selected.format in BookFormats.comics) return
        val label = when {
            pdfPage != null && pdfPage > 0 -> "Page $pdfPage"
            locator != null -> navigation?.let {
                val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
                chapterTitleForLocator(it, locator, fixed)
            }
            else -> null
        }
        if (!label.isNullOrBlank()) {
            ReadAloudPrefs.setReadingSection(this, selected.id, label)
        }
    }

    private fun save(selected: Book, locator: String, progress: Double) {
        if (selected.format == "PDF") {
            cacheReadingSection(selected, pdfPage = locator.toIntOrNull())
        }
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
        val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
        if (fixed) return
        epubScroll?.setAppearance(appearance)
        if (bookHighlights.isNotEmpty()) {
            lifecycleScope.launch { syncHighlightDecorations(bookHighlights) }
        }
        val navigator = epub ?: return
        val preferences = appearance.preferences(resources.configuration, customFont = appearance.activeCustomFont(this))
        if (navigator.settings.value.theme != preferences.theme) {
            navigator.submitPreferences(preferences)
        }
    }

    private fun updateChromeShadows(dark: Boolean) {
        val colors = if (dark) {
            intArrayOf(0x52000000, 0x1A000000, Color.TRANSPARENT)
        } else {
            intArrayOf(0x24000000, 0x0A000000, Color.TRANSPARENT)
        }
        headerShadow.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
        footerShadow.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, colors)
    }

    private fun placeChromeShadows() {
        if (!::headerShadow.isInitialized || !::footerShadow.isInitialized) return
        headerShadow.translationY = header.height.toFloat()
        headerShadow.isVisible = !fullScreen && header.height > 0
        footerShadow.translationY = -footer.height.toFloat()
        footerShadow.isVisible = !fullScreen && footer.height > 0
    }

    private fun applyAppearance(choice: Appearance) {
        if (choice.invertPdfColors != appearance.invertPdfColors) {
            pdf?.apply {
                setNightMode(choice.invertPdfColors)
                invalidate()
            }
        }
        appearance = choice
        pdfSelectionPaint.color = ColorUtils.setAlphaComponent(choice.accent.highlight.toArgb(), 105)
        pdf?.invalidate()
        val configuration = resources.configuration
        val colors = choice.colors(configuration)
        val chrome = colors.readerBarSurface.toArgb()
        header.setBackgroundColor(chrome)
        footer.setBackgroundColor(chrome)
        updateChromeShadows(choice.theme.isDark(configuration))
        updateReaderBackground()
        choice.applyWindowAppearance(window)
        applyBookIcon(choice)
    }

    private fun updateReaderBackground() {
        // The root shows through the padding reserved for the camera cutout.
        val color = when {
            !fullScreen -> appearance.colors(resources.configuration).background.toArgb()
            pdf != null -> if (appearance.invertPdfColors) Color.BLACK else Color.WHITE
            epubScroll?.fixedLayout == true -> Color.WHITE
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
        val scrollReader = epubScroll
        val changeTextMode = (navigator != null || scrollReader != null) && choice.textMode != appearance.textMode
        val reflowable = publication?.let { it.metadata.presentation.layout != EpubLayout.FIXED } == true
        val changeTypography = reflowable && (
            choice.font != appearance.font ||
            choice.customFontId != appearance.customFontId ||
            choice.lineSpacing != appearance.lineSpacing ||
            choice.pageMargins != appearance.pageMargins
        )
        val reflow = reflowable && (changeTypography || choice.percent != appearance.percent)
        val repagePdf = pdf != null && choice.pdfMode != appearance.pdfMode
        if (changeTextMode || reflow || repagePdf) {
            lifecycleScope.launch {
                positionJob?.cancelAndJoin()
                val locator = navigator?.let {
                    if (changeTypography) it.bookmarkAnchor(speechScript) else it.readingAnchor(speechScript)
                } ?: scrollReader?.visiblePassage(bookmark = changeTypography)
                if (locator != null) {
                    val progress = navigator?.let { reader ->
                        publication?.let { reader.readingProgress(it, locator, requireNotNull(navigation)) }
                    } ?: locator.locations.totalProgression
                    cacheReadingSection(selected, locator = locator)
                    library.books.savePosition(selected.id, locator.toJSON().toString(), progress)
                } else if (repagePdf && pages > 0) {
                    cacheReadingSection(selected, pdfPage = page)
                    library.books.savePosition(selected.id, page.toString(), page.toDouble() / pages)
                }
                val state = ReadAloudService.state.value
                val spoken = state.passage?.takeIf { changeTypography && state.isListeningTo(selected) }
                val followingSpeech = spoken != null && !searchActive && (
                    navigator?.isSpeechVisible(speechScript, spoken, state.wordOffset)
                        ?: scrollReader?.isSpeechVisible() ?: false)
                choice.save(this@ReaderActivity)
                switchingReadingMode = if (changeTypography) !followingSpeech else repagePdf || changeTextMode
                recreate()
            }
        } else {
            choice.save(this)
            applyAppearance(choice)
            submitPageAppearance()
        }
    }

    private fun closeSearch() {
        val wasSearchJumpPushed = searchJumpPushed
        searchJumpPushed = false
        preSearchOrigin = null
        speechPageSession++
        pdfSearchJump?.cancel()
        searchMatch = null
        pdfMatchRects = emptyList()
        pdf?.invalidate()
        finding = false
        searchActive = false
        clearBrowseDeferral()
        val state = ReadAloudService.state.value
        val selected = book ?: return
        val passage = state.passage ?: return
        if (!state.isListeningTo(selected)) return
        if (wasSearchJumpPushed) jumpHistory.pop()
        latestSpeechStatus = state.status
        latestSpeechPassage = passage
        latestSpeechWordOffset = state.wordOffset
        epubScroll?.showSearch(false, null)
        epubScroll?.follow(
            passage, state.wordOffset, align = true, color = appearance.secondary.highlight.toArgb(),
            follow = true, animate = false,
            topInsetPx = currentTopInset(), bottomInsetPx = currentBottomInset(),
        )
        epub?.let { reader ->
            val target = if (publication?.metadata?.presentation?.layout == EpubLayout.FIXED) passage
                else speechTargetLocator(passage, state.wordOffset)
            markProgrammaticEpubNavigation(target)
            reader.go(target, animated = false)
        }
        passage.href.toString().removePrefix("page-").removeSuffix(".html").toIntOrNull()?.let { number ->
            pdf?.let { viewer ->
                if (number in 1..pages) {
                    val rects = if (highlightedPage == number && highlight.isNotEmpty()) highlight else emptyList()
                    if (rects.isNotEmpty()) {
                        viewer.centerOnHighlight(number, rects, null, currentTopInset(), currentBottomInset(), animate = false)
                    } else {
                        viewer.runProgrammatic { viewer.jumpTo(number - 1, false) }
                        recenterJob?.cancel()
                        recenterJob = lifecycleScope.launch {
                            centerPdfOnSpeech(selected, viewer, passage, number, state.wordOffset, animate = false)
                        }
                    }
                }
            }
        }
    }

    private fun jumpToPdfMatch(selected: Book, position: PdfSearchPosition) {
        val viewer = pdf ?: return
        pdfSearchJump?.cancel()
        pdfSearchJump = lifecycleScope.launch {
            val bounds = withContext(Dispatchers.IO) {
                try {
                    PdfSpeech.matchBounds(this@ReaderActivity, library.file(selected), position)
                } catch (_: java.io.IOException) {
                    emptyList()
                }
            }
            pdfMatchRects = bounds
            if (bounds.isEmpty()) viewer.runProgrammatic { viewer.jumpTo(position.page - 1, false) }
            else viewer.jumpToMatch(position.page, bounds.first(), currentTopInset(), currentBottomInset())
            viewer.invalidate()
        }
    }

    private fun saveBookmark(selected: Book) {
        if (savingBookmark || bookmarkJump?.isActive == true) return
        savingBookmark = true
        bookmarkMessage = null
        lifecycleScope.launch {
            try {
                val bookmark = if (selected.format == "PDF") {
                    page.takeIf { it in 1..pages }?.let { Bookmark(selected.id, it.toString(), it.toString(), "Page $it") }
                } else {
                    val navigator = epub
                    val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
                    val location = withTimeoutOrNull(2500) {
                        if (navigator != null && !fixed) navigator.bookmarkAnchor(speechScript)
                        else navigator?.currentLocator?.value ?: epubScroll?.visiblePassage(bookmark = true)
                    } ?: readingLocation
                    location?.let { bookmarkForLocation(selected, it, fixed) }
                }
                bookmarkMessage = when {
                    bookmark == null -> "This spot is still loading. Try again in a moment."
                    library.books.addBookmark(bookmark) == -1L -> "This spot is already bookmarked."
                    else -> "Bookmark saved."
                }
            } finally {
                savingBookmark = false
            }
        }
    }

    private fun bookmarkForLocation(selected: Book, location: Locator, fixed: Boolean): Bookmark {
        val label = location.text.highlight?.trim()?.takeIf { it.isNotEmpty() }
            ?: location.title?.takeIf { it.isNotBlank() }
            ?: navigation?.indexOf(location.href)?.takeIf { it >= 0 }?.let { if (fixed) "Page ${it + 1}" else "Section ${it + 1}" }
            ?: "Saved spot"
        val attributes = location.locations.otherLocations - listOf(
            "scrollOffset", "scrollWidth", "scrollFont", "scrollFontFamily", "scrollLineHeight", "scrollMarginPx",
        )
        val target = location.copy(locations = location.locations.copy(
            fragments = if ("bookmarkOffset" in attributes) emptyList() else location.locations.fragments,
            otherLocations = attributes,
        ))
        val anchor = when {
            fixed -> listOf(target.href.removeFragment().toString())
            "bookmarkOffset" in attributes ->
                listOf(target.href.removeFragment().toString(), attributes["cssSelector"], attributes["bookmarkOffset"])
            else -> listOf(target.href.toString(), target.locations.fragments, target.locations.progression)
        }
        return Bookmark(selected.id, org.json.JSONArray(anchor).toString(), target.toJSON().toString(), label)
    }

    private fun openBookmark(bookmark: Bookmark) {
        showingBookmarks = false
        bookmarkJump?.cancel()
        onUserBrowsed()
        if (pdf != null) {
            bookmark.locator.toIntOrNull()?.takeIf { it in 1..pages }?.let { targetPage ->
                if (targetPage != page) recordJumpOrigin()
                pdf?.jumpTo(targetPage - 1, false)
            }
            return
        }
        val target = Locator.fromJSON(JSONObject(bookmark.locator)) ?: return
        captureCurrentJumpOrigin()?.let { origin ->
            val destination = JumpOrigin(locatorJson = target.toJSON().toString(), label = bookmark.label)
            if (!JumpHistory.isSameSpot(origin, destination)) {
                recordJumpOrigin(origin)
            }
        }
        epubScroll?.go(target)
        epub?.let { navigator ->
            bookmarkJump = lifecycleScope.launch { navigator.goToBookmark(speechScript, target) }
        }
    }

    private fun observeBookHighlights(selected: Book) {
        highlightsJob?.cancel()
        highlightsJob = lifecycleScope.launch {
            library.books.observeHighlights(selected.id).collect { list ->
                val sorted = NotesExporter.sortForReadingOrder(list, publication)
                bookHighlights = sorted
                if (selected.format == "PDF") {
                    pdfHighlightsByPage = PdfHighlights.groupByPage(sorted)
                    pdf?.invalidate()
                } else {
                    syncHighlightDecorations(sorted)
                }
            }
        }
    }

    private suspend fun syncHighlightDecorations(highlights: List<Highlight>) {
        val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
        val pageTheme = appearance.pageTheme(resources.configuration, fixed)
        val darkPage = pageTheme == Theme.DARK
        epubScroll?.setHighlights(highlights, pageTheme)
        epub?.applyDecorations(
            highlights.mapNotNull { item ->
                runCatching { Locator.fromJSON(JSONObject(item.locator)) }.getOrNull()?.let { loc ->
                    val color = HighlightColor.fromName(item.color)
                    Decoration(
                        id = "highlight-${item.id}",
                        locator = loc,
                        style = EditorialHighlightStyle(
                            ink = color.inkArgb(darkPage),
                            line = color.lineArgb(darkPage),
                            cap = color.capArgb(darkPage),
                            pageBackground = pageTheme.backgroundColor,
                            hasNote = item.note.isNotBlank(),
                        ),
                        extras = mapOf("highlightId" to item.id),
                    )
                }
            },
            "highlights",
        )
    }

    private fun openHighlightEditorById(id: Long): Boolean {
        val existing = bookHighlights.firstOrNull { it.id == id } ?: return false
        highlightEditor = HighlightEditorState(
            existing = existing,
            bookId = existing.bookId,
            anchor = existing.anchor,
            href = existing.href,
            locator = existing.locator,
            quote = existing.quote,
            chapter = existing.chapter,
            initialColor = HighlightColor.fromName(existing.color),
            initialNote = existing.note,
        )
        return true
    }

    private fun openHighlight(item: Highlight) {
        showingBookmarks = false
        bookmarkJump?.cancel()
        onUserBrowsed()
        val viewer = pdf
        if (viewer != null) {
            val geo = PdfHighlights.parse(item) ?: return
            val targetPage = geo.page.coerceIn(1, pages.coerceAtLeast(1))
            if (targetPage != page) recordJumpOrigin()
            val rect = geo.boundingRect()
            if (rect != null) {
                viewer.jumpToMatch(targetPage, rect, currentTopInset(), currentBottomInset())
            } else {
                viewer.runProgrammatic { viewer.jumpTo(targetPage - 1, false) }
            }
            viewer.invalidate()
            return
        }
        val target = runCatching { Locator.fromJSON(JSONObject(item.locator)) }.getOrNull() ?: return
        captureCurrentJumpOrigin()?.let { origin ->
            val destination = JumpOrigin(
                locatorJson = target.toJSON().toString(),
                label = item.chapter.ifBlank { item.quote.take(36) },
            )
            if (!JumpHistory.isSameSpot(origin, destination)) {
                recordJumpOrigin(origin)
            }
        }
        epubScroll?.go(target)
        epub?.let { navigator ->
            bookmarkJump = lifecycleScope.launch { navigator.goToHighlight(speechScript, target) }
        }
    }

    private fun saveHighlightFromEditor(state: HighlightEditorState, color: HighlightColor, note: String) {
        highlightEditor = null
        HighlightColor.savePreferred(this, color)
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val existing = state.existing ?: library.books.findHighlight(state.bookId, state.anchor)
            if (existing != null) {
                library.books.updateHighlight(
                    existing.copy(
                        color = color.name,
                        note = note,
                        updatedAt = now,
                    )
                )
            } else {
                library.books.insertHighlight(
                    Highlight(
                        bookId = state.bookId,
                        anchor = state.anchor,
                        href = state.href,
                        locator = state.locator,
                        quote = state.quote,
                        note = note,
                        color = color.name,
                        chapter = state.chapter,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
            }
        }
    }

    private fun deleteHighlight(item: Highlight) {
        if (highlightEditor?.existing?.id == item.id) {
            highlightEditor = null
        }
        lifecycleScope.launch {
            library.books.deleteHighlight(item)
        }
    }

    private fun startHighlightFromSelection(webView: WebView, mode: ActionMode) {
        val selected = book ?: return
        val opened = publication ?: return
        if (selected.format == "PDF") return
        highlightSelectionJob?.cancel()
        if (webView is EpubScrollView) {
            webView.readSelectionAnchor { anchorJson ->
                mode.finish()
                clearWebViewSelection(webView)
                if (isFinishing || isDestroyed || anchorJson == null) return@readSelectionAnchor
                val pageIndex = anchorJson.optInt("page", -1)
                val base = webView.locatorForPageIndex(pageIndex) ?: readingLocation ?: return@readSelectionAnchor
                openHighlightEditorFromAnchor(selected, opened, base, anchorJson, null)
            }
            return
        }
        highlightSelectionJob = lifecycleScope.launch {
            val navigator = epub
            val readiumSelection = runCatching { navigator?.currentSelection() }.getOrNull()
            val anchorJson = webView.readSelectionAnchor(speechScript)
            mode.finish()
            clearWebViewSelection(webView)
            if (isFinishing || isDestroyed) return@launch
            val webHref = webView.url?.let { rawUrl ->
                val path = Uri.parse(rawUrl).path.orEmpty()
                opened.readingOrder.firstOrNull {
                    path.endsWith("/" + Uri.decode(it.url().toString()).trimStart('/'))
                }?.let(opened::locatorFromLink)
            }
            val base = readiumSelection?.locator ?: webHref ?: navigator?.currentLocator?.value ?: readingLocation ?: return@launch
            openHighlightEditorFromAnchor(selected, opened, base, anchorJson, readiumSelection?.locator)
        }
    }

    private fun openHighlightEditorFromAnchor(
        selected: Book,
        opened: Publication,
        base: Locator,
        anchorJson: JSONObject?,
        readiumLocator: Locator?,
    ) {
        val quote = anchorJson?.optString("quote")?.takeIf { it.isNotBlank() }
            ?: readiumLocator?.text?.highlight?.trim()?.takeIf { it.isNotBlank() }
            ?: return
        val hrefClean = base.href.removeFragment().toString()
        val start = anchorJson?.optInt("start", -1)?.takeIf { it >= 0 }
        val length = anchorJson?.optInt("length", 0)?.takeIf { it > 0 }
        val selector = anchorJson?.optString("selector")?.takeIf { it.isNotBlank() }
            ?: readiumLocator?.locations?.get("cssSelector") as? String
        val bodyQuote = anchorJson?.optString("bodyQuote")?.takeIf { it.isNotBlank() }
        val occurrence = anchorJson?.optInt("occurrence", 0) ?: 0
        val domQuote = anchorJson?.optString("domQuote")?.takeIf { it.isNotBlank() }
            ?: readiumLocator?.text?.highlight
            ?: quote
        val domBefore = anchorJson?.optString("domBefore")
            ?: readiumLocator?.text?.before
        val domAfter = anchorJson?.optString("domAfter")
            ?: readiumLocator?.text?.after
        val extraLocations = buildMap<String, Any> {
            putAll(base.locations.otherLocations)
            selector?.let { put("cssSelector", it) }
            start?.let { put("highlightStart", it) }
            length?.let { put("highlightLength", it) }
            bodyQuote?.let { put("highlightBodyQuote", it) }
            if (anchorJson != null) put("highlightOccurrence", occurrence)
        }
        val progression = anchorJson?.optDouble("progression")?.takeIf { it.isFinite() && it in 0.0..1.0 }
            ?: base.locations.progression
        val text = if (readiumLocator != null && !readiumLocator.text.highlight.isNullOrBlank()) {
            readiumLocator.text
        } else {
            Locator.Text(before = domBefore, highlight = domQuote, after = domAfter)
        }
        val locator = base.copy(
            locations = base.locations.copy(
                progression = progression,
                otherLocations = extraLocations,
            ),
            text = text,
        )
        val anchorKey = if (start != null && length != null) {
            JSONArray(listOf(hrefClean, start, length)).toString()
        } else {
            JSONArray(listOf(hrefClean, domQuote, domBefore.orEmpty())).toString()
        }
        val fixed = opened.metadata.presentation.layout == EpubLayout.FIXED
        val chapter = chapterTitleForLocator(requireNotNull(navigation), locator, fixed)
        lifecycleScope.launch {
            val existing = library.books.findHighlight(selected.id, anchorKey)
            if (isFinishing || isDestroyed) return@launch
            highlightEditor = HighlightEditorState(
                existing = existing,
                bookId = selected.id,
                anchor = anchorKey,
                href = hrefClean,
                locator = locator.toJSON().toString(),
                quote = existing?.quote ?: quote,
                chapter = existing?.chapter?.ifBlank { chapter } ?: chapter,
                initialColor = existing?.let { HighlightColor.fromName(it.color) }
                    ?: HighlightColor.loadPreferred(this@ReaderActivity),
                initialNote = existing?.note.orEmpty(),
            )
        }
    }

    private fun startNotesExport(format: ExportFormat) {
        val selected = book ?: return
        showingExportDialog = false
        lifecycleScope.launch {
            val bookmarks = library.books.observeBookmarks(selected.id).first()
            val highlights = bookHighlights
            val content = NotesExporter.format(format, selected, highlights, bookmarks)
            val fileName = NotesExporter.suggestedFileName(selected.title, format)
            val override = NotesExporter.exportLauncherOverride
            if (override != null) {
                override(format, fileName, content)
                bookmarkMessage = if (format == ExportFormat.MARKDOWN) {
                    "Exported to Markdown."
                } else {
                    "Exported to plain text."
                }
                return@launch
            }
            pendingExportContent = content
            try {
                if (format == ExportFormat.MARKDOWN) {
                    exportMarkdownLauncher.launch(fileName)
                } else {
                    exportTextLauncher.launch(fileName)
                }
            } catch (_: ActivityNotFoundException) {
                pendingExportContent = null
                bookmarkMessage = "No file picker available to save this export."
            }
        }
    }

    private fun copyNotesExport(format: ExportFormat) {
        val selected = book ?: return
        showingExportDialog = false
        lifecycleScope.launch {
            val bookmarks = library.books.observeBookmarks(selected.id).first()
            val content = NotesExporter.format(format, selected, bookHighlights, bookmarks)
            copyToClipboard(content)
            bookmarkMessage = if (format == ExportFormat.MARKDOWN) {
                "Copied notes as Markdown."
            } else {
                "Copied notes as plain text."
            }
        }
    }

    private fun finishExportToUri(uri: Uri?, format: ExportFormat) {
        val content = pendingExportContent
        pendingExportContent = null
        if (uri == null || content == null) return
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                NotesExporter.writeToUri(contentResolver, uri, content)
            }
            val message = if (result.isSuccess) {
                if (format == ExportFormat.MARKDOWN) "Exported to Markdown." else "Exported to plain text."
            } else {
                "Could not save export file."
            }
            bookmarkMessage = message
            Toast.makeText(this@ReaderActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    @Composable
    private fun ReaderDialogs() {
        val selected = book
        // Subscribe once per book. Opening a dialog never starts a query or remeasures the toolbar.
        val bookmarks by remember(selected?.id) {
            selected?.let { library.books.observeBookmarks(it.id) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
        }.collectAsState(initial = emptyList())
        if (showingBookmarks && selected != null) {
            BookmarksDialog(
                bookmarks = bookmarks,
                highlights = bookHighlights,
                supportsHighlights = true,
                saving = savingBookmark,
                message = bookmarkMessage,
                onSave = { saveBookmark(selected) },
                onOpen = ::openBookmark,
                onDelete = { bookmark ->
                    bookmarkMessage = null
                    lifecycleScope.launch { library.books.deleteBookmark(bookmark) }
                },
                onOpenHighlight = ::openHighlight,
                onEditHighlight = { item ->
                    bookmarkMessage = null
                    openHighlightEditorById(item.id)
                },
                onDeleteHighlight = { item ->
                    bookmarkMessage = null
                    deleteHighlight(item)
                },
                onExport = {
                    bookmarkMessage = null
                    showingExportDialog = true
                },
                onDismiss = { showingBookmarks = false },
            )
        }
        highlightEditor?.let { state ->
            HighlightEditorDialog(
                state = state,
                onSave = { color, note -> saveHighlightFromEditor(state, color, note) },
                onDelete = state.existing?.let { existing -> { deleteHighlight(existing) } },
                onCopyQuote = { text -> copyToClipboard(text) },
                onDismiss = { highlightEditor = null },
            )
        }
        if (showingExportDialog && selected != null) {
            ExportNotesDialog(
                highlightCount = bookHighlights.size,
                noteCount = bookHighlights.count { it.note.isNotBlank() },
                bookmarkCount = bookmarks.size,
                onExportFile = ::startNotesExport,
                onCopyAll = ::copyNotesExport,
                onDismiss = { showingExportDialog = false },
            )
        }
    }

    @Composable
    private fun ReaderAction(onClick: () -> Unit, content: @Composable () -> Unit) {
        val colors = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(10.dp)
        // Keep the full 48dp touch target around a small inset tile.
        Box(Modifier.size(48.dp).clip(shape).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(36.dp).background(colors.surfaceContainerLow, shape)
                    .border(1.dp, colors.outlineVariant, shape),
                contentAlignment = Alignment.Center,
            ) { content() }
        }
    }

    @Composable
    private fun Header() {
        val selected = book
        val opened = publication
        val hasText = selected != null && selected.format !in BookFormats.comics
        LaunchedEffect(searchActive) {
            val target = ReadAloudService.state.value.takeIf {
                selected != null && it.isListeningTo(selected)
            }?.let { state ->
                when (state.status) {
                    SpeechStatus.PLAYING, SpeechStatus.PAUSED -> state.passage
                    SpeechStatus.LOADING -> state.pendingPassage
                    else -> null
                }
            }
            updateSpeechDecoration(target, appearance.secondary)
            decorated = target.takeUnless { searchActive }
        }
        LaunchedEffect(searchSelection, searchActive) {
            val selection = searchSelection
            val locator = searchMatch?.locator
            epub?.let { reader ->
                val anchor = locator?.let {
                    if (opened?.metadata?.presentation?.layout == EpubLayout.FIXED) {
                        reader.go(it, animated = false)
                        it
                    } else reader.goToSearchMatch(speechScript, it) { searchActive && selection == searchSelection }
                }
                reader.applyDecorations(listOfNotNull(anchor?.let {
                    Decoration("search-${it.href}-${it.locations.progression}", it, Decoration.Style.Highlight(Color.rgb(255, 179, 0)))
                }), "search")
            }
            epubScroll?.showSearch(searchActive, locator)
        }
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxWidth().readerScenery(
                colors.readerBarSurface, strength = .23f, ink = colors.primary,
                placement = ScenePlacement.Header, visible = headerVisible,
            ),
        ) {
            if (!searchActive || finding) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to library", Modifier.size(22.dp))
                    }
                    Text(
                        title,
                        Modifier.weight(1f).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (ready) {
                        ReaderSky(
                            Modifier.size(24.dp).offset(y = (-7).dp),
                            visible = headerVisible, surface = colors.readerBarSurface,
                        )
                        if (hasText) ReaderAction(onClick = {
                            tapJob?.cancel()
                            clearBrowseDeferral()
                            preSearchOrigin = captureCurrentJumpOrigin()
                            searchJumpPushed = false
                            searchActive = true
                            finding = true
                        }) {
                            Icon(Icons.Default.Search, "Find in book", Modifier.size(21.dp))
                        }
                        if (!searchActive) ReaderAction(onClick = {
                            bookmarkMessage = null
                            showingBookmarks = true
                        }) {
                            Icon(painterResource(R.drawable.bookmark_outline), "Bookmarks", Modifier.size(21.dp))
                        }
                        ReaderAction(onClick = { updateFullScreen(true) }) {
                            Icon(painterResource(R.drawable.fullscreen), "Full screen", Modifier.size(20.dp))
                        }
                    }
                }
            }
            if (searchActive && selected != null) {
                FindInBookControls(
                    showingResults = finding,
                    showResults = { finding = true },
                    pdf = selected.format == "PDF",
                    search = { query ->
                        if (opened != null) searchPublication(opened, query)
                        else searchPdf(this@ReaderActivity, library.file(selected), query)
                    },
                    openMatch = { match ->
                        if (!searchJumpPushed) {
                            val origin = preSearchOrigin ?: captureCurrentJumpOrigin()
                            val samePdfPage = origin?.pdfPage != null && match.pdfMatch?.page == origin.pdfPage
                            if (origin != null && !samePdfPage) {
                                recordJumpOrigin(origin)
                                searchJumpPushed = true
                            }
                        }
                        searchSelection++
                        searchMatch = match
                        pdfMatchRects = emptyList()
                        finding = false
                        if (match.pdfMatch != null) jumpToPdfMatch(selected, match.pdfMatch)
                        else epubScroll?.go(match.locator)
                    },
                    dismiss = ::closeSearch,
                )
            }
            if (ready && hasText && (!searchActive || finding || listening)) SpeechControls(selected)
            error?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(12.dp)
                        .background(colors.errorContainer, RoundedCornerShape(10.dp)).padding(12.dp),
                    color = colors.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            HorizontalDivider(thickness = 1.dp, color = colors.outline.copy(alpha = 0.34f))
        }
    }

    @Composable
    private fun SpeechControls(selected: Book) {
        // Word callbacks update the page, but the toolbar only needs playback and timer changes.
        val playback = ReadAloudService.state.collectAsState()
        val speech by remember(playback) {
            derivedStateOf(structuralEqualityPolicy()) {
                playback.value.copy(passage = null, wordOffset = 0)
            }
        }
        val status = if (speech.bookId == selected.id) speech.status else SpeechStatus.IDLE
        val enabled = status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED, SpeechStatus.LOADING)
        val timer = if (speech.bookId == selected.id) speech.sleepTimer else SleepTimer.OFF
        val countdown = rememberSleepTimerCountdown(if (speech.bookId == selected.id) speech.sleepTimerDeadlineMs else null)
        val colors = MaterialTheme.colorScheme
        val chipShape = RoundedCornerShape(8.dp)
        LaunchedEffect(selected.id, savedListeningBookmarkRaw, enabled, ready, headerVisible, page, pages, readingLocation) {
            if (!ready || enabled || savedListeningBookmarkRaw == null) {
                resumeListeningTarget = null
                return@LaunchedEffect
            }
            if (!headerVisible) return@LaunchedEffect
            val saved = SpeechResume.parseSavedLocator(savedListeningBookmarkRaw) ?: run {
                resumeListeningTarget = null
                return@LaunchedEffect
            }
            if (selected.format == "PDF" && !SpeechResume.isPdfBookmarkReachable(saved, pages)) {
                resumeListeningTarget = null
                return@LaunchedEffect
            }
            val currentVisible = if (selected.format != "PDF" && epubScroll != null) {
                epubScroll?.visiblePassage()
            } else null
            val onCurrentPage = isSavedBookmarkOnCurrentPage(selected, saved, currentVisible)
            resumeListeningTarget = if (onCurrentPage) {
                null
            } else {
                val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
                val current = currentVisible ?: epub?.currentLocator?.value ?: epubScroll?.currentLocator?.value ?: readingLocation
                val label = SpeechResume.locationLabel(publication, saved, current, fixed, pages, navigation)
                SavedListeningTarget(saved, label)
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painterResource(R.drawable.speaker),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = if (enabled) colors.primary else colors.readerBarLabel,
                )
                Switch(
                    checked = enabled,
                    onCheckedChange = { on -> if (on) startNarration(selected) else stopNarration(selected) },
                    modifier = Modifier.scale(0.84f).semantics { contentDescription = "Read aloud" },
                )
                if (enabled) {
                    IconButton(
                        onClick = { togglePlayback(selected, status) },
                        enabled = status != SpeechStatus.LOADING,
                        modifier = Modifier.size(40.dp).semantics { contentDescription = playbackLabel(status) },
                    ) { PlaybackIcon(status) }
                    SleepTimerButton(selected, status != SpeechStatus.LOADING)
                }
                Spacer(Modifier.weight(1f))
            }
            var speedOpen by remember { mutableStateOf(false) }
            var customSpeedOpen by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(
                    shape = chipShape,
                    onClick = { speedOpen = true },
                    modifier = Modifier.heightIn(min = 38.dp).semantics { contentDescription = "Speech speed" },
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.surfaceContainerLow,
                        contentColor = colors.onSurface,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(speedLabel(speechSpeed), style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(15.dp))
                }
                DropdownMenu(
                    expanded = speedOpen,
                    onDismissRequest = { speedOpen = false },
                    modifier = Modifier.width(248.dp),
                    shape = RoundedCornerShape(14.dp),
                    containerColor = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.34f)),
                ) {
                    SpeedOptions(
                        selected, status,
                        onCustom = {
                            speedOpen = false
                            customSpeedOpen = true
                        },
                    ) { speedOpen = false }
                }
            }
            if (customSpeedOpen) {
                CustomSpeedDialog(
                    currentSpeed = speechSpeed,
                    onApply = { value ->
                        setSpeechSpeed(selected, status, value)
                        customSpeedOpen = false
                    },
                    onDismiss = { customSpeedOpen = false },
                )
            }
            OutlinedButton(
                shape = chipShape,
                onClick = { voiceDialogSource = VoiceDialogSource.TOOLBAR },
                modifier = Modifier.heightIn(min = 38.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colors.surfaceContainerLow,
                    contentColor = colors.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) { Text("Voice", style = MaterialTheme.typography.labelLarge) }
        }
        if (!enabled) {
            resumeListeningTarget?.let { target ->
                ResumeListeningChip(target) { resumeSavedNarration(selected, status) }
            }
        }
        val castCharacters by remember(selected.id) {
            library.books.observeCharacters(selected.id)
        }.collectAsState(initial = emptyList())
        val activeSpeaker = speech.activeSpeaker.takeIf { speech.bookId == selected.id && status == SpeechStatus.PLAYING }
        val activeVoiceLabel = speech.activeVoiceLabel.takeIf { speech.bookId == selected.id && status == SpeechStatus.PLAYING }
        val liveCastEnabled = remember(selected.id, liveCastDialogOpen, castCharacters.size) {
            ReadAloudPrefs.isLiveCastEnabled(this@ReaderActivity, selected.id)
        }
        Surface(
            onClick = { liveCastDialogOpen = true },
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            shape = RoundedCornerShape(8.dp),
            color = if (liveCastEnabled && castCharacters.isNotEmpty()) colors.primaryContainer else colors.surfaceContainerLow,
            contentColor = if (liveCastEnabled && castCharacters.isNotEmpty()) colors.onPrimaryContainer else colors.onSurfaceVariant,
            border = BorderStroke(
                1.dp,
                if (liveCastEnabled && castCharacters.isNotEmpty()) colors.primary.copy(alpha = 0.45f)
                else colors.outlineVariant,
            ),
        ) {
            val label = when {
                liveCastEnabled && castCharacters.isNotEmpty() && status == SpeechStatus.PLAYING -> {
                    val who = activeSpeaker ?: "Narrator"
                    "Live Cast · $who${activeVoiceLabel?.let { " · $it" }.orEmpty()}"
                }
                liveCastEnabled && castCharacters.isNotEmpty() -> "Live Cast · ${castCharacters.size} voices"
                else -> "Live Cast"
            }
            Text(
                label,
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (enabled && timer != SleepTimer.OFF) {
            var timerOpen by remember { mutableStateOf(false) }
            Surface(
                onClick = { timerOpen = true },
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                shape = RoundedCornerShape(8.dp),
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(painterResource(R.drawable.sleep_timer), null, Modifier.size(15.dp), tint = colors.onPrimaryContainer)
                    Text(
                        if (countdown != null) "Sleep timer · $countdown" else "Sleep timer · ${timer.label}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onPrimaryContainer,
                        maxLines = 1,
                    )
                }
            }
            if (timerOpen) SleepTimerDialog(selected) { timerOpen = false }
        }
        if (status == SpeechStatus.ERROR) speech.message?.let {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                    .background(colors.errorContainer, RoundedCornerShape(10.dp)).padding(12.dp),
            ) {
                Text(it, color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                if (speech.needsVoiceSetup) {
                    TextButton(onClick = { openSpeechSettings() }) { Text("Speech settings") }
                }
            }
        }
        if (voiceDialogSource == VoiceDialogSource.TOOLBAR) BookVoiceDialog(selected)
        if (liveCastDialogOpen) BookLiveCastDialog(selected)
        var claraDismissed by remember { mutableStateOf(ReadAloudPrefs.isClaraPromptDismissed(this@ReaderActivity)) }
        var hasCustomVoices by remember(voiceDialogSource, liveCastDialogOpen) {
            mutableStateOf(CustomVoices.list(this@ReaderActivity).isNotEmpty())
        }
        var installingClara by remember { mutableStateOf(false) }
        var claraStatus by remember { mutableStateOf<String?>(null) }
        var claraError by remember { mutableStateOf<String?>(null) }
        fun installClaraUris(uris: List<Uri>) {
            if (uris.isEmpty() || installingClara) return
            installingClara = true
            claraStatus = null
            claraError = null
            lifecycleScope.launch {
                try {
                    val installed = CustomVoices.install(this@ReaderActivity, uris)
                    val pref = installed.preferenceValue(0)
                    ReadAloudPrefs.setDefaultNarratorVoice(this@ReaderActivity, pref)
                    ReadAloudPrefs.setClaraPromptDismissed(this@ReaderActivity, true)
                    ReadAloudService.settings(this@ReaderActivity).edit()
                        .putString(speechVoiceKey(selected.id), pref)
                        .apply()
                    if (ReadAloudService.state.value.bookId == selected.id) {
                        ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.VOICE)
                    }
                    hasCustomVoices = true
                    claraDismissed = true
                    claraStatus = "Installed “${installed.name}” — set as default narrator."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    claraError = e.message ?: "This voice file is invalid and was not installed."
                } finally {
                    installingClara = false
                }
            }
        }
        val claraPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            pickingCustomVoice = false
            installClaraUris(uris)
        }
        if (!enabled && !hasCustomVoices && !claraDismissed) {
            ClaraSetupPromptCard(
                installing = installingClara,
                onDownload = { CustomVoices.openVoicePackDownload(this@ReaderActivity, CustomVoices.DEFAULT_CLARA_PACK.downloadUrl) },
                onImport = {
                    val override = CustomVoices.voiceImportOverride
                    if (override != null) {
                        override()?.let(::installClaraUris)
                    } else {
                        pickingCustomVoice = true
                        claraPicker.launch(CustomVoices.PICKER_MIME_TYPES)
                    }
                },
                onMorePacks = { voiceDialogSource = VoiceDialogSource.TOOLBAR },
                onDismiss = {
                    claraDismissed = true
                    ReadAloudPrefs.setClaraPromptDismissed(this@ReaderActivity, true)
                },
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            )
        }
        claraStatus?.let {
            Text(
                it,
                Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.primary,
            )
        }
        claraError?.let {
            Text(
                it,
                Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
    }

    @Composable
    private fun PlaybackControls(selected: Book) {
        val status by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) it.status else SpeechStatus.IDLE
        }.distinctUntilChanged() }.collectAsState(initial = SpeechStatus.LOADING)
        val timerState by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) it.sleepTimer to it.sleepTimerDeadlineMs else SleepTimer.OFF to null
        }.distinctUntilChanged() }.collectAsState(initial = SleepTimer.OFF to null)
        val (timer, deadlineMs) = timerState
        val countdown = rememberSleepTimerCountdown(deadlineMs)
        var menuOpen by remember { mutableStateOf(false) }
        var choosingSpeed by remember { mutableStateOf(false) }
        var choosingCustomSpeed by remember { mutableStateOf(false) }
        var choosingTimer by remember { mutableStateOf(false) }
        val canNavigate = status == SpeechStatus.PLAYING || status == SpeechStatus.PAUSED
        val dockCastChars by remember(selected.id) {
            library.books.observeCharacters(selected.id)
        }.collectAsState(initial = emptyList())
        val dockLiveSpeaking by remember(selected.id) {
            ReadAloudService.state.map {
                if (it.bookId == selected.id && it.status == SpeechStatus.PLAYING) {
                    it.activeSpeaker to it.activeVoiceLabel
                } else null
            }.distinctUntilChanged()
        }.collectAsState(initial = null)
        val dockCastEnabled = remember(selected.id, liveCastDialogOpen, dockCastChars.size) {
            ReadAloudPrefs.isLiveCastEnabled(this@ReaderActivity, selected.id)
        }
        val showLiveSpeakerInPill = status == SpeechStatus.PLAYING && dockCastEnabled && dockCastChars.isNotEmpty()
        val liveSpeakerText = dockLiveSpeaking?.first ?: "Narrator"
        val liveVoiceText = dockLiveSpeaking?.second
        val liveBadgeText = if (!liveVoiceText.isNullOrBlank()) "$liveSpeakerText · $liveVoiceText" else liveSpeakerText
        val accent = LocalAccent.current
        val chipShape = RoundedCornerShape(8.dp)
        Box(Modifier.padding(10.dp)) {
            Surface(
                onClick = {
                    choosingSpeed = false
                    menuOpen = !menuOpen
                },
                modifier = Modifier.widthIn(min = 76.dp).semantics {
                    contentDescription = "Playback controls"
                    stateDescription = when {
                        menuOpen -> "Expanded"
                        showLiveSpeakerInPill && countdown != null -> "Collapsed, speaking $liveBadgeText, sleep timer $countdown"
                        showLiveSpeakerInPill -> "Collapsed, speaking $liveBadgeText"
                        countdown != null -> "Collapsed, sleep timer $countdown"
                        timer != SleepTimer.OFF -> "Collapsed, sleep timer ${timer.label}"
                        else -> "Collapsed"
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = accent.darkBrand,
                contentColor = ComposeColor.White,
                border = BorderStroke(
                    width = if (status == SpeechStatus.PLAYING) 1.5.dp else 1.dp,
                    color = accent.lightBrand.copy(alpha = if (status == SpeechStatus.PLAYING) .9f else .46f),
                ),
                shadowElevation = if (status == SpeechStatus.PLAYING) 8.dp else 6.dp,
            ) {
                Row(
                    Modifier.readerScenery(
                        accent.darkBrand, strength = .26f, placement = ScenePlacement.Playback, visible = !headerVisible,
                    ).heightIn(min = 44.dp).padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                ) {
                    if (status == SpeechStatus.PLAYING) {
                        AnimatedAudioWave(
                            playing = !headerVisible,
                            color = accent.lightBrand,
                            modifier = Modifier.size(width = 16.dp, height = 16.dp),
                        )
                    } else {
                        Icon(
                            painterResource(R.drawable.speaker),
                            null,
                            Modifier.size(20.dp),
                            tint = ComposeColor.White,
                        )
                    }
                    if (showLiveSpeakerInPill) {
                        Text(
                            liveBadgeText,
                            modifier = Modifier.widthIn(max = if (countdown != null) 125.dp else 185.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = ComposeColor.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (countdown != null) {
                        Icon(
                            painterResource(R.drawable.sleep_timer),
                            null,
                            Modifier.size(15.dp),
                            tint = accent.lightBrand,
                        )
                        Text(
                            countdown,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = ComposeColor.White,
                            maxLines = 1,
                        )
                    } else if (timer == SleepTimer.CHAPTER) {
                        Icon(
                            painterResource(R.drawable.sleep_timer),
                            null,
                            Modifier.size(15.dp),
                            tint = accent.lightBrand,
                        )
                    }
                    ReaderSky(Modifier.size(22.dp).offset(y = (-6).dp), visible = !headerVisible)
                    Icon(
                        if (menuOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        null,
                        Modifier.size(18.dp),
                        tint = ComposeColor.White,
                    )
                }
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.width(248.dp).readerScenery(
                    accent.darkBrand, strength = .32f, placement = ScenePlacement.Playback, visible = menuOpen,
                ),
                shape = RoundedCornerShape(16.dp),
                containerColor = accent.darkBrand,
                border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = .46f)),
            ) {
                CompositionLocalProvider(LocalContentColor provides ComposeColor.White) {
                    if (choosingSpeed) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { choosingSpeed = false },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to playback controls", Modifier.size(19.dp))
                            }
                            Text("Speed", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ComposeColor.White)
                            ReaderSky(Modifier.padding(end = 8.dp).size(36.dp))
                        }
                        HorizontalDivider(color = accent.lightBrand.copy(alpha = .3f))
                        SpeedOptions(
                            selected, status,
                            onCustom = {
                                menuOpen = false
                                choosingSpeed = false
                                choosingCustomSpeed = true
                            },
                        ) { menuOpen = false }
                    } else {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    enabled = canNavigate,
                                    onClick = {
                                        clearBrowseDeferral()
                                        forceSpeechAlign = true
                                        ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.PREVIOUS_SENTENCE)
                                    },
                                ) { Icon(painterResource(R.drawable.sentence_chevron_back), stringResource(R.string.previous_sentence)) }
                                FilledIconButton(
                                    enabled = canNavigate,
                                    onClick = {
                                        togglePlayback(selected, status)
                                        menuOpen = false
                                    },
                                    modifier = Modifier.size(44.dp).semantics { contentDescription = playbackLabel(status) },
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = accent.lightBrand,
                                        contentColor = accent.darkBrand,
                                        disabledContainerColor = ComposeColor.White.copy(alpha = .12f),
                                        disabledContentColor = ComposeColor.White.copy(alpha = .48f),
                                    ),
                                ) { PlaybackIcon(status) }
                                // Keep Next in the transport group. The sky sits above its trailing
                                // edge and doesn't take a full button slot between Next and Stop.
                                Box(Modifier.width(56.dp), contentAlignment = Alignment.CenterStart) {
                                    IconButton(
                                        enabled = canNavigate,
                                        onClick = {
                                            clearBrowseDeferral()
                                            forceSpeechAlign = true
                                            ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.NEXT_SENTENCE)
                                        },
                                    ) { Icon(painterResource(R.drawable.sentence_chevron_forward), stringResource(R.string.next_sentence)) }
                                    ReaderSky(
                                        Modifier.align(Alignment.CenterEnd).size(38.dp).offset(x = 7.dp, y = (-20).dp),
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        menuOpen = false
                                        stopNarration(selected)
                                        updateFullScreen(false)
                                    },
                                    modifier = Modifier.size(40.dp),
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = ComposeColor.White.copy(alpha = .16f).compositeOver(accent.darkBrand),
                                        contentColor = ComposeColor.White,
                                    ),
                                ) { Icon(painterResource(R.drawable.stop), stringResource(R.string.stop_narration), Modifier.size(18.dp)) }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { choosingSpeed = true },
                                    modifier = Modifier.heightIn(min = 38.dp).semantics { contentDescription = "Speech speed" },
                                    shape = chipShape,
                                    border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = .4f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = ComposeColor.Black.copy(alpha = .18f),
                                        contentColor = ComposeColor.White,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(speedLabel(speechSpeed), style = MaterialTheme.typography.labelLarge)
                                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(14.dp))
                                }
                                SleepTimerButton(selected, canNavigate, activeTint = accent.lightBrand) {
                                    menuOpen = false
                                    choosingTimer = true
                                }
                                OutlinedButton(
                                    enabled = status != SpeechStatus.LOADING,
                                    onClick = {
                                        menuOpen = false
                                        voiceDialogSource = VoiceDialogSource.PLAYBACK
                                    },
                                    modifier = Modifier.heightIn(min = 38.dp),
                                    shape = chipShape,
                                    border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = .4f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = ComposeColor.Black.copy(alpha = .18f),
                                        contentColor = ComposeColor.White,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Voice", style = MaterialTheme.typography.labelLarge) }
                                IconButton(
                                    onClick = {
                                        menuOpen = false
                                        updateFullScreen(false)
                                    },
                                    modifier = Modifier.size(38.dp),
                                ) { Icon(painterResource(R.drawable.close), "Exit full screen", Modifier.size(18.dp)) }
                            }
                            if (timer != SleepTimer.OFF) {
                                Surface(
                                    onClick = {
                                        menuOpen = false
                                        choosingTimer = true
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = ComposeColor.Black.copy(alpha = .22f),
                                    contentColor = ComposeColor.White,
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(painterResource(R.drawable.sleep_timer), null, Modifier.size(16.dp), tint = ComposeColor.White)
                                        Text(
                                            if (countdown != null) "Sleep timer · $countdown" else "Sleep timer · ${timer.label}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                            color = ComposeColor.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Surface(
                                onClick = {
                                    menuOpen = false
                                    liveCastDialogOpen = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = ComposeColor.Black.copy(alpha = .22f),
                                contentColor = ComposeColor.White,
                                border = if (showLiveSpeakerInPill) BorderStroke(1.dp, accent.lightBrand.copy(alpha = .65f)) else null,
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        when {
                                            showLiveSpeakerInPill -> "Speaking: $liveBadgeText"
                                            dockCastEnabled && dockCastChars.isNotEmpty() -> "Live Cast · ${dockCastChars.size} voices"
                                            else -> "Live Cast"
                                        },
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ComposeColor.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "Manage",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent.lightBrand,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (choosingCustomSpeed) {
                CustomSpeedDialog(
                    currentSpeed = speechSpeed,
                    onApply = { value ->
                        setSpeechSpeed(selected, status, value)
                        choosingCustomSpeed = false
                    },
                    onDismiss = { choosingCustomSpeed = false },
                )
            }
            if (choosingTimer) SleepTimerDialog(selected) { choosingTimer = false }
            if (voiceDialogSource == VoiceDialogSource.PLAYBACK) BookVoiceDialog(selected)
        }
    }

    @Composable
    private fun rememberSleepTimerCountdown(deadlineMs: Long?): String? {
        var remainingMs by remember(deadlineMs) {
            mutableStateOf(deadlineMs?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0L) })
        }
        LaunchedEffect(deadlineMs) {
            if (deadlineMs == null) {
                remainingMs = null
                return@LaunchedEffect
            }
            while (true) {
                val left = (deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                remainingMs = left
                if (left == 0L) break
                val nextTick = left % 1000L
                delay(if (nextTick == 0L) 1000L else nextTick)
            }
        }
        return remainingMs?.let(::formatSleepTimerCountdown)
    }

    @Composable
    private fun SleepTimerButton(
        selected: Book,
        enabled: Boolean,
        activeTint: ComposeColor = MaterialTheme.colorScheme.primary,
        onOpen: (() -> Unit)? = null,
    ) {
        val timerState by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) it.sleepTimer to it.sleepTimerDeadlineMs else SleepTimer.OFF to null
        }.distinctUntilChanged() }.collectAsState(initial = SleepTimer.OFF to null)
        val (timer, deadlineMs) = timerState
        val countdown = rememberSleepTimerCountdown(deadlineMs)
        var open by remember { mutableStateOf(false) }
        IconButton(
            enabled = enabled,
            onClick = onOpen ?: { open = true },
            modifier = Modifier.size(40.dp).semantics {
                contentDescription = "Sleep timer"
                stateDescription = countdown?.let { "${timer.label}, $it remaining" } ?: timer.label
            },
        ) {
            Icon(
                painterResource(R.drawable.sleep_timer),
                null,
                Modifier.size(20.dp),
                tint = when {
                    !enabled -> LocalContentColor.current
                    timer != SleepTimer.OFF -> activeTint
                    else -> LocalContentColor.current
                },
            )
        }
        if (open) SleepTimerDialog(selected) { open = false }
    }

    @Composable
    private fun SleepTimerDialog(selected: Book, onDismiss: () -> Unit) {
        val settings by remember(selected.id) { ReadAloudService.state.map {
            if (it.bookId == selected.id) Triple(it.sleepTimer, it.chapterTimerAvailable, it.sleepTimerDeadlineMs)
            else Triple(SleepTimer.OFF, false, null)
        }.distinctUntilChanged() }.collectAsState(initial = Triple(SleepTimer.OFF, false, null))
        val (activeTimer, chapterAvailable, deadlineMs) = settings
        val countdown = rememberSleepTimerCountdown(deadlineMs)
        var fadeOut by remember { mutableStateOf(ReadAloudPrefs.isSleepFadeOutEnabled(this@ReaderActivity)) }
        var smartResume by remember { mutableStateOf(ReadAloudPrefs.isSmartResumeEnabled(this@ReaderActivity)) }
        val colors = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerLow,
            title = { Text("Sleep timer", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SleepTimer.entries.filter { it != SleepTimer.CHAPTER || chapterAvailable || activeTimer == it }
                        .forEach { option ->
                            val active = activeTimer == option
                            val rowShape = RoundedCornerShape(10.dp)
                            TextButton(
                                onClick = {
                                    ReadAloudService.setSleepTimer(this@ReaderActivity, selected.id, option)
                                    onDismiss()
                                },
                                shape = rowShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clip(rowShape)
                                    .background(if (active) colors.primaryContainer else ComposeColor.Transparent)
                                    .semantics { this.selected = active },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                RadioButton(selected = active, onClick = null)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    option.label,
                                    Modifier.weight(1f),
                                    color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (active && countdown != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        countdown,
                                        color = colors.onPrimaryContainer,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    HorizontalDivider(
                        Modifier.padding(vertical = 4.dp),
                        color = colors.outlineVariant.copy(alpha = 0.6f),
                    )
                    SleepOptionRow(
                        title = "Fade out volume",
                        subtitle = "Gently lower volume over the last 15 seconds",
                        checked = fadeOut,
                        onToggle = { enabled ->
                            fadeOut = enabled
                            ReadAloudService.setSleepFadeOut(this@ReaderActivity, selected.id, enabled)
                        },
                    )
                    SleepOptionRow(
                        title = "Smart resume",
                        subtitle = "Rewind one sentence after a pause or call",
                        checked = smartResume,
                        onToggle = { enabled ->
                            smartResume = enabled
                            ReadAloudPrefs.setSmartResumeEnabled(this@ReaderActivity, enabled)
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Done") }
            },
        )
    }

    @Composable
    private fun SleepOptionRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        val rowShape = RoundedCornerShape(10.dp)
        Row(
            Modifier.fillMaxWidth().clip(rowShape)
                .toggleable(checked, role = Role.Switch, onValueChange = onToggle)
                .heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = null)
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
            preferred = ReadAloudPrefs.effectiveNarratorVoice(this, selected.id), sample = sample, speed = speechSpeed,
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
                prefs.edit().apply {
                    if (voice != null) putString(key, voice) else remove(key)
                }.apply()
                if (voice == null) {
                    if (ReadAloudPrefs.getDefaultNarratorVoice(this) != null) {
                        ReadAloudPrefs.setDefaultNarratorVoice(this, null)
                    }
                } else if (ReadAloudPrefs.getDefaultNarratorVoice(this) == null) {
                    val chosen = CustomVoices.findValid(this, voice)
                    if (chosen?.engineType == CustomVoiceEngineType.SUPERTONIC) {
                        ReadAloudPrefs.setDefaultNarratorVoice(this, voice)
                    }
                }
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
            onPickingFileChanged = { pickingCustomVoice = it },
            onOpenCast = {
                voiceDialogSource = null
                liveCastDialogOpen = true
            },
        )
    }

    @Composable
    private fun BookLiveCastDialog(selected: Book) {
        val speech = ReadAloudService.state
        val initialSpeech = remember(selected.id) { speech.value.takeIf { it.bookId == selected.id } }
        val bookLocale = remember(selected.id, initialSpeech?.language) {
            initialSpeech?.language ?: publication?.metadata?.language?.locale ?: Locale.getDefault()
        }
        LiveCastDialog(
            book = selected,
            library = library,
            bookLocale = bookLocale,
            speed = speechSpeed,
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
            onOpenVoiceDialog = {
                voiceDialogSource = VoiceDialogSource.TOOLBAR
            },
            onCastChanged = {
                if (speech.value.bookId == selected.id) {
                    ReadAloudService.send(this, selected.id, SpeechCommand.CAST)
                }
            },
            onPickingFileChanged = { pickingCustomVoice = it },
            onDismiss = { liveCastDialogOpen = false },
        )
    }

    @Composable
    private fun SpeedOptions(
        selected: Book,
        status: SpeechStatus,
        onCustom: () -> Unit,
        onSelected: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        val chipShape = RoundedCornerShape(9.dp)
        val customActive = !SpeechSpeed.isPreset(speechSpeed)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val rows = SpeechSpeed.PRESETS.chunked(3)
            rows.forEachIndexed { rowIndex, row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (value in row) {
                        val active = kotlin.math.abs(value - speechSpeed) < 0.001f
                        Row(
                            modifier = Modifier.weight(1f).heightIn(min = 38.dp).clip(chipShape)
                                .background(if (active) colors.primaryContainer else colors.surfaceContainer)
                                .border(
                                    width = if (active) 1.5.dp else 1.dp,
                                    color = if (active) colors.primary else colors.outlineVariant,
                                    shape = chipShape,
                                )
                                .clickable {
                                    setSpeechSpeed(selected, status, value)
                                    onSelected()
                                }
                                .semantics { this.selected = active }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                speedLabel(value),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (active) {
                                Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.onPrimaryContainer)
                            }
                        }
                    }
                    if (rowIndex == rows.lastIndex) {
                        Row(
                            modifier = Modifier.weight((3 - row.size).coerceAtLeast(1).toFloat())
                                .heightIn(min = 38.dp).clip(chipShape)
                                .background(if (customActive) colors.primaryContainer else colors.surfaceContainer)
                                .border(
                                    width = if (customActive) 1.5.dp else 1.dp,
                                    color = if (customActive) colors.primary else colors.outlineVariant,
                                    shape = chipShape,
                                )
                                .clickable(onClick = onCustom)
                                .semantics { this.selected = customActive }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (customActive) "Custom (${speedLabel(speechSpeed)})" else "Custom…",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = if (customActive) colors.onPrimaryContainer else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (customActive) {
                                Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.onPrimaryContainer)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setSpeechSpeed(selected: Book, status: SpeechStatus, value: Float) {
        val sanitized = SpeechSpeed.sanitize(value)
        speechSpeed = sanitized
        ReadAloudService.settings(this).edit().putFloat("speed", sanitized).apply()
        if (status != SpeechStatus.IDLE && status != SpeechStatus.ERROR) {
            ReadAloudService.send(this, selected.id, SpeechCommand.SPEED)
        }
    }

    private suspend fun isSavedBookmarkOnCurrentPage(
        selected: Book,
        saved: Locator,
        currentOverride: Locator? = null,
    ): Boolean {
        if (selected.format == "PDF") {
            return SpeechResume.isPdfBookmarkOnPage(saved, page, pages)
        }
        val opened = publication ?: return false
        val fixed = opened.metadata.presentation.layout == EpubLayout.FIXED
        if (fixed) {
            val current = currentOverride ?: epub?.currentLocator?.value ?: epubScroll?.currentLocator?.value ?: readingLocation
            return SpeechResume.isSameResource(saved, current)
        }
        val offset = SpeechResume.savedWordOffset(saved)
        return when {
            epub != null -> {
                val current = currentOverride ?: epub?.currentLocator?.value ?: readingLocation
                SpeechResume.isSameResource(saved, current) && epub?.isSpeechVisible(speechScript, saved, offset) == true
            }
            epubScroll != null -> epubScroll?.isPassageVisible(saved, offset) == true
            else -> false
        }
    }

    private fun startNarration(selected: Book) {
        tapJob?.cancel()
        clearBrowseDeferral()
        forceSpeechAlign = true
        updateFullScreen(true)
        tapJob = lifecycleScope.launch {
            val prefs = ReadAloudService.settings(this@ReaderActivity)
            val saved = SpeechResume.parseSavedLocator(prefs.getString(selected.id, null))
            val currentVisible = if (selected.format != "PDF") {
                val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
                epub?.let { if (fixed) it.visiblePassage() else it.readingAnchor(speechScript) }
                    ?: epubScroll?.visiblePassage()
            } else null
            val onCurrentPage = saved != null && isSavedBookmarkOnCurrentPage(selected, saved, currentVisible)
            if (onCurrentPage) {
                val active = ReadAloudService.state.value
                val command = if (active.bookId == selected.id && active.status == SpeechStatus.READY) {
                    SpeechCommand.PLAY
                } else {
                    SpeechCommand.START
                }
                ReadAloudService.send(this@ReaderActivity, selected.id, command, null)
            } else {
                val start = currentVisible ?: PdfSpeech.locator(page)
                ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.START, start)
            }
        }
    }

    private fun resumeSavedNarration(selected: Book, status: SpeechStatus) {
        tapJob?.cancel()
        clearBrowseDeferral()
        forceSpeechAlign = true
        updateFullScreen(true)
        val active = ReadAloudService.state.value
        val command = if (active.bookId == selected.id && status == SpeechStatus.READY) {
            SpeechCommand.PLAY
        } else {
            SpeechCommand.START
        }
        ReadAloudService.send(this, selected.id, command, null)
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

    private fun speedLabel(speed: Float): String = SpeechSpeed.format(speed)

    @Composable
    private fun JumpReturnBar() {
        val origin = jumpHistory.current
        if (ready && !finding && listening && speechFollowDeferred && !searchActive && latestSpeechPassage != null) {
            Box(Modifier.padding(bottom = 2.dp)) {
                BackToPlayingPill(paused = latestSpeechStatus == SpeechStatus.PAUSED) {
                    clearBrowseDeferral()
                    recenterOnSpeech(animate = animatorsEnabled())
                }
            }
        } else if (ready && !finding && origin != null) {
            Box(Modifier.padding(bottom = 2.dp)) {
                JumpReturnPill(
                    label = origin.label,
                    onReturn = ::returnToPreviousLocation,
                    onDismiss = { jumpHistory.clear() },
                )
            }
        }
    }

    private fun placeJumpReturnOverlay() {
        if (!::jumpReturnOverlay.isInitialized) return
        val params = jumpReturnOverlay.layoutParams as? FrameLayout.LayoutParams ?: return
        val density = resources.displayMetrics.density
        val bottomMargin = if (!fullScreen && footer.isVisible && footer.height > 0) {
            footer.height + (8f * density).roundToInt()
        } else {
            playbackInsets.bottom + (12f * density).roundToInt()
        }
        if (params.bottomMargin != bottomMargin ||
            params.leftMargin != playbackInsets.left ||
            params.rightMargin != playbackInsets.right
        ) {
            params.bottomMargin = bottomMargin
            params.leftMargin = playbackInsets.left
            params.rightMargin = playbackInsets.right
            jumpReturnOverlay.layoutParams = params
        }
    }

    private fun jumpOriginForLocator(locator: Locator, fixedLayout: Boolean): JumpOrigin =
        JumpOrigin(
            locatorJson = locator.toJSON().toString(),
            label = chapterTitleForLocator(requireNotNull(navigation), locator, fixedLayout),
            progress = readingProgress ?: locator.locations.totalProgression,
        )

    private fun captureCurrentJumpOrigin(): JumpOrigin? {
        if (pages > 0) {
            return JumpOrigin(
                pdfPage = page,
                label = "Page $page",
                progress = ReaderScrubberMath.pdfProgressForPage(page, pages),
            )
        }
        val opened = publication ?: return null
        val current = epub?.currentLocator?.value ?: epubScroll?.currentLocator?.value ?: readingLocation ?: return null
        val fixed = opened.metadata.presentation.layout == EpubLayout.FIXED
        return jumpOriginForLocator(current, fixed)
    }

    private fun recordJumpOrigin(origin: JumpOrigin? = captureCurrentJumpOrigin()) {
        if (origin != null) jumpHistory.push(origin)
    }

    private fun returnToPreviousLocation() {
        val origin = jumpHistory.pop() ?: return
        if (searchActive) {
            speechPageSession++
            pdfSearchJump?.cancel()
            searchMatch = null
            pdfMatchRects = emptyList()
            pdf?.invalidate()
            finding = false
            searchActive = false
            searchJumpPushed = false
            preSearchOrigin = null
            epubScroll?.showSearch(false, null)
        }
        scrubJob?.cancel()
        scrubFraction = null
        awaitingScrubLocator = false
        clearSettlingScrub()
        bookmarkJump?.cancel()
        onUserBrowsed()
        if (origin.pdfPage != null) {
            pdf?.jumpTo((origin.pdfPage - 1).coerceIn(0, (pages - 1).coerceAtLeast(0)), false)
            return
        }
        val target = origin.locatorJson?.let {
            runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull()
        } ?: return
        epubScroll?.go(target)
        epub?.let { navigator ->
            val fixed = publication?.metadata?.presentation?.layout == EpubLayout.FIXED
            if (!fixed && target.locations["bookmarkOffset"] != null) {
                bookmarkJump = lifecycleScope.launch { navigator.goToBookmark(speechScript, target) }
            } else {
                navigator.go(target.copy(text = Locator.Text()), animated = false)
            }
        }
    }

    private fun startSettlingScrub(targetFraction: Float, timeoutMs: Long = 1_200L) {
        settlingScrubFraction = targetFraction
        settlingScrubJob?.cancel()
        settlingScrubJob = lifecycleScope.launch {
            delay(timeoutMs)
            settlingScrubFraction = null
            awaitingScrubLocator = false
        }
    }

    private fun clearSettlingScrub() {
        settlingScrubJob?.cancel()
        settlingScrubJob = null
        settlingScrubFraction = null
        awaitingScrubLocator = false
    }

    private fun commitScrub(targetValue: Float) {
        val value = targetValue.coerceIn(0f, 1f)
        scrubFraction = null
        if (pages > 0) {
            val targetPage = ReaderScrubberMath.pdfPageForSlider(value, pages)
            if (targetPage == page) return
            recordJumpOrigin()
            startSettlingScrub(value)
            onUserBrowsed()
            pdf?.jumpTo(targetPage - 1, false)
            return
        }
        val opened = publication ?: return
        val spine = opened.readingOrder
        if (spine.isEmpty()) return
        val fixed = opened.metadata.presentation.layout == EpubLayout.FIXED
        if (fixed) {
            val targetIndex = ReaderScrubberMath.fixedPageIndexForSlider(value, spine.size)
            val currentIndex = navigation?.indexOf(readingLocation?.href) ?: -1
            if (targetIndex == currentIndex) return
            val targetLocator = opened.locatorFromLink(spine[targetIndex]) ?: return
            recordJumpOrigin()
            startSettlingScrub(value)
            onUserBrowsed()
            epubScroll?.go(targetLocator)
            epub?.go(targetLocator, animated = false)
            return
        }
        val currentFraction = (readingProgress ?: 0.0).coerceIn(0.0, 1.0)
        if (kotlin.math.abs(value - currentFraction) < 0.015) return
        recordJumpOrigin()
        startSettlingScrub(value)
        onUserBrowsed()
        val scrollReader = epubScroll
        if (scrollReader != null) {
            val (index, prog) = ReaderScrubberMath.continuousSectionForFraction(value.toDouble(), spine.size)
            val base = opened.locatorFromLink(spine[index]) ?: return
            val target = base.copy(locations = base.locations.copy(progression = prog, totalProgression = value.toDouble()))
            scrollReader.go(target)
        } else {
            val navigator = epub ?: return
            scrubJob?.cancel()
            scrubJob = lifecycleScope.launch {
                val located = opened.locateProgression(value.toDouble())
                    ?: fallbackReflowableLocator(opened, bookLength, value.toDouble())
                if (located != null) {
                    awaitingScrubLocator = true
                    navigator.go(located, animated = false)
                } else {
                    clearSettlingScrub()
                }
            }
        }
    }

    @Composable
    private fun ReadingFooter() {
        val colors = MaterialTheme.colorScheme
        var jumping by remember { mutableStateOf(false) }
        if (jumping) {
            var input by remember { mutableStateOf("") }
            val target = input.toIntOrNull()?.takeIf { it in 1..pages }
            AlertDialog(
                onDismissRequest = { jumping = false },
                shape = RoundedCornerShape(16.dp),
                containerColor = colors.surfaceContainerLow,
                title = { Text("Go to page", style = MaterialTheme.typography.titleLarge) },
                text = {
                    OutlinedTextField(
                        input, { input = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        label = { Text("Page (1–$pages)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                },
                confirmButton = {
                    Button(
                        enabled = target != null,
                        shape = RoundedCornerShape(10.dp),
                        onClick = {
                            target?.let {
                                if (it != page) recordJumpOrigin()
                                onUserBrowsed()
                                pdf?.jumpTo(it - 1, false)
                            }
                            jumping = false
                        },
                    ) { Text("Go") }
                },
                dismissButton = {
                    TextButton(onClick = { jumping = false }, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
                },
            )
        }
        val opened = publication
        val fragment = epub
        val fixedLayout = opened?.metadata?.presentation?.layout == EpubLayout.FIXED
        val continuous = epubScroll != null
        val rawFraction = if (pages > 0) page.toDouble() / pages else readingProgress
        val isScrubbing = scrubFraction != null
        val activeScrub = scrubFraction ?: settlingScrubFraction
        val sliderValue = when {
            activeScrub != null -> activeScrub
            pages > 0 -> ReaderScrubberMath.pdfSliderValue(page, pages)
            fixedLayout && opened.readingOrder.isNotEmpty() -> {
                val index = navigation?.indexOf(readingLocation?.href)?.coerceAtLeast(0) ?: 0
                ReaderScrubberMath.fixedSliderValue(index, opened.readingOrder.size)
            }
            else -> (rawFraction ?: 0.0).toFloat().coerceIn(0f, 1f)
        }
        val displayFraction = when {
            activeScrub != null && pages > 0 ->
                ReaderScrubberMath.pdfProgressForPage(ReaderScrubberMath.pdfPageForSlider(activeScrub, pages), pages)
            activeScrub != null && fixedLayout && opened.readingOrder.isNotEmpty() ->
                (ReaderScrubberMath.fixedPageIndexForSlider(activeScrub, opened.readingOrder.size) + 1.0) / opened.readingOrder.size
            activeScrub != null -> activeScrub.toDouble()
            else -> rawFraction
        }
        val effectiveSpeed = if (listening) speechSpeed.toDouble() else 1.0
        val completedUnits = if (activeScrub != null) {
            ReaderScrubberMath.completedUnitsForScrub(
                bookLength, activeScrub.toDouble(), pages, continuous, fixedLayout, opened?.readingOrder?.size ?: 0,
            )
        } else {
            ReaderScrubberMath.completedUnitsForLocation(
                bookLength, navigation, readingLocation, readingProgress, page, pages,
            )
        }
        val remainingLabel = ReaderScrubberMath.estimatedRemaining(bookLength, completedUnits, effectiveSpeed)
        val canScrub = ready && (pages > 1 || (opened != null && (!fixedLayout || opened.readingOrder.size > 1) && opened.readingOrder.isNotEmpty()))
        val previewLabel = if (isScrubbing) {
            previewLabelForFraction(navigation, activeScrub!!.toDouble(), pages, continuous, fixedLayout, bookLength)
        } else null
        val displayPercent = ((displayFraction ?: 0.0) * 100).roundToInt().coerceIn(0, 100)
        val stateLabel = if (remainingLabel != null) "$displayPercent% read, $remainingLabel" else "$displayPercent% read"

        Column(
            Modifier.fillMaxWidth().readerScenery(
                colors.readerBarSurface, strength = .23f, ink = colors.primary,
                placement = ScenePlacement.Footer, visible = headerVisible,
            ),
        ) {
            HorizontalDivider(thickness = 1.dp, color = colors.outline.copy(alpha = 0.34f))
            if (displayFraction != null) {
                ReaderProgressScrubber(
                    value = sliderValue,
                    enabled = canScrub,
                    scrubbing = isScrubbing,
                    previewLabel = previewLabel,
                    previewPercent = displayPercent,
                    previewRemaining = remainingLabel,
                    stateLabel = stateLabel,
                    onValueChange = { if (canScrub) scrubFraction = it.coerceIn(0f, 1f) },
                    onValueChangeFinished = {
                        val target = scrubFraction ?: return@ReaderProgressScrubber
                        commitScrub(target)
                    },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pages > 0) {
                    OutlinedButton(
                        onClick = { jumping = true },
                        modifier = Modifier.heightIn(min = 40.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = colors.surfaceContainerLow,
                            contentColor = colors.onSurface,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("$page / $pages", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
                    }
                } else if (ready && opened != null) {
                    ChaptersButton(requireNotNull(navigation), readingLocation) { link ->
                        val current = fragment?.currentLocator?.value ?: epubScroll?.currentLocator?.value ?: readingLocation
                        val targetHref = link.url().removeFragment()
                        val hasFragment = link.url().toString().substringAfter('#', "").isNotEmpty()
                        val alreadyAtStart = current != null &&
                            current.href.removeFragment().isEquivalent(targetHref) &&
                            !hasFragment &&
                            (current.locations.progression ?: 0.0) < 0.02
                        if (current != null && !alreadyAtStart) {
                            recordJumpOrigin(jumpOriginForLocator(current, fixedLayout))
                        }
                        onUserBrowsed()
                        if (fragment != null) fragment.go(link) else epubScroll?.go(link)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (ready) {
                    AppearanceButton(
                        appearance,
                        ::changeAppearance,
                        showFontSize = publication != null && publication?.metadata?.presentation?.layout != EpubLayout.FIXED,
                        showPdfInversion = pdf != null,
                        showReadingMode = true,
                    )
                }
                displayFraction?.let {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "${(it * 100).roundToInt()}% read",
                            color = colors.readerBarLabel,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        if (remainingLabel != null) {
                            Text(
                                remainingLabel,
                                modifier = Modifier.semantics { contentDescription = "Estimated time remaining: $remainingLabel" },
                                color = colors.readerBarLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        ReadAloudService.settings(this).unregisterOnSharedPreferenceChangeListener(speechPrefsListener)
        pdf?.recycle()
        epubScroll?.let {
            container.removeView(it)
            it.release()
        }
        super.onDestroy()
        publication?.close()
    }

    override fun onStop() {
        clearPdfSelection()
        highlightSelectionJob?.cancel()
        highlightSelectionJob = null
        if (!pickingCustomVoice) voiceDialogSource = null
        clearBrowseDeferral()
        pdf?.cancelAutoCenter()
        epubScroll?.cancelAutoScroll()
        super.onStop()
    }

    private fun clearPdfSelection() {
        pdfSelectionJob?.cancel()
        pdfSelectionJob = null
        pdfSelection = null
        val mode = pdfActionMode
        pdfActionMode = null
        mode?.finish()
        pdf?.invalidate()
    }

    private fun showPdfSelection(viewer: PdfReadingView, selected: Book, selection: PdfTextSelection) {
        val previous = pdfActionMode
        pdfActionMode = null
        previous?.finish()
        pdfSelection = selection
        viewer.invalidate()
        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(Menu.NONE, R.id.action_copy_selection, 0, "Copy")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(Menu.NONE, R.id.action_highlight, 1, "Highlight")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(Menu.NONE, R.id.action_translate, 2, "Translate")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(Menu.NONE, R.id.action_dictionary, 3, "Dictionary")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(Menu.NONE, R.id.action_select_sentence, 4, "Sentence")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.findItem(R.id.action_select_sentence)?.isVisible = pdfSelection?.isSentence == false
                return true
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val active = pdfSelection ?: return false
                return when (item.itemId) {
                    R.id.action_highlight -> {
                        clearPdfSelection()
                        openPdfHighlightEditor(selected, active)
                        true
                    }
                    R.id.action_copy_selection -> {
                        copyToClipboard(active.text)
                        clearPdfSelection()
                        true
                    }
                    R.id.action_translate -> {
                        clearPdfSelection()
                        TextLookup.launch(this@ReaderActivity, TextLookupAction.TRANSLATE, active.text)
                        true
                    }
                    R.id.action_dictionary -> {
                        clearPdfSelection()
                        TextLookup.launch(this@ReaderActivity, TextLookupAction.DICTIONARY, active.text)
                        true
                    }
                    R.id.action_select_sentence -> {
                        pdfSelectionJob?.cancel()
                        pdfSelectionJob = lifecycleScope.launch {
                            val expanded = pdfText(selected, active.page)?.sentenceSelectionAt(active.page, active.range)
                            if (expanded != null && pdfActionMode === mode) {
                                pdfSelection = expanded
                                viewer.invalidate()
                                mode.invalidate()
                                mode.invalidateContentRect()
                            }
                        }
                        true
                    }
                    else -> false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (pdfActionMode === mode) {
                    pdfActionMode = null
                    pdfSelection = null
                    viewer.invalidate()
                }
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                val active = pdfSelection
                val rect = if (active != null) viewer.selectionViewRect(active.page, active.rects) else null
                if (rect != null) outRect.set(rect) else super.onGetContentRect(mode, view, outRect)
            }
        }
        pdfActionMode = viewer.startActionMode(callback, ActionMode.TYPE_FLOATING)
    }

    private fun openPdfHighlightEditor(selected: Book, selection: PdfTextSelection) {
        val anchorKey = PdfHighlights.anchorFor(selection.page, selection.range)
        val locatorJson = PdfHighlights.locatorJson(selection)
        val href = PdfHighlights.hrefFor(selection.page)
        val chapter = PdfHighlights.chapterLabel(selection.page)
        lifecycleScope.launch {
            val existing = library.books.findHighlight(selected.id, anchorKey)
            if (isFinishing || isDestroyed) return@launch
            highlightEditor = HighlightEditorState(
                existing = existing,
                bookId = selected.id,
                anchor = anchorKey,
                href = href,
                locator = locatorJson,
                quote = existing?.quote ?: selection.text,
                chapter = existing?.chapter?.ifBlank { chapter } ?: chapter,
                initialColor = existing?.let { HighlightColor.fromName(it.color) }
                    ?: HighlightColor.loadPreferred(this@ReaderActivity),
                initialNote = existing?.note.orEmpty(),
            )
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Selected text", text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }
    }

    private fun readWebViewSelectedText(webView: WebView, callback: (String) -> Unit) {
        if (webView is EpubScrollView) {
            webView.readSelectedText(callback)
            return
        }
        webView.evaluateJavascript(
            """(() => {
                const own = window.getSelection?.()?.toString();
                if (own && own.trim()) return own;
                for (const frame of document.querySelectorAll('iframe')) {
                    try {
                        const text = frame.contentDocument?.getSelection?.()?.toString();
                        if (text && text.trim()) return text;
                    } catch (_) {}
                }
                return "";
            })()"""
        ) { raw ->
            callback(TextLookup.decodeJsString(raw))
        }
    }

    private fun clearWebViewSelection(webView: WebView) {
        if (webView is EpubScrollView) {
            webView.clearTextSelection()
            return
        }
        webView.evaluateJavascript(
            """(() => {
                window.getSelection?.()?.removeAllRanges();
                for (const frame of document.querySelectorAll('iframe')) {
                    try { frame.contentDocument?.getSelection?.()?.removeAllRanges(); } catch (_) {}
                }
            })()""",
            null,
        )
    }

    private inner class WebSelectionActionModeCallback(
        private val webView: WebView,
        private val delegate: ActionMode.Callback,
    ) : ActionMode.Callback2() {
        private val delegate2 = delegate as? ActionMode.Callback2

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val created = delegate.onCreateActionMode(mode, menu)
            if (created) ensureLookupMenuItems(menu)
            return created
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val prepared = delegate.onPrepareActionMode(mode, menu)
            ensureLookupMenuItems(menu)
            return prepared || menu.findItem(R.id.action_translate) != null
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId == R.id.action_highlight) {
                startHighlightFromSelection(webView, mode)
                return true
            }
            val action = when (item.itemId) {
                R.id.action_translate -> TextLookupAction.TRANSLATE
                R.id.action_dictionary -> TextLookupAction.DICTIONARY
                else -> return delegate.onActionItemClicked(mode, item)
            }
            readWebViewSelectedText(webView) { selected ->
                mode.finish()
                clearWebViewSelection(webView)
                if (!isFinishing && !isDestroyed && selected.isNotBlank()) {
                    TextLookup.launch(this@ReaderActivity, action, selected)
                }
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            delegate.onDestroyActionMode(mode)
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (delegate2 != null) {
                delegate2.onGetContentRect(mode, view, outRect)
            } else {
                super.onGetContentRect(mode, view, outRect)
            }
        }

        private fun ensureLookupMenuItems(menu: Menu) {
            var copyOrder: Int? = null
            for (i in 0 until menu.size()) {
                val existing = menu.getItem(i)
                val isCopy = existing.itemId == android.R.id.copy ||
                    existing.title?.toString().equals("Copy", ignoreCase = true)
                val isLookup = existing.itemId == R.id.action_highlight ||
                    existing.itemId == R.id.action_translate ||
                    existing.itemId == R.id.action_dictionary
                if (isCopy) {
                    copyOrder = existing.order
                    existing.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                } else if (!isLookup) {
                    existing.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                }
                if (existing.itemId != R.id.action_translate &&
                    existing.order >= 100 &&
                    existing.title?.toString().equals("Translate", ignoreCase = true)
                ) {
                    existing.isVisible = false
                }
            }
            val insertOrder = copyOrder ?: 1
            if (menu.findItem(R.id.action_highlight) == null) {
                menu.add(Menu.NONE, R.id.action_highlight, insertOrder, "Highlight")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
            if (menu.findItem(R.id.action_translate) == null) {
                menu.add(Menu.NONE, R.id.action_translate, insertOrder, "Translate")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
            if (menu.findItem(R.id.action_dictionary) == null) {
                menu.add(Menu.NONE, R.id.action_dictionary, insertOrder, "Dictionary")
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
            menu.findItem(R.id.action_highlight)?.apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                isVisible = true
                isEnabled = true
            }
            menu.findItem(R.id.action_translate)?.apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                isVisible = true
                isEnabled = true
            }
            menu.findItem(R.id.action_dictionary)?.apply {
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                isVisible = true
                isEnabled = true
            }
        }
    }
}
