package com.ffgraphics.control

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import rikka.shizuku.Shizuku

/**
 * Monitors the foreground app while the user explicitly enables the profile.
 * Game mode is changed only when the original mode can be identified safely.
 */
class FreeFireProfileService : Service() {
    @Volatile private var running = false
    private var monitorThread: Thread? = null
    private var originalMode: String? = null
    private var profileApplied = false
    private var lastForegroundPackage: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoringAndRestore()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification("Aguardando o Free Fire…"))
        // Recover a previously saved mode if Android restarted the service after process death.
        if (getProfilePrefs().getBoolean("profile_applied", false)) restoreGameMode()
        if (!hasUsageAccess()) {
            updateNotification("Acesso de uso necessário. Ative nas configurações.")
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitorThread?.isAlive == true) return START_STICKY

        running = true
        monitorThread = Thread({ monitorLoop() }, "Massinha-FreeFireProfile").apply {
            isDaemon = true
            start()
        }
        return START_STICKY
    }

    private fun monitorLoop() {
        val usage = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        var cursor = System.currentTimeMillis() - 15_000L
        while (running) {
            try {
                val now = System.currentTimeMillis()
                val events = usage.queryEvents(cursor, now)
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    val type = event.eventType
                    if (type == UsageEvents.Event.ACTIVITY_RESUMED ||
                        type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                        lastForegroundPackage = event.packageName
                    } else if (type == UsageEvents.Event.ACTIVITY_PAUSED ||
                        type == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                        if (lastForegroundPackage == event.packageName) {
                            lastForegroundPackage = null
                        }
                    }
                }
                cursor = now
                val gameIsForeground = lastForegroundPackage == FREE_FIRE_PACKAGE
                if (gameIsForeground && !profileApplied) {
                    activateGameModeIfSafe()
                } else if (!gameIsForeground && profileApplied) {
                    restoreGameMode()
                }
                updateNotification(
                    if (profileApplied) "Free Fire ativo • perfil de desempenho ligado"
                    else if (gameIsForeground) "Free Fire detectado • verificando modo seguro"
                    else "Monitorando • aguardando o Free Fire"
                )
            } catch (_: Exception) {
                updateNotification("Monitoramento ativo • aguardando permissões")
            }
            try { Thread.sleep(1200L) } catch (_: InterruptedException) { break }
        }
        if (profileApplied) restoreGameMode()
    }

    private fun activateGameModeIfSafe() {
        if (!hasShizukuAccess()) return
        try {
            val (_, output) = runShizuku("cmd game list-modes $FREE_FIRE_PACKAGE")
            val current = parseCurrentMode(output) ?: return
            // Unknown/custom modes are left untouched because exact restoration cannot be guaranteed.
            if (current !in listOf("standard", "performance", "battery")) return
            originalMode = current
            if (current == "performance") {
                profileApplied = true
                getProfilePrefs().edit().putString("original_mode", current).putBoolean("profile_applied", true).apply()
                return
            }
            val (code, _) = runShizuku("cmd game mode performance $FREE_FIRE_PACKAGE")
            if (code == 0) {
                profileApplied = true
                getProfilePrefs().edit().putString("original_mode", current).putBoolean("profile_applied", true).apply()
            } else originalMode = null
        } catch (_: Exception) {
            originalMode = null
        }
    }

    private fun restoreGameMode() {
        val prefs = getProfilePrefs()
        val mode = originalMode ?: prefs.getString("original_mode", null)
        val shouldRestore = profileApplied || prefs.getBoolean("profile_applied", false)
        if (shouldRestore && mode != null && mode in listOf("standard", "performance", "battery") && hasShizukuAccess()) {
            try { runShizuku("cmd game mode $mode $FREE_FIRE_PACKAGE") } catch (_: Exception) { }
        }
        profileApplied = false
        originalMode = null
        prefs.edit().remove("original_mode").putBoolean("profile_applied", false).apply()
    }

    private fun parseCurrentMode(output: String): String? {
        val line = output.lineSequence().firstOrNull {
            it.contains("current", ignoreCase = true) && it.contains("mode", ignoreCase = true)
        } ?: return null
        val normalized = line.lowercase()
        return listOf("performance", "battery", "standard", "custom")
            .firstOrNull { normalized.contains(it) }
            ?: Regex("\\b([1-4])\\b").find(line)?.groupValues?.getOrNull(1)?.let {
                when (it) { "1" -> "standard"; "2" -> "performance"; "3" -> "battery"; "4" -> "custom"; else -> null }
            }
    }

    private fun runShizuku(command: String): Pair<Int, String> {
        val process = Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val code = process.waitFor()
        process.destroy()
        return code to output
    }

    private fun hasShizukuAccess(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    private fun getProfilePrefs() = getSharedPreferences("free_fire_auto_profile", Context.MODE_PRIVATE)

    private fun hasUsageAccess(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Perfil automático Free Fire", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Massinha Trick • Free Fire")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun stopMonitoringAndRestore() {
        running = false
        monitorThread?.interrupt()
        if (profileApplied) restoreGameMode()
    }

    override fun onDestroy() {
        stopMonitoringAndRestore()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.ffgraphics.control.STOP_FREE_FIRE_PROFILE"
        private const val FREE_FIRE_PACKAGE = "com.dts.freefireth"
        private const val CHANNEL_ID = "free_fire_auto_profile"
        private const val NOTIFICATION_ID = 7401
    }
}
