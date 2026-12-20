package com.phoneuse.hardened

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*

/** Only an explicit in-process approval can start this non-exported, non-restarting service. */
class LiveService : Service() {
    private class Approval(val key: String, val projection: Intent?, val at: Long)

    companion object {
        private const val CHANNEL = "live"
        private const val END = "com.phoneuse.hardened.END_LIVE"
        private var pending: Approval? = null
        private var active: LiveService? = null
        val running get() = pending != null || active != null
        var status = ""
            private set

        fun plan(share: Boolean) = json("route" to "LIVE", "draft" to "", "mode" to if (share) 5 else 4)

        fun notificationsEnabled(c: Context): Boolean {
            val manager = c.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Live calls", NotificationManager.IMPORTANCE_LOW))
            return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
        }

        fun start(c: Context, key: String, projection: Intent?) {
            check(!running && notificationsEnabled(c))
            val grant = Approval(key, projection, SystemClock.elapsedRealtime())
            pending = grant
            status = "Starting live call…"
            try {
                c.startForegroundService(Intent(c, LiveService::class.java))
            } catch (error: Exception) {
                pending = null
                status = "Could not start live call"
                throw error
            }
        }

        fun stop() {
            pending = null
            active?.end("Live call ended")
            status = "Live call ended"
            Core.listener?.invoke()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var provider: Provider? = null
    private var peer: LivePeer? = null
    private var connected = false
    private var registered = false
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { end("Screen off · call ended") }
    }

    private fun notification(sharing: Boolean): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, 1, Intent(this, LiveService::class.java).setAction(END), flags)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (sharing) "OpenAI · microphone and screen" else "OpenAI · microphone")
            .setContentText("Live call · tap to return")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).setDeleteIntent(stop).build()
    }

    private fun usable() = getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (active != null) return START_NOT_STICKY
        val approval = pending
        pending = null
        if (approval == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        active = this
        try {
            check(usable() && notificationsEnabled(this) && SystemClock.elapsedRealtime() - approval.at < 10000)
            val share = approval.projection != null
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                (if (share) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
            startForeground(70, notification(share), types)
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(lockReceiver, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(lockReceiver, filter)
            registered = true
            val request = Provider(plan(share))
            provider = request
            status = "Connecting to OpenAI…"
            Core.listener?.invoke()
            main.postDelayed({ if (!connected) end("Connection timed out") }, 45000)
            main.postDelayed({ end("Five-minute limit reached") }, 300000)
            main.post(object : Runnable {
                override fun run() {
                    if (active !== this@LiveService) return
                    if (!usable() || !notificationsEnabled(this@LiveService)) end("Live access stopped")
                    else main.postDelayed(this, 2000)
                }
            })
            val session = LivePeer(applicationContext, request.run, approval.projection, {
                connected = true
                status = if (share) "Live · microphone and screen" else "Live · microphone"
                Core.listener?.invoke()
            }, ::end)
            peer = session
            session.connect { offer -> request.send(approval.key, offer = offer).getString("sdp") }
        } catch (_: Exception) { end("Could not start live media") }
        return START_NOT_STICKY
    }

    private fun end(reason: String) {
        if (active !== this) return
        active = null
        main.removeCallbacksAndMessages(null)
        status = reason
        if (registered) unregisterReceiver(lockReceiver)
        try {
            peer?.close()
        } finally {
            peer = null
            provider?.cancel()
            provider = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            Core.listener?.invoke()
        }
    }

    override fun onBind(intent: Intent?) = null
    override fun onDestroy() { end("Live call ended"); super.onDestroy() }
}
