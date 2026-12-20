package com.crashreplay.feature.evidence

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Camera preview bound to the composition's lifecycle.
 *
 * [controller] is handed back so the screen can trigger a capture; the preview owns
 * the camera binding and releases it when the composable leaves, which is what stops
 * the camera staying live behind the confirmation dialog.
 */
@Composable
fun CameraPreview(
    controller: CaptureController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }

    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null

        providerFuture.addListener({
            runCatching {
                provider = providerFuture.get()
                val preview = Preview.Builder().build().apply {
                    surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    // Quality over latency: this is evidence, and a damage photograph
                    // that is too soft to read a panel gap is not worth storing.
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()

                provider?.unbindAll()
                provider?.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                controller.attach(capture, ContextCompat.getMainExecutor(context))
            }.onFailure { Log.e(TAG, "Could not start the camera", it) }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            controller.detach()
            provider?.unbindAll()
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

/** Lets the screen take a picture without owning any CameraX types itself. */
class CaptureController {
    private var capture: ImageCapture? = null
    private var executor: Executor? = null

    val isReady: Boolean get() = capture != null

    fun attach(capture: ImageCapture, executor: Executor) {
        this.capture = capture
        this.executor = executor
    }

    fun detach() {
        capture = null
        executor = null
    }

    /**
     * Takes a photograph and returns the JPEG bytes.
     *
     * Bytes rather than a file: the image must never touch the disk unencrypted, and
     * `takePicture` writing to a temporary file then encrypting it would leave the
     * plaintext recoverable until the block was reused.
     */
    suspend fun capture(context: Context): Result<ByteArray> {
        val imageCapture = capture ?: return Result.failure(IllegalStateException("Camera not ready"))
        val exec = executor ?: return Result.failure(IllegalStateException("Camera not ready"))

        return suspendCancellableCoroutine { cont ->
            imageCapture.takePicture(
                exec,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bytes = runCatching { image.toJpegBytes() }
                        image.close()
                        cont.resume(bytes)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.e(TAG, "Capture failed", exception)
                        cont.resume(Result.failure(exception))
                    }
                },
            )
        }
    }

    private fun ImageProxy.toJpegBytes(): ByteArray {
        val buffer = planes[0].buffer
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }
}

private const val TAG = "CR/Camera"
