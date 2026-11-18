package com.sigmoid1723.bookreader

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

val Paper = Color(0xFFFBF8F0)
val Ink = Color(0xFF202F2D)
val Pine = Color(0xFF205847)

class LibraryModel(app: Application) : AndroidViewModel(app) {
    private val library = (app as BookreaderApp).library
    val books = library.books.observeBooks()
    var importing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var openedBook by mutableStateOf<Book?>(null)

    fun import(uri: Uri) {
        if (importing) return
        importing = true
        error = null
        viewModelScope.launch {
            try {
                openedBook = library.import(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is IOException) e.message ?: "Could not read this file."
                        else "Could not import this book. Check that the file is available."
            } finally {
                importing = false
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: LibraryModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val books by model.books.collectAsState(initial = emptyList())
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                it?.let(model::import)
            }
            LaunchedEffect(model.openedBook) {
                model.openedBook?.let {
                    open(it)
                    model.openedBook = null
                }
            }
            LibraryScreen(books, model.importing, onImport = {
                picker.launch(arrayOf("application/epub+zip", "application/pdf"))
            }, onOpen = ::open)
            model.error?.let {
                AlertDialog(onDismissRequest = { model.error = null }, title = { Text("Import failed") },
                    text = { Text(it) }, confirmButton = {
                        TextButton(onClick = { model.error = null }) { Text("Close") }
                    })
            }
        }
    }

    private fun open(book: Book) {
        startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))
    }
}

@Composable
private fun LibraryScreen(books: List<Book>, importing: Boolean, onImport: () -> Unit, onOpen: (Book) -> Unit) {
    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(28.dp))
        Text("Bookreader", color = Pine, fontSize = 16.sp)
        Spacer(Modifier.height(18.dp))
        Text("Library", color = Ink, fontFamily = FontFamily.Serif, fontSize = 48.sp)
        HorizontalDivider(Modifier.padding(top = 16.dp), color = Ink.copy(alpha = .18f))
        if (books.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size(94.dp, 82.dp)) {
                    val unit = size.width / 94
                    fun volume(x: Int, y: Int, w: Int, h: Int, color: Color) {
                        drawRect(color, Offset(x * unit, y * unit), Size(w * unit, h * unit))
                        drawLine(Paper, Offset((x + 2) * unit, (y + 6) * unit),
                            Offset((x + w - 2) * unit, (y + 6) * unit), unit)
                    }
                    volume(11, 13, 16, 57, Pine)
                    volume(30, 4, 19, 66, Color(0xFF9E583E))
                    volume(52, 21, 15, 49, Color(0xFF9A854B))
                    drawLine(Ink, Offset(4 * unit, 73 * unit), Offset(85 * unit, 73 * unit), 2 * unit)
                }
                Text("Your shelf is empty", color = Ink, fontFamily = FontFamily.Serif, fontSize = 26.sp)
                Text("Import an EPUB or PDF to begin reading.", color = Pine, fontSize = 15.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(books, key = { it.id }) { book ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(book) }.padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(54.dp, 72.dp).background(if (book.format == "PDF")
                            Color(0xFF884E3D) else Pine, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center) {
                            Text(book.format, color = Paper, fontSize = 12.sp)
                        }
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(book.title, color = Ink, fontFamily = FontFamily.Serif, fontSize = 22.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (book.author.isNotBlank()) Text(book.author, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            book.progress?.let { Text("${(it * 100).roundToInt()}% read", color = Pine, fontSize = 13.sp) }
                        }
                    }
                    HorizontalDivider(color = Ink.copy(alpha = .14f))
                }
            }
        }
        Button(onClick = onImport, enabled = !importing, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Pine), shape = RoundedCornerShape(12.dp)) {
            Text(if (importing) "Importing…" else "Import book", modifier = Modifier.padding(6.dp))
        }
    }
}
