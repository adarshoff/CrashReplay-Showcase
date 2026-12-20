package com.crashreplay.core.reconstruction

/**
 * Serialises [EventTimeline] to the exact JSON in DESIGN.md.
 *
 * Hand-written rather than reflective. This document is a contract with three
 * consumers -- the replay UI, the LLM prompt, and the PDF report -- and its field
 * names appear verbatim in a prompt. A serialisation library would let a field be
 * renamed by an innocent-looking property rename, and the failure would surface as
 * the LLM quietly producing worse output rather than as a compile error. Here the
 * shape is written out where a reviewer can see it, and `EventTimelineJsonTest`
 * pins it.
 *
 * It also keeps `:core:reconstruction` free of a serialisation dependency and its
 * compiler plugin, which matters for a module whose whole point is being cheap to
 * unit-test.
 */
object EventTimelineJson {

    fun write(timeline: EventTimeline, pretty: Boolean = true): String {
        val sb = StringBuilder()
        val w = Writer(sb, pretty)

        w.obj {
            w.str("incidentId", timeline.incidentId)
            w.num("impactTimeMs", timeline.impactTimeMs)
            w.bool("gpsAvailable", timeline.gpsAvailable)

            if (timeline.impact != null) {
                w.key("impact")
                w.obj {
                    w.num("peakG", round2(timeline.impact.peakG))
                    w.num("directionDeg", round1(timeline.impact.directionDeg))
                    w.str("zone", timeline.impact.zone.name)
                    w.str("confidence", timeline.impact.confidence.name)
                    timeline.impact.deltaVKmh?.let { w.num("deltaVKmh", round1(it)) }
                }
            } else {
                w.nul("impact")
            }

            w.key("events")
            w.arr(timeline.events) { e ->
                w.obj {
                    w.num("tMs", e.tMs)
                    w.str("type", e.type.name)
                    e.peakG?.let { w.num("peakG", round2(it)) }
                    e.yawRateDps?.let { w.num("yawRateDps", round1(it)) }
                    e.speedKmh?.let { w.num("speedKmh", round1(it)) }
                    e.durationMs?.let { w.num("durationMs", it) }
                    w.str("confidence", e.confidence.name)
                    e.note?.let { w.str("note", it) }
                    e.side?.let { w.str("side", it.name) }
                }
            }

            w.key("speedSeriesKmh")
            w.arr(timeline.speedSeriesKmh) { p ->
                w.obj {
                    w.num("tMs", p.tMs)
                    w.num("v", round1(p.v))
                }
            }

            w.key("notes")
            w.arr(timeline.notes) { w.value(quote(it)) }
        }
        return sb.toString()
    }

    private fun round1(v: Float) = Math.round(v * 10f) / 10f
    private fun round2(v: Float) = Math.round(v * 100f) / 100f

    private fun quote(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    /** Minimal pretty-printing JSON writer. */
    private class Writer(private val sb: StringBuilder, private val pretty: Boolean) {
        private var indent = 0
        private var needsComma = false

        /** True immediately after a key, where the value must follow on the same line. */
        private var afterKey = false

        fun obj(body: () -> Unit) {
            if (afterKey) afterKey = false else separator()
            sb.append('{')
            indent++
            needsComma = false
            body()
            indent--
            newline()
            sb.append('}')
            needsComma = true
        }

        fun <T> arr(items: Iterable<T>, body: (T) -> Unit) {
            if (afterKey) afterKey = false else separator()
            sb.append('[')
            indent++
            needsComma = false
            items.forEach { body(it) }
            indent--
            if (items.any()) newline()
            sb.append(']')
            needsComma = true
        }

        fun key(name: String) {
            separator()
            sb.append(quote(name)).append(':')
            if (pretty) sb.append(' ')
            needsComma = false
            afterKey = true
        }

        fun str(name: String, value: String) { key(name); value(quote(value)) }
        fun num(name: String, value: Number) { key(name); value(value.toString()) }
        fun bool(name: String, value: Boolean) { key(name); value(value.toString()) }
        fun nul(name: String) { key(name); value("null") }

        fun value(raw: String) {
            if (afterKey) afterKey = false else if (needsComma) separator()
            sb.append(raw)
            needsComma = true
        }

        private fun separator() {
            if (needsComma) sb.append(',')
            if (needsComma || sb.isNotEmpty()) newline()
            needsComma = false
        }

        private fun newline() {
            if (!pretty || sb.isEmpty()) return
            sb.append('\n').append("  ".repeat(indent))
        }
    }
}
