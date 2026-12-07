package com.example.assistant

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tools the model may call. Each tool opens a system app with the details
 * prefilled; the user must press "save" there. The assistant never writes
 * to the calendar or alarms silently.
 */
object Tools {

    val definitions: JSONArray = JSONArray()
        .put(
            tool(
                name = "set_alarm",
                description = "Open the clock app with an alarm prefilled at the given local time. " +
                        "The user must confirm it in the clock app.",
                properties = JSONObject()
                    .put("hour", prop("integer", "Hour in 24-hour format, 0-23"))
                    .put("minutes", prop("integer", "Minutes, 0-59"))
                    .put("label", prop("string", "Optional label for the alarm")),
                required = listOf("hour", "minutes")
            )
        )
        .put(
            tool(
                name = "create_calendar_event",
                description = "Open the calendar app with an event prefilled. The user must save it there.",
                properties = JSONObject()
                    .put("title", prop("string", "Event title"))
                    .put("start_epoch_millis", prop("integer", "Start time as Unix epoch milliseconds"))
                    .put("duration_minutes", prop("integer", "Duration in minutes, default 60"))
                    .put("location", prop("string", "Optional location")),
                required = listOf("title", "start_epoch_millis")
            )
        )

    /** Runs a tool on the UI thread. Returns a short result string for the model. */
    fun execute(context: Context, name: String, input: JSONObject): String {
        return when (name) {
            "set_alarm" -> {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, input.getInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, input.getInt("minutes"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", ""))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                launch(context, intent, "Opened the clock app with the alarm prefilled. Waiting for the user to save it.")
            }

            "create_calendar_event" -> {
                val start = input.getLong("start_epoch_millis")
                val duration = input.optLong("duration_minutes", 60L)
                val intent = Intent(Intent.ACTION_INSERT)
                    .setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, input.getString("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + duration * 60_000L)
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, input.optString("location", ""))
                launch(context, intent, "Opened the calendar app with the event prefilled. Waiting for the user to save it.")
            }

            else -> "Unknown tool: $name"
        }
    }

    private fun launch(context: Context, intent: Intent, okMessage: String): String {
        if (intent.resolveActivity(context.packageManager) == null) {
            return "No app on this device can handle this request."
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return okMessage
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type.uppercase()).put("description", description)

    private fun tool(name: String, description: String, properties: JSONObject, required: List<String>): JSONObject {
        val schema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", properties)
            .put("required", JSONArray(required))
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", schema)
    }
}
