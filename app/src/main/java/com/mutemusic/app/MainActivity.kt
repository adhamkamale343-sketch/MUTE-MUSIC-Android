package com.mutemusic.app

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var meter: ProgressBar
    private lateinit var levelText: TextView
    private lateinit var saveWav: CheckBox

    private val recordPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) requestCapture() else status.text = "لازم تسمح بإذن الصوت لتجربة الالتقاط."
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val capturePermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val service = Intent(this, AudioCaptureService::class.java).apply {
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(AudioCaptureService.EXTRA_SAVE_WAV, saveWav.isChecked)
            }
            ContextCompat.startForegroundService(this, service)
            status.text = "بدأ الالتقاط. شغّل صوتاً في تطبيق آخر يسمح بالمشاركة."
        } else status.text = "لم تتم الموافقة على التقاط الصوت."
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioCaptureService.ACTION_STATS -> {
                    val rms = intent.getFloatExtra(AudioCaptureService.EXTRA_RMS, 0f)
                    val samples = intent.getLongExtra(AudioCaptureService.EXTRA_SAMPLES, 0L)
                    meter.progress = (rms * 1000f).toInt().coerceIn(0, 1000)
                    levelText.text = "مستوى الصوت: ${(rms * 100).toInt().coerceIn(0, 100)}% • Samples: ${samples}"
                    if (rms > 0.0005f) status.text = "فيه صوت واصل من مسار الالتقاط."
                }
                AudioCaptureService.ACTION_FINISHED ->
                    status.text = intent.getStringExtra(AudioCaptureService.EXTRA_MESSAGE) ?: "انتهى الالتقاط."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(AudioCaptureService.ACTION_STATS)
            addAction(AudioCaptureService.ACTION_FINISHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 22, 22, 22)
            setBackgroundColor(Color.rgb(8, 13, 22))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value; textSize = size; setTextColor(color)
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 8, 0, 8)
            }
        root.addView(text("♫  MUTE MUSIC", 27f, Color.rgb(91, 226, 199), true))
        root.addView(text("LIVE AUDIO ENGINE • TEST BUILD 0.2.0", 11f, Color.LTGRAY))
        root.addView(text("التقاط صوت التطبيقات", 20f, Color.WHITE, true))
        root.addView(text("اختبار الصوت الذي يسمح Android بالتقاطه، قبل إضافة محرك فصل الموسيقى.", 14f, Color.LTGRAY))
        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(82, 222, 194))
        }
        root.addView(meter, LinearLayout.LayoutParams(-1, 18))
        levelText = text("مستوى الصوت: 0%", 13f, Color.LTGRAY)
        root.addView(levelText)
        saveWav = CheckBox(this).apply {
            text = "احفظ عينة WAV محلياً (اختياري)"
            setTextColor(Color.WHITE); isChecked = false
        }
        root.addView(saveWav)
        root.addView(Button(this).apply {
            text = "ابدأ التقاط الصوت"
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) requestCapture()
                else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "إيقاف الالتقاط"
            setOnClickListener {
                startService(Intent(this@MainActivity, AudioCaptureService::class.java).setAction(AudioCaptureService.ACTION_STOP))
                status.text = "جارٍ إيقاف الالتقاط..."
            }
        }, LinearLayout.LayoutParams(-1, -2))
        status = text("جاهز. اضغط ابدأ ووافق على نافذة Android.", 14f, Color.WHITE)
        root.addView(status)
        root.addView(text("تنبيه: بعض التطبيقات تمنع التقاط صوتها. هذه النسخة لا تفصل الموسيقى ولا تستبدل الصوت الأصلي بعد.", 12f, Color.rgb(245, 195, 103)))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun requestCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        capturePermission.launch(manager.createScreenCaptureIntent())
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) { }
        super.onDestroy()
    }
}
