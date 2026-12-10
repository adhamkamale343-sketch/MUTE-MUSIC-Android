package com.mutemusic.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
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
        const val EXTRA_RMS = "rms"
        const val EXTRA_SAMPLES = "samples"
        const val EXTRA_MESSAGE = "message"
        private const val CHANNEL = "mute_music_capture"
        private const val NOTIFICATION_ID = 42
        private const val TAG = "MuteMusicCapture"
        private const val RATE = 48_000
    }

    @Volatile private var running = false
    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var wav: WavWriter? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY

        createChannel()
        val notification = notification("جاري تجهيز التقاط الصوت...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || data == null) {
            finish("بيانات إذن الالتقاط غير صالحة.")
            return START_NOT_STICKY
        }

        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture()
                    stopSelf()
                }
            }, null)
            beginCapture(intent?.getBooleanExtra(EXTRA_SAVE_WAV, false) ?: false)
        } catch (e: Exception) {
            Log.e(TAG, "Capture startup failed", e)
            finish("تعذر بدء الالتقاط: ${e.message ?: "خطأ غير معروف"}")
        }
        return START_NOT_STICKY
    }

    private fun beginCapture(save: Boolean) {
        val channelMask = AudioFormat.CHANNEL_IN_STEREO
        val min = AudioRecord.getMinBufferSize(RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "صيغة الصوت غير مدعومة" }

        val config = AudioPlaybackCaptureConfiguration.Builder(projection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(channelMask)
            .build()
        val audio = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min * 4, RATE))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        check(audio.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord لم ينجح في التهيئة" }
        recorder = audio

        if (save) {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
            check(dir.exists() || dir.mkdirs()) { "تعذر إنشاء مجلد العينة" }
            wav = WavWriter(File(dir, "mute_music_${System.currentTimeMillis()}.wav"), RATE, 2)
        }

        audio.startRecording()
        running = true
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("التقاط الصوت يعمل"))
        sendMessage("بدأ الالتقاط. شغّل صوتاً في تطبيق آخر يدعم المشاركة.")

        thread(name = "MuteMusicCapture", priority = Thread.NORM_PRIORITY) {
            val buffer = ShortArray(2048)
            var samples = 0L
            var lastUpdate = 0L
            try {
                while (running) {
                    val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        var energy = 0.0
                        for (i in 0 until count) {
                            val value = buffer[i].toDouble() / 32768.0
                            energy += value * value
                        }
                        val rms = sqrt(energy / count).toFloat()
                        wav?.write(buffer, count)
                        samples += count
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate >= 250) {
                            sendBroadcast(Intent(ACTION_STATS).setPackage(packageName).apply {
                                putExtra(EXTRA_RMS, rms)
                                putExtra(EXTRA_SAMPLES, samples)
                            })
                            lastUpdate = now
                        }
                    } else if (count < 0) error("AudioRecord read error: ${count}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Capture loop failed", e)
                sendMessage("توقف الالتقاط بسبب خطأ: ${e.message}")
            } finally {
                stopCapture()
                sendMessage(if (save) "انتهى الالتقاط. عينة WAV محفوظة داخل مساحة التطبيق." else "تم إيقاف الالتقاط.")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    @Synchronized
    private fun stopCapture() {
        running = false
        try { recorder?.stop() } catch (_: Exception) { }
        try { recorder?.release() } catch (_: Exception) { }
        recorder = null
        try { wav?.close() } catch (e: Exception) { Log.e(TAG, "WAV close failed", e) }
        wav = null
        try { projection?.stop() } catch (_: Exception) { }
        projection = null
    }

    private fun finish(message: String) {
        sendMessage(message)
        stopCapture()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendMessage(message: String) {
        sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName).putExtra(EXTRA_MESSAGE, message))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "MUTE MUSIC audio capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("MUTE MUSIC")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
