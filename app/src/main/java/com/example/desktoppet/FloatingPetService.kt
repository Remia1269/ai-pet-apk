package com.example.desktoppet
import com.example.desktoppet.R
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import java.io.IOException
import java.util.Locale
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

class FloatingPetService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var petView: ImageView
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var tts: TextToSpeech
    private val client = OkHttpClient()

    private var endpoint = ""
    private var apiKey = ""
    private var model = ""

    private val tapReplies =
        listOf(
            "怎么啦？累了的话，靠过来休息一下吧。",
            "一直在呢，今天有没有好好吃饭呀？",
            "嗯？想聊天了吗，姐姐随时陪着你哦。"
        )

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        startForegroundNotification()
        setupFloatingWindow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            endpoint = it.getStringExtra("ENDPOINT") ?: endpoint
            apiKey = it.getStringExtra("API_KEY") ?: apiKey
            model = it.getStringExtra("MODEL") ?: model
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "pet_channel"
        val channel =
            NotificationChannel(channelId, "桌宠后台服务", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification =
            Notification.Builder(this, channelId)
                .setContentTitle("桌宠陪伴中")
                .setContentText("点击悬浮立绘即可互动")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        startForeground(1, notification)
    }

    private fun setupFloatingWindow() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        petView =
            ImageView(this).apply {
                setImageResource(R.drawable.pet_sprite)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }

        params =
            WindowManager.LayoutParams(
                    360,
                    480,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                )
                .apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 100
                    y = 300
                }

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
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) isClick = false
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(petView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        v.animate()
                            .scaleX(1.08f)
                            .scaleY(0.95f)
                            .setDuration(100)
                            .withEndAction {
                                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                            }
                            .start()
                        speak(tapReplies.random())
                        showChatDialog()
                    }
                    true
                }
                else -> false
            }
        }
        windowManager.addView(petView, params)
    }

    private fun showChatDialog() {
        val input = EditText(this).apply { hint = "和她说点什么..." }
        val dialog =
            AlertDialog.Builder(this)
                .setTitle("AI 对话")
                .setView(input)
                .setPositiveButton("发送") { _, _ ->
                    val text = input.text.toString().trim()
                    if (text.isNotEmpty()) sendToAI(text)
                }
                .setNegativeButton("取消", null)
                .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun sendToAI(userMessage: String) {
        if (endpoint.isEmpty() || apiKey.isEmpty() || model.isEmpty()) {
            speak("请先在主界面连接并选择模型哦。")
            return
        }

        val json =
            JSONObject().apply {
                put("model", model)
                put(
                    "messages",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("role", "system")
                                put(
                                    "content",
                                    "你是一个温柔、体贴、有大姐姐气质的桌宠，说话亲切自然，每次回复保持简短（1-2句话）。"
                                )
                            }
                        )
                        put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", userMessage)
                            }
                        )
                    }
                )
            }

        val req =
            Request.Builder()
                .url("$endpoint/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

        client.newCall(req)
            .enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        speak("网络好像不太稳定呢。")
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val body = response.body?.string().orEmpty()
                        try {
                            val reply =
                                JSONObject(body)
                                    .getJSONArray("choices")
                                    .getJSONObject(0)
                                    .getJSONObject("message")
                                    .getString("content")
                            Handler(Looper.getMainLooper()).post {
                                Toast.makeText(
                                        this@FloatingPetService,
                                        reply,
                                        Toast.LENGTH_LONG
                                    )
                                    .show()
                                speak(reply)
                            }
                        } catch (e: Exception) {
                            Handler(Looper.getMainLooper()).post { speak("解析回复出错啦。") }
                        }
                    }
                }
            )
    }

    private fun speak(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pet_tts")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.SIMPLIFIED_CHINESE
            tts.setSpeechRate(0.95f)
            tts.setPitch(0.92f)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::petView.isInitialized) windowManager.removeView(petView)
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
