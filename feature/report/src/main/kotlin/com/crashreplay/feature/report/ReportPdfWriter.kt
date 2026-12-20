package com.crashreplay.feature.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.util.Log
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.PathPoint
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Lays a [ReportDocument] out as a PDF.
 *
 * This class makes no decisions about content. Everything it prints was settled in
 * [ReportNarrative] and checked before it got here -- a decision taken inside a draw
 * call is a decision no unit test will ever see, and the neutrality guarantee has to
 * be testable.
 *
 * Complex scripts are handled by the platform: `Canvas.drawText` shapes Devanagari and
 * Tamil through the system font fallback chain, so no font is bundled.
 */
class ReportPdfWriter {

    fun write(
        english: ReportDocument,
        regional: ReportDocument?,
        facts: ReportFacts,
        photos: List<Bitmap>,
        target: File,
    ): Result<File> = runCatching {
        val document = PdfDocument()
        try {
            val page = Page(document)

            page.title(english.title, english.subtitle)
            english.header.forEach { page.body(it) }
            page.gap(10f)

            renderSections(page, english, facts, photos)
            page.disclaimer(english.disclaimer)

            regional?.let {
                page.newPage()
                page.title(it.title, it.subtitle)
                it.header.forEach { line -> page.body(line) }
                page.gap(10f)
                // Figures are not repeated: they carry no language and the reader
                // already has them a page earlier.
                renderSections(page, it, facts, photos = emptyList(), withFigures = false)
                page.disclaimer(it.disclaimer)
            }

            page.finish()

            target.parentFile?.mkdirs()
            target.outputStream().use { document.writeTo(it) }
            Log.i(TAG, "Wrote ${target.name}, ${target.length()} bytes")
            target
        } finally {
            document.close()
        }
    }.onFailure { Log.e(TAG, "PDF generation failed", it) }

    private fun renderSections(
        page: Page,
        doc: ReportDocument,
        facts: ReportFacts,
        photos: List<Bitmap>,
        withFigures: Boolean = true,
    ) {
        doc.sections.forEach { section ->
            page.heading(section.heading)
            section.paragraphs.forEach { page.body(it) }
            section.quote?.let { page.quote(it) }

            if (withFigures && section.heading == ReportPhrases.of(doc.language).sectionEvents) {
                page.figures(facts)
            }

            section.table?.let { page.table(it) }
            page.gap(8f)
        }

        if (photos.isNotEmpty()) page.photos(photos)
    }

    private companion object {
        const val TAG = "CR/Report"
    }
}

/**
 * A running cursor over PDF pages.
 *
 * A4 at 72 dpi, which is what [PdfDocument] measures in. Everything advances [y] and
 * starts a new page when it would run off the bottom, so callers never think about
 * pagination.
 */
private class Page(private val document: PdfDocument) {

    private var pageNumber = 0
    private var current: PdfDocument.Page? = null
    private var canvas: Canvas = Canvas()
    private var y = 0f

    private val ink = Color.rgb(24, 24, 27)
    private val faint = Color.rgb(113, 113, 122)
    private val rule = Color.rgb(212, 212, 216)
    private val accent = Color.rgb(37, 99, 235)
    private val alert = Color.rgb(190, 24, 93)

    private val titlePaint = paint(20f, ink, Typeface.DEFAULT_BOLD)
    private val subtitlePaint = paint(10f, faint)
    private val headingPaint = paint(12f, ink, Typeface.DEFAULT_BOLD)
    private val bodyPaint = paint(9.5f, ink)
    private val quotePaint = paint(9.5f, ink, Typeface.create(Typeface.SERIF, Typeface.ITALIC))
    private val smallPaint = paint(8f, faint)
    private val tableHeadPaint = paint(8.5f, ink, Typeface.DEFAULT_BOLD)
    private val tablePaint = paint(8.5f, ink)
    private val linePaint = Paint().apply {
        color = rule
        strokeWidth = 0.6f
        isAntiAlias = true
    }

    init {
        newPage()
    }

    fun newPage() {
        current?.let { document.finishPage(it) }
        pageNumber++
        val info = PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), pageNumber).create()
        current = document.startPage(info)
        canvas = current!!.canvas
        y = MARGIN
        footer()
    }

    fun finish() {
        current?.let { document.finishPage(it) }
        current = null
    }

    fun gap(amount: Float) {
        y += amount
    }

    fun title(text: String, subtitle: String) {
        ensure(46f)
        canvas.drawText(text, MARGIN, y + 16f, titlePaint)
        y += 22f
        canvas.drawText(subtitle, MARGIN, y + 8f, subtitlePaint)
        y += 16f
        canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, linePaint)
        y += 12f
    }

    fun heading(text: String) {
        ensure(30f)
        y += 6f
        canvas.drawText(text, MARGIN, y + 10f, headingPaint)
        y += 16f
        canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, linePaint)
        y += 10f
    }

    fun body(text: String) = paragraph(text, bodyPaint, MARGIN, CONTENT)

    fun quote(text: String) {
        val indent = MARGIN + 14f
        val start = y
        paragraph(text, quotePaint, indent, CONTENT - 14f)
        canvas.drawLine(MARGIN + 4f, start - 2f, MARGIN + 4f, y - 4f, Paint(linePaint).apply {
            color = accent
            strokeWidth = 2f
        })
        y += 2f
    }

    private fun paragraph(text: String, paint: Paint, x: Float, width: Float) {
        wrap(text, paint, width).forEach { line ->
            ensure(paint.textSize + 4f)
            canvas.drawText(line, x, y + paint.textSize, paint)
            y += paint.textSize + 3.5f
        }
        y += 4f
    }

    fun table(table: ReportTable) {
        if (table.isEmpty) return

        val widths = columnWidths(table)
        ensure(26f)

        // Header row.
        var x = MARGIN
        table.columns.forEachIndexed { i, label ->
            canvas.drawText(ellipsise(label, tableHeadPaint, widths[i]), x, y + 9f, tableHeadPaint)
            x += widths[i]
        }
        y += 13f
        canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, linePaint)
        y += 4f

        table.rows.forEach { row ->
            // A row is wrapped as a block so a verdict never separates from its reason
            // across a page break.
            val cells = row.mapIndexed { i, cell -> wrap(cell, tablePaint, widths[i] - 6f) }
            val height = cells.maxOf { it.size } * (tablePaint.textSize + 3f) + 5f
            ensure(height)

            var cx = MARGIN
            cells.forEachIndexed { i, lines ->
                var cy = y
                lines.forEach {
                    canvas.drawText(it, cx, cy + tablePaint.textSize, tablePaint)
                    cy += tablePaint.textSize + 3f
                }
                cx += widths[i]
            }
            y += height
            canvas.drawLine(MARGIN, y - 2f, WIDTH - MARGIN, y - 2f, linePaint)
        }
        y += 6f
    }

    /** Weighted so the evidence column, which is prose, gets the room it needs. */
    private fun columnWidths(table: ReportTable): List<Float> {
        val weights = when (table.columns.size) {
            4 -> listOf(0.12f, 0.28f, 0.32f, 0.28f)
            3 -> listOf(0.3f, 0.24f, 0.46f)
            else -> List(table.columns.size) { 1f / table.columns.size }
        }
        return weights.map { it * CONTENT }
    }

    fun figures(facts: ReportFacts) {
        if (facts.path.size >= 2) {
            ensure(FIGURE_HEIGHT + 18f)
            canvas.drawText("Track, north up", MARGIN, y + 8f, smallPaint)
            y += 12f
            drawTrack(facts)
            y += FIGURE_HEIGHT + 8f
        }
        if (facts.speedSeriesKmh.size >= 2) {
            ensure(FIGURE_HEIGHT + 18f)
            val label = if (facts.gpsAvailable) "Speed, km/h" else "Speed, km/h (estimated)"
            canvas.drawText(label, MARGIN, y + 8f, smallPaint)
            y += 12f
            drawSpeed(facts)
            y += FIGURE_HEIGHT + 8f
        }
    }

    private fun drawTrack(facts: ReportFacts) {
        val box = RectF(MARGIN, y, WIDTH - MARGIN, y + FIGURE_HEIGHT)
        frame(box)

        val points = facts.path
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        // Square extent, so a track is never stretched along one axis into a shape the
        // vehicle did not take.
        val extent = max(max(maxX - minX, maxY - minY), 4f)
        val scale = (minOf(box.width(), box.height()) - 20f) / extent
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f

        fun project(p: PathPoint) = floatArrayOf(
            box.centerX() + (p.x - cx) * scale,
            // North up: canvas y grows downwards.
            box.centerY() - (p.y - cy) * scale,
        )

        val track = Path()
        points.forEachIndexed { i, p ->
            val (px, py) = project(p)
            if (i == 0) track.moveTo(px, py) else track.lineTo(px, py)
        }
        canvas.drawPath(
            track,
            Paint().apply {
                color = accent
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                isAntiAlias = true
            },
        )

        facts.events.forEach { event ->
            val at = points.lastOrNull { it.tMs <= event.tMs } ?: return@forEach
            val (px, py) = project(at)
            canvas.drawCircle(
                px,
                py,
                if (event.type == EventType.IMPACT) 3.5f else 2.2f,
                Paint().apply {
                    color = if (event.type == EventType.IMPACT) alert else faint
                    isAntiAlias = true
                },
            )
        }
    }

    private fun drawSpeed(facts: ReportFacts) {
        val box = RectF(MARGIN, y, WIDTH - MARGIN, y + FIGURE_HEIGHT)
        frame(box)

        val series = facts.speedSeriesKmh
        val tMin = series.first().tMs.toFloat()
        val tMax = series.last().tMs.toFloat()
        val span = max(tMax - tMin, 1f)
        val vMax = max(series.maxOf { it.v }, 1f)

        fun px(tMs: Long) = box.left + 8f + (tMs - tMin) / span * (box.width() - 16f)
        fun py(v: Float) = box.bottom - 8f - v / vMax * (box.height() - 16f)

        val line = Path()
        series.forEachIndexed { i, p ->
            if (i == 0) line.moveTo(px(p.tMs), py(p.v)) else line.lineTo(px(p.tMs), py(p.v))
        }
        canvas.drawPath(
            line,
            Paint().apply {
                color = accent
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                isAntiAlias = true
            },
        )

        // The impact moment, so braking before it can be read off the graph directly.
        if (tMin <= 0f && tMax >= 0f) {
            canvas.drawLine(
                px(0), box.top + 4f, px(0), box.bottom - 4f,
                Paint().apply {
                    color = alert
                    strokeWidth = 0.9f
                },
            )
        }

        canvas.drawText(
            String.format(Locale.ROOT, "%.0f", vMax),
            box.left + 3f,
            box.top + 10f,
            smallPaint,
        )
        canvas.drawText(
            String.format(Locale.ROOT, "%+.0f s to %+.0f s", tMin / 1000f, tMax / 1000f),
            box.left + 3f,
            box.bottom - 3f,
            smallPaint,
        )
    }

    private fun frame(box: RectF) {
        canvas.drawRect(
            box,
            Paint().apply {
                color = rule
                style = Paint.Style.STROKE
                strokeWidth = 0.6f
            },
        )
    }

    fun photos(bitmaps: List<Bitmap>) {
        val width = (CONTENT - GUTTER) / 2f

        bitmaps.chunked(2).forEach { pair ->
            val height = pair.maxOf { width * it.height / it.width.toFloat() }
                .coerceAtMost(220f)
            ensure(height + 8f)

            pair.forEachIndexed { i, bitmap ->
                val left = MARGIN + i * (width + GUTTER)
                val drawn = width * bitmap.height / bitmap.width.toFloat()
                canvas.drawBitmap(
                    bitmap,
                    Rect(0, 0, bitmap.width, bitmap.height),
                    RectF(left, y, left + width, y + minOf(drawn, height)),
                    Paint().apply { isFilterBitmap = true },
                )
            }
            y += height + 8f
        }
    }

    fun disclaimer(text: String) {
        val lines = wrap(text, smallPaint, CONTENT - 16f)
        val height = lines.size * (smallPaint.textSize + 3f) + 16f
        ensure(height + 10f)

        y += 8f
        canvas.drawRoundRect(
            RectF(MARGIN, y, WIDTH - MARGIN, y + height),
            4f,
            4f,
            Paint().apply {
                color = rule
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
            },
        )

        var ty = y + 8f
        lines.forEach {
            canvas.drawText(it, MARGIN + 8f, ty + smallPaint.textSize, smallPaint)
            ty += smallPaint.textSize + 3f
        }
        y += height + 6f
    }

    private fun footer() {
        canvas.drawText(
            "Generated on this device. No network was used.  Page $pageNumber",
            MARGIN,
            HEIGHT - MARGIN + 14f,
            smallPaint,
        )
    }

    /** Starts a new page if [needed] points will not fit below the cursor. */
    private fun ensure(needed: Float) {
        if (y + needed > HEIGHT - MARGIN - 6f) newPage()
    }

    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        if (text.isEmpty()) return emptyList()

        val lines = mutableListOf<String>()
        var rest = text.replace('\n', ' ')

        while (rest.isNotEmpty()) {
            val fits = paint.breakText(rest, true, width, null)
            if (fits >= rest.length) {
                lines += rest
                break
            }
            // Break on the last space that fits, so words stay whole. A long token with
            // no space -- a plate, a reference id -- is cut, which is better than one
            // line silently running off the page.
            val slice = rest.substring(0, fits)
            val cut = slice.lastIndexOf(' ').takeIf { it > 0 } ?: fits
            lines += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trimStart()
        }
        return lines
    }

    private fun ellipsise(text: String, paint: Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        val fits = paint.breakText(text, true, width - paint.measureText("…"), null)
        return text.substring(0, fits.coerceAtLeast(0)) + "…"
    }

    private fun paint(size: Float, colour: Int, face: Typeface? = null) = Paint().apply {
        color = colour
        textSize = size
        isAntiAlias = true
        typeface = face ?: Typeface.DEFAULT
    }

    companion object {
        /** A4 at 72 dpi, the unit PdfDocument measures in. */
        const val WIDTH = 595f
        const val HEIGHT = 842f
        const val MARGIN = 42f
        const val CONTENT = WIDTH - MARGIN * 2
        const val GUTTER = 10f
        const val FIGURE_HEIGHT = 150f
    }
}

private operator fun FloatArray.component1() = this[0]
private operator fun FloatArray.component2() = this[1]
