package com.crashreplay.core.model

import java.io.BufferedReader
import java.io.Reader

/**
 * Reads and writes the CSV trace format defined in DESIGN.md.
 *
 * Pure Kotlin on purpose: :core:reconstruction has zero Android dependencies but
 * still needs to load traces (Phase 2 `CsvSource`), so the format cannot live in
 * :core:sensors.
 *
 * Row shape: every row carries `t_nanos`, then EITHER the IMU columns or the GPS
 * columns, with the other side left empty. Interleaving two differently-clocked
 * streams into one flat schema this way is lossless -- neither stream's timestamps
 * get rounded onto the other's. Rows are sorted by `t_nanos` ascending.
 */
object TraceCsv {

    const val HEADER: String =
        "t_nanos,ax,ay,az,lax,lay,laz,gx,gy,gz,qw,qx,qy,qz,lat,lon,speed_mps,bearing_deg,gps_acc_m"

    private const val COLUMN_COUNT = 19

    // Column indices, mirroring HEADER.
    private const val T_NANOS = 0
    private const val AX = 1
    private const val LAX = 4
    private const val GX = 7
    private const val QW = 10
    private const val LAT = 14
    private const val LON = 15
    private const val SPEED = 16
    private const val BEARING = 17
    private const val GPS_ACC = 18

    /**
     * Writes [trace] to [out] as CSV, merging both streams in timestamp order.
     * Nothing is buffered internally -- pass a buffered writer for large traces.
     */
    fun write(trace: Trace, out: Appendable) {
        trace.meta.forEach { (k, v) -> out.append("# ").append(k).append('=').append(v).append('\n') }
        out.append(HEADER).append('\n')

        val imu = trace.imu
        val gps = trace.gps
        var i = 0
        var g = 0

        // Standard merge of two already-sorted streams.
        while (i < imu.size || g < gps.size) {
            val takeImu = when {
                i >= imu.size -> false
                g >= gps.size -> true
                else -> imu[i].tNanos <= gps[g].tNanos
            }
            if (takeImu) {
                writeImuRow(imu[i], out)
                i++
            } else {
                writeGpsRow(gps[g], out)
                g++
            }
        }
    }

    fun writeToString(trace: Trace): String = buildString { write(trace, this) }

    private fun writeImuRow(s: ImuSample, out: Appendable) {
        out.append(s.tNanos.toString())
        appendFloats(out, s.ax, s.ay, s.az, s.lax, s.lay, s.laz, s.gx, s.gy, s.gz, s.qw, s.qx, s.qy, s.qz)
        // lat,lon,speed_mps,bearing_deg,gps_acc_m
        out.append(",,,,,").append('\n')
    }

    private fun writeGpsRow(s: GpsSample, out: Appendable) {
        out.append(s.tNanos.toString())
        // 13 empty IMU columns
        repeat(13) { out.append(',') }
        out.append(',').append(fmt(s.lat))
        out.append(',').append(fmt(s.lon))
        out.append(',').append(s.speedMps?.let { fmt(it) } ?: "")
        out.append(',').append(s.bearingDeg?.let { fmt(it) } ?: "")
        out.append(',').append(fmt(s.accuracyM))
        out.append('\n')
    }

    private fun appendFloats(out: Appendable, vararg values: Float) {
        for (v in values) {
            out.append(',').append(fmt(v))
        }
    }

    /** Plain decimal, locale-independent, no scientific notation for ordinary magnitudes. */
    private fun fmt(v: Float): String = trimZeros(v.toDouble())

    private fun fmt(v: Double): String = trimZeros(v)

    private fun trimZeros(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return ""
        val s = String.format(java.util.Locale.ROOT, "%.6f", v)
        // "1.500000" -> "1.5", "2.000000" -> "2"
        return if ('.' in s) s.trimEnd('0').trimEnd('.') else s
    }

    /**
     * Parses a trace. Unknown extra columns are ignored; missing trailing columns are
     * treated as empty, so a hand-edited file still loads.
     *
     * @throws TraceFormatException if the header is absent or malformed.
     */
    fun read(reader: Reader): Trace {
        val buffered = reader as? BufferedReader ?: BufferedReader(reader)
        val imu = ArrayList<ImuSample>()
        val gps = ArrayList<GpsSample>()

        var headerSeen = false
        var lineNumber = 0
        val meta = LinkedHashMap<String, String>()

        buffered.forEachLine { rawLine ->
            lineNumber++
            val line = rawLine.trim()
            if (line.startsWith("#")) {
                val pair = line.removePrefix("#").trim()
                val eq = pair.indexOf('=')
                if (eq > 0) meta[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
                return@forEachLine
            }
            if (line.isEmpty()) return@forEachLine

            if (!headerSeen) {
                if (!line.startsWith("t_nanos")) {
                    throw TraceFormatException(
                        "Line $lineNumber: expected header starting with 't_nanos', got: $line",
                    )
                }
                headerSeen = true
                return@forEachLine
            }

            val cols = line.split(',')
            val tNanos = cols.getOrNull(T_NANOS)?.trim()?.toLongOrNull()
                ?: throw TraceFormatException("Line $lineNumber: missing or invalid t_nanos")

            // A row is a GPS row when it has coordinates; otherwise it is an IMU row.
            val lat = cols.doubleAt(LAT)
            val lon = cols.doubleAt(LON)
            if (lat != null && lon != null) {
                gps += GpsSample(
                    tNanos = tNanos,
                    lat = lat,
                    lon = lon,
                    speedMps = cols.floatAt(SPEED),
                    bearingDeg = cols.floatAt(BEARING),
                    accuracyM = cols.floatAt(GPS_ACC) ?: Float.NaN,
                )
            } else if (cols.floatAt(AX) != null) {
                imu += ImuSample(
                    tNanos = tNanos,
                    ax = cols.floatAt(AX) ?: 0f,
                    ay = cols.floatAt(AX + 1) ?: 0f,
                    az = cols.floatAt(AX + 2) ?: 0f,
                    lax = cols.floatAt(LAX) ?: 0f,
                    lay = cols.floatAt(LAX + 1) ?: 0f,
                    laz = cols.floatAt(LAX + 2) ?: 0f,
                    gx = cols.floatAt(GX) ?: 0f,
                    gy = cols.floatAt(GX + 1) ?: 0f,
                    gz = cols.floatAt(GX + 2) ?: 0f,
                    qw = cols.floatAt(QW) ?: 1f,
                    qx = cols.floatAt(QW + 1) ?: 0f,
                    qy = cols.floatAt(QW + 2) ?: 0f,
                    qz = cols.floatAt(QW + 3) ?: 0f,
                )
            }
            // Rows that are neither (all data columns empty) are skipped silently.
        }

        if (!headerSeen) throw TraceFormatException("No CSV header found")
        return Trace(imu, gps, meta)
    }

    fun readFromString(text: String): Trace = read(text.reader())

    private fun List<String>.floatAt(index: Int): Float? =
        getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }?.toFloatOrNull()

    private fun List<String>.doubleAt(index: Int): Double? =
        getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()

    /** Number of columns in [HEADER]; exposed for tests. */
    val columnCount: Int get() = COLUMN_COUNT
}

class TraceFormatException(message: String) : IllegalArgumentException(message)
