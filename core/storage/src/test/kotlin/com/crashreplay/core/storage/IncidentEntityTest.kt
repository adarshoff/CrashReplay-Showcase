package com.crashreplay.core.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.abs

/**
 * The privacy boundary in the schema: the Room database is NOT encrypted, so nothing
 * in it may be precise enough to place someone. Precise coordinates live only inside
 * the encrypted trace file.
 */
class IncidentEntityTest {

    @Test
    fun `coordinates are rounded to roughly a kilometre`() {
        val exact = 12.971598
        val rounded = IncidentEntity.roundCoordinate(exact)

        assertThat(rounded).isEqualTo(12.97)

        // 2 dp of latitude is ~1.1 km. The stored value must not be able to
        // identify a street, let alone a doorway.
        val errorMetres = abs(exact - rounded) * 111_320.0
        assertThat(errorMetres).isGreaterThan(100.0)
    }

    @Test
    fun `rounding works for negative coordinates too`() {
        assertThat(IncidentEntity.roundCoordinate(-33.8688)).isEqualTo(-33.87)
        assertThat(IncidentEntity.roundCoordinate(-0.1276)).isEqualTo(-0.13)
    }

    @Test
    fun `two nearby points collapse to the same stored coordinate`() {
        // Points 200 m apart must be indistinguishable once stored.
        val a = IncidentEntity.roundCoordinate(12.9716)
        val b = IncidentEntity.roundCoordinate(12.9734)

        assertThat(a).isEqualTo(b)
    }
}
