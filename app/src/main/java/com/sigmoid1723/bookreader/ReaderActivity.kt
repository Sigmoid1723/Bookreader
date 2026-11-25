package com.sigmoid1723.bookreader

import android.os.Bundle
import android.graphics.Color
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.core.view.isVisible
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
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
    private var positionJob: Job? = null
    private var epub: EpubNavigatorFragment? = null
    private var pdf: PDFView? = null
    private lateinit var root: FrameLayout
    private lateinit var header: ComposeView
    private lateinit var footer: ComposeView
    private lateinit var container: FrameLayout
    private lateinit var fullScreenBack: OnBackPressedCallback
    private var title by mutableStateOf("Opening book…")
    private var location by mutableStateOf("")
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
            val safe = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.captionBar())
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
                if (selected.format == "EPUB") {
                    withContext(Dispatchers.IO) { opening = library.open(library.file(selected)) }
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
        header.isVisible = !enabled
        footer.isVisible = !enabled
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
            val pageTap = Runnable(::onPageTap)
            val links = DefaultLinkHandler(viewer)
            viewer.fromFile(library.file(selected))
                .defaultPage((selected.locator?.toIntOrNull() ?: 1) - 1)
                .spacing(8)
                .onTap {
                    // AndroidPdfViewer checks for a link immediately after its confirmed-tap callback.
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
                    onPageTap()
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
                    location = progress?.let { "${(it * 100).roundToInt()}%" } ?: ""
                    if (!restoring) {
                        val visible = fragment.visiblePassage(locator)
                        library.books.savePosition(selected.id, visible.toJSON().put("displayLayout", layout).toString(), progress)
                    }
                }
            }
        }
    }

    private fun readerReady(selected: Book) {
        if (ready) return
        updateReaderBackground()
        ready = true
        val openedAt = System.currentTimeMillis()
        lifecycleScope.launch { library.books.markRead(selected.id, openedAt) }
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
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = ::finish) { Text("Library") }
                Text(title, fontFamily = FontFamily.Serif, fontSize = 19.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider()
            error?.let { Text(it, Modifier.padding(16.dp)) }
        }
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
        Column {
            if (ready && selected?.format == "PDF") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    AppearanceButton(appearance, ::changeAppearance)
                    ReadAloudButton(selected.id) { PdfSpeech.locator(page) }
                }
            }
            if (ready && opened != null && fragment != null && selected != null) {
                EpubTools(selected, opened, fragment, appearance, ::changeAppearance)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = ready && (pdf == null || page > 1), onClick = {
                    epub?.goBackward(true)
                    pdf?.jumpTo(page - 2, false)
                }) { Text("Previous") }
                if (pages > 0) TextButton(onClick = { jumping = true }) { Text("$page / $pages") }
                else Text(location)
                TextButton(enabled = ready && (pdf == null || page < pages), onClick = {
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
