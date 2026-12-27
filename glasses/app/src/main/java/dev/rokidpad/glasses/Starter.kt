package dev.rokidpad.glasses

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Starts RokidPad with the glasses. Rokid's firmware does not deliver BOOT_COMPLETED to
 * third-party apps, but the system itself binds enabled accessibility services at boot
 * and after an update. It also carries the mouse pointer.
 */
class Starter : AccessibilityService() {
    override fun onServiceConnected() {
        pointer = Pointer(this)
        WatchService.start(this)
    }

    override fun onDestroy() {
        pointer?.hide()
        pointer = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        /** Null while the system has not bound the service. */
        var pointer: Pointer? = null
            private set

        /** Needs WRITE_SECURE_SETTINGS. The entry is lost whenever the app is force-stopped. */
        fun enable(c: Context) {
            val r = c.contentResolver
            val me = ComponentName(c, Starter::class.java)
            val now = Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val list = now.split(':').filter { it.isNotEmpty() }
            if (list.any { ComponentName.unflattenFromString(it) == me }) return
            Settings.Secure.putString(
                r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + me.flattenToString()).joinToString(":"),
            )
            Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
    }
}
