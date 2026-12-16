package com.mutemusic.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.sqrt

class AudioCaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SAVE_WAV = "save_wav"

        const val ACTION_STOP = "com.mutemusic.app.STOP"
        const val ACTION_STATS = "com.mutemusic.app.STATS"
        const val ACTION_FINISHED = "com.mutemusic.app.FINISHED"

        const val EXTRA_INPUT_RMS = "input_rms"
        const val EXTRA_OUTPUT_RMS = "output_rms"
        const val EXTRA_INFERENCE_MS = "inference_ms"
        const val EXTRA_SAMPLES = "samples"
        const val EXTRA_ORIGINAL_MUTED = "original_muted"
        const val EXTRA_MESSAGE = "message"

        private const val TAG = "MuteMusicAudio"
        private const val CHANNEL_ID = "mute_music_voice_filter"
        private const val NOTIFICATION_ID = 53
        private const val PREFS = "mute_music_audio_state"
        private const val KEY_MUTED_BY_APP = "music_muted_by_mute_music"
        private const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
        private const val EXTRA_STREAM_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED"

        private const val RATE = DeepFilterNet3.SAMPLE_RATE
        private const val FRAME = DeepFilterNet3.FRAME_SIZE

        @Volatile
        private var activeSession = false

        /** Repairs a media mute left behind if Android killed the process unexpectedly. */
        fun recoverOriginalAudio(context: Context) {
            if (activeSession) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_MUTED_BY_APP, false)) return
            try {
                context.getSystemService(AudioManager::class.java)
                    .adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) { }
            prefs.edit().putBoolean(KEY_MUTED_BY_APP, false).apply()
        }
    }

    @Volatile private var running = false
    @Volatile private var stopMessage = "تم إيقاف الفلتر."
    @Volatile private var outputVolume = 1.0f

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var model: DeepFilterNet3? = null
    private var wavWriter: WavWriter? = null
    private var worker: Thread? = null
    private var mutedByUs = false
    private var sourceMutedForOutput = false
    private var muteReceiverRegistered = false

    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    private val muteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_STREAM_MUTE_CHANGED || !mutedByUs) return
            val isMuted = intent.getBooleanExtra(EXTRA_STREAM_MUTED, true)
            if (!isMuted) {
                // Volume-up may unmute STREAM_MUSIC. Re-mute it and use that press for our filtered output.
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                outputVolume = (outputVolume + 0.08f).coerceAtMost(1.0f)
                audioTrack?.setVolume(outputVolume)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            requestStop("تم إيقاف الفلتر وإرجاع صوت التطبيقات.")
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        if (intent == null) {
            finishWithoutWorker("طلب تشغيل غير مكتمل.")
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = notification("جاري تجهيز محرك فصل الكلام...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val projectionData: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        }

        if (resultCode == 0 || projectionData == null) {
            finishWithoutWorker("بيانات موافقة Android على الالتقاط غير صالحة.")
            return START_NOT_STICKY
        }

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, projectionData)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    requestStop("انتهت جلسة مشاركة الصوت من Android.")
                }
            }, Handler(Looper.getMainLooper()))

            setupAudioCapture()
            setupAudioOutput()
            model = DeepFilterNet3(this)

            running = true
            activeSession = true
            if (intent.getBooleanExtra(EXTRA_SAVE_WAV, false)) {
                val directory = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
                wavWriter = WavWriter(File(directory, "MUTE_MUSIC_filtered_${System.currentTimeMillis()}.wav"), RATE)
            }

            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification("محرك فصل الكلام يعمل — انتظار إشارة صوت..."))

            worker = thread(start = true, name = "MuteMusic-DF3") { processLoop() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start speech filter", e)
            finishWithoutWorker("تعذر تشغيل محرك الفصل: ${e.message ?: "خطأ غير معروف"}")
        }

        return START_NOT_STICKY
    }

    private fun setupAudioCapture() {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val minimum = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT
        )
        check(minimum > 0) { "صيغة التقاط الصوت غير مدعومة على الجهاز." }

        val recorder = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, FRAME * Float.SIZE_BYTES * 2))
            .setAudioPlaybackCaptureConfig(config)
            .build()

        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            "تعذر تهيئة AudioRecord لالتقاط صوت التطبيقات."
        }

        // Keep capture buffering close to the device's native audio burst.
        // Android may clamp this to its supported minimum.
        val inputBurstFrames = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
            ?.toIntOrNull() ?: FRAME
        recorder.setBufferSizeInFrames(maxOf(FRAME * 2, inputBurstFrames * 2))
        audioRecord = recorder
        recorder.startRecording()
    }

    private fun setupAudioOutput() {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val minimum = AudioTrack.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT
        )
        check(minimum > 0) { "صيغة إخراج الصوت غير مدعومة على الجهاز." }

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, FRAME * Float.SIZE_BYTES * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        check(track.state == AudioTrack.STATE_INITIALIZED) { "تعذر تهيئة إخراج الصوت المعالج." }

        // Shrink the playback queue to roughly two native bursts (but never below two model frames).
        val outputBurstFrames = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
            ?.toIntOrNull() ?: FRAME
        track.setBufferSizeInFrames(maxOf(FRAME * 2, outputBurstFrames * 2))
        track.setVolume(outputVolume)
        audioTrack = track
        track.play()
    }

    private fun processLoop() {
        var sampleCount = 0L
        var frameCount = 0
        var activeFrames = 0
        var lastBroadcast = 0L
        val input = FloatArray(FRAME)

        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (running) {
                val read = audioRecord?.read(input, 0, FRAME, AudioRecord.READ_BLOCKING) ?: break
                if (!running) break
                if (read < 0) error("AudioRecord read failed: $read")
                if (read != FRAME) continue

                val inputRms = rms(input)
                sampleCount += read
                if (inputRms > 0.0005f) activeFrames++ else activeFrames = 0

                // Do not mute the source app until Android actually delivers non-silent captured audio.
                if (!sourceMutedForOutput && activeFrames >= 2) {
                    sourceMutedForOutput = muteOriginalMusicStream()
                    if (!sourceMutedForOutput) {
                        stopMessage = "Android لم يسمح بكتم مسار الصوت الأصلي؛ تركناه يعمل بدون تغيير."
                        break
                    }
                }

                val start = System.nanoTime()
                val filtered = model?.processFrame(input) ?: error("نموذج الفصل غير جاهز.")
                val inferenceMs = (System.nanoTime() - start) / 1_000_000f
                val outputRms = rms(filtered)

                if (sourceMutedForOutput) {
                    for (i in filtered.indices) filtered[i] = filtered[i].coerceIn(-1f, 1f)
                    val written = audioTrack?.write(filtered, 0, FRAME, AudioTrack.WRITE_BLOCKING) ?: -1
                    if (written < 0) error("AudioTrack write failed: $written")
                    wavWriter?.write(filtered, written)
                }

                frameCount++
                val now = System.currentTimeMillis()
                if (now - lastBroadcast >= 180) {
                    sendBroadcast(Intent(ACTION_STATS).setPackage(packageName).apply {
                        putExtra(EXTRA_INPUT_RMS, inputRms)
                        putExtra(EXTRA_OUTPUT_RMS, outputRms)
                        putExtra(EXTRA_INFERENCE_MS, inferenceMs)
                        putExtra(EXTRA_SAMPLES, sampleCount)
                        putExtra(EXTRA_ORIGINAL_MUTED, sourceMutedForOutput)
                    })
                    lastBroadcast = now
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Filter loop failed", e)
            stopMessage = "توقف محرك الفصل: ${e.message ?: "خطأ غير معروف"}"
        } finally {
            if (stopMessage == "تم إيقاف الفلتر.") {
                stopMessage = if (sourceMutedForOutput) "انتهت جلسة الفلتر وتم إرجاع صوت التطبيقات."
                    else "انتهت الجلسة. لم يصل صوت قابل للالتقاط، لذلك لم نكتم الصوت الأصلي."
            }
            releaseResources()
            sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName).putExtra(EXTRA_MESSAGE, stopMessage))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun muteOriginalMusicStream(): Boolean {
        if (audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            // The user had already muted media; don't claim ownership of that mute.
            return true
        }

        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MUTED_BY_APP, true).commit()

        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        if (audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            mutedByUs = true
            registerMuteObserver()
            return true
        }

        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MUTED_BY_APP, false).commit()
        return false
    }

    private fun registerMuteObserver() {
        if (muteReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            muteReceiver,
            IntentFilter(ACTION_STREAM_MUTE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        muteReceiverRegistered = true
    }

    private fun rms(values: FloatArray): Float {
        var energy = 0.0
        for (value in values) energy += value.toDouble() * value.toDouble()
        return sqrt(energy / values.size).toFloat()
    }

    private fun requestStop(message: String) {
        stopMessage = message
        running = false
        try { audioRecord?.stop() } catch (_: Exception) { }
        if (worker == null) finishWithoutWorker(message)
    }

    @Synchronized
    private fun releaseResources() {
        running = false

        if (muteReceiverRegistered) {
            try { unregisterReceiver(muteReceiver) } catch (_: Exception) { }
            muteReceiverRegistered = false
        }

        try { audioRecord?.stop() } catch (_: Exception) { }
        try { audioRecord?.release() } catch (_: Exception) { }
        audioRecord = null

        try { audioTrack?.stop() } catch (_: Exception) { }
        try { audioTrack?.release() } catch (_: Exception) { }
        audioTrack = null

        try { model?.close() } catch (_: Exception) { }
        model = null

        try { wavWriter?.close() } catch (e: Exception) { Log.e(TAG, "WAV close failed", e) }
        wavWriter = null

        try { projection?.stop() } catch (_: Exception) { }
        projection = null

        if (mutedByUs || getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MUTED_BY_APP, false)) {
            try {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) { }
            getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_MUTED_BY_APP, false).commit()
        }
        mutedByUs = false
        sourceMutedForOutput = false
        activeSession = false
    }

    private fun finishWithoutWorker(message: String) {
        stopMessage = message
        releaseResources()
        sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName).putExtra(EXTRA_MESSAGE, message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MUTE MUSIC voice filter", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MUTE MUSIC")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        requestStop("تم إغلاق جلسة الفلتر.")
        if (worker == null) releaseResources()
        super.onDestroy()
    }
}
