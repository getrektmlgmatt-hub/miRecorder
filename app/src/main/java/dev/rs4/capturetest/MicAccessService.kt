package dev.rs4.capturetest

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Reads nothing. Being enabled lets this app share the mic with a voice call. */
class MicAccessService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
