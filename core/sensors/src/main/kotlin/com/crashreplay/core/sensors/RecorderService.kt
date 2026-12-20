package com.crashreplay.core.sensors

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.crashreplay.core.reconstruction.DetectorConfig
import com.crashreplay.core.storage.CrashCapture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps [SensorRecorder] alive while the screen is off or the app is backgrounded.
 *
 * The service deliberately owns no sampling state: [SensorRecorder] is a singleton
 * injected here and into the UI, so there is no binder to marshal samples across and
 * no lifecycle race between "service started" and "screen observing". The service's
 * only jobs are the foreground notification and surviving process backgrounding.
 */
@AndroidEntryPoint
class RecorderService : Service() {

    @Inject
    lateinit var recorder: SensorRecorder

    @Inject
    lateinit var crashCapture: CrashCapture

    @Inject
    lateinit var settings: RecorderSettings

    private var scope: CoroutineScope? = null
    private var notificationJob: Job? = null
    private var crashJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                return START_NOT_STICKY
            }

            else -> startRecording()
        }
        // START_STICKY would restart with a null intent after a process kill and
        // silently resume recording the user did not ask for.
        return START_NOT_STICKY
    }

    private fun startRecording() {
        val preset = settings.detectorPreset()
        recorder.detectorConfig = preset.config

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(statusLine = getString(R.string.recorder_notification_starting)),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                0
            },
        )

        if (!recorder.start()) {
            stopRecording()
            return
        }

        notificationJob?.cancel()
        notificationJob = scope?.launch {
            while (true) {
                delay(NOTIFICATION_REFRESH_MS)
                updateNotification()
            }
        }

        // Persisting the window outlives this collector's own coroutine on purpose:
        // CrashCapture launches into `scope`, which survives until the service dies,
        // so a trigger arriving as recording stops still gets its post-roll saved.
        crashJob?.cancel()
        crashJob = scope?.launch {
            // Demo Mode is one crash per run. Measured in rehearsal: picking the phone
            // up to show the replay registered as further 1.4-1.6 g "crashes", and each
            // would open a new replay in front of the audience. So after the first one
            // the rest are ignored, and once it is saved, recording stops.
            val oneOnly = preset == DetectorPreset.DEMO
            val triggers = if (oneOnly) recorder.crashes.take(1) else recorder.crashes
            triggers.collect { trigger ->
                crashCapture.onTrigger(
                    this, trigger, preset.config, preset.name, recorder.ambientLuxForEvidence(),
                )
            }
            if (oneOnly) {
                merge(crashCapture.saved.map { }, crashCapture.failures.map { }).first()
                Log.i(TAG, "Demo Mode: crash saved, recording stopped")
                stopRecording()
            }
        }
    }

    private fun stopRecording() {
        notificationJob?.cancel()
        notificationJob = null
        crashJob?.cancel()
        crashJob = null
        recorder.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        notificationJob?.cancel()
        recorder.stop()
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    // --- notification ---

    private fun updateNotification() {
        // Posting without the runtime permission on 33+ is a silent no-op, but
        // checking keeps it explicit rather than mysterious.
        if (!canPostNotifications()) return

        val status = recorder.status.value
        val line = getString(
            R.string.recorder_notification_running,
            status.rates.fusedImuHz.toInt(),
            status.bufferedSeconds.toInt(),
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(line))
    }

    private fun buildNotification(statusLine: String): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.recorder_notification_title))
            .setContentText(statusLine)
            .setSmallIcon(R.drawable.ic_recording)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.recorder_notification_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.recorder_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.recorder_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "CR/Recorder"

        private const val CHANNEL_ID = "crashreplay.recorder"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_STOP = 1
        private const val NOTIFICATION_REFRESH_MS = 2_000L

        const val ACTION_START = "com.crashreplay.core.sensors.action.START"
        const val ACTION_STOP = "com.crashreplay.core.sensors.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, RecorderService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, RecorderService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
