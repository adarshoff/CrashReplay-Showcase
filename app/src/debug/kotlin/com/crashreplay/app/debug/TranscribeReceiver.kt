package com.crashreplay.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.crashreplay.ai.llm.ClaimExtractor
import com.crashreplay.ai.llm.LocalLlm
import com.crashreplay.ai.stt.AudioPcm
import com.crashreplay.ai.stt.SpeechToText
import com.crashreplay.ai.stt.WavPcm
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * DEBUG BUILDS ONLY: transcribes a WAV file through the app's real speech pipeline.
 *
 * Answers "does whisper work on this phone" without anyone speaking into it, by
 * feeding a known recording -- whisper.cpp's own jfk.wav -- through exactly the code
 * the statement screen uses, and logging the result:
 *
 *     adb push jfk.wav /sdcard/Android/data/com.crashreplay.app/files/
 *     adb shell am broadcast -a com.crashreplay.app.DEBUG_TRANSCRIBE \
 *         -n com.crashreplay.app/.debug.TranscribeReceiver --es file jfk.wav
 *     adb logcat -s CR/SttDebug
 *
 * Add `--ez extract true` to also run claim extraction on the transcript with the
 * on-device language model -- the whole voice -> text -> claims chain, repeatable
 * with the same recording every time, so two models can be compared fairly.
 *
 * Bring the app to the foreground first (`adb shell monkey -p com.crashreplay.app 1`).
 * A background process is pinned to the little cores: the first run from the
 * background took 18.5 s to transcribe what takes 6.7 s in the foreground, which is
 * not the number a rider recording a statement on screen would see.
 *
 * Lives in src/debug, so it does not exist in a release build. The file name is
 * resolved inside the app's own folder; it cannot be pointed anywhere else.
 */
@AndroidEntryPoint
class TranscribeReceiver : BroadcastReceiver() {

    @Inject
    lateinit var speechToText: SpeechToText

    @Inject
    lateinit var llm: LocalLlm

    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("file")?.substringAfterLast('/') ?: return
        val extract = intent.getBooleanExtra("extract", false)
        val file = File(context.getExternalFilesDir(null), name)

        // Not goAsync(): a broadcast gets about a minute, and loading two models plus
        // transcribing and extracting can take longer the first time. The first version
        // held the broadcast open and was killed with an ANR mid-extraction. The work
        // runs in the app's process instead; the broadcast returns at once.
        scope.launch {
            try {
                val audio = WavPcm.read(file.readBytes())
                val started = SystemClock.elapsedRealtime()
                speechToText.transcribe(audio.samples, audio.sampleRateHz).fold(
                    onSuccess = { text ->
                        Log.i(
                            TAG,
                            "%.1f s of audio -> %d ms: \"%s\"".format(
                                AudioPcm.seconds(audio.samples.size),
                                SystemClock.elapsedRealtime() - started,
                                text,
                            ),
                        )
                        if (extract) {
                            Log.i(TAG, "Model: ${llm.availability()}")
                            val result = ClaimExtractor(llm).extract(text)
                            Log.i(
                                TAG,
                                "Claims in ${result.latencyMs} ms on ${result.accelerator}, " +
                                    "${result.attempts} attempt(s), warning=${result.warning}",
                            )
                            result.claims.forEach { claim ->
                                Log.i(
                                    TAG,
                                    "  ${claim.type} speed=${claim.speedKmh} quote=\"${claim.quote}\"",
                                )
                            }
                        }
                    },
                    onFailure = { Log.e(TAG, "Transcription failed", it) },
                )
            } catch (e: Exception) {
                Log.e(TAG, "Could not read ${file.name}", e)
            }
        }
    }

    private companion object {
        const val TAG = "CR/SttDebug"

        /** Outlives the receiver; one run at a time is plenty for a debug hook. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
