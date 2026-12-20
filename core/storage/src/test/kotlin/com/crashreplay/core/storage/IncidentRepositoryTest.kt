package com.crashreplay.core.storage

import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.GpsSample
import com.crashreplay.core.model.ImuSample
import com.crashreplay.core.model.Trace
import com.crashreplay.core.reconstruction.CrashTrigger
import com.crashreplay.core.reconstruction.DetectorConfig
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class IncidentRepositoryTest {

    @Test
    fun `saving writes the payload and records the metadata`() = runTest {
        val dao = FakeDao()
        val store = FakeStore()
        val repo = repository(dao, store)

        val result = repo.save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD")

        assertThat(result.isSuccess).isTrue()
        assertThat(dao.rows).hasSize(1)
        // The record, and its fingerprint beside it.
        assertThat(store.files).hasSize(2)
    }

    @Test
    fun `a failed payload write leaves no metadata row behind`() = runTest {
        // The ordering that matters: a row pointing at a missing file would put an
        // incident in the list that cannot produce the evidence it claims to have.
        val dao = FakeDao()
        val store = FakeStore(failOnWrite = true)
        val repo = repository(dao, store)

        val result = repo.save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD")

        assertThat(result.isFailure).isTrue()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `an empty trace is refused rather than saved as an empty incident`() = runTest {
        val dao = FakeDao()
        val repo = repository(dao, FakeStore())

        val result = repo.save(trigger(), Trace.EMPTY, CONFIG, TriggerSource.AUTO, "ROAD")

        assertThat(result.isFailure).isTrue()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `only a coarse location reaches the unencrypted database`() = runTest {
        val dao = FakeDao()
        val repo = repository(dao, FakeStore())

        repo.save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD")

        val row = dao.rows.single()
        // Precise coordinates must stay inside the encrypted payload.
        assertThat(row.latRounded).isEqualTo(12.97)
        assertThat(row.lonRounded).isEqualTo(77.59)
        assertThat(row.latRounded).isNotEqualTo(PRECISE_LAT)
    }

    @Test
    fun `the saved payload round trips back to the original trace`() = runTest {
        val dao = FakeDao()
        val store = FakeStore()
        val repo = repository(dao, store)
        val original = trace()

        val incident = repo.save(trigger(), original, CONFIG, TriggerSource.AUTO, "ROAD")
            .getOrThrow()

        val reloaded = incident.loadTrace()
        assertThat(reloaded.imu).hasSize(original.imu.size)
        assertThat(reloaded.gps).hasSize(original.gps.size)
    }

    @Test
    fun `an edited record no longer matches its fingerprint`() = runTest {
        val store = FakeStore()
        val incident = repository(FakeDao(), store)
            .save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD").getOrThrow()

        assertThat(incident.fingerprintCheck().status).isEqualTo(FingerprintStatus.MATCHES)

        // Change one reading in the stored record.
        val key = store.files.keys.single { !it.endsWith(FINGERPRINT_FILE) }
        val lines = store.files.getValue(key).lines().toMutableList()
        val row = lines.indexOfFirst { it.isNotEmpty() && it[0].isDigit() }
        lines[row] = lines[row].replaceFirst(",", ",9")
        store.files[key] = lines.joinToString(separator = "\n")

        assertThat(incident.fingerprintCheck().status).isEqualTo(FingerprintStatus.CHANGED)
    }

    @Test
    fun `the payload carries provenance the parser will skip`() = runTest {
        val dao = FakeDao()
        val store = FakeStore()

        repository(dao, store).save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "DEMO")

        val written = store.files.filterKeys { !it.endsWith(FINGERPRINT_FILE) }.values.single()
        assertThat(written).contains("# source=INCIDENT")
        assertThat(written).contains("# detector_preset=DEMO")
        assertThat(written).contains("# peak_horizontal_g=")
    }

    @Test
    fun `the stored window spans 20 s before to 10 s after the impact`() = runTest {
        val dao = FakeDao()
        repository(dao, FakeStore()).save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD")

        val row = dao.rows.single()
        assertThat((row.impactNanos - row.windowStartNanos) / 1_000_000).isEqualTo(20_000L)
        assertThat((row.windowEndNanos - row.impactNanos) / 1_000_000).isEqualTo(10_000L)
    }

    @Test
    fun `deleting removes both the row and the payload`() = runTest {
        val dao = FakeDao()
        val store = FakeStore()
        val repo = repository(dao, store)
        val incident = repo.save(trigger(), trace(), CONFIG, TriggerSource.AUTO, "ROAD").getOrThrow()

        repo.delete(incident.id)

        assertThat(dao.rows).isEmpty()
        assertThat(store.deleted).contains(incident.id)
    }

    // --- fixtures ---

    private fun repository(dao: IncidentDao, store: PayloadStore) =
        IncidentRepository(dao, store, UnconfinedTestDispatcher())

    private fun trigger() = CrashTrigger(
        atNanos = 10_000_000_000L,
        peakHorizontalG = 7.5f,
        peakVerticalG = 1.2f,
        jerkGPerSec = 110f,
        pulseMs = 90,
        speedChangeKmh = 22f,
        orientationChangeDeg = 18f,
        confidence = 0.8f,
    )

    private fun trace() = Trace(
        imu = (0 until 100).map { i ->
            ImuSample(
                tNanos = i * 2_500_000L,
                ax = 0f, ay = 0f, az = GRAVITY_MPS2,
                lax = 0.1f, lay = 0f, laz = 0f,
                gx = 0f, gy = 0f, gz = 0f,
                qw = 1f, qx = 0f, qy = 0f, qz = 0f,
            )
        },
        gps = listOf(
            GpsSample(0L, PRECISE_LAT, PRECISE_LON, 11f, 47f, 5f),
        ),
    )

    private class FakeDao : IncidentDao {
        val rows = mutableListOf<IncidentEntity>()
        override fun observeAll(): Flow<List<IncidentEntity>> = flowOf(rows)
        override suspend fun getAll() = rows.toList()
        override suspend fun getById(id: String) = rows.firstOrNull { it.id == id }
        override suspend fun insert(incident: IncidentEntity) { rows += incident }
        override suspend fun deleteById(id: String) { rows.removeAll { it.id == id } }
        override suspend fun count() = rows.size
    }

    private class FakeStore(private val failOnWrite: Boolean = false) : PayloadStore {
        val files = mutableMapOf<String, String>()
        val deleted = mutableListOf<String>()

        override fun fileFor(incidentId: String, name: String) = File("$incidentId/$name")

        override fun writeText(file: File, text: String) {
            if (failOnWrite) error("Keystore unavailable")
            files[file.path] = text
        }

        override fun readText(file: File): String =
            files[file.path] ?: error("No such payload: ${file.path}")

        override fun delete(incidentId: String): Boolean {
            deleted += incidentId
            files.keys.removeAll { it.startsWith(incidentId) }
            return true
        }
    }

    private companion object {
        val CONFIG = DetectorConfig.ROAD
        const val PRECISE_LAT = 12.971598
        const val PRECISE_LON = 77.594627
    }
}
