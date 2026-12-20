package com.crashreplay.feature.replay.match

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.reconstruction.Reconstructor
import com.crashreplay.core.reconstruction.match.CrashMatch
import com.crashreplay.core.reconstruction.match.CrashRecord
import com.crashreplay.core.reconstruction.match.MatchResult
import com.crashreplay.core.reconstruction.match.SignedRecord
import com.crashreplay.core.reconstruction.match.VehicleClass
import com.crashreplay.core.storage.IMPACT_UTC_MS
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.placement
import com.crashreplay.feature.replay3d.VehicleSettings
import com.crashreplay.feature.replay3d.VehicleType
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import javax.inject.Inject

data class MatchUiState(
    val loading: Boolean = true,
    val error: String? = null,
    /** This phone's record. */
    val own: CrashRecord? = null,
    /** This phone's record as signed QR text. */
    val ownQr: String? = null,
    /** True when this incident came from a simulated trace: said on screen. */
    val simulated: Boolean = false,
    val scanning: Boolean = false,
    val result: MatchResult? = null,
    val scanProblem: String? = null,
)

/**
 * Crash Match: this phone's signed account of the collision, and the other vehicle's.
 *
 * The key that signs lives in the Android Keystore and never leaves it. A valid
 * signature shows a record is unchanged since that phone signed it; it does not show
 * whose phone it was, and the screen says so.
 */
@HiltViewModel
class MatchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: IncidentRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val _state = MutableStateFlow(MatchUiState())
    val state: StateFlow<MatchUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.value = withContext(Dispatchers.Default) {
                runCatching {
                    val incident = repository.get(incidentId) ?: error("That incident is no longer stored.")
                    val trace = incident.loadTrace()
                    val timeline = Reconstructor().reconstruct(
                        trace, incident.id, incident.entity.impactOrNull(), incident.entity.placement(),
                    )
                    val vehicle = trace.meta["vehicle"]
                        ?.let { runCatching { VehicleClass.valueOf(it) }.getOrNull() }
                        ?: when (VehicleSettings(context).vehicleType) {
                            VehicleType.CAR -> VehicleClass.CAR
                            VehicleType.TWO_WHEELER -> VehicleClass.TWO_WHEELER
                        }
                    val own = CrashRecord.of(
                        timeline = timeline,
                        impactUtcMs = trace.meta[IMPACT_UTC_MS]?.toLongOrNull() ?: incident.entity.createdUtcMs,
                        vehicle = vehicle,
                        fingerprint = incident.fingerprintCheck().current,
                    ) ?: error("Crash Match needs an incident with an impact; this one has none.")
                    val (priv, pub) = signingKey()
                    MatchUiState(
                        loading = false,
                        own = own,
                        ownQr = SignedRecord.encode(own, priv, pub),
                        simulated = trace.meta["simulated"] == "true",
                    )
                }.getOrElse { MatchUiState(loading = false, error = it.message ?: "Could not prepare the record.") }
            }
        }
    }

    fun startScan() {
        _state.value = _state.value.copy(scanning = true, scanProblem = null)
    }

    fun cancelScan() {
        _state.value = _state.value.copy(scanning = false)
    }

    /** A QR was read. Anything that is not a Crash Match code is said so, not guessed at. */
    fun onScanned(text: String) {
        val own = _state.value.own ?: return
        if (!_state.value.scanning) return
        val decoded = SignedRecord.decode(text)
        _state.value = if (decoded == null) {
            _state.value.copy(scanProblem = "That code is not a CrashReplay record. Keep scanning.")
        } else if (decoded.record.fingerprint == own.fingerprint) {
            _state.value.copy(scanProblem = "That is this phone's own code. Scan the other vehicle's.")
        } else {
            _state.value.copy(
                scanning = false,
                scanProblem = null,
                result = CrashMatch.check(own, decoded.record, signaturesValid = true to decoded.signatureValid),
            )
        }
    }

    fun clearResult() {
        _state.value = _state.value.copy(result = null)
    }

    /** The Keystore key that signs this phone's records; made on first use. */
    private fun signingKey(): Pair<PrivateKey, PublicKey> {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build(),
                )
            }.generateKeyPair()
        }
        val entry = store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        return entry.privateKey to entry.certificate.publicKey
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "crashreplay_match"
    }
}
