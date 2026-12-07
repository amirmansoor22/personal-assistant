package com.example.assistant

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch

class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val history = JSONArray()
    private lateinit var log: TextView
    private lateinit var input: EditText
    private lateinit var sendButton: Button

    private val system = """
        You are a personal assistant running on the user's Android phone.
        Reply in the same language the user writes in.
        Use set_alarm and create_calendar_event when the user asks for them.
        Those tools only open the system app with details prefilled; the user confirms there.
        Never claim an alarm or event was saved; say it was prepared for the user to confirm.
        Ask a short question if a required detail (time, date) is missing.
    """.trimIndent()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val keyInput = EditText(this).apply {
            hint = "Paste your API key here"
            setText(prefs.getString("api_key", "") ?: "")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(keyInput)
        root.addView(Button(this).apply {
            text = "Save key"
            setOnClickListener {
                prefs.edit().putString("api_key", keyInput.text.toString().trim()).apply()
                appendLog("✅ API key saved.")
            }
        })

        val scroll = ScrollView(this)
        log = TextView(this).apply {
            setTextIsSelectable(true)
            movementMethod = ScrollingMovementMethod()
        }
        scroll.addView(log)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        input = EditText(this).apply { hint = "Type a message" }
        root.addView(input)

        sendButton = Button(this).apply {
            text = "Send"
            gravity = Gravity.CENTER
            setOnClickListener { onSend() }
        }
        root.addView(sendButton)

        setContentView(root)
    }

    private fun onSend() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val apiKey = getSharedPreferences("settings", MODE_PRIVATE).getString("api_key", null)
        if (apiKey.isNullOrBlank()) {
            appendLog("⚠️ No API key set. Add it in settings.")
            return
        }
        input.setText("")
        appendLog("🙂 $text")
        history.put(JSONObject().put("role", "user").put("content", text))
        sendButton.isEnabled = false

        val client = ClaudeClient(apiKey)
        Thread {
            try {
                runTurn(client, depth = 0)
            } catch (e: Exception) {
                post { appendLog("⚠️ ${e.message}") }
            } finally {
                post { sendButton.isEnabled = true }
            }
        }.start()
    }

    /** Runs on a background thread. Loops while the model asks for tools. */
    private fun runTurn(client: ClaudeClient, depth: Int) {
        if (depth > 5) {
            post { appendLog("⚠️ Stopped after too many tool steps.") }
            return
        }

        val response = client.send(history, system, Tools.definitions)
        val content = response.getJSONArray("content")
        history.put(JSONObject().put("role", "assistant").put("content", content))

        val toolResults = JSONArray()
        for (i in 0 until content.length()) {
            val block = content.getJSONObject(i)
            when (block.getString("type")) {
                "text" -> {
                    val reply = block.getString("text")
                    post { appendLog("🤖 $reply") }
                }
                "tool_use" -> {
                    val name = block.getString("name")
                    val toolInput = block.getJSONObject("input")
                    val result = runToolOnUiThread(name, toolInput)
                    post { appendLog("🔧 $name → $result") }
                    toolResults.put(
                        JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", block.getString("id"))
                            .put("content", result)
                    )
                }
            }
        }

        if (response.optString("stop_reason") == "tool_use" && toolResults.length() > 0) {
            history.put(JSONObject().put("role", "user").put("content", toolResults))
            runTurn(client, depth + 1)
        }
    }

    /** Tools start Activities, so they must run on the UI thread. Blocks until done. */
    private fun runToolOnUiThread(name: String, input: JSONObject): String {
        var result = ""
        val latch = CountDownLatch(1)
        runOnUiThread {
            result = try {
                Tools.execute(this, name, input)
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
            latch.countDown()
        }
        latch.await()
        return result
    }

    private fun post(action: () -> Unit) = mainHandler.post(action)

    private fun appendLog(line: String) {
        log.append(line + "\n\n")
    }
}
