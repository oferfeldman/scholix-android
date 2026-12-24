package com.feldman.scholix.drive

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pages of a made-up PDF, drawn by Android's own PDF engine. */
@RunWith(AndroidJUnit4::class)
class PdfPagesTest {
    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "pages-test.pdf")

    @Before fun write() {
        val document = PdfDocument()
        val paint = Paint().apply { textSize = 9f }
        repeat(12) { index ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            // The page number as a grey level in the corner tells the drawn pages apart.
            page.canvas.drawRect(0f, 0f, 100f, 100f, Paint().apply { color = Color.rgb(index * 20, index * 20, index * 20) })
            repeat(80) { page.canvas.drawText("Synthetic line $it of page $index, long enough to fill the width of a page", 20f, 110f + it * 9, paint) }
            document.finishPage(page)
        }
        file.outputStream().use(document::writeTo)
        document.close()
    }
    @After fun delete() { file.delete() }

    @Test fun drawsEachPageAndKeepsOnlyItsNeighbours() = PdfPages(file).use { pages ->
        assertEquals(12, pages.count)
        for (index in 0 until 12) {
            val image = pages.draw(index)!!
            assertEquals(1800, maxOf(image.width, image.height))
            assertEquals((index * 20).toFloat(), Color.red(image.getPixel(20, 20)).toFloat(), 3f)
            pages.draw(index + 1); pages.draw(index - 1)
            assertSame(image, pages.ready(index))
            assertTrue((0 until 12).count { pages.ready(it) != null } <= 3)
        }
        assertNull(pages.draw(12)); assertNull(pages.draw(-1))
    }

    @Test fun closedFileDrawsNothing() {
        val pages = PdfPages(file)
        pages.draw(0); pages.close(); pages.close()
        assertNull(pages.draw(0)); assertNull(pages.ready(0))
    }

    @Test fun damagedFileIsRefused() {
        file.writeText("%PDF-1.7 broken")
        assertTrue(runCatching { PdfPages(file) }.isFailure)
    }
}
