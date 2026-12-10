package com.mist.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import com.mist.launcher.data.AndroidApps

/** Hears from Android's installer about apps the store downloaded. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = intent.getStringExtra("app") ?: return
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // Android's own "Install this app?" question.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AndroidApps.installed(context, app, intent.getStringExtra("version").orEmpty())
                Toast.makeText(context, "Installed.", Toast.LENGTH_SHORT).show()
            }
            // Cancelling is not an error worth a message.
            PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                Toast.makeText(context, "Couldn't install: $why", Toast.LENGTH_LONG).show()
            }
        }
    }
}
