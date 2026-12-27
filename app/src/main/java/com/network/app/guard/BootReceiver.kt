package com.network.app.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.network.app.CopyWatch

/** Turns the guard and the copied-link watcher back on after a restart of the phone or an update of Network. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Guard.init(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> { if (Store.now.enabled) Guard.start(context); CopyWatch.load(context) }
        }
    }
}
