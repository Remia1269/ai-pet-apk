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
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private lateinit var bubbleScroll: ScrollView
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
    private var temperature = 0.85
    private var topP = 0.95
    private var frequencyPenalty = 0.2
    private var presencePenalty = 0.2
    private var persona = "你是一个温柔、体贴、优雅成熟的大姐姐桌宠，说话轻柔亲切，表达自然完整。"
    private var greeting = "一直都在等你呢，累了就来陪我聊聊天吧。"

    private val history = mutableListOf<Pair<String, String>>()
    private var idleAnimSet: AnimatorSet? = null
    private var isDockedLeft = false
    private var isDockedRight = false
    private var screenWidth = 1800
    private var screenHeight = 2880

    private var petBaseWidth = 380
    private var petBaseHeight = 520
    private var currentScale = 1.0f

    private val tapActions = listOf(
        Pair("lean_soft", "今天也辛苦了……靠在姐姐身边缓一会儿吧。"),
        Pair("head_tilt", "嗯？突然叫我，是有什么想说的心事吗？"),
        Pair("shy_breath", "别老盯着我看呀……会被你看害羞的。"),
        Pair("care_pose", "水喝够了吗？坐久了记得活动一下腰背哦。")
    )

    private val hideBubbleRunnable = Runnable {
        bubbleScroll.visibility = View.GONE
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
        tts = TextToSpeech(this, this)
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
            temperature = it.getDoubleExtra("TEMPERATURE", temperature)
            topP = it.getDoubleExtra("TOP_P", topP)
            frequencyPenalty = it.getDoubleExtra("FREQUENCY_PENALTY", frequencyPenalty)
            presencePenalty = it.getDoubleExtra("PRESENCE_PENALTY", presencePenalty)
            persona = it.getStringExtra("PERSONA") ?: persona
            greeting = it.getStringExtra("GREETING") ?: greeting
        }
        if (greeting.isNotEmpty()) {
            showBubble(greeting, 7500)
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
            clipChildren = false
            clipToPadding = false
            setPadding(8, 8, 8, 8)
        }

        // 随内容自适应、不截断、超长可滚动的思考气泡
        bubbleView = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#2A2538"))
            setLineSpacing(6f, 1.15f)
            setPadding(30, 20, 30, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FAFFFFFF"))
                cornerRadius = 36f
                setStroke(3, Color.parseColor("#DECFF7"))
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        bubbleScroll = ScrollView(this).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                (screenWidth * 0.44f).toInt().coerceIn(360, 820),
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 8
            }
            addView(bubbleView)
        }

        petView = ImageView(this).apply {
            setImageResource(R.drawable.pet_sprite)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(petBaseWidth, petBaseHeight)
        }

        inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FFFFFF"))
                cornerRadius = 34f
                setStroke(2, Color.parseColor("#CFC0EE"))
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(580, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10
            }
        }

        etInput = EditText(this).apply {
            hint = "长按呼出 · 和她说点什么..."
            textSize = 13f
            setTextColor(Color.parseColor("#222222"))
            setHintTextColor(Color.parseColor("#888888"))
            background = null
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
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

        rootView.addView(bubbleScroll)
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
            x = (screenWidth * 0.14f).toInt()
            y = (screenHeight * 0.18f).toInt()
        }

        startOrganicIdleAnimation()
        setupGestures()
        windowManager.addView(rootView, params)
    }

    private fun startOrganicIdleAnimation() {
        idleAnimSet?.cancel()
        petView.pivotX = petView.width.takeIf { it > 0 }?.div(2f) ?: (petBaseWidth / 2f)
        petView.pivotY = petView.height.takeIf { it > 0 }?.times(0.86f) ?: (petBaseHeight * 0.86f)

        val breathY = ObjectAnimator.ofFloat(petView, "scaleY", 1.0f, 1.032f, 0.99f, 1.02f, 1.0f).apply {
            duration = 4600
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val breathX = ObjectAnimator.ofFloat(petView, "scaleX", 1.0f, 0.986f, 1.012f, 0.994f, 1.0f).apply {
            duration = 4600
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val swayAngle = ObjectAnimator.ofFloat(petView, "rotation", -1.2f, 2.2f, 0.6f, -2.0f, -1.2f).apply {
            duration = 7400
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val driftX = ObjectAnimator.ofFloat(petView, "translationX", -4f, 7f, 2f, -6f, -4f).apply {
            duration = 6800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val chestLift = ObjectAnimator.ofFloat(petView, "translationY", 0f, -6f, -1f, -4f, 0f).apply {
            duration = 4600
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }

        idleAnimSet = AnimatorSet().apply {
            playTogether(breathY, breathX, swayAngle, driftX, chestLift)
            start()
        }
    }

    private fun playTapAction(action: String, line: String) {
        idleAnimSet?.cancel()
        val anim = when (action) {
            "lean_soft" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "rotation", petView.rotation, -7f, -3f),
                    ObjectAnimator.ofFloat(petView, "translationX", petView.translationX, 16f, 6f)
                )
                duration = 600
            }
            "head_tilt" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "rotation", petView.rotation, 11f, 5f),
                    ObjectAnimator.ofFloat(petView, "scaleY", 1.0f, 1.045f, 1.0f)
                )
                duration = 560
            }
            "shy_breath" -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "scaleX", 1.0f, 0.94f, 1.0f),
                    ObjectAnimator.ofFloat(petView, "scaleY", 1.0f, 1.035f, 1.0f)
                )
                duration = 520
            }
            else -> AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(petView, "translationY", 0f, -14f, 0f),
                    ObjectAnimator.ofFloat(petView, "rotation", 0f, -4f, 0f)
                )
                duration = 540
            }
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!isDockedLeft && !isDockedRight) startOrganicIdleAnimation()
            }
        })
        anim.start()
        showBubble(line, 5200)
        speak(line)
    }

    private fun applyEdgeCling(leftEdge: Boolean) {
        idleAnimSet?.cancel()
        updateScreenMetrics()
        val viewW = (rootView.width.takeIf { it > 0 } ?: (petBaseWidth * currentScale).toInt())
        val hideDepth = (viewW * 0.62f).toInt()

        if (leftEdge) {
            isDockedLeft = true
            isDockedRight = false
            params.x = -hideDepth
            petView.pivotX = 0f
            petView.pivotY = petView.height * 0.52f
            petView.animate().rotation(12f).translationX(18f).alpha(0.96f).setDuration(260).start()
            showBubble("……在边上偷看你呢，要抱我出来吗？", 3800)
        } else {
            isDockedRight = true
            isDockedLeft = false
            params.x = screenWidth - viewW + hideDepth
            petView.pivotX = petView.width.toFloat()
            petView.pivotY = petView.height * 0.52f
            petView.animate().rotation(-12f).translationX(-18f).alpha(0.96f).setDuration(260).start()
            showBubble("乖乖在边上等你哦~", 3800)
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
                currentScale = (currentScale * detector.scaleFactor).coerceIn(0.55f, 2.6f)
                val lp = petView.layoutParams as LinearLayout.LayoutParams
                lp.width = (petBaseWidth * currentScale).toInt()
                lp.height = (petBaseHeight * currentScale).toInt()
                petView.layoutParams = lp

                updateScreenMetrics()
                val maxBubbleH = (screenHeight * 0.42f).toInt().coerceAtLeast(240)
                val bLp = bubbleScroll.layoutParams as LinearLayout.LayoutParams
                bLp.width = (petBaseWidth * currentScale).toInt().coerceIn(360, (screenWidth * 0.72f).toInt())
                bubbleScroll.layoutParams = bLp
                bubbleView.maxHeight = maxBubbleH

                params.width = WindowManager.LayoutParams.WRAP_CONTENT
                params.height = WindowManager.LayoutParams.WRAP_CONTENT
                // 只做宽松防丢屏，不裁切放大后的头脚
                params.x = params.x.coerceIn(-lp.width, screenWidth - 60)
                params.y = params.y.coerceIn(-120, screenHeight - 160)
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

    private fun showBubble(text: String, autoHideMs: Long = 10000) {
        mainHandler.post {
            updateScreenMetrics()
            val maxBubbleH = (screenHeight * 0.42f).toInt().coerceAtLeast(240)
            bubbleView.maxHeight = maxBubbleH
            bubbleView.text = text
            bubbleScroll.visibility = View.VISIBLE
            bubbleScroll.post { bubbleScroll.scrollTo(0, 0) }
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
            put("temperature", temperature)
            put("top_p", topP)
            put("frequency_penalty", frequencyPenalty)
            put("presence_penalty", presencePenalty)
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
                    showBubble("接口报错(${response.code})：$body", 12000)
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
                    showBubble(reply, 18000)
                    speak(reply)
                } catch (e: Exception) {
                    showBubble("解析失败：$body", 12000)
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
