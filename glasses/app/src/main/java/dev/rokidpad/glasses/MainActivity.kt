package dev.rokidpad.glasses

import android.app.Activity
import android.os.Bundle

/** The launcher icon: starts the service if needed and shows its state for a moment. Never visible itself. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchService.start(this, show = true)
        finish()
    }
}
