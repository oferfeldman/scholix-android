package com.feldman.scholix.drive

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * One PDF kept open while it is read, with the pages around the current one already drawn.
 * Bitmaps are left to the garbage collector: the screen may still be showing one that was dropped here.
 */
internal class PdfPages(file: File) : AutoCloseable {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(descriptor) } catch (e: Throwable) { descriptor.close(); throw e }
    private val drawn = LinkedHashMap<Int, Bitmap>()
    private var closed = false
    val count: Int = renderer.pageCount

    /** A page drawn before, without waiting for one being drawn now. */
    fun ready(page: Int): Bitmap? = synchronized(drawn) { drawn[page] }

    /** Draws [page] unless it is ready. Null once closed, or when there is no such page. */
    fun draw(page: Int): Bitmap? = synchronized(this) {
        if (closed || page !in 0 until count) return null
        ready(page)?.let { return it }
        renderer.openPage(page).use { source ->
            val scale = LONG_EDGE / maxOf(source.width, source.height)
            val image = Bitmap.createBitmap(maxOf(1, (source.width * scale).toInt()),
                maxOf(1, (source.height * scale).toInt()), Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.WHITE)
            source.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            synchronized(drawn) {
                drawn[page] = image
                // The current page and one on each side.
                drawn.keys.filter { it !in page - 2..page + 2 }.forEach(drawn::remove)
                while (drawn.size > 3) drawn.remove(drawn.keys.first { it != page })
            }
            image
        }
    }

    override fun close() = synchronized(this) {
        if (!closed) {
            closed = true
            renderer.close()
            descriptor.close()
            synchronized(drawn) { drawn.clear() }
        }
    }

    private companion object { const val LONG_EDGE = 1800.0 }
}
