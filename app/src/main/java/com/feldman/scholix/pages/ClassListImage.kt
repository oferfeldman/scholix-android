package com.feldman.scholix.pages

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File

/** Draws a class's student list as a numbered right-to-left PNG, one or two columns wide. */
internal fun renderClassListImage(title: String, names: List<String>): Bitmap {
    val width = 1080
    val margin = 64f
    val rowHeight = 64f
    val columns = if (names.size > 20) 2 else 1
    val rows = (names.size + columns - 1) / columns
    val header = 200f
    val height = (header + rows * rowHeight + margin).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x1A, 0x1C, 0x1E); textSize = 56f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.RIGHT
    }
    val countPaint = Paint(titlePaint).apply { color = Color.rgb(0x5F, 0x63, 0x68); textSize = 36f; typeface = Typeface.DEFAULT }
    val namePaint = Paint(countPaint).apply { color = Color.rgb(0x1A, 0x1C, 0x1E); textSize = 40f }
    val numberPaint = Paint(countPaint).apply { textSize = 34f }
    val divider = Paint().apply { color = Color.rgb(0xE0, 0xE3, 0xE7); strokeWidth = 2f }
    canvas.drawText(title, width - margin, margin + 56f, titlePaint)
    canvas.drawText("${names.size} תלמידים", width - margin, margin + 112f, countPaint)
    canvas.drawLine(margin, header - 20f, width - margin, header - 20f, divider)
    val columnWidth = (width - 2 * margin) / columns
    names.forEachIndexed { index, name ->
        val column = index / rows
        val row = index % rows
        val right = width - margin - column * columnWidth
        val baseline = header + row * rowHeight + 44f
        val number = "${index + 1}."
        canvas.drawText(number, right, baseline, numberPaint)
        val nameRight = right - numberPaint.measureText("000.") - 8f
        var text = name
        val room = columnWidth - (right - nameRight) - 24f
        while (text.length > 1 && namePaint.measureText(text) > room) text = text.dropLast(1)
        canvas.drawText(if (text == name) name else "$text…", nameRight, baseline, namePaint)
    }
    return bitmap
}

/** Saves the list image to the cache and opens the share sheet for it. */
internal fun shareClassListImage(context: Context, title: String, names: List<String>) {
    val dir = File(context.cacheDir, "class-lists").apply { mkdirs() }
    val file = File(dir, "${title.replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').ifEmpty { "class" }}.png")
    file.outputStream().use { renderClassListImage(title, names).compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}
