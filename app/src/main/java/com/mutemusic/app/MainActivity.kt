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
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var levelText: TextView
    private lateinit var meter: ProgressBar
    private lateinit var saveWav: CheckBox
    private var receiverRegistered = false

    private val recordPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) requestProjection() else setStatus("لازم تسمح بإذن الصوت عشان نقدر نعالج صوت التطبيقات.")
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val projectionPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
                    putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
                    putExtra(AudioCaptureService.EXTRA_SAVE_WAV, saveWav.isChecked)
                }
                ContextCompat.startForegroundService(this, serviceIntent)
                setStatus("جاري تشغيل محرك فصل الكلام. شغّل فيديو بصوت واضح في تطبيق آخر.")
            } else {
                setStatus("لم تتم الموافقة على التقاط الصوت.")
            }
        }

    private val statsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioCaptureService.ACTION_STATS -> {
                    val inputRms = intent.getFloatExtra(AudioCaptureService.EXTRA_INPUT_RMS, 0f)
                    val outputRms = intent.getFloatExtra(AudioCaptureService.EXTRA_OUTPUT_RMS, 0f)
                    val inferenceMs = intent.getFloatExtra(AudioCaptureService.EXTRA_INFERENCE_MS, 0f)
                    val samples = intent.getLongExtra(AudioCaptureService.EXTRA_SAMPLES, 0L)
                    val originalMuted = intent.getBooleanExtra(AudioCaptureService.EXTRA_ORIGINAL_MUTED, false)

                    meter.progress = (inputRms * 1000f).toInt().coerceIn(0, 1000)
                    levelText.text =
                        "دخل الصوت: ${(inputRms * 100).toInt().coerceIn(0, 100)}%  •  الخارج: ${(outputRms * 100).toInt().coerceIn(0, 100)}%\n" +
                        "زمن الذكاء الاصطناعي: ${"%.2f".format(inferenceMs)} ms  •  Samples: $samples"

                    status.text = when {
                        originalMuted -> "فلتر الكلام يعمل الآن، والصوت المعالج يخرج من الجهاز."
                        inputRms > 0.0005f -> "تم استقبال إشارة صوت. جاري تجهيز مسار الإخراج الآمن..."
                        else -> "مستني صوت قابل للالتقاط. بعض التطبيقات تمنع مشاركة صوتها؛ في الحالة دي الصوت الأصلي يفضل شغال."
                    }
                }
                AudioCaptureService.ACTION_FINISHED -> {
                    setStatus(intent.getStringExtra(AudioCaptureService.EXTRA_MESSAGE) ?: "انتهت الجلسة.")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AudioCaptureService.recoverOriginalAudio(this)
        buildScreen()

        ContextCompat.registerReceiver(
            this,
            statsReceiver,
            IntentFilter().apply {
                addAction(AudioCaptureService.ACTION_STATS)
                addAction(AudioCaptureService.ACTION_FINISHED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.rgb(8, 13, 22))
        }

        fun label(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(7), 0, dp(7))
            }

        root.addView(label("♫  MUTE MUSIC", 28f, Color.rgb(91, 226, 199), true))
        root.addView(label("VOICE ISOLATION ENGINE  •  TEST BUILD 0.3.0", 11f, Color.LTGRAY))
        root.addView(label("فصل الموسيقى عن الكلام", 22f, Color.WHITE, true))
        root.addView(label(
            "DeepFilterNet3 يعالج الصوت محلياً على الموبايل لتقليل الموسيقى والضوضاء والإبقاء على الكلام قدر الإمكان.",
            14f, Color.rgb(185, 199, 215)
        ))

        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(82, 222, 194))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(38, 54, 73))
        }
        root.addView(meter, LinearLayout.LayoutParams(-1, dp(14)))
        levelText = label("دخل الصوت: 0%  •  الخارج: 0%\nزمن المعالجة: --", 12f, Color.LTGRAY)
        root.addView(levelText, LinearLayout.LayoutParams(-1, -2))

        saveWav = CheckBox(this).apply {
            text = "احفظ عينة الصوت بعد الفلترة WAV (اختياري)"
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(85, 222, 194))
            isChecked = false
        }
        root.addView(saveWav, LinearLayout.LayoutParams(-1, -2))

        root.addView(Button(this).apply {
            text = "ابدأ فصل الموسيقى"
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    requestProjection()
                } else {
                    recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(Button(this).apply {
            text = "إيقاف الفلتر"
            setOnClickListener {
                startService(Intent(this@MainActivity, AudioCaptureService::class.java).apply {
                    action = AudioCaptureService.ACTION_STOP
                })
                setStatus("جارٍ إيقاف الفلتر وإرجاع صوت التطبيقات إلى حالته الطبيعية...")
            }
        }, LinearLayout.LayoutParams(-1, -2))

        status = label(
            "جاهز. وافق على نافذة Android ثم شغّل فيديو في تطبيق يدعم التقاط الصوت.",
            13f, Color.WHITE
        ).apply { gravity = Gravity.CENTER }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        root.addView(label(
            "مهم: بعض التطبيقات تمنع التقاط صوتها. لن يتم كتم الصوت الأصلي إلا بعد استقبال إشارة صوت فعلية. الفلترة تقلل الموسيقى لكنها لا تضمن إزالتها 100%.",
            12f, Color.rgb(245, 195, 103)
        ))

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun requestProjection() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionPermission.launch(manager.createScreenCaptureIntent())
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(statsReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        super.onDestroy()
    }
}
