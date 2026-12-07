package com.example.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("chat", MODE_PRIVATE) }

    private var history = JSONArray()        // Gemini "contents" for the current chat
    private var displayList = JSONArray()    // what is shown on screen: {u: fromUser, t: text}

    private lateinit var chatScroll: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var welcome: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendButton: TextView
    private lateinit var ttsButton: TextView
    private lateinit var attachLabel: TextView

    private var pendingMime: String? = null
    private var pendingData: String? = null
    private var pendingName: String? = null
    private var tts: TextToSpeech? = null
    private var speakReplies = false
    private var busy = false
    private lateinit var statusLine: TextView

    private val colorBg = Color.parseColor("#131314")
    private val colorSurface = Color.parseColor("#1E1F20")
    private val colorUserBubble = Color.parseColor("#2B2C2F")
    private val colorText = Color.parseColor("#E3E3E3")
    private val colorMuted = Color.parseColor("#9AA0A6")
    private val colorAccent = Color.parseColor("#8AB4F8")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = colorBg
        window.navigationBarColor = colorBg
        buildUi()
        restoreChat()
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.setLanguage(Locale("ar"))
        }
        val perms = mutableListOf(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(perms.toTypedArray(), REQ_PERMS)
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm, EEEE", Locale.ENGLISH).format(Date())
        return """
            You are a personal assistant running on the user's Android phone.
            Current local time: $now (Unix epoch milliseconds: ${System.currentTimeMillis()}).
            Reply in the same language the user writes in. Keep replies short and clear.
            Use the tools when the user asks for an action. Tools only open the relevant app
            with details prefilled; the user confirms there. Never claim something was sent,
            saved or called; say it was prepared for the user to confirm.
            For reminders, convert the requested time to epoch milliseconds using the current time above.
            Ask a short question if a required detail (time, number, name) is missing.
            If the user attaches a file, read it and answer their question about it.
            Use find_contact to get a phone number from a name before sending a message or calling.
            Use search_calendar to check the user's schedule before suggesting a time.
            Use read_notifications and read_screen only when the user asks about them.
            You may use tap_on_screen, type_on_screen or go_back, but the user approves each one.
            Before using them, say briefly what you are about to do.
        """.trimIndent()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
        }

        // Top bar: new chat, title, speak toggle, settings
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        topBar.addView(iconButton("＋") { newChat() })
        topBar.addView(TextView(this).apply {
            text = "مساعدي الخاص"
            textSize = 20f
            setTextColor(colorText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(8) }
        })
        ttsButton = iconButton("🔇") { toggleSpeak() }
        topBar.addView(ttsButton)
        topBar.addView(iconButton("⚙") { showSettings() })
        root.addView(topBar)

        // Chat area
        chatContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        welcome = buildWelcome()
        chatContainer.addView(welcome)
        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(chatContainer)
        }
        root.addView(chatScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Status line shown while the assistant is answering
        statusLine = TextView(this).apply {
            text = "⏳ المساعد يفكر..."
            setTextColor(colorMuted)
            textSize = 14f
            visibility = View.GONE
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        root.addView(statusLine)

        // Attachment label (shown when a file is attached)
        attachLabel = TextView(this).apply {
            setTextColor(colorAccent)
            textSize = 14f
            visibility = View.GONE
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        root.addView(attachLabel)

        // Bottom input bar: attach, text, mic, send
        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(colorSurface, 28)
            setPadding(dp(12), dp(4), dp(8), dp(4))
        }
        inputBar.addView(iconButton("📎") { pickFile() })
        input = EditText(this).apply {
            hint = "اسأل المساعد"
            setHintTextColor(colorMuted)
            setTextColor(colorText)
            background = null
            maxLines = 6
            textSize = 18f
            minHeight = dp(52)
        }
        inputBar.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inputBar.addView(iconButton("🎤") { startVoiceInput() })
        sendButton = iconButton("➤") { onSend() }
        inputBar.addView(sendButton)

        val bottom = LinearLayout(this).apply { setPadding(dp(12), dp(8), dp(12), dp(12)) }
        bottom.addView(inputBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(bottom)

        setContentView(root)
    }

    private fun iconButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 20f
        setTextColor(colorText)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setOnClickListener { onClick() }
    }

    private fun buildWelcome(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(32), dp(8), dp(8))
        addView(TextView(this@MainActivity).apply {
            text = "مرحباً 👋"
            textSize = 32f
            setTextColor(colorAccent)
        })
        addView(TextView(this@MainActivity).apply {
            text = "كيف أستطيع مساعدتك اليوم؟"
            textSize = 26f
            setTextColor(colorMuted)
        })
        for (suggestion in listOf(
            "ذكّرني الساعة 7 صباحاً",
            "أرسل رسالة واتساب لصديقي",
            "اضبط منبهاً بعد ساعة",
            "لخّص لي الملف الذي سأرفعه"
        )) {
            addView(suggestionChip(suggestion))
        }
    }

    private fun suggestionChip(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        setTextColor(colorText)
        background = rounded(colorSurface, 16)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }
        setOnClickListener {
            input.setText(label)
            input.setSelection(label.length)
        }
    }

    /** Adds a message to the screen and saves it. Speaks replies when speech is on. */
    private fun addMessage(text: String, fromUser: Boolean, speak: Boolean = true) {
        displayList.put(JSONObject().put("u", fromUser).put("t", text))
        showBubble(text, fromUser)
        prefs.edit().putString("display", displayList.toString()).apply()
        if (!fromUser && speak && speakReplies) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply")
        }
    }

    private fun showBubble(text: String, fromUser: Boolean) {
        welcome.visibility = View.GONE
        chatContainer.addView(TextView(this).apply {
            this.text = text
            textSize = 17f
            setTextColor(colorText)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = if (fromUser) rounded(colorUserBubble, 20) else null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply {
                    gravity = if (fromUser) Gravity.END else Gravity.START
                    topMargin = dp(10)
                }
        })
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun restoreChat() {
        history = JSONArray(prefs.getString("history", "[]"))
        displayList = JSONArray(prefs.getString("display", "[]"))
        for (i in 0 until displayList.length()) {
            val m = displayList.getJSONObject(i)
            showBubble(m.getString("t"), m.getBoolean("u"))
        }
        speakReplies = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("speak", false)
        updateTtsButton()
    }

    private fun newChat() {
        history = JSONArray()
        displayList = JSONArray()
        prefs.edit().clear().apply()
        chatContainer.removeAllViews()
        welcome.visibility = View.VISIBLE
        chatContainer.addView(welcome)
        clearAttachment()
    }

    private fun toggleSpeak() {
        speakReplies = !speakReplies
        getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("speak", speakReplies).apply()
        updateTtsButton()
        Toast.makeText(this, if (speakReplies) "الرد الصوتي مفعّل" else "الرد الصوتي متوقف", Toast.LENGTH_SHORT).show()
    }

    private fun updateTtsButton() {
        ttsButton.text = if (speakReplies) "🔊" else "🔇"
    }

    private fun showSettings() {
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        val keyInput = EditText(this).apply {
            hint = "Gemini API key"
            setText(settings.getString("api_key", "") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("الإعدادات")
            .setMessage("مفتاح Gemini API (مجاني من aistudio.google.com/apikey)")
            .setView(keyInput)
            .setPositiveButton("حفظ") { _, _ ->
                settings.edit().putString("api_key", keyInput.text.toString().trim()).apply()
                Toast.makeText(this, "تم حفظ المفتاح", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("خدمات الهاتف") { _, _ -> showServices() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Opens the phone settings screens the optional features need. */
    private fun showServices() {
        val options = arrayOf(
            "إمكانية الوصول (قراءة الشاشة والمساعدة في الضغط)",
            "الوصول إلى الإشعارات (قراءة الإشعارات)"
        )
        AlertDialog.Builder(this)
            .setTitle("تفعيل الخدمات")
            .setItems(options) { _, which ->
                val action = if (which == 0) {
                    android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
                } else {
                    android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                }
                startActivity(Intent(action))
            }
            .show()
    }

    /** Opens the system file picker for an image or PDF. */
    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
        startActivityForResult(intent, REQ_FILE)
    }

    private fun loadAttachment(uri: android.net.Uri) {
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
        if (bytes == null) {
            addMessage("⚠️ تعذر فتح الملف.", false, speak = false)
            return
        }
        if (bytes.size > 15_000_000) {
            addMessage("⚠️ الملف كبير جداً، الحد الأقصى 15 ميغابايت.", false, speak = false)
            return
        }
        pendingMime = mime
        pendingData = Base64.encodeToString(bytes, Base64.NO_WRAP)
        pendingName = uri.lastPathSegment ?: "ملف"
        attachLabel.text = "📎 $pendingName"
        attachLabel.visibility = View.VISIBLE
    }

    private fun clearAttachment() {
        pendingMime = null
        pendingData = null
        pendingName = null
        attachLabel.visibility = View.GONE
    }

    /** Opens the system speech recognizer. The text goes into the input box so the user can check it before sending. */
    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تكلم الآن")
        }
        if (intent.resolveActivity(packageManager) == null) {
            addMessage("⚠️ التعرف على الصوت غير متوفر في هذا الهاتف.", false, speak = false)
            return
        }
        startActivityForResult(intent, REQ_SPEECH)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_SPEECH -> {
                val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!spoken.isNullOrBlank()) {
                    input.setText(spoken)
                    input.setSelection(spoken.length)
                }
            }
            REQ_FILE -> data?.data?.let { loadAttachment(it) }
        }
    }

    private fun onSend() {
        val text = input.text.toString().trim()
        if (text.isEmpty() && pendingData == null) return
        if (busy) {
            Toast.makeText(this, "انتظر حتى يكمل المساعد الرد السابق", Toast.LENGTH_SHORT).show()
            return
        }
        val apiKey = getSharedPreferences("settings", MODE_PRIVATE).getString("api_key", null)
        if (apiKey.isNullOrBlank()) {
            addMessage("⚠️ لا يوجد مفتاح محفوظ بعد. افتح الإعدادات ⚙ وأدخله.", false, speak = false)
            return
        }

        val parts = JSONArray()
        if (text.isNotEmpty()) parts.put(JSONObject().put("text", text))
        val shownText = if (pendingName != null) "📎 $pendingName\n$text".trim() else text
        val data = pendingData
        val mime = pendingMime
        if (data != null && mime != null) {
            parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", data)))
        }
        clearAttachment()

        input.setText("")
        addMessage(shownText, true)
        history.put(JSONObject().put("role", "user").put("parts", parts))
        busy = true
        statusLine.visibility = View.VISIBLE

        val client = GeminiClient(apiKey)
        Thread {
            try {
                runTurn(client, depth = 0)
            } catch (e: Exception) {
                post { addMessage(friendlyError(e), false, speak = false) }
            } finally {
                post {
                    busy = false
                    statusLine.visibility = View.GONE
                }
            }
        }.start()
    }

    /** Runs on a background thread. Loops while the model asks for tools. */
    private fun runTurn(client: GeminiClient, depth: Int) {
        if (depth > 5) {
            post { addMessage("⚠️ Stopped after too many tool steps.", false, speak = false) }
            return
        }

        val response = client.send(history, systemPrompt(), Tools.definitions)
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
                post { addMessage(reply, false) }
            }
            val call = part.optJSONObject("functionCall")
            if (call != null) {
                val name = call.getString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                val result = runToolOnUiThread(name, args)
                post { addMessage("🔧 $name → $result", false, speak = false) }
                toolResponses.put(JSONObject().put("functionResponse", JSONObject()
                    .put("name", name)
                    .put("response", JSONObject().put("result", result))))
            }
        }

        if (toolResponses.length() > 0) {
            history.put(JSONObject().put("role", "user").put("parts", toolResponses))
            runTurn(client, depth + 1)
        } else {
            prefs.edit().putString("history", history.toString()).apply()
        }
    }

    /** Tools start Activities and dialogs, so they run on the UI thread. Blocks until the result is ready. */
    private fun runToolOnUiThread(name: String, input: JSONObject): String {
        val result = AtomicReference("")
        val latch = CountDownLatch(1)
        runOnUiThread {
            try {
                Tools.execute(this, name, input) { r ->
                    result.set(r)
                    latch.countDown()
                }
            } catch (e: Exception) {
                result.set("Error: " + e.message)
                latch.countDown()
            }
        }
        latch.await()
        return result.get()
    }

    private fun friendlyError(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("timeout", ignoreCase = true) ->
                "⚠️ انتهت مهلة الاتصال. تحقق من الإنترنت، وإن كان الملف كبيراً فجرّب ملفاً أصغر، ثم حاول مرة أخرى."
            msg.contains("API error 429") ->
                "⚠️ وصلت إلى الحد المجاني من الطلبات. انتظر دقيقة ثم حاول مرة أخرى."
            else -> "⚠️ $msg"
        }
    }

    private fun post(action: () -> Unit) = mainHandler.post(action)

    companion object {
        private const val REQ_SPEECH = 1001
        private const val REQ_FILE = 1002
        private const val REQ_PERMS = 1003
    }
}
