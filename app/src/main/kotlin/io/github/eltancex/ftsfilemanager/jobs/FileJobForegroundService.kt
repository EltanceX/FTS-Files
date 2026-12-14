package io.github.eltancex.ftsfilemanager.jobs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class FileJobForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "fts_file_jobs"
        private const val NOTIFICATION_ID = 3001
        private const val ACTION_CANCEL_ALL = "io.github.eltancex.ftsfilemanager.ACTION_CANCEL_JOBS"
        private val serviceRequested = AtomicBoolean(false)

        fun ensureStarted(context: Context) {
            if (!serviceRequested.compareAndSet(false, true)) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FileJobForegroundService::class.java)
            runCatching { appCtx.startForegroundService(intent) }
                .onFailure { serviceRequested.set(false) }
        }

        fun stopIfRunning(context: Context) {
            val appCtx = context.applicationContext
            serviceRequested.set(false)
            runCatching {
                appCtx.stopService(Intent(appCtx, FileJobForegroundService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        promoteToForeground(title = "FTS Files 文件任务", text = "正在执行文件操作...", progress = -1)

        val manager = FileJobManager.getShared()
        serviceScope.launch {
            manager.uiState.collectLatest { state ->
                val active = state.activeJobs
                if (active.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val primary = active.first()
                    val pct = (primary.progressFraction * 100f).toInt().coerceIn(0, 100)
                    val subtitle = when (primary.status) {
                        FileJobStatus.PAUSED -> "已暂停 · ${primary.completedItems}/${primary.totalItems}"
                        FileJobStatus.WAITING_CONFLICT -> "等待冲突确认 · ${primary.currentItemName}"
                        else -> "${primary.currentItemName} (${primary.completedItems}/${primary.totalItems})"
                    }
                    val notif = buildNotification(primary.title, subtitle, pct)
                    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notif)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always satisfy startForegroundService contract on every start command.
        promoteToForeground(title = "FTS Files 文件任务", text = "正在执行文件操作...", progress = -1)
        if (intent?.action == ACTION_CANCEL_ALL) {
            FileJobManager.getShared().cancelAllActive()
        }
        if (!FileJobManager.getShared().uiState.value.hasActiveJobs) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceRequested.set(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground(title: String, text: String, progress: Int) {
        val notification = buildNotification(title, text, progress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "文件操作进度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "复制、移动和删除文件时的前台进度通知"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String, progress: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FileJobForegroundService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "取消全部", cancelIntent)
            .apply {
                if (progress in 0..100) setProgress(100, progress, false)
                else setProgress(0, 0, true)
            }
            .build()
    }
}
