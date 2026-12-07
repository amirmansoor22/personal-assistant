package com.example.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.InputType
import android.text.method.ScrollingMovementMethod
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch

class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val history = JSONArray()   // Gemini "contents" list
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
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        val keyInput = EditText(this).apply {
            hint = "Paste your Gemini API key here"
            setText(prefs.getString("api_key", "") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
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

        input = EditText(this).apply { hint = "Type or speak a message" }
        root.addView(input)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val micButton = Button(this).apply {
            text = "🎤"
            setOnClickListener { startVoiceInput() }
        }
        sendButton = Button(this).apply {
            text = "Send"
            setOnClickListener { onSend() }
        }
        row.addView(micButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sendButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)

        setContentView(root)
    }

    /** Opens the system speech recognizer. The recognized text goes into the input box so the user can check it before sending. */
    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now")
        }
        if (intent.resolveActivity(packageManager) == null) {
            appendLog("⚠️ Speech recognition is not available on this phone.")
            return
        }
        startActivityForResult(intent, REQ_SPEECH)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SPEECH && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                input.setText(spoken)
                input.setSelection(spoken.length)
            }
        }
    }

    private fun onSend() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val apiKey = getSharedPreferences("settings", MODE_PRIVATE).getString("api_key", null)
        if (apiKey.isNullOrBlank()) {
            appendLog("⚠️ No API key saved yet. Paste it above and press Save key.")
            return
        }
        input.setText("")
        appendLog("🙂 $text")
        history.put(JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", text))))
        sendButton.isEnabled = false

        val client = GeminiClient(apiKey)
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
    private fun runTurn(client: GeminiClient, depth: Int) {
        if (depth > 5) {
            post { appendLog("⚠️ Stopped after too many tool steps.") }
            return
        }

        val response = client.send(history, system, Tools.definitions)
        val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw IllegalStateException("No answer from the model: $response")
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            ?: throw IllegalStateException("Empty answer (maybe blocked): $response")

        history.put(JSONObject().put("role", "model").put("parts", parts))

        val toolResponses = JSONArray()
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (part.has("text")) {
                val reply = part.getString("text")
                post { appendLog("🤖 $reply") }
            }
            val call = part.optJSONObject("functionCall")
            if (call != null) {
                val name = call.getString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                val result = runToolOnUiThread(name, args)
                post { appendLog("🔧 $name → $result") }
                toolResponses.put(JSONObject().put("functionResponse", JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", result))))
            }
        }

        if (toolResponses.length() > 0) {
            history.put(JSONObject().put("role", "user").put("parts", toolResponses))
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

    companion object {
        private const val REQ_SPEECH = 1001
    }
}
