package com.crashreplay.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.Assert.assertThrows

class TraceCsvTest {

    @Test
    fun `header matches the format in DESIGN-md exactly`() {
        assertThat(TraceCsv.HEADER).isEqualTo(
            "t_nanos,ax,ay,az,lax,lay,laz,gx,gy,gz,qw,qx,qy,qz," +
                "lat,lon,speed_mps,bearing_deg,gps_acc_m",
        )
    }

    @Test
    fun `every row has the same column count as the header`() {
        val csv = TraceCsv.writeToString(Trace(listOf(imu(1L), imu(2L)), listOf(gps(3L))))
        val lines = csv.trim().lines()

        val expected = TraceCsv.HEADER.split(',').size
        assertThat(expected).isEqualTo(19)
        lines.forEach { line ->
            assertThat(line.split(',')).hasSize(expected)
        }
    }

    @Test
    fun `imu rows leave gps columns empty`() {
        val csv = TraceCsv.writeToString(Trace(listOf(imu(1L)), emptyList()))
        val row = csv.trim().lines()[1].split(',')

        // lat,lon,speed_mps,bearing_deg,gps_acc_m are the last five columns.
        assertThat(row.takeLast(5)).containsExactly("", "", "", "", "")
    }

    @Test
    fun `gps rows leave imu columns empty`() {
        val csv = TraceCsv.writeToString(Trace(emptyList(), listOf(gps(1L))))
        val row = csv.trim().lines()[1].split(',')

        assertThat(row.subList(1, 14)).containsExactlyElementsIn(List(13) { "" })
        assertThat(row[14].toDouble()).isWithin(1e-6).of(12.9716)
    }

    @Test
    fun `streams are merged in timestamp order`() {
        val trace = Trace(
            imu = listOf(imu(10L), imu(30L)),
            gps = listOf(gps(20L)),
        )

        val timestamps = TraceCsv.writeToString(trace).trim().lines()
            .drop(1)
            .map { it.substringBefore(',').toLong() }

        assertThat(timestamps).containsExactly(10L, 20L, 30L).inOrder()
    }

    @Test
    fun `round trip preserves both streams`() {
        val original = Trace(
            imu = listOf(
                ImuSample(
                    tNanos = 1_000_000L,
                    ax = 0.25f, ay = -1.5f, az = 9.81f,
                    lax = 0.25f, lay = -1.5f, laz = 0.001f,
                    gx = 0.01f, gy = -0.02f, gz = 0.5f,
                    qw = 0.7071f, qx = 0f, qy = 0f, qz = 0.7071f,
                ),
            ),
            gps = listOf(
                GpsSample(
                    tNanos = 2_000_000L,
                    lat = 12.9716,
                    lon = 77.5946,
                    speedMps = 11.5f,
                    bearingDeg = 47.25f,
                    accuracyM = 4.5f,
                ),
            ),
        )

        val parsed = TraceCsv.readFromString(TraceCsv.writeToString(original))

        assertThat(parsed.imu).hasSize(1)
        assertThat(parsed.gps).hasSize(1)

        val i = parsed.imu.single()
        assertThat(i.tNanos).isEqualTo(1_000_000L)
        assertThat(i.ax).isWithin(TOL).of(0.25f)
        assertThat(i.az).isWithin(TOL).of(9.81f)
        assertThat(i.laz).isWithin(TOL).of(0.001f)
        assertThat(i.gz).isWithin(TOL).of(0.5f)
        assertThat(i.qw).isWithin(TOL).of(0.7071f)

        val g = parsed.gps.single()
        assertThat(g.lat).isWithin(1e-6).of(12.9716)
        assertThat(g.lon).isWithin(1e-6).of(77.5946)
        assertThat(g.speedMps!!).isWithin(TOL).of(11.5f)
        assertThat(g.bearingDeg!!).isWithin(TOL).of(47.25f)
    }

    @Test
    fun `missing speed and bearing round trip as null, not zero`() {
        val trace = Trace(
            imu = emptyList(),
            gps = listOf(gps(1L).copy(speedMps = null, bearingDeg = null)),
        )

        val parsed = TraceCsv.readFromString(TraceCsv.writeToString(trace))

        assertThat(parsed.gps.single().speedMps).isNull()
        assertThat(parsed.gps.single().bearingDeg).isNull()
    }

    @Test
    fun `comment and blank lines are ignored`() {
        val csv = buildString {
            appendLine("# crashreplay trace")
            appendLine()
            appendLine(TraceCsv.HEADER)
            appendLine("100,0,0,9.81,0,0,0,0,0,0,1,0,0,0,,,,,")
        }

        val parsed = TraceCsv.readFromString(csv)

        assertThat(parsed.imu).hasSize(1)
        assertThat(parsed.imu.single().tNanos).isEqualTo(100L)
    }

    @Test
    fun `a file without a header is rejected rather than silently parsed`() {
        val headerless = "100,0,0,9.81,0,0,0,0,0,0,1,0,0,0,,,,,\n"

        assertThrows(TraceFormatException::class.java) {
            TraceCsv.readFromString(headerless)
        }
    }

    @Test
    fun `empty trace still writes a header`() {
        val csv = TraceCsv.writeToString(Trace.EMPTY)

        assertThat(csv.trim()).isEqualTo(TraceCsv.HEADER)
        assertThat(TraceCsv.readFromString(csv).isEmpty).isTrue()
    }

    @Test
    fun `imu rate is derived from timestamps`() {
        // 5 samples spanning 40 ms -> 4 intervals of 10 ms -> 100 Hz
        val samples = (0..4).map { imu(it * 10_000_000L) }

        assertThat(Trace(samples, emptyList()).imuRateHz).isWithin(0.01).of(100.0)
    }

    private fun imu(tNanos: Long) = ImuSample(
        tNanos = tNanos,
        ax = 0f, ay = 0f, az = GRAVITY_MPS2,
        lax = 0f, lay = 0f, laz = 0f,
        gx = 0f, gy = 0f, gz = 0f,
        qw = 1f, qx = 0f, qy = 0f, qz = 0f,
    )

    private fun gps(tNanos: Long) = GpsSample(
        tNanos = tNanos,
        lat = 12.9716,
        lon = 77.5946,
        speedMps = 10f,
        bearingDeg = 90f,
        accuracyM = 5f,
    )

    private companion object {
        const val TOL = 1e-4f
    }
}
