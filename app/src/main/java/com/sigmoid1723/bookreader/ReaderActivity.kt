package com.sigmoid1723.bookreader

import android.os.Bundle
import android.graphics.Color
import android.graphics.RectF
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.graphics.Paint
import androidx.lifecycle.repeatOnLifecycle
import org.readium.r2.navigator.Decoration
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.core.view.isVisible
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.github.barteksc.pdfviewer.PDFView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.Url
import kotlin.math.roundToInt

@OptIn(ExperimentalReadiumApi::class)
class ReaderActivity : FragmentActivity() {
    companion object {
        const val BOOK_ID = "book_id"
        private const val FULL_SCREEN = "full_screen"
    }

    private val library get() = (application as BookreaderApp).library
    private var book: Book? = null
    private var publication: Publication? = null
    private val speechScript by lazy { resources.openRawResource(R.raw.speech_page).bufferedReader().use { it.readText() } }
    private var positionJob: Job? = null
    private var epub: EpubNavigatorFragment? = null
    private var pdf: PDFView? = null
    private var tapJob: Job? = null
    private var pdfLayout: Pair<Int, PdfPageText>? = null
    private var listening by mutableStateOf(false)
    private var decorated: Locator? = null
    private var speechPageSession = 0L
    private var highlightedPage = 0
    private var highlight = emptyList<RectF>()
    private val highlightPaint = Paint().apply { color = 0x70ffc107 }
    private lateinit var root: FrameLayout
    private lateinit var header: ComposeView
    private lateinit var footer: ComposeView
    private lateinit var container: FrameLayout
    private lateinit var fullScreenBack: OnBackPressedCallback
    private var title by mutableStateOf("Opening book…")
    private var readingProgress by mutableStateOf<Double?>(null)
    private var error by mutableStateOf<String?>(null)
    private var page by mutableIntStateOf(1)
    private var pages by mutableIntStateOf(0)
    private var ready by mutableStateOf(false)
    private var fullScreen = true
    private var appearance by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        // Navigator fragments require an open publication. Rebuild them from the saved book and locator.
        super.onCreate(null)
        enableEdgeToEdge()
        root = FrameLayout(this)
        container = FrameLayout(this)
        root.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        header = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { Header() } }
        }
        footer = ComposeView(this).apply {
            isClickable = true
            setContent { BookreaderTheme(appearance) { Controls() } }
        }
        root.addView(header, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
        root.addView(footer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.captionBar()
            )
            container.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            header.setPadding(bars.left, bars.top, bars.right, 0)
            footer.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
        fullScreenBack = onBackPressedDispatcher.addCallback(this, enabled = true) { updateFullScreen(false) }
        setContentView(root)
        applyAppearance(Appearance.load(this))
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
        footer.isVisible = !enabled && !listening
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

    private suspend fun pdfSentenceAt(viewer: PDFView, selected: Book, x: Float, y: Float): Locator? {
        val docY = (y - viewer.currentYOffset) / viewer.zoom
        var top = 0f
        for (index in 0 until viewer.pageCount) {
            val size = viewer.getPageSize(index)
            if (docY in top..(top + size.height)) {
                val left = (viewer.width - size.width) / 2
                val relativeX = ((x - viewer.currentXOffset) / viewer.zoom - left) / size.width
                return pdfText(selected, index + 1)?.sentenceAt(index + 1, relativeX, (docY - top) / size.height)
            }
            top += size.height + viewer.spacingPx
        }
        return null
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        book?.let { ReadAloudService.selectBook(this, it) }
        attachReader()
    }

    private fun attachReader() {
        val selected = book ?: return
        if (supportFragmentManager.isStateSaved || isFinishing || isDestroyed || pdf != null || epub != null) return
        if (selected.format == "PDF") {
            val viewer = PDFView(this, null)
            viewer.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            pdf = viewer
            container.addView(viewer)
            var tapX = 0f
            var tapY = 0f
            val pageTap = Runnable { handleTap { pdfSentenceAt(viewer, selected, tapX, tapY) } }
            val links = DefaultLinkHandler(viewer)
            viewer.fromFile(library.file(selected))
                .defaultPage((selected.locator?.toIntOrNull() ?: 1) - 1)
                .spacing(8)
                .onDrawAll { canvas, width, height, index ->
                    if (index + 1 == highlightedPage) {
                        // AndroidPdfViewer centers narrow pages inside the widest page.
                        val left = (viewer.width * viewer.zoom - width) / 2
                        for (rect in highlight) canvas.drawRect(left + rect.left * width, rect.top * height,
                            left + rect.right * width, rect.bottom * height, highlightPaint)
                    }
                }
                .onTap {
                    // AndroidPdfViewer checks for a link immediately after its confirmed-tap callback.
                    tapX = it.x
                    tapY = it.y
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
            val host = FragmentContainerView(this).apply { id = R.id.reader_container }
            container.addView(host)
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
            val factory = EpubNavigatorFactory(opened).createFragmentFactory(
                initial, initialPreferences = appearance.preferences(),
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
                    readingProgress = progress
                    if (!restoring) {
                        val visible = fragment.visiblePassage(locator)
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { followSpeech(selected) }
        }
        val openedAt = System.currentTimeMillis()
        lifecycleScope.launch { library.books.markRead(selected.id, openedAt) }
    }

    private suspend fun followSpeech(selected: Book) {
        var spokenHref: Url? = null
        ReadAloudService.state.map { state ->
            val active = state.bookId == selected.id && state.status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED, SpeechStatus.LOADING)
            if (listening != active) {
                listening = active
                footer.isVisible = !fullScreen && !active
            }
            if (state.bookId == selected.id && state.status == SpeechStatus.ERROR && fullScreen) updateFullScreen(false)
            if (state.bookId == selected.id && state.status in listOf(SpeechStatus.PLAYING, SpeechStatus.PAUSED))
                state.passage to state.wordOffset else null to 0
        }.distinctUntilChanged().collect { (passage, offset) ->
            val changedResource = passage?.href != spokenHref
            if (changedResource) {
                spokenHref = passage?.href
                speechPageSession++
            }
            epub?.let { reader ->
                if (passage != null) {
                    if (changedResource && passage.href != reader.currentLocator.value.href) {
                        reader.go(passage, animated = false)
                    } else if (publication?.metadata?.presentation?.layout != EpubLayout.FIXED) {
                        reader.followSentence(speechScript, passage, offset, speechPageSession, align = changedResource)
                    }
                }
                if (decorated != passage) {
                    reader.applyDecorations(listOfNotNull(passage?.let {
                        // A new resource needs a new ID so Readium removes the previous chapter's highlight.
                        Decoration("speech-$speechPageSession", it, Decoration.Style.Highlight(Color.rgb(255, 193, 7)))
                    }), "speech")
                }
            }
            pdf?.let { viewer ->
                val spokenPage = passage?.href?.toString()?.removePrefix("page-")?.removeSuffix(".html")?.toIntOrNull()
                if (spokenPage != null && spokenPage in 1..pages) {
                    if (changedResource && page != spokenPage) viewer.jumpTo(spokenPage - 1, false)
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

    private fun layoutKey(appearance: Appearance): String = resources.configuration.run {
        "$screenWidthDp/$screenHeightDp/$fontScale/${appearance.percent}/overlay"
    }

    private fun save(selected: Book, locator: String, progress: Double) {
        lifecycleScope.launch { library.books.savePosition(selected.id, locator, progress) }
    }

    private fun applyAppearance(choice: Appearance) {
        appearance = choice
        val background = choice.colors.background.toArgb()
        header.setBackgroundColor(background)
        footer.setBackgroundColor(background)
        updateReaderBackground()
        choice.applySystemBars(window)
    }

    private fun updateReaderBackground() {
        // The root shows through the padding reserved for the camera cutout.
        val color = when {
            !fullScreen -> appearance.colors.background.toArgb()
            pdf != null -> Color.WHITE
            else -> (epub?.settings?.value?.theme ?: appearance.theme).backgroundColor
        }
        root.setBackgroundColor(color)
        pdf?.setBackgroundColor(color)
    }

    private fun changeAppearance(choice: Appearance) {
        if (choice == appearance) return
        val selected = book ?: return
        val navigator = epub
        if (navigator != null && choice.percent != appearance.percent) {
            lifecycleScope.launch {
                positionJob?.cancelAndJoin()
                val locator = navigator.visiblePassage()
                library.books.savePosition(selected.id, locator.toJSON().toString(),
                    navigator.currentLocator.value.locations.totalProgression)
                choice.save(this@ReaderActivity)
                recreate()
            }
        } else {
            choice.save(this)
            applyAppearance(choice)
            if (publication?.metadata?.presentation?.layout != EpubLayout.FIXED) {
                navigator?.submitPreferences(choice.preferences())
            }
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
                        showFontSize = epub != null && publication?.metadata?.presentation?.layout != EpubLayout.FIXED)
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
        val prefs = remember { ReadAloudService.settings(this) }
        var speed by remember { mutableFloatStateOf(prefs.getFloat("speed", 1f)) }
        var speedsOpen by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.toggleable(value = enabled, role = Role.Switch) { on ->
                tapJob?.cancel()
                if (on) {
                    updateFullScreen(true)
                    tapJob = lifecycleScope.launch {
                        val start = epub?.visiblePassage() ?: PdfSpeech.locator(page)
                        ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.START, start)
                    }
                } else ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.STOP)
            }, verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = enabled, onCheckedChange = null)
                Text("Read aloud", Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.weight(1f))
            if (status == SpeechStatus.PAUSED || (!enabled && prefs.contains(selected.id))) {
                TextButton(onClick = {
                    updateFullScreen(true)
                    val command = if (status == SpeechStatus.READY || status == SpeechStatus.PAUSED) SpeechCommand.PLAY else SpeechCommand.START
                    ReadAloudService.send(this@ReaderActivity, selected.id, command)
                }) { Text("Resume") }
            }
            Box {
                TextButton(onClick = { speedsOpen = true }, modifier = Modifier.semantics { contentDescription = "Speech speed" }) {
                    Text("${speed}×")
                }
                DropdownMenu(expanded = speedsOpen, onDismissRequest = { speedsOpen = false }) {
                    for (step in 2..8) {
                        val value = step * .25f
                        DropdownMenuItem(text = { Text("${value}×") }, onClick = {
                            speed = value
                            prefs.edit().putFloat("speed", value).apply()
                            if (enabled || status == SpeechStatus.READY) ReadAloudService.send(this@ReaderActivity, selected.id, SpeechCommand.SPEED)
                            speedsOpen = false
                        })
                    }
                }
            }
        }
        if (status == SpeechStatus.ERROR) state.second?.let { Text(it, Modifier.padding(horizontal = 12.dp)) }
    }

    @Composable
    private fun Controls() {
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
        val selected = book
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            val fraction = if (pages > 0) page.toFloat() / pages else readingProgress?.toFloat()
            if (fraction != null) LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), trackColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            if (ready && opened != null && fragment != null && selected != null) {
                EpubTools(opened, fragment)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                FilledTonalButton(enabled = ready && (pdf == null || page > 1), onClick = {
                    epub?.goBackward(true)
                    pdf?.jumpTo(page - 2, false)
                }) { Text("Previous") }
                if (pages > 0) TextButton(onClick = { jumping = true }) { Text("$page / $pages") }
                else readingProgress?.let { Text("${(it * 100).roundToInt()}%") }
                FilledTonalButton(enabled = ready && (pdf == null || page < pages), onClick = {
                    epub?.goForward(true)
                    pdf?.jumpTo(page, false)
                }) { Text("Next") }
            }
        }
    }

    override fun onDestroy() {
        pdf?.recycle()
        super.onDestroy()
        publication?.close()
    }
}
