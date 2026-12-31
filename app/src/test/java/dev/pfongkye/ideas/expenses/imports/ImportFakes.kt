package dev.pfongkye.ideas.expenses.imports

import java.io.ByteArrayInputStream
import java.io.InputStream

/** Synthetic receipt bytes: a PDF header plus a marker, so each marker is a different file. */
fun pdfBytes(marker: String) = "%PDF-1.4\nsynthetic $marker\n".toByteArray()

fun imageBytes(marker: String) = "synthetic image $marker".toByteArray()

class FakeSource(
    override val name: String?,
    override val mime: String?,
    private val bytes: ByteArray,
    private val failOpen: Boolean = false,
) : ReceiptSource {
    override fun open(): InputStream? {
        if (failOpen) throw java.io.IOException("gone")
        return ByteArrayInputStream(bytes)
    }
}
