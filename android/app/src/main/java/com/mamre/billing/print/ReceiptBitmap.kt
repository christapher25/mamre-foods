package com.mamre.billing.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Dots each of the 32 columns gets, so the receipt fills the paper edge to edge: 18 on 80 mm, 12 on 58 mm. */
fun columnDots(width: PaperWidth): Int = width.dots / RECEIPT_WIDTH

/** Dots from one line to the next: about twice the column, the shape of a receipt printer's own letters. */
fun lineDots(width: PaperWidth): Int = columnDots(width) * 2

/** Lines before the first rule are the header (name, address, phone): printed bold, like [EscPos] does. */
fun headerLineCount(lines: List<String>): Int =
    lines.indexOfFirst { l -> l.isNotEmpty() && l.all { it == '-' } }.coerceAtLeast(0)

/**
 * Draws the receipt lines as a black and white picture exactly as wide as the paper. Every character sits in its own column, so
 * the amounts line up whatever font the phone has. The text still comes only from the receipt builders.
 */
fun receiptBitmap(lines: List<String>, width: PaperWidth): Bitmap {
    val column = columnDots(width)
    val line = lineDots(width)
    val bitmap = Bitmap.createBitmap(width.dots, (lines.size * line).coerceAtLeast(line), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val normal = Paint().apply {
        color = Color.BLACK
        typeface = Typeface.MONOSPACE
        textSize = column / MONOSPACE_ADVANCE_EM
    }
    val bold = Paint(normal).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
    val header = headerLineCount(lines)
    lines.forEachIndexed { i, text ->
        val paint = if (i < header) bold else normal
        val baseline = i * line + line * BASELINE
        text.forEachIndexed { c, ch -> if (ch != ' ') canvas.drawText(ch.toString(), (c * column).toFloat(), baseline, paint) }
    }
    return bitmap
}

/** A monospace letter is about 0.6 of the text size wide. */
private const val MONOSPACE_ADVANCE_EM = 0.6f
private const val BASELINE = 0.75f
