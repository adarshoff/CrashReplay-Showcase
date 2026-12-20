package com.crashreplay.feature.report

/** A table in the report. Columns are labelled in the report's language. */
data class ReportTable(val columns: List<String>, val rows: List<List<String>>) {
    val isEmpty: Boolean get() = rows.isEmpty()
}

data class ReportSection(
    val heading: String,
    val paragraphs: List<String> = emptyList(),
    val table: ReportTable? = null,
    /** Shown verbatim and quoted, e.g. the rider's own transcript. */
    val quote: String? = null,
)

/** Where the summary paragraph came from. Shown on the screen, not hidden. */
enum class ProseSource {
    /** The on-device model wrote it and it passed the fault-word check. */
    MODEL,

    /** Templated sentences: the model was unavailable, failed, or kept using blame. */
    TEMPLATE,
}

/**
 * A finished report in one language, ready to render to a screen or a PDF.
 *
 * Deliberately free of Android types so the whole assembly can be unit-tested. The
 * PDF renderer takes one of these and does nothing but lay it out -- no decisions
 * about content are made at drawing time, because a decision made inside a Canvas
 * call is a decision no test will ever see.
 */
data class ReportDocument(
    val language: ReportLanguage,
    val title: String,
    val subtitle: String,
    val header: List<String>,
    val sections: List<ReportSection>,
    val disclaimer: String,
    val proseSource: ProseSource,
) {
    /** Every sentence in the body, for the fault-word check and for tests. */
    fun allText(): List<String> = buildList {
        addAll(header)
        sections.forEach { section ->
            add(section.heading)
            addAll(section.paragraphs)
            section.quote?.let { add(it) }
            section.table?.let { table ->
                addAll(table.columns)
                table.rows.forEach { addAll(it) }
            }
        }
    }
}
