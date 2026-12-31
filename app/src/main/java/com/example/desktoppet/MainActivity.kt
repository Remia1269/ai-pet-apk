package com.example.desktoppet

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient()
    private val modelList = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("pet_config", Context.MODE_PRIVATE)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        scroll.addView(layout)

        fun addLabel(text: String) {
            layout.addView(TextView(this).apply {
                this.text = text
                textSize = 14f
                setPadding(0, 20, 0, 6)
            })
        }

        addLabel("API 端点 (OpenAI 兼容)")
        val etEndpoint = EditText(this).apply {
            hint = "https://open.bigmodel.cn/api/paas/v4"
            setText(prefs.getString("endpoint", "https://open.bigmodel.cn/api/paas/v4"))
        }
        layout.addView(etEndpoint)

        addLabel("API Key")
        val etApiKey = EditText(this).apply {
            hint = "输入你的 API Key"
            setText(prefs.getString("api_key", ""))
        }
        layout.addView(etApiKey)

        val btnConnect = Button(this).apply { text = "连接并获取模型" }
        layout.addView(btnConnect)

        addLabel("选择模型")
        val spModels = Spinner(this)
        modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modelList)
        spModels.adapter = modelAdapter
        val savedModel = prefs.getString("model", "") ?: ""
        if (savedModel.isNotEmpty()) {
            modelList.add(savedModel)
            modelAdapter.notifyDataSetChanged()
        }
        layout.addView(spModels)

        val tvCurrentModel = TextView(this).apply {
            text = "当前模型：${savedModel.ifEmpty { "未选择" }}"
            textSize = 13f
            setPadding(0, 8, 0, 12)
        }
        layout.addView(tvCurrentModel)

        spModels.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val picked = modelList.getOrNull(position).orEmpty()
                if (picked.isNotEmpty()) {
                    tvCurrentModel.text = "当前模型：$picked"
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        addLabel("最大上下文记忆（保留最近几轮对话）")
        val etMaxContext = EditText(this).apply {
            hint = "例如 10"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("max_context", 10).toString())
        }
        layout.addView(etMaxContext)

        addLabel("角色描述（人设 / System Prompt）")
        val etPersona = EditText(this).apply {
            hint = "描述她的性格、语气..."
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setText(
                prefs.getString(
                    "persona",
                    "你是一个温柔、体贴、优雅成熟的大姐姐桌宠。说话轻柔亲切、带着一点宠溺和若有若无的暧昧感，每次回复保持简短自然（1-2句话），不要用括号写长篇心理描写。"
                )
            )
        }
        layout.addView(etPersona)

        addLabel("开场白（启动桌宠时说的话）")
        val etGreeting = EditText(this).apply {
            hint = "例如：欢迎回来呀，今天过得累不累？"
            setText(prefs.getString("greeting", "一直都在等你呢，累了就来陪我聊聊天吧。"))
        }
        layout.addView(etGreeting)

        val btnStart = Button(this).apply { text = "保存配置并启动桌宠" }
        val btnStop = Button(this).apply { text = "关闭悬浮桌宠" }
        layout.addView(btnStart)
        layout.addView(btnStop)

        setContentView(scroll)

        btnConnect.setOnClickListener {
            val baseUrl = etEndpoint.text.toString().trim().trimEnd('/')
            val apiKey = etApiKey.text.toString().trim()
            if (baseUrl.isEmpty() || apiKey.isEmpty()) {
                Toast.makeText(this, "请填写端点和 API Key", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val req = Request.Builder()
                .url("$baseUrl/models")
                .addHeader("Authorization", "Bearer $apiKey")
                .build()

            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "连接失败: ${e.message}", Toast.LENGTH_LONG).show()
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
                            if (modelList.isNotEmpty()) {
                                tvCurrentModel.text = "当前模型：${modelList[0]}"
                            }
                            Toast.makeText(
                                this@MainActivity,
                                "连接成功！共 ${modelList.size} 个模型",
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, "解析模型失败: $body", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            })
        }

        btnStart.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val endpoint = etEndpoint.text.toString().trim().trimEnd('/')
            val apiKey = etApiKey.text.toString().trim()
            val selectedModel = spModels.selectedItem?.toString() ?: savedModel
            val maxContext = etMaxContext.text.toString().toIntOrNull()?.coerceIn(1, 50) ?: 10
            val persona = etPersona.text.toString().trim()
            val greeting = etGreeting.text.toString().trim()

            prefs.edit()
                .putString("endpoint", endpoint)
                .putString("api_key", apiKey)
                .putString("model", selectedModel)
                .putInt("max_context", maxContext)
                .putString("persona", persona)
                .putString("greeting", greeting)
                .apply()

            val intent = Intent(this, FloatingPetService::class.java).apply {
                putExtra("ENDPOINT", endpoint)
                putExtra("API_KEY", apiKey)
                putExtra("MODEL", selectedModel)
                putExtra("MAX_CONTEXT", maxContext)
                putExtra("PERSONA", persona)
                putExtra("GREETING", greeting)
            }
            startForegroundService(intent)
            moveTaskToBack(true)
        }

        btnStop.setOnClickListener {
            stopService(Intent(this, FloatingPetService::class.java))
        }
    }
}
