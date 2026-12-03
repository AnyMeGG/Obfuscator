package com.rootscope.toolkit.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * CaptureService — keeps an rscap capture session alive while the app is
 * backgrounded (foreground service of type dataSync). The UI starts it with
 * the capture parameters; rscap itself runs as a root child process, and
 * this service owns its lifecycle and the "stop" notification action.
 */
class CaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_STOP
        when (action) {
            ACTION_START -> {
                val iface = intent.getStringExtra(EXTRA_IFACE) ?: return START_NOT_STICKY
                val outPath = intent.getStringExtra(EXTRA_OUT) ?: return START_NOT_STICKY
                val filter = intent.getStringExtra(EXTRA_FILTER)
                val limitMb = intent.getIntExtra(EXTRA_LIMIT_MB, 512)
                val promisc = intent.getBooleanExtra(EXTRA_PROMISC, false)
                startAsForeground(iface)
                session?.cancel()
                session = scope.launch {
                    val params = Rscap.Params(
                        iface = iface, outPath = outPath, filter = filter,
                        limitMb = limitMb, promisc = promisc,
                    )
                    Rscap.run(applicationContext, params) { /* status lines -> log */ }
                }
            }
            ACTION_STOP -> {
                scope.launch { Rscap.stop() }
                session?.cancel()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground(iface: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Packet capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RootScope capture in progress")
            .setContentText("Capturing on $iface (authorized engagement)")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n)
    }

    override fun onDestroy() {
        scope.launch { Rscap.stop() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.rootscope.CAPTURE_START"
        const val ACTION_STOP = "com.rootscope.CAPTURE_STOP"
        const val EXTRA_IFACE = "iface"
        const val EXTRA_OUT = "out"
        const val EXTRA_FILTER = "filter"
        const val EXTRA_LIMIT_MB = "limit_mb"
        const val EXTRA_PROMISC = "promisc"
        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 1001

        fun start(context: Context, params: Rscap.Params) {
            val i = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_IFACE, params.iface)
                putExtra(EXTRA_OUT, params.outPath)
                putExtra(EXTRA_FILTER, params.filter)
                putExtra(EXTRA_LIMIT_MB, params.limitMb)
                putExtra(EXTRA_PROMISC, params.promisc)
            }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i)
            else context.startService(i)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, CaptureService::class.java).apply { action = ACTION_STOP }
            )
        }
    }
}
