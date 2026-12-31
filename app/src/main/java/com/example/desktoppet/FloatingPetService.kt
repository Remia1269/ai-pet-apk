package com.example.desktoppet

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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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

    private lateinit var tts: TextToSpeech
    private var ttsReady = false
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
    private var idleFloatAnim: ObjectAnimator? = null
    private var idleSwayAnim: ObjectAnimator? = null
    private var isDocked = false
    private var screenWidth = 1080

    private val tapReplies = listOf(
        "怎么啦？累了的话，靠过来休息一下吧。",
        "一直在呢，今天有没有好好吃饭呀？",
        "嗯？想聊天了吗，姐姐随时陪着你哦。",
        "别总是盯着屏幕看，眼睛会酸的。",
        "突然戳我一下……是在想我了吗？"
    )

    private val hideBubbleRunnable = Runnable {
        bubbleView.visibility = View.GONE
    }

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        val dm = DisplayMetrics()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(dm)
        screenWidth = dm.widthPixels

        startForegroundNotification()
        setupFloatingWindow()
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
            showBubble(greeting, 6000)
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
            .setContentText("点击悬浮立绘即可互动，拖到边缘可半藏贴边")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    private fun setupFloatingWindow() {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(8, 8, 8, 8)
        }

        // 头顶 Q 版白色思考气泡
        bubbleView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#333333"))
            maxWidth = 520
            setPadding(28, 18, 28, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5FFFFFF"))
                cornerRadius = 36f
                setStroke(3, Color.parseColor("#E0D5F5"))
            }
            visibility = View.GONE
            elevation = 8f
        }

        petView = ImageView(this).apply {
            setImageResource(R.drawable.pet_sprite)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(320, 420)
        }

        // 轻量悬浮输入条（不压暗屏幕、不硬控）
        inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2FFFFFF"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#D5C8F0"))
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(520, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8
            }
        }

        etInput = EditText(this).apply {
            hint = "和她说点什么..."
            textSize = 13f
            setTextColor(Color.parseColor("#222222"))
            setHintTextColor(Color.parseColor("#999999"))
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
                setColor(Color.parseColor("#8B7EC8"))
                cornerRadius = 24f
            }
            layoutParams = LinearLayout.LayoutParams(120, 72)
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 320
        }

        startIdleAnimation()
        setupTouchDragAndClick()
        windowManager.addView(rootView, params)
    }

    private fun startIdleAnimation() {
        idleFloatAnim?.cancel()
        idleSwayAnim?.cancel()
        idleFloatAnim = ObjectAnimator.ofFloat(petView, "translationY", 0f, -12f, 0f).apply {
            duration = 3200
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        idleSwayAnim = ObjectAnimator.ofFloat(petView, "rotation", -1.5f, 1.5f, -1.5f).apply {
            duration = 4800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun applyDockPose(leftEdge: Boolean) {
        isDocked = true
        idleSwayAnim?.cancel()
        val targetRot = if (leftEdge) 10f else -10f
        petView.animate().rotation(targetRot).scaleX(0.88f).scaleY(0.88f).setDuration(250).start()
        showBubble(if (leftEdge) "嗯？我在旁边安静等你哦~" else "要找我聊天的话，点我就好~", 3000)
    }

    private fun restoreNormalPose() {
        if (!isDocked) return
        isDocked = false
        petView.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration(200).start()
        startIdleAnimation()
    }

    private fun showInputBar() {
        restoreNormalPose()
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

    private fun setupTouchDragAndClick() {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var isClick = false

        petView.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        isClick = false
                        if (isDocked) restoreNormalPose()
                        if (inputBar.visibility == View.VISIBLE) hideInputBar()
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(rootView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        v.animate().scaleX(1.08f).scaleY(0.94f).setDuration(100).withEndAction {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                        }.start()

                        if (inputBar.visibility == View.VISIBLE) {
                            hideInputBar()
                        } else {
                            val reply = tapReplies.random()
                            showBubble(reply, 4500)
                            speak(reply)
                            showInputBar()
                        }
                    } else {
                        // 检测是否拖到了左右边缘，自动吸附歪头
                        val edgeThreshold = 80
                        if (params.x <= edgeThreshold) {
                            params.x = -60
                            windowManager.updateViewLayout(rootView, params)
                            applyDockPose(leftEdge = true)
                        } else if (params.x + rootView.width >= screenWidth - edgeThreshold) {
                            params.x = screenWidth - rootView.width + 60
                            windowManager.updateViewLayout(rootView, params)
                            applyDockPose(leftEdge = false)
                        } else {
                            restoreNormalPose()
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
        if (!ttsReady) return
        mainHandler.post {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pet_tts")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                ttsReady = true
                tts.setSpeechRate(0.95f)
                tts.setPitch(0.95f)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        idleFloatAnim?.cancel()
        idleSwayAnim?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (::rootView.isInitialized) windowManager.removeView(rootView)
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
