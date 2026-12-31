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
        if (getProfilePrefs().getBoolean("display_active", false)) restoreDisplayOverrides()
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
                if (gameIsForeground) {
                    if (!profileApplied) activateGameModeIfSafe()
                    if (getProfilePrefs().getBoolean("auto_display_enabled", false)) {
                        applyDisplayOverridesIfEnabled()
                    } else {
                        restoreDisplayOverrides()
                    }
                } else {
                    if (profileApplied) restoreGameMode()
                    restoreDisplayOverrides()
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

    /**
     * Applies only display values explicitly tested and confirmed in the app UI.
     * The exact pre-existing overrides are persisted before changing the display.
     */
    private fun applyDisplayOverridesIfEnabled() {
        val prefs = getProfilePrefs()
        if (!prefs.getBoolean("auto_display_enabled", false) || !hasShizukuAccess()) return
        if (prefs.getBoolean("display_active", false)) return

        val density = prefs.getInt("display_density", 0)
        val width = prefs.getInt("display_width", 0)
        val height = prefs.getInt("display_height", 0)
        if (density !in 320..600 && !(width in 720..1440 && height in 1280..3120)) return

        try {
            var densityRollback: String? = null
            var sizeRollback: String? = null

            if (density in 320..600) {
                val (code, output) = runShizuku("wm density")
                if (code != 0) return
                val previous = Regex("Override density:\\s*(\\d+)").find(output)?.groupValues?.getOrNull(1)
                densityRollback = if (previous == null) "wm density reset" else "wm density $previous"
            }
            if (width in 720..1440 && height in 1280..3120) {
                val (code, output) = runShizuku("wm size")
                if (code != 0) return
                val match = Regex("Override size:\\s*(\\d+)x(\\d+)").find(output)
                sizeRollback = if (match == null) "wm size reset"
                    else "wm size ${match.groupValues[1]}x${match.groupValues[2]}"
            }

            val editor = prefs.edit()
                .putBoolean("display_active", true)
                .putString("display_density_rollback", densityRollback)
                .putString("display_size_rollback", sizeRollback)
            if (!editor.commit()) return

            val commands = buildList {
                if (densityRollback != null) add("wm density $density")
                if (sizeRollback != null) add("wm size ${width}x${height}")
            }
            val script = "set -e\n" + commands.joinToString("\n") + "\necho DISPLAY_PROFILE_APPLIED"
            val (applyCode, output) = runShizuku(script)
            if (applyCode != 0 || !output.contains("DISPLAY_PROFILE_APPLIED")) {
                restoreDisplayOverrides()
            }
        } catch (_: Exception) {
            // Keep the saved rollback state so the next monitor cycle can safely recover.
        }
    }

    private fun restoreDisplayOverrides() {
        val prefs = getProfilePrefs()
        if (!prefs.getBoolean("display_active", false)) return
        if (!hasShizukuAccess()) return

        val densityRollback = prefs.getString("display_density_rollback", null)
        val sizeRollback = prefs.getString("display_size_rollback", null)
        val commands = buildList {
            if (!densityRollback.isNullOrBlank()) add(densityRollback)
            if (!sizeRollback.isNullOrBlank()) add(sizeRollback)
        }
        if (commands.isEmpty()) {
            prefs.edit().putBoolean("display_active", false)
                .remove("display_density_rollback").remove("display_size_rollback").apply()
            return
        }
        try {
            val (code, _) = runShizuku(commands.joinToString("\n") + "\necho DISPLAY_PROFILE_RESTORED")
            if (code == 0) {
                prefs.edit().putBoolean("display_active", false)
                    .remove("display_density_rollback").remove("display_size_rollback").apply()
            }
        } catch (_: Exception) {
            // Preserve rollback commands for a later retry.
        }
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
        restoreDisplayOverrides()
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
