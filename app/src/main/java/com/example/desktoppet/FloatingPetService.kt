package com.example.desktoppet

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.DisplayMetrics
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class FloatingPetService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var rootView: LinearLayout
    private lateinit var bubbleView: TextView
    private lateinit var petView: ImageView
    private lateinit var inputBar: LinearLayout
    private lateinit var etInput: EditText
    private lateinit var params: WindowManager.LayoutParams

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsStatusNote = "系统语音未就绪"
    private val mainHandler = Handler(Looper.getMainLooper())

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private var endpoint = ""
    private var apiKey = ""
    private var model = ""
    private var maxContext = 10
    private var persona = "你是一个温柔、体贴、优雅成熟的大姐姐桌宠，说话轻柔亲切，每次回复简短自然（1-2句话）。"
    private var greeting = "一直都在等你呢，累了就来陪我聊聊天吧。"

    private val history = mutableListOf<Pair<String, String>>()
    private var idleAnimSet: AnimatorSet? = null
    private var isDockedLeft = false
    private var isDockedRight = false
    private var screenWidth = 1800
    private var screenHeight = 2880

    private var petBaseWidth = 360
    private var petBaseHeight = 480
    private var currentScale = 1.0f

    private val tapActions = listOf(
        Pair("lean_soft", "今天也辛苦了……靠在姐姐身边缓一会儿吧。"),
        Pair("head_tilt", "嗯？突然叫我，是有什么想说的心事吗？"),
        Pair("shy_breath", "别老盯着我看呀……会被你看害羞的。"),
        Pair("care_pose", "水喝够了吗？坐久了记得活动一下腰背哦。")
    )

    private val hideBubbleRunnable = Runnable {
        bubbleView.visibility = View.GONE
    }

    override fun onCreate() {
        super.onCreate()
        initSystemTts()
        updateScreenMetrics()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        startForegroundNotification()
        setupFloatingWindow()
    }

    private fun initSystemTts() {
        val preferredEngines = listOf(
            "com.xiaomi.mibrain.speech",
            "com.google.android.tts",
            "com.iflytek.speechsuite",
            "com.vivo.ai.tts",
            "com.huawei.hime"
        )
        val defaultEngine = TextToSpeech(this, null).defaultEngine
        val targetEngine = preferredEngines.firstOrNull { pkg ->
            try {
                packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        } ?: defaultEngine

        tts = if (!targetEngine.isNullOrBlank()) {
            TextToSpeech(this, this, targetEngine)
        } else {
            TextToSpeech(this, this)
        }
    }

    private fun updateScreenMetrics() {
        val dm = DisplayMetrics()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        screenWidth = dm.widthPixels.coerceAtLeast(800)
        screenHeight = dm.heightPixels.coerceAtLeast(1200)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            endpoint = it.getStringExtra("ENDPOINT") ?: endpoint
            apiKey = it.getStringExtra("API_KEY") ?: apiKey
            model = it.getStringExtra("MODEL") ?: model
            maxContext = it.getIntExtra("MAX_CONTEXT", maxContext)
            persona = it.getStringExtra("PERSONA") ?: persona
            greeting = it.getStringExtra("GREETING") ?: greeting
        }
        if (greeting.isNotEmpty()) {
            showBubble(greeting, 6500)
            speak(greeting)
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "pet_channel"
        val channel = NotificationChannel(channelId, "桌宠后台服务", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("桌宠陪伴中")
            .setContentText("单击互动 · 长按输入 · 双指缩放 · 拖边攀附")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    private fun setupFloatingWindow() {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(4, 4, 4, 4)
        }

        bubbleView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#2E2A3B"))
            maxWidth = (screenWidth * 0.36f).toInt().coerceIn(320, 680)
            setPadding(28, 18, 28, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F7FFFFFF"))
                cornerRadius = 38f
                setStroke(3, Color.parseColor("#DFD3F5"))
            }
            visibility = View.GONE
            elevation = 10f
        }

        petView = ImageView(this).apply {
            setImageResource(R.drawable.pet_sprite)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(petBaseWidth, petBaseHeight)
        }

        inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5FFFFFF"))
                cornerRadius = 34f
                setStroke(2, Color.parseColor("#CFC0EE"))
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(560, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10
            }
        }

        etInput = EditText(this).apply {
            hint = "长按呼出 · 和她说点什么..."
            textSize = 13f
            setTextColor(Color.parseColor("#222222"))
            setHintTextColor(Color.parseColor("#888888"))
            background = null
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = 12
                marginEnd = 8
            }
        }

        val btnSend = Button(this).apply {
            text = "发送"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#8675C9"))
                cornerRadius = 24f
            }
            layoutParams = LinearLayout.LayoutParams(124, 74)
        }

        btnSend.setOnClickListener {
            val text = etInput.text.toString().trim()
            if (text.isNotEmpty()) {
                etInput.setText("")
                hideInputBar()
                sendToAI(text)
            }
        }

        inputBar.addView(etInput)
        inputBar.addView(btnSend)

        rootView.addView(bubbleView)
        rootView.addView(petView)
        rootView.addView(inputBar)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth * 0.12f).toInt()
            y = (screenHeight * 0.25f).toInt()
        }

        startOrganicIdleAnimation()
        setupGestures()
        windowManager.addView(rootView, params)
    }

    /**
     * 模拟胸口/腰部微起伏 + 优雅倾身的呼吸感（非单纯上下跳）
     */
    private fun startOrganicIdleAnimation() {
        idleAnimSet?.cancel()
        petView.pivotX = petView.width.takeIf { it > 0 }?.div(2f) ?: (petBaseWidth / 2f)
        petView.pivotY = petView.height.takeIf { it > 0 }?.times(0.82f) ?: (petBaseHeight * 0.82f)

        val breathY = ObjectAnimator.ofFloat(petView, "scaleY", currentScale, currentScale * 1.035f, currentScale * 0.985f, currentScale).apply {
            duration = 3800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val breathX = ObjectAnimator.ofFloat(petView, "scaleX", currentScale, currentScale * 0.982f, currentScale * 1.015f, currentScale).apply {
            duration = 3800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val gentleLean = ObjectAnimator.ofFloat(petView, "rotation", 0f, 1.8f, 0f, -1.4f, 0f).apply {
            duration = 6200
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val microShift = ObjectAnimator.ofFloat(petView, "translationY", 0f, -5f, 0f).apply {
            duration = 3800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }

        idleAnimSet = AnimatorSet().apply {
            playTogether(breathY, breathX, gentleLean, microShift)
            start()
        }
    }

    private fun playTapAction(action: String, line: String) {
        idleAnimSet?.cancel()
        val anim = when (action) {
            "lean_soft" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "rotation", petView.rotation, -8f, -4f),
                    ObjectAnimator.ofFloat(petView, "translationX", petView.translationX, 18f, 8f)
                )
                duration = 550
            }
            "head_tilt" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "rotation", petView.rotation, 12f, 6f),
                    ObjectAnimator.ofFloat(petView, "scaleY", currentScale, currentScale * 1.05f, currentScale)
                )
                duration = 520
            }
            "shy_breath" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "scaleX", currentScale, currentScale * 0.92f, currentScale),
                    ObjectAnimator.ofFloat(petView, "scaleY", currentScale, currentScale * 1.04f, currentScale)
                )
                duration = 480
            }
            else -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "translationY", 0f, -16f, 0f),
                    ObjectAnimator.ofFloat(petView, "rotation", 0f, -5f, 0f)
                )
                duration = 500
            }
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!isDockedLeft && !isDockedRight) startOrganicIdleAnimation()
            }
        })
        anim.start()
        showBubble(line, 4800)
        speak(line)
    }

    /**
     * 平板大屏边缘攀附：半藏进左右边缘，只露侧身与微微歪头期待
     */
    private fun applyEdgeCling(leftEdge: Boolean) {
        idleAnimSet?.cancel()
        updateScreenMetrics()
        val viewW = (rootView.width.takeIf { it > 0 } ?: (petBaseWidth * currentScale).toInt())
        val hideDepth = (viewW * 0.56f).toInt()

        if (leftEdge) {
            isDockedLeft = true
            isDockedRight = false
            params.x = -hideDepth
            petView.pivotX = 0f
            petView.pivotY = petView.height * 0.55f
            petView.animate().rotation(14f).translationX(12f).alpha(0.95f).setDuration(260).start()
            showBubble("……偷看你呢，要抱我出来吗？", 3500)
        } else {
            isDockedRight = true
            isDockedLeft = false
            params.x = screenWidth - viewW + hideDepth
            petView.pivotX = petView.width.toFloat()
            petView.pivotY = petView.height * 0.55f
            petView.animate().rotation(-14f).translationX(-12f).alpha(0.95f).setDuration(260).start()
            showBubble("在边上乖乖等着你哦~", 3500)
        }
        windowManager.updateViewLayout(rootView, params)
    }

    private fun clearEdgeCling() {
        if (!isDockedLeft && !isDockedRight) return
        isDockedLeft = false
        isDockedRight = false
        petView.animate().rotation(0f).translationX(0f).alpha(1f).setDuration(220).withEndAction {
            startOrganicIdleAnimation()
        }.start()
    }

    private fun showInputBar() {
        clearEdgeCling()
        inputBar.visibility = View.VISIBLE
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        windowManager.updateViewLayout(rootView, params)
        etInput.requestFocus()
        mainHandler.postDelayed({
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(etInput, InputMethodManager.SHOW_IMPLICIT)
        }, 120)
    }

    private fun hideInputBar() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etInput.windowToken, 0)
        inputBar.visibility = View.GONE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        windowManager.updateViewLayout(rootView, params)
    }

    private fun setupGestures() {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var isDragging = false
        var longPressTriggered = false

        val longPressRunnable = Runnable {
            if (!isDragging) {
                longPressTriggered = true
                if (inputBar.visibility == View.VISIBLE) hideInputBar() else showInputBar()
            }
        }

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                currentScale = (currentScale * detector.scaleFactor).coerceIn(0.55f, 2.1f)
                val lp = petView.layoutParams as LinearLayout.LayoutParams
                lp.width = (petBaseWidth * currentScale).toInt()
                lp.height = (petBaseHeight * currentScale).toInt()
                petView.layoutParams = lp
                windowManager.updateViewLayout(rootView, params)
                return true
            }
        })

        val singleTapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (inputBar.visibility == View.VISIBLE) {
                    hideInputBar()
                    return true
                }
                if (isDockedLeft || isDockedRight) {
                    updateScreenMetrics()
                    val viewW = rootView.width.takeIf { it > 0 } ?: (petBaseWidth * currentScale).toInt()
                    params.x = if (isDockedLeft) 48 else (screenWidth - viewW - 48).coerceAtLeast(0)
                    clearEdgeCling()
                    windowManager.updateViewLayout(rootView, params)
                }
                val (act, line) = tapActions.random()
                playTapAction(act, line)
                return true
            }
        })

        petView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            singleTapDetector.onTouchEvent(event)

            if (event.pointerCount >= 2) {
                mainHandler.removeCallbacks(longPressRunnable)
                isDragging = true
                return@setOnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    isDragging = false
                    longPressTriggered = false
                    mainHandler.postDelayed(longPressRunnable, 520)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        clearEdgeCling()
                        if (inputBar.visibility == View.VISIBLE) hideInputBar()
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(rootView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (isDragging && !longPressTriggered) {
                        updateScreenMetrics()
                        val viewW = rootView.width.takeIf { it > 0 } ?: (petBaseWidth * currentScale).toInt()
                        val edgeMargin = 90
                        if (params.x <= edgeMargin) {
                            applyEdgeCling(leftEdge = true)
                        } else if (params.x + viewW >= screenWidth - edgeMargin) {
                            applyEdgeCling(leftEdge = false)
                        } else {
                            clearEdgeCling()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun showBubble(text: String, autoHideMs: Long = 8000) {
        mainHandler.post {
            bubbleView.text = text
            bubbleView.visibility = View.VISIBLE
            mainHandler.removeCallbacks(hideBubbleRunnable)
            if (autoHideMs > 0) {
                mainHandler.postDelayed(hideBubbleRunnable, autoHideMs)
            }
        }
    }

    private fun sendToAI(userMessage: String) {
        if (endpoint.isEmpty() || apiKey.isEmpty() || model.isEmpty()) {
            val tip = "请先在主界面连接并选择模型哦。"
            showBubble(tip, 5000)
            speak(tip)
            return
        }

        showBubble("……（思考中）", 0)
        history.add("user" to userMessage)
        while (history.size > maxContext * 2) {
            history.removeAt(0)
        }

        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", persona)
            })
            for ((role, content) in history) {
                put(JSONObject().apply {
                    put("role", role)
                    put("content", content)
                })
            }
        }

        val json = JSONObject().apply {
            put("model", model)
            put("messages", messages)
        }

        val req = Request.Builder()
            .url("$endpoint/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val err = "网络出错了：${e.message}"
                showBubble(err, 8000)
                speak("网络好像不太稳定呢。")
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    showBubble("接口报错(${response.code})：${body.take(80)}", 9000)
                    return
                }
                try {
                    val reply = JSONObject(body)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim()
                    history.add("assistant" to reply)
                    showBubble(reply, 12000)
                    speak(reply)
                } catch (e: Exception) {
                    showBubble("解析失败：${body.take(80)}", 9000)
                }
            }
        })
    }

    private fun speak(text: String) {
        val engine = tts
        if (engine == null || !ttsReady) {
            mainHandler.post {
                bubbleView.append("\n[$ttsStatusNote]")
            }
            return
        }
        val audioParams = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_MUSIC)
        }
        mainHandler.post {
            val code = engine.speak(text, TextToSpeech.QUEUE_FLUSH, audioParams, "pet_tts_${System.currentTimeMillis()}")
            if (code == TextToSpeech.ERROR) {
                bubbleView.append("\n[系统语音播报失败]")
            }
        }
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status == TextToSpeech.SUCCESS) {
            val candidates = listOf(Locale.SIMPLIFIED_CHINESE, Locale.CHINA, Locale.CHINESE)
            val matched = candidates.firstOrNull { loc ->
                val r = engine.isLanguageAvailable(loc)
                r == TextToSpeech.LANG_AVAILABLE || r == TextToSpeech.LANG_COUNTRY_AVAILABLE
            }
            if (matched != null) {
                engine.language = matched
                engine.setSpeechRate(0.94f)
                engine.setPitch(0.96f)
                ttsReady = true
                ttsStatusNote = "TTS 就绪"
            } else {
                ttsReady = false
                ttsStatusNote = "系统缺少中文语音包"
            }
        } else {
            ttsReady = false
            ttsStatusNote = "TTS 初始化失败($status)"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        idleAnimSet?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (::rootView.isInitialized) {
            try {
                windowManager.removeView(rootView)
            } catch (_: Exception) {
            }
        }
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
