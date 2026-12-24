package com.danyt.meerkat.app

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.danyt.meerkat.R
import com.danyt.meerkat.core.ssh.SshSession
import com.danyt.meerkat.core.ssh.SshSessions
import com.danyt.meerkat.core.ssh.SshState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps SSH connections alive while the user does something else.
 *
 * Android closes the connections of an app that is not in front, unless the app says with a notification that it is
 * still busy. That is all this does: the connections themselves are in [SshSessions]. It is there from the moment a
 * connection is started until the last one has ended, and never without one.
 */
class SshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val sessions = (application as MeerkatApp).container.sshSessions
        if (intent?.action == ACTION_DISCONNECT) sessions.disconnectAll()
        val active = active(sessions.all.value.map { it to it.state.value })
        if (active.isNotEmpty()) stayInFront(notification(active))
        if (watching == null) watching = scope.launch { sessions.states.collect { show(active(it)) } }
        // When Android ends the app, the connections are gone too.
        return START_NOT_STICKY
    }

    private fun active(sessions: List<Pair<SshSession, SshState>>) = sessions.filter { it.second.isActive }

    private fun show(active: List<Pair<SshSession, SshState>>) {
        if (active.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            // Does nothing when another connection has just been started.
            stopSelf(lastStart)
        } else if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification(active))
        }
    }

    private fun stayInFront(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: IllegalStateException) {
            // The user left the app in this very moment. The connection lasts as long as Android lets it.
        }
    }

    /** Says what is connected. On the lock screen it leaves out where to. */
    private fun notification(active: List<Pair<SshSession, SshState>>): Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.ssh_notification_channel))
                .setDescription(getString(R.string.ssh_notification_channel_about))
                .setShowBadge(false)
                .build(),
        )
        val title = resources.getQuantityString(R.plurals.ssh_notification_title, active.size, active.size)
        fun builder() = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_terminal)
            .setContentTitle(title)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val disconnect = PendingIntent.getService(
            this,
            0,
            Intent(this, SshService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnectLabel = if (active.size == 1) R.string.tool_disconnect else R.string.ssh_disconnect_all
        return builder()
            .setContentText(active.joinToString { it.second.host.label })
            .setContentIntent(openIntent(active.last().first))
            .addAction(0, getString(disconnectLabel), disconnect)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(builder().build())
            .build()
    }

    private fun openIntent(session: SshSession): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SSH_SESSION, session.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onDestroy() = scope.cancel()

    companion object {
        private const val CHANNEL = "ssh"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT = "com.danyt.meerkat.DISCONNECT_SSH"

        /** Starts it, or shows its notification again. Only while the app is in front. */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, SshService::class.java))
            } catch (_: IllegalStateException) {
                // The app is no longer in front. The connection lasts as long as Android lets it.
            }
        }
    }
}
