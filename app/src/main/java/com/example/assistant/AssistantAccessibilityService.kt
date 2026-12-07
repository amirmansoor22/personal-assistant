package com.example.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lets the assistant read visible text and perform taps, typing and "back".
 * The user must enable it in Settings. Actions that change the screen are approved by the user first (see Tools).
 */
class AssistantAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AssistantAccessibilityService? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used: the assistant reads the screen only when the user asks.
    }

    override fun onInterrupt() {}

    fun readScreenText(maxChars: Int = 3000): String {
        val root = rootInActiveWindow ?: return "No active window."
        val sb = StringBuilder()
        collectText(root, sb, maxChars)
        return if (sb.isEmpty()) "The screen has no readable text." else sb.toString()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, max: Int) {
        if (node == null || sb.length >= max) return
        val label = node.text?.toString() ?: node.contentDescription?.toString()
        if (!label.isNullOrBlank()) sb.append(label.trim()).append('\n')
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), sb, max)
        }
    }

    fun tapByText(text: String): String {
        val root = rootInActiveWindow ?: return "No active window."
        val match = root.findAccessibilityNodeInfosByText(text).firstOrNull { it.isVisibleToUser }
            ?: return "No visible element with that text."
        var node: AccessibilityNodeInfo? = match
        while (node != null && !node.isClickable) {
            node = node.parent
        }
        return if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            "Tapped."
        } else {
            "That element cannot be tapped."
        }
    }

    fun typeText(text: String): String {
        val root = rootInActiveWindow ?: return "No active window."
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return "No text field is focused."
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Typed." else "Could not type."
    }

    fun goBack(): String =
        if (performGlobalAction(GLOBAL_ACTION_BACK)) "Went back." else "Could not go back."
}
