package com.feldman.scholix.studies

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PointF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class AssignmentStudySource(val name: String, val file: File, val solutionOnly: Boolean = false)

/** Keeps original PDFs and links prompts to their printed question headings. */
object AssignmentStudyBundle {
    suspend fun build(context: Context, assignment: StudyAssignment, files: List<AssignmentStudySource>, description: String = ""): File =
        withContext(Dispatchers.IO) {
            files.firstOrNull { it.file.extension.equals("fstudy", true) }?.let { return@withContext it.file }
            PDFBoxResourceLoader.init(context.applicationContext)
            val sources = JSONArray()
            val questions = JSONArray()
            val folders = JSONArray()
            val pdfs = files.filter { it.file.inputStream().use { input ->
                val header = ByteArray(5)
                input.read(header) == 5 && header.contentEquals("%PDF-".toByteArray())
            } }
            pdfs.forEachIndexed { index, source ->
                val sourceId = "source-$index"
                PDDocument.load(source.file).use { pdf ->
                    sources.put(JSONObject().put("id", sourceId).put("title", source.name)
                        .put("fileName", "$sourceId.pdf").put("mimeType", "application/pdf")
                        .put("pageCount", pdf.numberOfPages).put("solutionOnly", source.solutionOnly))
                    if (!source.solutionOnly) {
                        val words = mutableListOf<PdfWord>()
                        val stripper = object : PDFTextStripper() {
                            override fun writeString(text: String?, positions: MutableList<TextPosition>?) {
                                if (text.isNullOrBlank() || positions.isNullOrEmpty()) return
                                val box = pdf.getPage(currentPageNo - 1).cropBox
                                words += PdfWord(currentPageNo - 1,
                                    positions.minOf { it.yDirAdj - it.heightDir } / box.height, positions.maxOf { it.yDirAdj } / box.height,
                                    positions.minOf { it.xDirAdj } / box.width, positions.maxOf { it.xDirAdj + it.widthDirAdj } / box.width, text,
                                    positions.maxOf { it.fontSizeInPt })
                            }
                        }
                        stripper.sortByPosition = true
                        stripper.getText(pdf)
                        val printed = QuestionHeadings.find(words)
                        val prompts = printed.questions
                        if (prompts.isEmpty()) {
                            repeat(pdf.numberOfPages) { page ->
                                questions.put(question("$sourceId-page-$page", source.name, "Page ${page + 1}",
                                    JSONArray().put(crop(sourceId, page, 0f, 1f))))
                            }
                        } else PageInk(source.file).use { ink -> QuestionCrops.of(printed, words + pageImages(pdf), pdf.numberOfPages)
                            .map { bands -> QuestionCrops.trimmed(bands, ink::rows) } }.forEachIndexed { questionIndex, bands ->
                            val start = prompts[questionIndex]
                            val crops = JSONArray()
                            bands.forEach { crops.put(crop(sourceId, it.page, it.top, it.bottom)) }
                            val entry = question("$sourceId-question-${start.number.trimEnd('*')}-$questionIndex", source.name, start.number, crops)
                            start.section?.let { title ->
                                val folderId = "$sourceId-part-" + printed.sections.indexOfFirst { it.title == title }
                                if ((0 until folders.length()).none { folders.getJSONObject(it).getString("id") == folderId })
                                    folders.put(JSONObject().put("id", folderId).put("title", title))
                                entry.put("folderId", folderId).put("topic", title)
                            }
                            questions.put(entry)
                        }
                    }
                }
            }
            if (questions.length() == 0 && description.isNotBlank()) {
                questions.put(question("instructions", assignment.course, assignment.title, JSONArray()).put("description", description))
            }
            require(questions.length() > 0) { "This assignment has no question files or instructions to import. Refresh the assignment first." }
            val now = System.currentTimeMillis()
            val study = JSONObject().put("id", "scholix-${assignment.key}").put("title", assignment.title)
                .put("createdAtMillis", now).put("updatedAtMillis", now).put("pageBackground", MATH_GRID)
                .put("sources", sources).put("folders", folders).put("questions", questions)
            val directory = File(context.cacheDir, "study-handoffs").apply { mkdirs() }
            directory.listFiles()?.filter { now - it.lastModified() > 24 * 60 * 60 * 1000 }?.forEach { it.delete() }
            File.createTempFile("assignment-", ".fstudy", directory).also { bundle ->
                ZipOutputStream(bundle.outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("study.json"))
                    zip.write(JSONObject().put("schemaVersion", 2).put("study", study).put("answers", JSONArray()).toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    pdfs.forEachIndexed { index, source ->
                        zip.putNextEntry(ZipEntry("sources/source-$index.pdf"))
                        source.file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
                require(bundle.length() <= 40L * 1024 * 1024) { "The study exceeds the 40 MB transfer limit." }
            }
        }

    /**
     * Where each image is drawn, as a placeholder word named by its size, so a logo repeated in the same place on
     * every page counts as part of the running header and a figure counts as the question's own content.
     */
    private fun pageImages(pdf: PDDocument): List<PdfWord> = pdf.pages.flatMapIndexed { index, page ->
        val box = page.cropBox
        val images = mutableListOf<PdfWord>()
        runCatching {
            object : PDFGraphicsStreamEngine(page) {
                override fun drawImage(pdImage: PDImage) {
                    val m = graphicsState.currentTransformationMatrix
                    // The unit square, mapped by the current matrix, is where the image lands (PDF y grows upwards).
                    val corners = listOf(m.transformPoint(0f, 0f), m.transformPoint(1f, 0f), m.transformPoint(0f, 1f), m.transformPoint(1f, 1f))
                    val top = (box.upperRightY - corners.maxOf { it.y }) / box.height
                    val bottom = (box.upperRightY - corners.minOf { it.y }) / box.height
                    val left = (corners.minOf { it.x } - box.lowerLeftX) / box.width
                    val right = (corners.maxOf { it.x } - box.lowerLeftX) / box.width
                    if (bottom > 0f && top < 1f && bottom - top > .002f)
                        images += PdfWord(index, top, bottom, left, right, "$IMAGE_MARK %.2f×%.2f".format(java.util.Locale.ROOT, right - left, bottom - top))
                }
                override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) = Unit
                override fun clip(windingRule: Path.FillType) = Unit
                override fun moveTo(x: Float, y: Float) = Unit
                override fun lineTo(x: Float, y: Float) = Unit
                override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
                override fun getCurrentPoint() = PointF()
                override fun closePath() = Unit
                override fun endPath() = Unit
                override fun strokePath() = Unit
                override fun fillPath(windingRule: Path.FillType) = Unit
                override fun fillAndStrokePath(windingRule: Path.FillType) = Unit
                override fun shadingFill(shadingName: COSName) = Unit
            }.processPage(page)
        }
        images
    }

    /** Which rows of each page have anything drawn on them, from the page as Android draws it. */
    private class PageInk(file: File) : java.io.Closeable {
        private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        private val renderer = runCatching { PdfRenderer(descriptor) }.getOrNull()
        private val pages = mutableMapOf<Int, BooleanArray?>()

        fun rows(page: Int): BooleanArray? = pages.getOrPut(page) {
            runCatching {
                renderer?.openPage(page)?.use { opened ->
                    val height = WIDTH * opened.height / opened.width
                    val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        opened.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pixels = IntArray(WIDTH * height)
                        bitmap.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, height)
                        BooleanArray(height) { y -> (y * WIDTH until (y + 1) * WIDTH).any { i ->
                            minOf(Color.red(pixels[i]), Color.green(pixels[i]), Color.blue(pixels[i])) < 235 } }
                    } finally { bitmap.recycle() }
                }
            }.getOrNull()
        }

        override fun close() { renderer?.close(); runCatching { descriptor.close() } }
        private companion object { const val WIDTH = 600 }
    }

    /** Answers are worked out by hand, so studies open on Documents' "Math grid" paper preset. */
    private val MATH_GRID get() = JSONObject().put("type", "MATH").put("lineCount", 72)
        .put("lineWidth", 3.0).put("lineColorArgb", 0xFFD8E3F0L)

    private fun question(id: String, topic: String, number: String, crops: JSONArray) =
        JSONObject().put("id", id).put("topic", topic).put("number", number).put("sourceCrops", crops)
    private fun crop(source: String, page: Int, top: Float, bottom: Float) = JSONObject().put("sourceId", source)
        .put("pageIndex", page).put("left", 0).put("top", top.toDouble()).put("right", 1).put("bottom", bottom.toDouble())
}
