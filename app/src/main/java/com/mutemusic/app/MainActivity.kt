package com.mutemusic.app

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var levelText: TextView
    private lateinit var meter: ProgressBar
    private lateinit var saveWav: CheckBox
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private var receiverRegistered = false
    private var dark = true
    private var saveWavEnabled = false
    private var sessionRunning = false
    private var sessionStarting = false
    private var meterProgress = 0
    private var levelMessage = "الدخل 0%   •   الخرج 0%\nزمن المعالجة: --"
    private var statusMessage = "جاهز. اضغط ابدأ، وافق على نافذة Android، ثم شغّل فيديو في تطبيق آخر."
    private val bg get() = if (dark) Color.rgb(8,17,16) else Color.rgb(245,249,246)
    private val surface get() = if (dark) Color.rgb(17,31,28) else Color.WHITE
    private val ink get() = if (dark) Color.rgb(241,248,244) else Color.rgb(21,39,31)
    private val muted get() = if (dark) Color.rgb(164,185,173) else Color.rgb(91,112,99)
    private val green = Color.rgb(45,205,128)

    private val recordPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) requestProjection() else {
            sessionStarting = false
            setSessionRunning(false)
            setStatus("لازم تسمح بإذن الصوت عشان نقدر نعالج صوت التطبيقات.")
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val projectionPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(AudioCaptureService.EXTRA_SAVE_WAV, saveWavEnabled)
            }
            try {
                ContextCompat.startForegroundService(this, serviceIntent)
                sessionStarting = false
                setSessionRunning(true)
                setStatus("جاري تشغيل محرك عزل الكلام. شغّل فيديو بصوت واضح في تطبيق آخر.")
            } catch (e: Exception) {
                sessionStarting = false
                setSessionRunning(false)
                setStatus("تعذر بدء الخدمة: \${e.message ?: "خطأ غير معروف"}")
            }
        } else {
            sessionStarting = false
            setSessionRunning(false)
            setStatus("لم تتم الموافقة على التقاط الصوت.")
        }
    }
    private val statsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioCaptureService.ACTION_STATS -> {
                    setSessionRunning(true)
                    val inputRms = intent.getFloatExtra(AudioCaptureService.EXTRA_INPUT_RMS, 0f)
                    val outputRms = intent.getFloatExtra(AudioCaptureService.EXTRA_OUTPUT_RMS, 0f)
                    val inferenceMs = intent.getFloatExtra(AudioCaptureService.EXTRA_INFERENCE_MS, 0f)
                    val samples = intent.getLongExtra(AudioCaptureService.EXTRA_SAMPLES, 0L)
                    val originalMuted = intent.getBooleanExtra(AudioCaptureService.EXTRA_ORIGINAL_MUTED, false)
                    meterProgress = (inputRms * 1000f).toInt().coerceIn(0,1000)
                    meter.progress = meterProgress
                    levelMessage = "الدخل ${(inputRms*100).toInt().coerceIn(0,100)}%   •   الخرج ${(outputRms*100).toInt().coerceIn(0,100)}%\nزمن المعالجة: ${"%.2f".format(inferenceMs)} ms   •   Samples: $samples"
                    levelText.text = levelMessage
                    statusMessage = when {
                        originalMuted -> "الفلتر يعمل الآن — الصوت المعالج يخرج من الجهاز."
                        inputRms > 0.0005f -> "وصلت إشارة صوت. جاري تجهيز مسار الإخراج الآمن..."
                        else -> "في انتظار صوت قابل للالتقاط. بعض التطبيقات تمنع مشاركة الصوت؛ وقتها سيظل الصوت الأصلي شغالاً."
                    }
                    status.text = statusMessage
                }
                AudioCaptureService.ACTION_FINISHED -> {
                    setSessionRunning(false)
                    setStatus(intent.getStringExtra(AudioCaptureService.EXTRA_MESSAGE) ?: "انتهت الجلسة.")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = getPreferences(Context.MODE_PRIVATE).getBoolean("dark_mode", true)
        saveWavEnabled = getPreferences(Context.MODE_PRIVATE).getBoolean("save_wav", false)
        AudioCaptureService.recoverOriginalAudio(this)
        buildScreen()
        ContextCompat.registerReceiver(this, statsReceiver, IntentFilter().apply {
            addAction(AudioCaptureService.ACTION_STATS); addAction(AudioCaptureService.ACTION_FINISHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card(color: Int = surface, radius: Int = 22) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), if (dark) Color.rgb(39,66,54) else Color.rgb(222,235,225))
    }
    private fun label(value: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun buildScreen() {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) 0 else
            (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(18),dp(20),dp(30)); setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("MUTE MUSIC",21f,ink,true))
        brand.addView(label("VOICE ISOLATION",10f,muted,true))
        header.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        val theme = label(if(dark) "☀  Light" else "☾  Dark",13f,green,true).apply {
            gravity=Gravity.CENTER; setPadding(dp(15),dp(10),dp(15),dp(10)); background=card(radius=30)
            setOnClickListener {
                dark=!dark; getPreferences(Context.MODE_PRIVATE).edit().putBoolean("dark_mode",dark).apply(); buildScreen()
            }
        }
        header.addView(theme); page.addView(header)

        val hero = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(22),dp(20),dp(22))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(17,75,52),Color.rgb(20,42,34),Color.rgb(18,31,29))).apply { cornerRadius=dp(26).toFloat() }
        }
        hero.addView(label("●  ENGINE READY     •     VERSION 0.3.0",10f,Color.rgb(153,245,190),true))
        val headline=label("صوت أوضح.\nضوضاء أقل.",30f,Color.WHITE,true)
        headline.setPadding(0,dp(16),0,dp(8)); hero.addView(headline)
        hero.addView(label("عزل ذكي للكلام باستخدام DeepFilterNet3 — معالجة محلية على جهازك.",13f,Color.rgb(210,231,218)))
        startButton=Button(this).apply {
            text="ابدأ فصل الموسيقى  →"; isAllCaps=false; textSize=15f; typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(8,35,22)); background=GradientDrawable().apply { setColor(Color.rgb(75,224,145)); cornerRadius=dp(15).toFloat() }
            setOnClickListener {
                if (sessionRunning || sessionStarting) return@setOnClickListener
                sessionStarting = true
                setSessionStarting(true)
                setStatus("جاري تجهيز إذن التقاط الصوت...")
                if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) requestProjection()
                else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        hero.addView(startButton,LinearLayout.LayoutParams(-1,dp(54)).apply { topMargin=dp(20) })
        page.addView(hero,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(24) })

        val monitorTitle=label("مراقبة الصوت",18f,ink,true).apply { setPadding(dp(2),dp(24),0,dp(12)) }
        page.addView(monitorTitle)
        val monitor=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(17),dp(18),dp(17)); background=card() }
        val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        row.addView(label("مستوى الإشارة",14f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        row.addView(label("LIVE METER",10f,green,true)); monitor.addView(row)
        meter=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=1000; progress=meterProgress; progressTintList=ColorStateList.valueOf(green)
            progressBackgroundTintList=ColorStateList.valueOf(if(dark) Color.rgb(42,60,51) else Color.rgb(225,237,228))
        }
        monitor.addView(meter,LinearLayout.LayoutParams(-1,dp(9)).apply { topMargin=dp(17); bottomMargin=dp(12) })
        levelText=label(levelMessage,12f,muted); monitor.addView(levelText)
        page.addView(monitor)

        page.addView(label("إعدادات الجلسة",18f,ink,true).apply { setPadding(dp(2),dp(22),0,dp(12)) })
        val options=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(10),dp(16),dp(10)); background=card() }
        saveWav=CheckBox(this).apply {
            text="حفظ الصوت المعالج بصيغة WAV"; textSize=14f; setTextColor(ink)
            buttonTintList=ColorStateList.valueOf(green); isChecked=saveWavEnabled; minHeight=dp(52)
            setOnCheckedChangeListener { _, checked ->
                saveWavEnabled = checked
                getPreferences(Context.MODE_PRIVATE).edit().putBoolean("save_wav", checked).apply()
            }
        }
        options.addView(saveWav)
        options.addView(label("يُحفظ التسجيل داخل مجلد Music الخاص بالتطبيق، ويُطبق الاختيار على الجلسة التالية.",11f,muted).apply {
            setPadding(dp(36),0,dp(4),dp(10))
        })
        page.addView(options)

        stopButton=Button(this).apply {
            text="إيقاف الفلتر"; isAllCaps=false; textSize=14f; setTextColor(ink); background=card()
            contentDescription = "إيقاف معالجة الصوت وإرجاع الصوت الأصلي"
            setOnClickListener {
                startService(Intent(this@MainActivity,AudioCaptureService::class.java).apply { action=AudioCaptureService.ACTION_STOP })
                isEnabled=false
                setStatus("جارٍ إيقاف الفلتر وإرجاع صوت التطبيقات إلى حالته الطبيعية...")
            }
        }
        page.addView(stopButton,LinearLayout.LayoutParams(-1,dp(50)).apply { topMargin=dp(12) })
        setSessionRunning(sessionRunning)

        val statusCard=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(14),dp(16),dp(14)); background=card() }
        statusCard.addView(label("حالة المحرك",11f,green,true))
        status=label(statusMessage,13f,ink).apply { setPadding(0,dp(7),0,0) }
        statusCard.addView(status); page.addView(statusCard,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(14) })
        page.addView(label("معلومة مهمة\nبعض التطبيقات تمنع التقاط صوتها. لن يتم كتم الصوت الأصلي إلا بعد استقبال إشارة فعلية. الفلترة تقلل الموسيقى والضوضاء لكنها لا تضمن إزالتها بنسبة 100%.",11f,muted).apply {
            setPadding(dp(3),dp(16),dp(3),0)
        })
        setContentView(ScrollView(this).apply { isFillViewport=true; setBackgroundColor(bg); addView(page) })
    }

    private fun requestProjection() {
        val manager=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionPermission.launch(manager.createScreenCaptureIntent())
    }
    private fun setStatus(message: String) {
        statusMessage = message
        if(::status.isInitialized) status.text=message
    }
    private fun setSessionStarting(starting: Boolean) {
        sessionStarting = starting
        if (::startButton.isInitialized) {
            startButton.isEnabled = !starting && !sessionRunning
            startButton.text = if (starting) "جاري التجهيز..." else if (sessionRunning) "المعالجة شغالة  •  LIVE" else "ابدأ فصل الموسيقى  →"
            startButton.alpha = if (starting || sessionRunning) 0.78f else 1f
        }
        if (::stopButton.isInitialized) stopButton.isEnabled = sessionRunning
        if (::saveWav.isInitialized) saveWav.isEnabled = !starting && !sessionRunning
    }
    private fun setSessionRunning(running: Boolean) {
        sessionRunning = running
        setSessionStarting(sessionStarting)
    }
    override fun onDestroy() {
        if(receiverRegistered) { try { unregisterReceiver(statsReceiver) } catch (_:Exception) { }; receiverRegistered=false }
        super.onDestroy()
    }
}
