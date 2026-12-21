package com.example.autotask

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.util.Log

class AutomationAccessibilityService: AccessibilityService() {
    override fun onAccessibilityEvent(event:AccessibilityEvent?) {
        val text=event?.text?.joinToString(" ") ?: return
        Log.d("AutoTaskText",text)
    }
    override fun onInterrupt() {}
}
