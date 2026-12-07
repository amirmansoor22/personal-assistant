package com.example.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tools the model may call. Anything that sends or creates data opens the system app
 * with the details prefilled, so the user always presses the final button.
 */
object Tools {

    val definitions: JSONArray = JSONArray()
        .put(tool(
            "set_alarm",
            "Open the clock app with an alarm prefilled at a local time. The user must confirm it there.",
            JSONObject()
                .put("hour", prop("INTEGER", "Hour in 24-hour format, 0-23"))
                .put("minutes", prop("INTEGER", "Minutes, 0-59"))
                .put("label", prop("STRING", "Optional label")),
            listOf("hour", "minutes")
        ))
        .put(tool(
            "create_calendar_event",
            "Open the calendar app with an event prefilled. The user must save it there.",
            JSONObject()
                .put("title", prop("STRING", "Event title"))
                .put("start_epoch_millis", prop("INTEGER", "Start time as Unix epoch milliseconds"))
                .put("duration_minutes", prop("INTEGER", "Duration in minutes, default 60"))
                .put("location", prop("STRING", "Optional location")),
            listOf("title", "start_epoch_millis")
        ))
        .put(tool(
            "set_reminder",
            "Schedule a notification reminder that fires at the given time, even if the app is closed.",
            JSONObject()
                .put("text", prop("STRING", "What to remind the user about"))
                .put("time_epoch_millis", prop("INTEGER", "When to fire, as Unix epoch milliseconds")),
            listOf("text", "time_epoch_millis")
        ))
        .put(tool(
            "send_message",
            "Open SMS or WhatsApp with a message prefilled to a phone number. The user must press send.",
            JSONObject()
                .put("phone", prop("STRING", "Phone number with country code, digits only, e.g. 9647701234567"))
                .put("message", prop("STRING", "Message text"))
                .put("via", prop("STRING", "\"sms\" or \"whatsapp\", default sms")),
            listOf("phone", "message")
        ))
        .put(tool(
            "make_call",
            "Open the phone dialer with a number filled in. The user must press call.",
            JSONObject().put("phone", prop("STRING", "Phone number")),
            listOf("phone")
        ))
        .put(tool(
            "navigate",
            "Open a maps app to a destination.",
            JSONObject().put("destination", prop("STRING", "Place name or address")),
            listOf("destination")
        ))
        .put(tool(
            "search_calendar",
            "List the user's calendar events between two times. Use it before suggesting a free time.",
            JSONObject()
                .put("from_epoch_millis", prop("INTEGER", "Start of the period, Unix epoch milliseconds"))
                .put("to_epoch_millis", prop("INTEGER", "End of the period, Unix epoch milliseconds")),
            listOf("from_epoch_millis", "to_epoch_millis")
        ))
        .put(tool(
            "find_contact",
            "Find a contact by name and return their phone numbers.",
            JSONObject().put("name", prop("STRING", "Full or partial contact name")),
            listOf("name")
        ))
        .put(tool(
            "read_notifications",
            "Read the most recent phone notifications. Use only when the user asks about their notifications.",
            JSONObject().put("limit", prop("INTEGER", "How many to return, 1-30")),
            listOf()
        ))
        .put(tool(
            "read_screen",
            "Read the text currently visible on the phone screen. Use only when the user asks what is on the screen.",
            JSONObject(),
            listOf()
        ))
        .put(tool(
            "tap_on_screen",
            "Tap a visible button or item on the screen that has this text. The user must approve it.",
            JSONObject().put("text", prop("STRING", "Visible text of the item to tap")),
            listOf("text")
        ))
        .put(tool(
            "type_on_screen",
            "Type text into the focused text field. The user must approve it.",
            JSONObject().put("text", prop("STRING", "Text to type")),
            listOf("text")
        ))
        .put(tool(
            "go_back",
            "Press the phone's back button. The user must approve it.",
            JSONObject(),
            listOf()
        ))
        .put(tool(
            "open_app",
            "Open an installed app by its name, for example WhatsApp or YouTube.",
            JSONObject().put("app_name", prop("STRING", "Name of the app as shown on the phone")),
            listOf("app_name")
        ))

    /** Runs a tool on the UI thread and returns a short result for the model. */
    private val needsApproval = setOf("tap_on_screen", "type_on_screen", "go_back")

    /** Runs a tool and calls [done] with the result. Screen-changing actions wait for the user's approval. */
    fun execute(context: Context, name: String, input: JSONObject, done: (String) -> Unit) {
        if (name !in needsApproval) {
            done(executeSync(context, name, input))
            return
        }
        val description = when (name) {
            "tap_on_screen" -> "الضغط على \"" + input.optString("text") + "\" في الشاشة"
            "type_on_screen" -> "كتابة \"" + input.optString("text") + "\" في الحقل المفتوح"
            else -> "الرجوع إلى الشاشة السابقة"
        }
        AlertDialog.Builder(context)
            .setTitle("موافقة على إجراء")
            .setMessage("المساعد يريد: " + description + "\n\nهل توافق؟")
            .setPositiveButton("موافق") { _, _ -> done(executeSync(context, name, input)) }
            .setNegativeButton("رفض") { _, _ -> done("The user declined this action.") }
            .setOnCancelListener { done("The user declined this action.") }
            .show()
    }

    private fun executeSync(context: Context, name: String, input: JSONObject): String {
        return when (name) {
            "set_alarm" -> {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, input.getDouble("hour").toInt())
                    .putExtra(AlarmClock.EXTRA_MINUTES, input.getDouble("minutes").toInt())
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", ""))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                launch(context, intent, "Opened the clock app. Waiting for the user to save the alarm.")
            }

            "create_calendar_event" -> {
                val start = input.getDouble("start_epoch_millis").toLong()
                val duration = input.optDouble("duration_minutes", 60.0).toLong()
                val intent = Intent(Intent.ACTION_INSERT)
                    .setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, input.getString("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + duration * 60_000L)
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, input.optString("location", ""))
                launch(context, intent, "Opened the calendar app. Waiting for the user to save the event.")
            }

            "set_reminder" -> {
                val millis = input.getDouble("time_epoch_millis").toLong()
                val text = input.getString("text")
                if (millis <= System.currentTimeMillis()) return "The time is in the past; ask for a new time."
                val intent = Intent(context, ReminderReceiver::class.java).putExtra("text", text)
                val pending = PendingIntent.getBroadcast(
                    context,
                    (millis % Int.MAX_VALUE).toInt(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
                "Reminder scheduled."
            }

            "send_message" -> {
                val phone = input.getString("phone").filter { it.isDigit() }
                val message = input.getString("message")
                val intent = if (input.optString("via", "sms") == "whatsapp") {
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$phone?text=${Uri.encode(message)}"))
                } else {
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", message)
                }
                launch(context, intent, "Opened the message app. Waiting for the user to press send.")
            }

            "make_call" -> {
                val phone = input.getString("phone").filter { it.isDigit() || it == '+' }
                launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")), "Opened the dialer. Waiting for the user to press call.")
            }

            "navigate" -> {
                val destination = input.getString("destination")
                launch(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(destination)}")), "Opened the maps app.")
            }

            "search_calendar" -> {
                if (!hasPermission(context, Manifest.permission.READ_CALENDAR)) return "Calendar permission is not granted."
                val from = input.getDouble("from_epoch_millis").toLong()
                val to = input.getDouble("to_epoch_millis").toLong()
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .appendPath(from.toString()).appendPath(to.toString()).build()
                val cursor = context.contentResolver.query(
                    uri,
                    arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.EVENT_LOCATION),
                    null, null, CalendarContract.Instances.BEGIN + " ASC"
                ) ?: return "Could not read the calendar."
                val lines = mutableListOf<String>()
                cursor.use { c ->
                    while (c.moveToNext() && lines.size < 20) {
                        val title = c.getString(0) ?: "(no title)"
                        val location = c.getString(2)?.takeIf { it.isNotBlank() }
                        lines.add(title + " | " + formatTime(c.getLong(1)) + (location?.let { " | " + it } ?: ""))
                    }
                }
                if (lines.isEmpty()) "No events in that period." else lines.joinToString("\n")
            }

            "find_contact" -> {
                if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) return "Contacts permission is not granted."
                val name = input.getString("name")
                val cursor = context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    arrayOf("%" + name + "%"), null
                ) ?: return "Could not read contacts."
                val lines = mutableListOf<String>()
                cursor.use { c ->
                    while (c.moveToNext() && lines.size < 10) {
                        lines.add(c.getString(0) + ": " + c.getString(1))
                    }
                }
                if (lines.isEmpty()) "No contact matches \"" + name + "\"." else lines.joinToString("\n")
            }

            "read_notifications" -> {
                if (!NotificationStore.listenerConnected) {
                    return "Notification access is not enabled. Ask the user to enable it from the app settings."
                }
                val count = input.optDouble("limit", 10.0).toInt().coerceIn(1, 30)
                val items = NotificationStore.latest(count)
                if (items.isEmpty()) "No notifications stored yet." else items.joinToString("\n")
            }

            "read_screen" -> {
                val service = AssistantAccessibilityService.instance
                    ?: return "Accessibility service is not enabled. Ask the user to enable it from the app settings."
                service.readScreenText()
            }

            "tap_on_screen" -> {
                val service = AssistantAccessibilityService.instance
                    ?: return "Accessibility service is not enabled. Ask the user to enable it from the app settings."
                service.tapByText(input.getString("text"))
            }

            "type_on_screen" -> {
                val service = AssistantAccessibilityService.instance
                    ?: return "Accessibility service is not enabled. Ask the user to enable it from the app settings."
                service.typeText(input.getString("text"))
            }

            "go_back" -> {
                val service = AssistantAccessibilityService.instance
                    ?: return "Accessibility service is not enabled. Ask the user to enable it from the app settings."
                service.goBack()
            }

            "open_app" -> {
                val wanted = input.getString("app_name")
                val pm = context.packageManager
                val launcherApps = pm.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
                )
                val match = launcherApps.firstOrNull {
                    it.loadLabel(pm).toString().contains(wanted, ignoreCase = true)
                }
                if (match == null) return "No installed app matches \"$wanted\"."
                val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
                    ?: return "Could not open \"$wanted\"."
                context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened ${match.loadLabel(pm)}."
            }

            else -> "Unknown tool: $name"
        }
    }

    private fun hasPermission(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm, EEE", Locale.ENGLISH).format(Date(millis))

    private fun launch(context: Context, intent: Intent, okMessage: String): String {
        if (intent.resolveActivity(context.packageManager) == null) {
            return "No app on this phone can handle this request."
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return okMessage
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun tool(name: String, description: String, properties: JSONObject, required: List<String>): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", JSONObject()
                .put("type", "OBJECT")
                .put("properties", properties)
                .put("required", JSONArray(required)))
}
