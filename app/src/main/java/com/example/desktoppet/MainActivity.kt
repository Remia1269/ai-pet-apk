package com.example.desktoppet

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import java.io.IOException
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient()
    private val modelList = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 48, 48, 48)
            }

        val etEndpoint =
            EditText(this).apply {
                hint = "OpenAI 兼容端点 (例如 https://api.openai.com/v1)"
                setText("https://api.openai.com/v1")
            }
        val etApiKey = EditText(this).apply { hint = "API Key (sk-...)" }
        val btnConnect = Button(this).apply { text = "连接并获取模型" }
        val spModels = Spinner(this)
        modelAdapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modelList)
        spModels.adapter = modelAdapter

        val btnStart = Button(this).apply { text = "启动悬浮桌宠" }
        val btnStop = Button(this).apply { text = "关闭悬浮桌宠" }

        layout.addView(etEndpoint)
        layout.addView(etApiKey)
        layout.addView(btnConnect)
        layout.addView(spModels)
        layout.addView(btnStart)
        layout.addView(btnStop)
        setContentView(layout)

        btnConnect.setOnClickListener {
            val baseUrl = etEndpoint.text.toString().trim().trimEnd('/')
            val apiKey = etApiKey.text.toString().trim()
            if (baseUrl.isEmpty() || apiKey.isEmpty()) {
                Toast.makeText(this, "请填写端点和密钥", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val req =
                Request.Builder()
                    .url("$baseUrl/models")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .build()

            client.newCall(req)
                .enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            runOnUiThread {
                                Toast.makeText(
                                        this@MainActivity,
                                        "连接失败: ${e.message}",
                                        Toast.LENGTH_LONG
                                    )
                                    .show()
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            val body = response.body?.string().orEmpty()
                            runOnUiThread {
                                try {
                                    val data = JSONObject(body).getJSONArray("data")
                                    modelList.clear()
                                    for (i in 0 until data.length()) {
                                        modelList.add(data.getJSONObject(i).getString("id"))
                                    }
                                    modelAdapter.notifyDataSetChanged()
                                    Toast.makeText(
                                            this@MainActivity,
                                            "连接成功！共 ${modelList.size} 个模型",
                                            Toast.LENGTH_SHORT
                                        )
                                        .show()
                                } catch (e: Exception) {
                                    Toast.makeText(
                                            this@MainActivity,
                                            "解析模型失败: $body",
                                            Toast.LENGTH_LONG
                                        )
                                        .show()
                                }
                            }
                        }
                    }
                )
        }

        btnStart.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent =
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                startActivity(intent)
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val selectedModel = spModels.selectedItem?.toString() ?: ""
            val intent =
                Intent(this, FloatingPetService::class.java).apply {
                    putExtra("ENDPOINT", etEndpoint.text.toString().trim().trimEnd('/'))
                    putExtra("API_KEY", etApiKey.text.toString().trim())
                    putExtra("MODEL", selectedModel)
                }
            startForegroundService(intent)
            moveTaskToBack(true)
        }

        btnStop.setOnClickListener { stopService(Intent(this, FloatingPetService::class.java)) }
    }
}
