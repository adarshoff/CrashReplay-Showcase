package com.crashreplay.core.storage

import android.content.Context
import android.util.Log
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Encrypts incident payloads at rest (DESIGN.md constraint #3).
 *
 * Google Tink `StreamingAead` (AES-256-GCM-HKDF) with the keyset wrapped by a
 * hardware-backed Android Keystore master key. Chosen over Jetpack Security's
 * `EncryptedFile`, which has been unmaintained since 2022 -- see docs/decisions.md.
 *
 * Streaming matters here, not just as an optimisation: a 30 s trace is ~1.5 MB and a
 * damage photo is larger again. Decrypting to a plaintext temporary file, or holding
 * a whole decrypted payload in memory to hand to a reader, would put the cleartext
 * somewhere the encryption was supposed to keep it out of.
 *
 * The *associated data* for each file is its own name. That binds the ciphertext to
 * its identity: a trace file renamed over another incident's fails to decrypt rather
 * than silently attaching the wrong evidence to the wrong crash.
 */
/**
 * The subset of [EncryptedFileStore] that [IncidentRepository] needs.
 *
 * Exists so the repository's save ordering can be tested against a store that fails
 * on demand, without an Android Keystore.
 */
interface PayloadStore {
    fun fileFor(incidentId: String, name: String): File
    fun writeText(file: File, text: String)
    fun readText(file: File): String
    fun delete(incidentId: String): Boolean
}

class EncryptedFileStore(
    private val context: Context,
    /** Root for encrypted payloads, inside app-private storage. */
    val root: File = File(context.filesDir, "incidents"),
) : PayloadStore {

    private val aead: StreamingAead by lazy {
        StreamingAeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, PREF_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM_HKDF_4KB"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
            // Registry-based getPrimitive is deprecated upstream but the configuration
            // based replacement is not yet exposed for StreamingAead in tink-android.
            .let { @Suppress("DEPRECATION") it.getPrimitive(StreamingAead::class.java) }
    }

    fun directoryFor(incidentId: String): File =
        File(root, incidentId).apply { mkdirs() }

    override fun fileFor(incidentId: String, name: String): File =
        File(directoryFor(incidentId), name)

    /** Encrypting sink. Close it to finalise the ciphertext. */
    fun openWrite(file: File): OutputStream {
        file.parentFile?.mkdirs()
        return aead.newEncryptingStream(file.outputStream(), associatedData(file))
    }

    /** Decrypting source. Nothing is written to disk in the clear. */
    fun openRead(file: File): InputStream =
        aead.newDecryptingStream(file.inputStream(), associatedData(file))

    override fun writeText(file: File, text: String) {
        openWrite(file).bufferedWriter().use { it.write(text) }
    }

    override fun readText(file: File): String =
        openRead(file).bufferedReader().use { it.readText() }

    override fun delete(incidentId: String): Boolean =
        File(root, incidentId).deleteRecursively()

    /** Total bytes of stored ciphertext, for the About screen. */
    fun totalBytes(): Long =
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * Verifies the keyset is usable, creating it on first call. Worth doing at a
     * moment we can report, rather than discovering a Keystore problem mid-crash.
     */
    fun warmUp(): Result<Unit> = runCatching {
        aead
        Unit
    }.onFailure { Log.e(TAG, "Keystore unavailable; incidents cannot be encrypted", it) }

    private fun associatedData(file: File): ByteArray = file.name.toByteArray()

    private companion object {
        const val TAG = "CR/Crypto"
        const val KEYSET_NAME = "crashreplay_payload_keyset"
        const val PREF_FILE = "crashreplay_keyset_prefs"

        /** Hardware-backed where the device supports it. */
        const val MASTER_KEY_URI = "android-keystore://crashreplay_master_key"
    }
}
