package com.sigmoid1723.bookreader

import androidx.core.text.htmlEncode
import java.io.File
import java.io.IOException
import java.nio.charset.CharacterCodingException
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

/** Convert document blocks to escaped XHTML. Never load the original markup in a WebView. */
internal class DocumentText(private val emit: (String?, String) -> Unit) {
    var title = ""
    var author = ""
    private var heading: String? = null
    private val body = StringBuilder()
    private var sections = 0

    fun read(file: File, format: String) {
        when (format) {
            "HTML", "MD" -> readMarkup(file, markdown = format == "MD")
            "MOBI", "AZW", "AZW3", "PRC", "PDB" -> readPalmBook(file)
            "RTF" -> readRichText(file)
            "DOCX", "ODT", "FB2" -> readXmlDocument(file, format)
            else -> throw IOException("Unsupported document format.")
        }
        flush()
        if (sections == 0) throw IOException("This $format file has no readable text.")
    }

    fun paragraph(text: String, isHeading: Boolean = false) {
        val value = text.trim()
        if (value.isEmpty()) return
        if (isHeading) {
            flush()
            heading = value.truncate(160)
            if (title.isBlank()) title = heading.orEmpty()
        }
        var start = 0
        while (start < value.length) {
            if (body.length >= 32_768) flush()
            var end = minOf(start + 32_768, value.length)
            if (end < value.length && value[end - 1].isHighSurrogate()) end--
            val tag = if (start == 0 && isHeading) "h2" else "p"
            body.append("<$tag>").append(value.substring(start, end).htmlEncode()).append("</$tag>")
            start = end
        }
    }

    private fun flush() {
        if (body.isEmpty()) return
        if (++sections > 4096) throw IOException("This document contains too many sections.")
        emit(heading, body.toString())
        body.clear()
        heading = null
    }

    private fun String.truncate(max: Int): String =
        take(max).dropLastWhile { it.isHighSurrogate() }

    private fun readMarkup(file: File, markdown: Boolean) {
        // Both markup parsers build in-memory trees. Bound input before decoding it.
        if (file.length() > 2 * 1024 * 1024) throw IOException("Choose a Markdown or HTML file up to 2 MiB.")
        val source = try {
            PlainText.openReader(file).use { it.readText() }
        } catch (e: CharacterCodingException) {
            throw IOException("Use UTF-8 or UTF-16 with a byte-order mark.", e)
        }
        if (source.any { (it.isISOControl() && it !in "\n\r\t") || it == '\ufffe' || it == '\uffff' }) {
            throw IOException("This file contains binary data.")
        }
        val html = if (markdown) {
            val tree = Parser.builder().build().parse(source)
            HtmlRenderer.builder().build().render(tree)
        } else source
        readHtml(html)
    }

    fun readHtml(html: String) {
        val doc = Jsoup.parse(html)
        title = doc.title().truncate(512)
        author = doc.selectFirst("meta[name=author]")?.attr("content")?.trim().orEmpty().truncate(512)
        doc.select("title,script,style,noscript,template,iframe,object,svg,form,[hidden]").remove()

        val line = StringBuilder()
        val whitespace = Regex("[\\t\\n\\r ]+")
        var preformatted = false
        var isHeading = false
        fun finishLine() {
            paragraph(line.toString(), isHeading)
            line.clear()
        }
        doc.body().traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node is TextNode) {
                    val text = node.wholeText
                    line.append(if (preformatted) text else text.replace(whitespace, " "))
                } else if (node is Element) {
                    if (node.isBlock) finishLine()
                    when (node.normalName()) {
                        "h1", "h2", "h3", "h4", "h5", "h6" -> isHeading = true
                        "pre" -> preformatted = true
                        "br" -> line.append('\n')
                        "img" -> line.append(node.attr("alt"))
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.isBlock) {
                    finishLine()
                    isHeading = false
                    if (node.normalName() == "pre") preformatted = false
                }
            }
        })
        finishLine()
    }
}
