package com.apkup.ui.activity

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import java.util.concurrent.atomic.AtomicReference

/**
 * In-process, one-shot proof that a deep link originated from ApkUp's own launcher shortcut.
 * Other apps cannot write to this memory, so (unlike an intent extra) it cannot be spoofed.
 */
internal object LauncherShortcutGate {
    private val pending = AtomicReference<String?>(null)

    fun mark(uri: String) {
        pending.set(uri)
    }

    /** Returns true exactly once for the URI that was marked by [LauncherShortcutActivity]. */
    fun consume(uri: String?): Boolean {
        if (uri == null) return false
        return pending.compareAndSet(uri, null)
    }
}

/** Non-exported trampoline: launcher shortcuts point here; only the system launcher can start it. */
class LauncherShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null && uri.scheme == "apkup") {
            LauncherShortcutGate.mark(uri.toString().trim())
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = uri
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
        }
        finish()
    }
}