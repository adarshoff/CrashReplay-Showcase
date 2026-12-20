package com.crashreplay.feature.evidence

import android.graphics.BitmapFactory
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Reads a number plate from a photograph, entirely on the device.
 *
 * Uses ML Kit's **bundled** Latin recogniser: the model ships inside the APK and needs
 * no network. The Play Services variant downloads its model on first use, which would
 * break the airplane-mode guarantee at exactly the wrong moment -- at a roadside, with
 * no signal, which is the situation this app exists for.
 *
 * The result is always a suggestion. Nothing here decides a plate is correct.
 */
class PlateScanner {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /**
     * Best plate candidate found in [jpeg], or an unrecognised candidate explaining
     * why not. Never throws for an unreadable image.
     */
    suspend fun scan(jpeg: ByteArray): PlateCandidate {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }
            .getOrNull()
            ?: return PlateCandidate("", "", false, "That image could not be read.")

        val text = runCatching { recognise(InputImage.fromBitmap(bitmap, 0)) }
            .onFailure { Log.e(TAG, "Text recognition failed", it) }
            .getOrNull()
            ?: return PlateCandidate("", "", false, "Text recognition was unavailable.")

        return bestCandidate(text)
    }

    /**
     * Picks the most plate-like line in the recognised text.
     *
     * A photograph of a damaged vehicle contains plenty of other text -- signage,
     * badges, a shop front behind. Every line is normalised and the one that actually
     * matches a plate layout wins; if none does, the longest plausible-looking line is
     * offered for the user to correct rather than nothing at all.
     */
    private fun bestCandidate(lines: List<String>): PlateCandidate {
        if (lines.isEmpty()) {
            return PlateCandidate("", "", false, "No text was found in that photograph.")
        }

        val candidates = lines.map { PlateNormalizer.normalize(it) }
        candidates.firstOrNull { it.recognised }?.let { return it }

        val fallback = candidates.maxByOrNull { it.formatted.length }
            ?: return PlateCandidate("", "", false, "No text was found in that photograph.")

        return fallback.copy(
            reason = "No number plate was recognised. Please type it in.",
        )
    }

    private suspend fun recognise(image: InputImage): List<String> =
        suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    // Blocks and lines both matter: a plate is often one line inside a
                    // block that also holds the state name or a dealer sticker.
                    val lines = buildList {
                        result.textBlocks.forEach { block ->
                            block.lines.forEach { add(it.text) }
                            add(block.text)
                        }
                    }
                    cont.resume(lines)
                }
                .addOnFailureListener { cont.resume(emptyList()) }
            cont.invokeOnCancellation { }
        }

    private companion object {
        const val TAG = "CR/Plate"
    }
}
