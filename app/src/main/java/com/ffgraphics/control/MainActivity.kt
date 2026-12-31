package com.ffgraphics.control

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.os.CountDownTimer
import android.widget.Toast
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.ffgraphics.control.ui.theme.FFGraphicsControlTheme
import rikka.shizuku.Shizuku

private const val SHIZUKU_PERMISSION_REQUEST = 1001

private val Background = Color(0xFF080808)
private val Panel = Color(0xFF141414)
private val PanelAlt = Color(0xFF202020)
private val Accent = Color(0xFFE50914)
private val Muted = Color(0xFFA3A3A3)

class MainActivity : ComponentActivity() {

    private var shizukuStatus by mutableStateOf("Verificando serviço Shizuku…")
    private var shizukuGranted by mutableStateOf(false)
    private var operationStatus by mutableStateOf("Nenhuma configuração foi aplicada.")
    private var isApplying by mutableStateOf(false)
    private var activeResources by mutableStateOf<List<String>>(emptyList())
    private var pendingDisplayToken: String? = null
    private var displayRollbackTimer: CountDownTimer? = null
    private var displayConfirmationLabel by mutableStateOf("")
    private var displaySeconds by mutableIntStateOf(0)
    private var displayChangeStatus by mutableStateOf("Nenhuma alteração de tela pendente.")
    private var displayChangeBusy by mutableStateOf(false)
    private var pendingDisplayKind: String? = null
    private var pendingDisplayFirst: Int? = null
    private var pendingDisplaySecond: Int? = null

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST) {
                refreshShizukuStatus()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    shizukuStatus = "Autorização concedida. Shizuku conectado."
                    refreshActiveResources()
                } else {
                    shizukuStatus = "Autorização negada. Você pode tentar novamente."
                    activeResources = emptyList()
                }
            }
        }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshShizukuStatus()
        refreshActiveResources()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shizukuGranted = false
        shizukuStatus = "Conexão Shizuku perdida. Verifique se o serviço está ativo."
        activeResources = emptyList()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        Shizuku.addBinderReceivedListener(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        refreshShizukuStatus()

        setContent {
            FFGraphicsControlTheme {
                GraphicsControlScreen(
                    shizukuStatus = shizukuStatus,
                    shizukuGranted = shizukuGranted,
                    onRequestShizukuPermission = { requestShizukuPermission() },
                    operationStatus = operationStatus,
                    isApplying = isApplying,
                    onApplyLod = { lod -> applyLod(lod) },
                    onRestoreOriginal = { restoreOriginal() },
                    onGameMode = { mode -> applyGameMode(mode) },
                    onAnimations = { enabled -> applyAnimations(enabled) },
                    onCompileProfile = { compileSpeedProfile() },
                    onApplyDns = { host -> applyPrivateDns(host) },
                    onRestoreDns = { restorePrivateDns() },
                    activeResources = activeResources,
                    onRefreshResources = { refreshActiveResources() },
                    onResetAll = { resetAllSettings() },
                    displayChangeStatus = displayChangeStatus,
                    displayChangeBusy = displayChangeBusy,
                    displayConfirmationLabel = displayConfirmationLabel,
                    displaySeconds = displaySeconds,
                    onApplyDensity = { value -> applyDisplayOverride("density", value, null) },
                    onApplyResolution = { width, height -> applyDisplayOverride("size", width, height) },
                    onConfirmDisplayChange = { confirmDisplayChange() },
                )
            }
        }
        // Apply immersive mode only after Compose has created the window decor view.
        window.decorView.post { applyFullscreenMode() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreenMode()
    }

    private fun applyFullscreenMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuStatus()
        refreshActiveResources()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        super.onDestroy()
    }

    private fun refreshShizukuStatus() {
        try {
            if (!Shizuku.pingBinder()) {
                shizukuGranted = false
                shizukuStatus = "Serviço Shizuku não encontrado. Inicie o serviço e tente novamente."
                return
            }

            if (Shizuku.isPreV11()) {
                shizukuGranted = false
                shizukuStatus = "Versão do Shizuku não compatível. Atualize o aplicativo Shizuku."
                return
            }

            shizukuGranted =
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

            shizukuStatus = if (shizukuGranted) {
                "Autorizado • Shizuku conectado"
            } else {
                "Shizuku conectado • autorização necessária"
            }
        } catch (exception: Exception) {
            shizukuGranted = false
            shizukuStatus = "Não foi possível verificar o Shizuku: ${exception.message ?: "erro desconhecido"}"
        }
    }

    private fun refreshActiveResources() {
        if (!shizukuGranted || !Shizuku.pingBinder()) {
            activeResources = emptyList()
            return
        }
        Thread {
            try {
                val (code, output) = runShell("""
                    echo "PKGS=$(settings get global angle_gl_driver_selection_pkgs)"
                    echo "DRIVERS=$(settings get global angle_gl_driver_selection_values)"
                    echo "LOD=$(getprop debug.angle.feature_overrides_enabled)"
                    echo "DNSMODE=$(settings get global private_dns_mode)"
                    echo "DNSHOST=$(settings get global private_dns_specifier)"
                    echo "WINDOW=$(settings get global window_animation_scale)"
                    echo "TRANSITION=$(settings get global transition_animation_scale)"
                    echo "ANIMATOR=$(settings get global animator_duration_scale)"
                """.trimIndent())
                if (code != 0) throw IllegalStateException(output.ifBlank { "Não foi possível ler as configurações do Android." })
                val values = output.lines().mapNotNull { line ->
                    val parts = line.split("=", limit = 2)
                    if (parts.size == 2) parts[0] to parts[1].trim() else null
                }.toMap()

                val active = mutableListOf<String>()
                val packages = values["PKGS"].orEmpty().split(',')
                val drivers = values["DRIVERS"].orEmpty().split(',')
                val ffIndex = packages.indexOf("com.dts.freefireth")
                if (ffIndex >= 0 && drivers.getOrNull(ffIndex) == "angle") {
                    active += "ANGLE • Driver ANGLE selecionado para Free Fire"
                }

                val lod = values["LOD"].orEmpty()
                if (lod.startsWith("forceTextureLodOffset")) active += "Texture LOD • $lod"

                val dnsMode = values["DNSMODE"].orEmpty()
                val dnsHost = values["DNSHOST"].orEmpty()
                if (dnsMode == "hostname" && dnsHost.isNotBlank() && dnsHost != "null") {
                    active += "DNS privado • $dnsHost"
                }

                val optimization = getSharedPreferences("optimization_backup", MODE_PRIVATE)
                if (optimization.getString("game_mode", "standard") == "performance") {
                    active += "Game Mode • Performance"
                }

                if (optimization.getBoolean("animations_saved", false)) {
                    val animationKeys = listOf(
                        "window_animation_scale" to "WINDOW",
                        "transition_animation_scale" to "TRANSITION",
                        "animator_duration_scale" to "ANIMATOR"
                    )
                    val animationChanged = animationKeys.any { (key, outputKey) ->
                        val original = optimization.getString("animation_$key", null)
                        val current = values[outputKey]
                        original != null && current != null && original != current
                    }
                    if (animationChanged) active += "Animações • escalas alteradas pelo app"
                }

                runOnUiThread { activeResources = active }
            } catch (_: Exception) {
                runOnUiThread { activeResources = emptyList() }
            }
        }.apply { name = "Massinha-ActiveResources"; isDaemon = true; start() }
    }

    private fun resetAllSettings() {
        if (!hasShizukuPermission()) return
        if (isApplying) return
        isApplying = true
        operationStatus = "Restaurando os ajustes modificados pelo Massinha Trick…"
        Thread {
            try {
                val graphics = getSharedPreferences("graphics_backup", MODE_PRIVATE)
                val dns = getSharedPreferences("dns_backup", MODE_PRIVATE)
                val optimization = getSharedPreferences("optimization_backup", MODE_PRIVATE)
                val script = buildString {
                    appendLine("set -e")
                    if (graphics.getBoolean("exists", false)) {
                        val pkgs = graphics.getString("pkgs", "null") ?: "null"
                        val values = graphics.getString("values", "null") ?: "null"
                        val lod = graphics.getString("lod", "null") ?: "null"
                        if (pkgs == "null" || pkgs.isBlank()) appendLine("settings delete global angle_gl_driver_selection_pkgs")
                        else appendLine("settings put global angle_gl_driver_selection_pkgs ${shellQuote(pkgs)}")
                        if (values == "null" || values.isBlank()) appendLine("settings delete global angle_gl_driver_selection_values")
                        else appendLine("settings put global angle_gl_driver_selection_values ${shellQuote(values)}")
                        appendLine("setprop debug.angle.feature_overrides_enabled ${shellQuote(if (lod == "null") "" else lod)}")
                    }
                    if (dns.getBoolean("saved", false)) {
                        val mode = dns.getString("mode", "null") ?: "null"
                        val host = dns.getString("specifier", "null") ?: "null"
                        if (mode == "null" || mode.isBlank()) appendLine("settings delete global private_dns_mode")
                        else appendLine("settings put global private_dns_mode ${shellQuote(mode)}")
                        if (host == "null" || host.isBlank()) appendLine("settings delete global private_dns_specifier")
                        else appendLine("settings put global private_dns_specifier ${shellQuote(host)}")
                    }
                    if (optimization.getBoolean("animations_saved", false)) {
                        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { key ->
                            val value = optimization.getString("animation_${key}", "1.0") ?: "1.0"
                            if (value == "null" || value.isBlank()) appendLine("settings delete global ${key}")
                            else appendLine("settings put global ${key} ${shellQuote(value)}")
                        }
                    }
                    if (optimization.getString("game_mode", "standard") == "performance") {
                        appendLine("cmd game mode standard com.dts.freefireth")
                    }
                    appendLine("echo 'REDEFINICAO_CONCLUIDA'")
                }
                val (code, output) = runShell(script)
                if (code != 0 || !output.contains("REDEFINICAO_CONCLUIDA")) {
                    throw IllegalStateException(output.ifBlank { "O Android não confirmou a restauração." })
                }
                graphics.edit().clear().apply()
                dns.edit().clear().apply()
                optimization.edit().clear().apply()
                runOnUiThread {
                    isApplying = false
                    operationStatus = "Ajustes restaurados. O Speed Profile é uma compilação pontual e não exige redefinição."
                    refreshActiveResources()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isApplying = false
                    operationStatus = "Falha ao redefinir: ${e.message ?: e.javaClass.simpleName}"
                    refreshActiveResources()
                }
            }
        }.apply { name = "Massinha-ResetAll"; isDaemon = true; start() }
    }

    private fun applyDisplayOverride(kind: String, first: Int, second: Int?) {
        if (!hasShizukuPermission() || displayChangeBusy || pendingDisplayToken != null) return
        if (kind == "density" && first !in 320..600) {
            displayChangeStatus = "Densidade fora do intervalo seguro (320–600 DPI)."
            return
        }
        if (kind == "size" && (first !in 720..1440 || second == null || second !in 1280..3120)) {
            displayChangeStatus = "Resolução fora do intervalo permitido. Use largura de 720–1440 e altura de 1280–3120."
            return
        }

        displayChangeBusy = true
        displayChangeStatus = "Lendo a configuração atual e preparando a restauração automática…"
        Thread {
            try {
                val readCommand = if (kind == "density") "wm density" else "wm size"
                val (readCode, currentOutput) = runShell(readCommand)
                if (readCode != 0) throw IllegalStateException(currentOutput.ifBlank { "Não foi possível ler a configuração atual." })

                val overridePattern = if (kind == "density") {
                    Regex("Override density:\\s*(\\d+)")
                } else {
                    Regex("Override size:\\s*(\\d+)x(\\d+)")
                }
                val match = overridePattern.find(currentOutput)
                val rollback = if (kind == "density") {
                    val previous = match?.groupValues?.getOrNull(1)
                    if (previous == null) "wm density reset" else "wm density $previous"
                } else {
                    val previousWidth = match?.groupValues?.getOrNull(1)
                    val previousHeight = match?.groupValues?.getOrNull(2)
                    if (previousWidth == null || previousHeight == null) "wm size reset"
                    else "wm size ${previousWidth}x${previousHeight}"
                }

                val token = "/data/local/tmp/massinha_display_confirm_${SystemClock.elapsedRealtime()}"
                val apply = if (kind == "density") "wm density $first" else "wm size ${first}x${second}"
                val watchdog = "sleep 10; if [ ! -f $token ]; then $rollback; fi; rm -f $token"
                val script = """
                    set -e
                    rm -f $token
                    $apply
                    nohup sh -c ${shellQuote(watchdog)} >/dev/null 2>&1 </dev/null &
                    echo DISPLAY_OVERRIDE_APPLIED
                """.trimIndent()
                val (code, output) = runShell(script)
                if (code != 0 || !output.contains("DISPLAY_OVERRIDE_APPLIED")) {
                    throw IllegalStateException(output.ifBlank { "O Android não confirmou a alteração." })
                }

                runOnUiThread {
                    displayChangeBusy = false
                    pendingDisplayToken = token
                    pendingDisplayKind = kind
                    pendingDisplayFirst = first
                    pendingDisplaySecond = second
                    displayConfirmationLabel = if (kind == "density") "Densidade: $first DPI" else "Resolução: ${first} × ${second}"
                    displayChangeStatus = "Configuração temporária aplicada. Confirme em até 10 segundos para mantê-la."
                    displaySeconds = 10
                    displayRollbackTimer?.cancel()
                    displayRollbackTimer = object : CountDownTimer(10_000L, 250L) {
                        override fun onTick(millisUntilFinished: Long) {
                            displaySeconds = ((millisUntilFinished + 999L) / 1000L).toInt()
                        }
                        override fun onFinish() {
                            pendingDisplayToken = null
                            pendingDisplayKind = null
                            pendingDisplayFirst = null
                            pendingDisplaySecond = null
                            displaySeconds = 0
                            displayConfirmationLabel = ""
                            displayChangeStatus = "Tempo encerrado. A configuração anterior foi restaurada automaticamente."
                        }
                    }.start()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    displayChangeBusy = false
                    displayChangeStatus = "Não foi possível alterar a tela: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }.apply { name = "Massinha-DisplayOverride"; isDaemon = true; start() }
    }

    private fun confirmDisplayChange() {
        val token = pendingDisplayToken ?: return
        Thread {
            try {
                val (code, output) = runShell("touch $token")
                if (code != 0) throw IllegalStateException(output.ifBlank { "Não foi possível registrar a confirmação." })
                runOnUiThread {
                    displayRollbackTimer?.cancel()
                    displayRollbackTimer = null
                    pendingDisplayToken = null
                    val config = getSharedPreferences("free_fire_auto_profile", MODE_PRIVATE).edit()
                    when (pendingDisplayKind) {
                        "density" -> config.putInt("display_density", pendingDisplayFirst ?: 0)
                        "size" -> config.putInt("display_width", pendingDisplayFirst ?: 0)
                            .putInt("display_height", pendingDisplaySecond ?: 0)
                    }
                    config.apply()
                    pendingDisplayKind = null
                    pendingDisplayFirst = null
                    pendingDisplaySecond = null
                    displaySeconds = 0
                    displayConfirmationLabel = ""
                    displayChangeStatus = "Alteração confirmada. Valor salvo para o perfil automático do Free Fire."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    displayChangeStatus = "Falha ao confirmar; a restauração automática continuará ativa. ${e.message ?: ""}"
                }
            }
        }.apply { name = "Massinha-DisplayConfirm"; isDaemon = true; start() }
    }

    private fun requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                val launchIntent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launchIntent)
                    shizukuStatus = "Abra o Shizuku e inicie o serviço. Depois volte ao Massinha Trick."
                } else {
                    shizukuStatus = "Aplicativo Shizuku não encontrado. Instale-o e inicie o serviço."
                }
                return
            }

            if (Shizuku.isPreV11()) {
                shizukuStatus = "Atualize o Shizuku para uma versão compatível."
                return
            }

            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshShizukuStatus()
                refreshActiveResources()
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            }
        } catch (exception: Exception) {
            shizukuStatus = "Falha ao solicitar autorização: ${exception.message ?: "erro desconhecido"}"
        }
    }


    private fun runShell(script: String): Pair<Int, String> {
        // Junta stderr ao stdout para mostrar os erros reais dos comandos Android.
        val process = Shizuku.newProcess(arrayOf("sh", "-c", "exec 2>&1\n$script"), null, null)
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        process.destroy()
        return exitCode to output
    }

    private fun saveOriginalBackup() {
        val prefs = getSharedPreferences("graphics_backup", MODE_PRIVATE)
        if (prefs.getBoolean("exists", false)) return
        val (_, pkgs) = runShell("settings get global angle_gl_driver_selection_pkgs")
        val (_, values) = runShell("settings get global angle_gl_driver_selection_values")
        val (_, lod) = runShell("getprop debug.angle.feature_overrides_enabled")
        prefs.edit()
            .putString("pkgs", pkgs.trim())
            .putString("values", values.trim())
            .putString("lod", lod.trim())
            .putBoolean("exists", true)
            .apply()
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private fun applyLod(lod: Int) {
        if (lod !in 1..4) return
        if (!hasShizukuPermission()) return

        isApplying = true
        operationStatus = "Salvando configuração original e aplicando LOD $lod…"

        Thread {
            try {
                saveOriginalBackup()
                val (_, currentPkgs) = runShell("settings get global angle_gl_driver_selection_pkgs")
                val (_, currentValues) = runShell("settings get global angle_gl_driver_selection_values")
                val packages = currentPkgs.trim().takeUnless { it == "null" }.orEmpty().split(',').filter { it.isNotBlank() }
                val values = currentValues.trim().takeUnless { it == "null" }.orEmpty().split(',').filter { it.isNotBlank() }
                val mapping = packages.mapIndexed { index, pkg -> pkg to values.getOrElse(index) { "default" } }.toMap().toMutableMap()
                mapping["com.dts.freefireth"] = "angle"
                val (exitCode, output) = runShell("""
                    echo "[1/5] Atualizando a lista de pacotes ANGLE..."
                    if settings put global angle_gl_driver_selection_pkgs ${shellQuote(mapping.keys.joinToString(","))}; then
                        echo "OK: lista de pacotes atualizada."
                    else
                        echo "FALHA na etapa 1: não foi possível atualizar a lista de pacotes ANGLE."
                        exit 1
                    fi

                    echo "[2/5] Atualizando a lista de drivers..."
                    if settings put global angle_gl_driver_selection_values ${shellQuote(mapping.values.joinToString(","))}; then
                        echo "OK: lista de drivers atualizada."
                    else
                        echo "FALHA na etapa 2: não foi possível atualizar a lista de drivers."
                        exit 1
                    fi

                    echo "[3/5] Aplicando propriedade Texture LOD..."
                    if setprop debug.angle.feature_overrides_enabled forceTextureLodOffset$lod; then
                        echo "OK: propriedade enviada."
                    else
                        echo "FALHA na etapa 3: setprop não conseguiu aplicar a propriedade LOD."
                        exit 1
                    fi

                    echo "[4/5] Conferindo pacote ANGLE..."
                    echo "VALOR LIDO - PACOTES: [$(settings get global angle_gl_driver_selection_pkgs)]"
                    case ",$(settings get global angle_gl_driver_selection_pkgs)," in
                        *",com.dts.freefireth,"*)
                            echo "OK: pacote encontrado na configuração."
                            ;;
                        *)
                            echo "FALHA na etapa 4: pacote não encontrado na lista ANGLE."
                            exit 1
                            ;;
                    esac

                    echo "[5/5] Conferindo propriedade LOD..."
                    echo "VALOR LIDO - LOD: [$(getprop debug.angle.feature_overrides_enabled)]"
                    echo "VALOR ESPERADO - LOD: [forceTextureLodOffset$lod]"
                    if [ "$(getprop debug.angle.feature_overrides_enabled)" = "forceTextureLodOffset$lod" ]; then
                        echo "OK: propriedade LOD confirmada."
                    else
                        echo "FALHA na etapa 5: propriedade LOD não corresponde ao perfil selecionado."
                        exit 1
                    fi
                    echo "OK: LOD $lod"
                """.trimIndent())

                runOnUiThread {
                    isApplying = false
                    operationStatus = if (exitCode == 0 && output.contains("OK: LOD $lod")) {
                        "LOD $lod aplicado e verificado. A configuração original foi salva para restauração."
                    } else {
                        "Falha ao aplicar LOD $lod (código $exitCode). ${output.ifBlank { "Sem detalhes do sistema." }}"
                    }
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    isApplying = false
                    operationStatus = "Erro ao aplicar LOD: ${exception.message ?: exception.javaClass.simpleName}"
                }
            }
        }.apply { name = "FFGraphics-Apply"; isDaemon = true; start() }
    }

    private fun runOptimization(title: String, script: String, onSuccess: (() -> Unit)? = null) {
        if (!hasShizukuPermission()) return
        isApplying = true
        operationStatus = "$title em execução…"
        Thread {
            try {
                val (code, output) = runShell(script)
                runOnUiThread {
                    isApplying = false
                    if (code == 0) onSuccess?.invoke()
                    operationStatus = if (code == 0) "$title concluído. ${output.ifBlank { "Comando finalizado sem saída adicional." }}"
                    else "$title falhou (código $code). ${output.ifBlank { "O Android não forneceu detalhes." }}"
                    refreshActiveResources()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isApplying = false
                    operationStatus = "$title: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }.apply { name = "FFGraphics-Optimization"; isDaemon = true; start() }
    }

    private fun applyGameMode(mode: String) {
        if (mode !in listOf("performance", "standard")) return
        runOptimization(
            if (mode == "performance") "Game Mode Performance" else "Game Mode padrão",
            "cmd game mode $mode com.dts.freefireth",
            onSuccess = {
                getSharedPreferences("optimization_backup", MODE_PRIVATE).edit()
                    .putString("game_mode", mode).apply()
            }
        )
    }

    private fun applyAnimations(enable: Boolean) {
        if (!hasShizukuPermission()) return
        isApplying = true
        operationStatus = if (enable) "Salvando animações originais e aplicando 0,5x…" else "Restaurando animações originais…"
        Thread {
            try {
                val prefs = getSharedPreferences("optimization_backup", MODE_PRIVATE)
                val keys = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
                if (!prefs.getBoolean("animations_saved", false)) {
                    val editor = prefs.edit()
                    keys.forEach { key ->
                        val (_, value) = runShell("settings get global $key")
                        editor.putString("animation_$key", value.trim())
                    }
                    editor.putBoolean("animations_saved", true).apply()
                }
                val script = buildString {
                    appendLine("set -e")
                    keys.forEach { key ->
                        val value = if (enable) "0.5" else (prefs.getString("animation_$key", "1.0") ?: "1.0")
                        if (value == "null" || value.isBlank()) appendLine("settings delete global $key")
                        else appendLine("settings put global $key ${shellQuote(value)}")
                    }
                }
                val (code, output) = runShell(script)
                runOnUiThread {
                    isApplying = false
                    operationStatus = if (code == 0) {
                        if (enable) "Animações do sistema ajustadas para 0,5x. Isso deixa a navegação do Android mais ágil."
                        else "Valores originais das animações restaurados."
                    } else "Falha nas animações (código $code). ${output.ifBlank { "Sem detalhes do sistema." }}"
                }
            } catch (e: Exception) {
                runOnUiThread { isApplying = false; operationStatus = "Erro nas animações: ${e.message}" }
            }
        }.apply { name = "FFGraphics-Animations"; isDaemon = true; start() }
    }

    private fun applyPrivateDns(host: String) {
        if (!hasShizukuPermission()) return
        val normalized = host.trim().lowercase()
        if (normalized.isBlank() || normalized.length > 253 ||
            !normalized.matches(Regex("^[a-z0-9.-]+$")) || normalized.startsWith(".") ||
            normalized.endsWith(".") || normalized.contains("..")) {
            operationStatus = "Hostname DNS inválido. Informe um domínio, não um endereço IP ou URL."
            return
        }
        val prefs = getSharedPreferences("dns_backup", MODE_PRIVATE)
        if (!prefs.getBoolean("saved", false)) {
            isApplying = true
            operationStatus = "Salvando a configuração DNS anterior…"
            Thread {
                try {
                    val (_, mode) = runShell("settings get global private_dns_mode")
                    val (_, specifier) = runShell("settings get global private_dns_specifier")
                    prefs.edit().putString("mode", mode.trim()).putString("specifier", specifier.trim()).putBoolean("saved", true).apply()
                    runOnUiThread { isApplying = false; applyDnsCommand(normalized) }
                } catch (e: Exception) {
                    runOnUiThread { isApplying = false; operationStatus = "Não foi possível salvar o DNS anterior: ${e.message}" }
                }
            }.apply { name = "Massinha-DNS-Backup"; isDaemon = true; start() }
        } else applyDnsCommand(normalized)
    }

    private fun applyDnsCommand(host: String) {
        runOptimization(
            "DNS privado ($host)",
            """
                set -e
                settings put global private_dns_mode hostname
                settings put global private_dns_specifier ${shellQuote(host)}
                MODE=${'$'}(settings get global private_dns_mode)
                HOST=${'$'}(settings get global private_dns_specifier)
                echo "Modo lido: [${'$'}MODE]"
                echo "Servidor lido: [${'$'}HOST]"
                [ "${'$'}MODE" = "hostname" ] && [ "${'$'}HOST" = ${shellQuote(host)} ]
                echo "DNS privado configurado. A conectividade depende da rede e do provedor."
            """.trimIndent()
        )
    }

    private fun restorePrivateDns() {
        if (!hasShizukuPermission()) return
        isApplying = true
        operationStatus = "Restaurando a configuração DNS anterior…"
        Thread {
            try {
                val prefs = getSharedPreferences("dns_backup", MODE_PRIVATE)
                val mode = prefs.getString("mode", "opportunistic") ?: "opportunistic"
                val specifier = prefs.getString("specifier", "null") ?: "null"
                val script = buildString {
                    appendLine("set -e")
                    if (mode == "null" || mode.isBlank()) appendLine("settings delete global private_dns_mode")
                    else appendLine("settings put global private_dns_mode ${shellQuote(mode)}")
                    if (specifier == "null" || specifier.isBlank()) appendLine("settings delete global private_dns_specifier")
                    else appendLine("settings put global private_dns_specifier ${shellQuote(specifier)}")
                    appendLine("echo \"Modo restaurado: [$(settings get global private_dns_mode)]\"")
                    appendLine("echo \"Servidor restaurado: [$(settings get global private_dns_specifier)]\"")
                }
                val (code, output) = runShell(script)
                runOnUiThread {
                    isApplying = false
                    operationStatus = if (code == 0) "Configuração DNS anterior restaurada. $output" else "Falha ao restaurar DNS (código $code). $output"
                }
            } catch (e: Exception) {
                runOnUiThread { isApplying = false; operationStatus = "Erro ao restaurar DNS: ${e.message}" }
            }
        }.apply { name = "Massinha-DNS-Restore"; isDaemon = true; start() }
    }

    private fun compileSpeedProfile() {
        runOptimization(
            "Compilação speed-profile",
            "cmd package compile -m speed-profile -f com.dts.freefireth"
        )
    }

    private fun hasShizukuPermission(): Boolean {
        return try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            ) true else {
                operationStatus = "Shizuku não está conectado ou autorizado. Verifique a permissão."
                refreshShizukuStatus()
                false
            }
        } catch (exception: Exception) {
            operationStatus = "Não foi possível validar o Shizuku: ${exception.message ?: "erro desconhecido"}"
            false
        }
    }

    private fun restoreOriginal() {
        if (!hasShizukuPermission()) return

        isApplying = true
        operationStatus = "Desativando ANGLE e removendo o ajuste LOD do Free Fire…"
        Thread {
            try {
                fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

                val (_, current) = runShell("""
                    printf 'PKGS=%s\\n' "$(settings get global angle_gl_driver_selection_pkgs)"
                    printf 'VALUES=%s\\n' "$(settings get global angle_gl_driver_selection_values)"
                """.trimIndent())
                val state = current.lines().associate {
                    val pair = it.split("=", limit = 2)
                    pair[0] to pair.getOrElse(1) { "" }
                }
                val packages = state["PKGS"].orEmpty().takeUnless { it == "null" }.orEmpty()
                val drivers = state["VALUES"].orEmpty().takeUnless { it == "null" }.orEmpty()
                val packageList = packages.split(',').filter { it.isNotBlank() }
                val driverList = drivers.split(',')
                val kept = packageList.mapIndexedNotNull { index, pkg ->
                    if (pkg == "com.dts.freefireth") null
                    else pkg to driverList.getOrElse(index) { "default" }
                }

                val script = buildString {
                    appendLine("set -e")
                    if (kept.isEmpty()) {
                        appendLine("settings delete global angle_gl_driver_selection_pkgs")
                        appendLine("settings delete global angle_gl_driver_selection_values")
                    } else {
                        appendLine("settings put global angle_gl_driver_selection_pkgs ${quote(kept.joinToString(",") { it.first })}")
                        appendLine("settings put global angle_gl_driver_selection_values ${quote(kept.joinToString(",") { it.second })}")
                    }
                    appendLine("setprop debug.angle.feature_overrides_enabled ''")
                }
                val (exitCode, output) = runShell(script)
                if (exitCode != 0) throw IllegalStateException(output.ifBlank { "O Android recusou a alteração." })

                val (_, verify) = runShell("""
                    printf 'PKGS=%s\\n' "$(settings get global angle_gl_driver_selection_pkgs)"
                    printf 'LOD=%s\\n' "$(getprop debug.angle.feature_overrides_enabled)"
                """.trimIndent())
                val check = verify.lines().associate {
                    val pair = it.split("=", limit = 2)
                    pair[0] to pair.getOrElse(1) { "" }
                }
                val finalPackages = check["PKGS"].orEmpty()
                val finalLod = check["LOD"].orEmpty()
                if (finalPackages.split(',').any { it == "com.dts.freefireth" } || finalLod.isNotEmpty()) {
                    throw IllegalStateException("A verificação indicou que ainda há uma configuração ANGLE/LOD ativa.")
                }

                runOnUiThread {
                    isApplying = false
                    operationStatus = "ANGLE removido do Free Fire e override LOD limpo. O jogo usará a seleção padrão de driver do Android."
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    isApplying = false
                    operationStatus = "Erro ao desativar ANGLE: ${exception.message ?: exception.javaClass.simpleName}"
                }
            }
        }.apply { name = "FFGraphics-RestoreDefault"; isDaemon = true; start() }
    }

}


@Composable
private fun TouchBoostScreen() {
    val context = LocalContext.current
    var autoDisplayEnabled by remember {
        mutableStateOf(context.getSharedPreferences("free_fire_auto_profile", Context.MODE_PRIVATE)
            .getBoolean("auto_display_enabled", false))
    }
    val displayPrefs = context.getSharedPreferences("free_fire_auto_profile", Context.MODE_PRIVATE)
    val savedDensity = displayPrefs.getInt("display_density", 0)
    val savedWidth = displayPrefs.getInt("display_width", 0)
    val savedHeight = displayPrefs.getInt("display_height", 0)
    OptimizationScaffold(
        "Free Fire Auto Profile",
        "Monitora quando o Free Fire fica em primeiro plano. Com Shizuku autorizado, solicita o modo Performance e restaura o modo anterior conhecido ao sair do jogo. Não altera a sensibilidade física do toque nem a sensibilidade interna da mira.",
        "O perfil automático precisa de Acesso ao uso dos aplicativos e Shizuku autorizado.",
        false
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("AJUSTE AUTOMÁTICO DE TELA", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(
                    "Aplica somente os valores de DPI e resolução que você testou e confirmou na tela Display Control. Ao sair do Free Fire, tenta restaurar exatamente os overrides anteriores.",
                    color = Muted, fontSize = 11.sp
                )
                Text(
                    "Salvo: " + (if (savedDensity > 0) "$savedDensity DPI" else "DPI não definido") +
                        " • " + (if (savedWidth > 0 && savedHeight > 0) "${savedWidth}×${savedHeight}" else "resolução não definida"),
                    color = Color.White, fontSize = 12.sp
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ativar ao entrar no Free Fire", color = Color.White, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Switch(checked = autoDisplayEnabled, onCheckedChange = {
                        autoDisplayEnabled = it
                        displayPrefs.edit().putBoolean("auto_display_enabled", it).apply()
                    })
                }
                Text(
                    if (autoDisplayEnabled) "Ativado • o serviço aplicará os valores salvos quando detectar o jogo."
                    else "Desativado • a tela não será alterada automaticamente.",
                    color = Muted, fontSize = 10.sp
                )
            }
        }
        ActionButton("1 • CONCEDER ACESSO DE USO", true, {
            try {
                context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(context, "Não foi possível abrir o Acesso de uso.", Toast.LENGTH_SHORT).show()
            }
        })
        ActionButton("2 • INICIAR PERFIL AUTOMÁTICO", true, {
            try {
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    (context as? ComponentActivity)?.requestPermissions(
                        arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7402
                    )
                    Toast.makeText(context, "Autorize as notificações e toque em iniciar novamente.", Toast.LENGTH_LONG).show()
                } else {
                    val intent = Intent(context, FreeFireProfileService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                    else context.startService(intent)
                    Toast.makeText(context, "Monitoramento iniciado. Verifique a notificação.", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(context, "Não foi possível iniciar o perfil automático.", Toast.LENGTH_SHORT).show()
            }
        })
        ActionButton("PARAR E RESTAURAR", true, {
            try {
                context.startService(Intent(context, FreeFireProfileService::class.java).setAction(FreeFireProfileService.ACTION_STOP))
            } catch (_: Exception) {
                Toast.makeText(context, "Não foi possível parar o perfil.", Toast.LENGTH_SHORT).show()
            }
        }, true)
        ActionButton("ABRIR CONFIGURAÇÕES DE TELA", true, {
            try { context.startActivity(Intent("android.settings.DISPLAY_SETTINGS")) }
            catch (_: Exception) { Toast.makeText(context, "Não foi possível abrir as configurações de tela.", Toast.LENGTH_SHORT).show() }
        }, true)
        Text("Primeiro, ative o Acesso de uso para Massinha Trick. Depois volte aqui e inicie o perfil. O Shizuku também precisa estar ativo e autorizado.", color = Muted, fontSize = 11.sp)
        Text("Por segurança, se o Android não informar claramente o modo original (ou se for um modo personalizado), o app não altera o Game Mode. A restauração automática depende de o serviço permanecer ativo; use PARAR E RESTAURAR antes de desativá-lo à força.", color = Muted, fontSize = 11.sp)
        Text("O modo Performance pode não ser suportado pelo firmware. Isso não aumenta diretamente a sensibilidade de arrasto nem substitui os ajustes de mira do Free Fire.", color = Muted, fontSize = 11.sp)
    }
}


@Composable
private fun DisplayTuningScreen(
    shizukuGranted: Boolean,
    status: String,
    busy: Boolean,
    confirmationLabel: String,
    seconds: Int,
    onApplyDensity: (Int) -> Unit,
    onApplyResolution: (Int, Int) -> Unit,
    onConfirm: () -> Unit,
    onConnectShizuku: () -> Unit
) {
    var density by remember { mutableStateOf("450") }
    var width by remember { mutableStateOf("1080") }
    var height by remember { mutableStateOf("2340") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("DISPLAY CONTROL", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
        Text("Densidade e resolução", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
        Text(
            "Ajustes temporários do Android. Cada alteração inicia uma contagem de 10 segundos; sem confirmação, o valor anterior é recuperado.",
            color = Muted, fontSize = 12.sp
        )

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("DENSIDADE DE PIXELS • DPI", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Altera a escala da interface do sistema. Não aumenta a sensibilidade física do touchscreen.", color = Muted, fontSize = 11.sp)
                OutlinedTextField(
                    value = density, onValueChange = { density = it.filter(Char::isDigit).take(3) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Densidade desejada (320–600)") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                )
                Button(
                    onClick = { density.toIntOrNull()?.let(onApplyDensity) },
                    enabled = shizukuGranted && !busy && seconds == 0 && (density.toIntOrNull() ?: 0) in 320..600,
                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent)
                ) { Text("TESTAR DENSIDADE", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("RESOLUÇÃO DA TELA • PX", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Altera a resolução lógica reportada pelo Android. Use proporções próximas à tela original.", color = Muted, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = width, onValueChange = { width = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.weight(1f), label = { Text("Largura") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = height, onValueChange = { height = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.weight(1f), label = { Text("Altura") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    )
                }
                Button(
                    onClick = {
                        val w = width.toIntOrNull()
                        val h = height.toIntOrNull()
                        if (w != null && h != null) onApplyResolution(w, h)
                    },
                    enabled = shizukuGranted && !busy && seconds == 0 &&
                        (width.toIntOrNull() ?: 0) in 720..1440 && (height.toIntOrNull() ?: 0) in 1280..3120,
                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent)
                ) { Text("TESTAR RESOLUÇÃO", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }

        if (seconds > 0) {
            AlertDialog(
                onDismissRequest = { /* A confirmação não pode ser dispensada acidentalmente. */ },
                containerColor = PanelAlt,
                title = {
                    Text("MANTER ESTA CONFIGURAÇÃO?", color = Color.White, fontWeight = FontWeight.ExtraBold)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(confirmationLabel, color = Accent, fontWeight = FontWeight.Bold)
                        Text(
                            "A tela foi alterada temporariamente. Confirme antes que o tempo termine; caso contrário, a configuração anterior será restaurada.",
                            color = Muted
                        )
                        Text("$seconds segundos", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent)
                    ) {
                        Text("MANTER", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(14.dp)) {
            Text(status, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(14.dp))
        }
        if (!shizukuGranted) {
            OutlinedButton(onClick = onConnectShizuku, modifier = Modifier.fillMaxWidth()) {
                Text("CONECTAR AO SHIZUKU")
            }
        }
        Text(
            "Limites: DPI 320–600; largura 720–1440 px; altura 1280–3120 px. Uma alteração por vez. A restauração automática é executada pelo shell do Android, mesmo se a tela do app for fechada.",
            color = Muted, fontSize = 10.sp
        )
    }
}

@Composable
private fun GraphicsControlScreen(
    shizukuStatus: String, shizukuGranted: Boolean,
    onRequestShizukuPermission: () -> Unit,
    operationStatus: String, isApplying: Boolean,
    onApplyLod: (Int) -> Unit, onRestoreOriginal: () -> Unit,
    onGameMode: (String) -> Unit, onAnimations: (Boolean) -> Unit,
    onCompileProfile: () -> Unit, onApplyDns: (String) -> Unit,
    onRestoreDns: () -> Unit,
    activeResources: List<String>,
    onRefreshResources: () -> Unit,
    onResetAll: () -> Unit,
    displayChangeStatus: String,
    displayChangeBusy: Boolean,
    displayConfirmationLabel: String,
    displaySeconds: Int,
    onApplyDensity: (Int) -> Unit,
    onApplyResolution: (Int, Int) -> Unit,
    onConfirmDisplayChange: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf("Início") }
    var selectedTool by remember { mutableStateOf<String?>(null) }
    var lastBackPressed by remember { mutableLongStateOf(0L) }
    var showResetConfirmation by remember { mutableStateOf(false) }

    LaunchedEffect(selectedTab, selectedTool, shizukuGranted, operationStatus) {
        if (selectedTab == "Início" && selectedTool == null && shizukuGranted) onRefreshResources()
    }

    BackHandler {
        when {
            selectedTool != null -> selectedTool = null
            selectedTab != "Início" -> selectedTab = "Início"
            else -> {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBackPressed < 2000L) {
                    (context as? ComponentActivity)?.finish()
                } else {
                    lastBackPressed = now
                    Toast.makeText(context, "Pressione voltar novamente para sair", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = Background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("MASSINHA", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text("TRICK", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Black, lineHeight = 18.sp)
                }
                Text(
                    if (shizukuGranted) "● SHIZUKU ATIVO" else "● SHIZUKU OFF",
                    color = if (shizukuGranted) Color(0xFF35C979) else Muted,
                    fontSize = 10.sp, fontWeight = FontWeight.Bold
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    selectedTool == "ANGLE / Texture LOD" -> AngleLodScreen(shizukuStatus, shizukuGranted, onRequestShizukuPermission, operationStatus, isApplying, onApplyLod, onRestoreOriginal)
                    selectedTool == "DNS" -> DnsScreen(operationStatus, isApplying, onApplyDns, onRestoreDns)
                    selectedTool == "Game Mode" -> GameModeScreen(operationStatus, isApplying, onGameMode)
                    selectedTool == "Speed Profile" -> SpeedProfileScreen(operationStatus, isApplying, onCompileProfile)
                    selectedTool == "Animações do sistema" -> AnimationsScreen(operationStatus, isApplying, onAnimations)
                    selectedTool == "Touch Boost" -> TouchBoostScreen()
                    selectedTool == "Densidade e resolução" -> DisplayTuningScreen(
                        shizukuGranted, displayChangeStatus, displayChangeBusy,
                        displayConfirmationLabel, displaySeconds,
                        onApplyDensity, onApplyResolution, onConfirmDisplayChange,
                        onRequestShizukuPermission
                    )
                    selectedTool == null -> when (selectedTab) {
                        "Início" -> HomeDashboard(
                            shizukuGranted, shizukuStatus, operationStatus, activeResources,
                            onRequestShizukuPermission,
                            { selectedTab = "Recursos" },
                            { selectedTool = "Game Mode" },
                            { selectedTool = "ANGLE / Texture LOD" },
                            { selectedTool = "DNS" },
                            onRefreshResources,
                            { showResetConfirmation = true },
                            isApplying
                        )
                        "Recursos" -> FeatureMenu(
                            "RECURSOS",
                            "Todas as ferramentas disponíveis no Massinha Trick.",
                            listOf(
                                "Game Mode" to "Ativar o perfil de desempenho do Android",
                                "ANGLE / Texture LOD" to "Selecionar o driver gráfico e o nível de textura",
                                "DNS" to "Configurar DNS privado e DNS personalizado",
                                "Speed Profile" to "Solicitar compilação do Free Fire baseada no perfil de uso",
                                "Animações do sistema" to "Aplicar 0,5x ou restaurar as escalas originais",
                                "Touch Boost" to "Abrir ajustes de resposta ao toque disponíveis no Android",
                                "Densidade e resolução" to "Ajustar DPI e resolução com confirmação e restauração automática em 10 segundos"
                            )
                        ) { selectedTool = it }
                        "Status" -> StatusDashboard(shizukuStatus, shizukuGranted, operationStatus, isApplying, onRequestShizukuPermission)
                        else -> ProfileDashboard()
                    }
                }
            }

            NavigationBar(containerColor = Color(0xFF171313), contentColor = Color.White, tonalElevation = 0.dp) {
                listOf("Início", "Recursos", "Status", "Perfil").forEach { tab ->
                    val glyph = when (tab) { "Início" -> "⌂"; "Recursos" -> "◈"; "Status" -> "▤"; else -> "●" }
                    NavigationBarItem(
                        selected = selectedTab == tab && selectedTool == null,
                        onClick = { selectedTab = tab; selectedTool = null },
                        icon = { Text(glyph, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
                        label = { Text(tab, fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent, selectedTextColor = Accent,
                            indicatorColor = Accent.copy(alpha = 0.13f),
                            unselectedIconColor = Muted, unselectedTextColor = Muted
                        )
                    )
                }
            }
        }
    }

    if (showResetConfirmation) {
        AlertDialog(
            onDismissRequest = { showResetConfirmation = false },
            title = { Text("Redefinir ajustes?") },
            text = { Text("O app vai restaurar os valores anteriores salvos para ANGLE/LOD, DNS e animações, e voltar o Game Mode ao padrão. O Speed Profile é uma ação pontual e não pode ser desfeita por este botão.") },
            confirmButton = { TextButton(onClick = { showResetConfirmation = false; onResetAll() }) { Text("REDEFINIR", color = Accent) } },
            dismissButton = { TextButton(onClick = { showResetConfirmation = false }) { Text("CANCELAR") } }
        )
    }
}

@Composable
private fun HomeDashboard(
    shizukuGranted: Boolean,
    shizukuStatus: String,
    operationStatus: String,
    activeResources: List<String>,
    onRequestShizukuPermission: () -> Unit,
    onOpenResources: () -> Unit,
    onOpenGameMode: () -> Unit,
    onOpenLod: () -> Unit,
    onOpenDns: () -> Unit,
    onRefresh: () -> Unit,
    onReset: () -> Unit,
    busy: Boolean
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Card(
            Modifier.fillMaxWidth().border(1.dp, Accent.copy(alpha = 0.38f), RoundedCornerShape(20.dp)),
            colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("CENTRAL DE CONTROLE", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
                Text("OTIMIZAÇÃO\nGRÁFICA", color = Color.White, fontSize = 25.sp, lineHeight = 28.sp, fontWeight = FontWeight.Black)
                Text("Controle suas configurações e ferramentas do Android em um só lugar.", color = Muted, fontSize = 13.sp)
                Button(onClick = onOpenResources, colors = ButtonDefaults.buttonColors(containerColor = Accent), shape = RoundedCornerShape(11.dp)) {
                    Text("⚙  VER TODOS OS RECURSOS", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile("◉", "GAME", "MODE", Modifier.weight(1f), onOpenGameMode)
            QuickTile("▧", "LOD", "TEXTURE", Modifier.weight(1f), onOpenLod)
            QuickTile("◎", "DNS", "REDE", Modifier.weight(1f), onOpenDns)
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CONEXÃO SHIZUKU", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(shizukuStatus, color = if (shizukuGranted) Color(0xFF35C979) else Color.White, fontSize = 12.sp)
                Text("Se o serviço estiver parado, o botão abre o Shizuku para você iniciá-lo. Depois volte e conceda a autorização.", color = Muted, fontSize = 11.sp)
                Button(
                    onClick = onRequestShizukuPermission,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    enabled = !busy
                ) {
                    Text(if (shizukuGranted) "SHIZUKU CONECTADO • VERIFICAR" else "ATIVAR / CONECTAR SHIZUKU", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("RECURSOS EM USO", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = shizukuGranted && !busy) { Text("ATUALIZAR", color = Accent, fontSize = 10.sp) }
        }
        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!shizukuGranted) {
                    Text("Conecte e autorize o Shizuku para consultar as configurações ativas do Android.", color = Muted, fontSize = 12.sp)
                } else if (activeResources.isEmpty()) {
                    Text("Nenhum dos ajustes monitorados está ativo neste momento.", color = Muted, fontSize = 12.sp)
                } else {
                    activeResources.forEach { resource ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("●", color = Color(0xFF35C979), fontSize = 11.sp)
                            Text(resource, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 9.dp))
                        }
                    }
                }
                Divider(color = Color(0xFF3A3A3A))
                Text(operationStatus, color = Muted, fontSize = 10.sp, maxLines = 3)
                OutlinedButton(
                    onClick = onReset,
                    enabled = shizukuGranted && !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)
                ) { Text(if (busy) "AGUARDE…" else "REDEFINIR AJUSTES", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun QuickTile(icon: String, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier.clickable(onClick = onClick).height(92.dp), colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxSize().padding(7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(icon, color = Accent, fontSize = 20.sp)
            Text(title, color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(subtitle, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun FeatureMenu(title: String, description: String, items: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
        Text(description, color = Muted, fontSize = 13.sp)
        items.forEach { (name, detail) ->
            Card(Modifier.fillMaxWidth().clickable { onSelect(name) }, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp)) {
                Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(Accent.copy(alpha = 0.13f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        Text("✦", color = Accent, fontSize = 20.sp)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(detail, color = Muted, fontSize = 11.sp)
                    }
                    Text("›", color = Accent, fontSize = 26.sp)
                }
            }
        }
    }
}

@Composable
private fun StatusDashboard(
    shizukuStatus: String, shizukuGranted: Boolean, operationStatus: String,
    busy: Boolean, onRequestPermission: () -> Unit
) {
    val context = LocalContext.current
    val model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { "Dispositivo Android" }
    val androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "Não identificada"
    val ramGb = remember(context) {
        runCatching {
            val manager = context.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(memory)
            "%.1f GB".format(memory.totalMem / 1024.0 / 1024.0 / 1024.0)
        }.getOrDefault("Indisponível")
    }
    val freeFireInstalled = remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo("com.dts.freefireth", 0)
            true
        }.getOrDefault(false)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("STATUS E COMPATIBILIDADE", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Black)

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DISPOSITIVO RECONHECIDO", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(model, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(androidVersion, color = Muted, fontSize = 12.sp)
                Text("Arquitetura: $abi", color = Muted, fontSize = 12.sp)
                Text("Memória RAM: $ramGb", color = Muted, fontSize = 12.sp)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("VERIFICAÇÃO DE COMPATIBILIDADE", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                CompatibilityRow(
                    "Android / controles ANGLE",
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Versão-base adequada; suporte efetivo depende do firmware e do driver gráfico." else "Android anterior ao 10; controles ANGLE podem não estar disponíveis.",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                )
                CompatibilityRow(
                    "DNS privado",
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) "Android oferece suporte ao DNS privado." else "DNS privado não está disponível nesta versão do Android.",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                )
                CompatibilityRow(
                    "Free Fire",
                    if (freeFireInstalled) "Pacote com.dts.freefireth encontrado." else "Free Fire não foi encontrado neste dispositivo.",
                    freeFireInstalled
                )
                CompatibilityRow(
                    "Shizuku",
                    if (shizukuGranted) "Serviço conectado e autorização concedida." else shizukuStatus,
                    shizukuGranted
                )
                Text("A verificação identifica o aparelho e checa requisitos do sistema. Ela não garante o desempenho nem a compatibilidade de cada opção com o driver do fabricante.", color = Muted, fontSize = 10.sp)
                Button(
                    onClick = onRequestPermission,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent)
                ) {
                    Text(if (shizukuGranted) "VERIFICAR SHIZUKU" else "ATIVAR / AUTORIZAR SHIZUKU", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ÚLTIMA OPERAÇÃO", color = Accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(operationStatus, color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CompatibilityRow(title: String, detail: String, compatible: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("●", color = if (compatible) Color(0xFF35C979) else Color(0xFFFFC857), fontSize = 10.sp)
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
        }
        Text(detail, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(start = 18.dp))
    }
}

@Composable
private fun ProfileDashboard() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("PERFIL", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MASSINHA TRICK", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("Painel de ferramentas para configurações do Android e otimizações gráficas.", color = Color.White, fontSize = 13.sp)
                Divider(color = Color(0xFF393939))
                Text("Versão 1.0", color = Muted, fontSize = 12.sp)
                Text("Integração: Shizuku", color = Muted, fontSize = 12.sp)
                Text("Desenvolvido por Jean", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun OptimizationScaffold(title: String, description: String, status: String, busy: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(title.uppercase(), color = Accent, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text(description, color = Muted, fontSize = 13.sp)
                content()
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(if (busy) "EXECUTANDO" else "STATUS", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(status, color = Color.White, fontSize = 12.sp)
            }
        }
        Text("Os comandos são executados pelo Shizuku. Confira o resultado antes de abrir o jogo.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun ActionButton(text: String, enabled: Boolean, onClick: () -> Unit, secondary: Boolean = false) {
    if (secondary) {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(text) }
    } else {
        Button(
            onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF07130D))
        ) { Text(text, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun GameModeScreen(status: String, busy: Boolean, onApply: (String) -> Unit) {
    OptimizationScaffold(
        "Game Mode", "Solicita ao Android o modo de desempenho para o Free Fire. O fabricante pode ignorar ou não oferecer suporte a esse modo.",
        status, busy
    ) {
        ActionButton("ATIVAR PERFORMANCE", !busy, { onApply("performance") })
        ActionButton("VOLTAR AO PADRÃO", !busy, { onApply("standard") }, true)
    }
}

@Composable
private fun SpeedProfileScreen(status: String, busy: Boolean, onCompile: () -> Unit) {
    OptimizationScaffold(
        "Speed Profile", "Solicita ao Android uma compilação baseada no perfil de uso do Free Fire. Pode otimizar a execução de código, mas o resultado varia e não há reversão exata para o estado anterior.",
        status, busy
    ) {
        ActionButton("COMPILAR FREE FIRE", !busy, onCompile)
    }
}

@Composable
private fun DnsScreen(status: String, busy: Boolean, onApply: (String) -> Unit, onRestore: () -> Unit) {
    var customHost by remember { mutableStateOf("") }
    OptimizationScaffold(
        "DNS privado",
        "Configure DNS sobre TLS no Android. Pode melhorar a resolução de domínios e privacidade, mas não garante redução de ping ou aumento de FPS. Requer Shizuku autorizado.",
        status, busy
    ) {
        Text("PROVEDORES", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        ActionButton("CLOUDFLARE • one.one.one.one", !busy, { onApply("one.one.one.one") })
        ActionButton("GOOGLE • dns.google", !busy, { onApply("dns.google") })
        ActionButton("QUAD9 • dns.quad9.net", !busy, { onApply("dns.quad9.net") })
        Divider(color = Color(0xFF343434))
        Text("DNS PERSONALIZADO", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        OutlinedTextField(
            value = customHost,
            onValueChange = { customHost = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Hostname do provedor") },
            placeholder = { Text("Ex.: dns.exemplo.com") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent, focusedLabelColor = Accent, cursorColor = Accent,
                focusedTextColor = Color.White, unfocusedTextColor = Color.White
            )
        )
        ActionButton("APLICAR DNS PERSONALIZADO", !busy && customHost.isNotBlank(), { onApply(customHost) })
        ActionButton("RESTAURAR DNS ANTERIOR", !busy, onRestore, true)
        Text("A configuração é global e pode afetar Wi‑Fi e dados móveis. Se houver falha de conexão, restaure o DNS anterior.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun AnimationsScreen(status: String, busy: Boolean, onApply: (Boolean) -> Unit) {
    OptimizationScaffold(
        "Animações do sistema", "Ajusta as três escalas globais de animação para 0,5x. Isso afeta a interface do Android, não o renderizador do Free Fire. Os valores anteriores são salvos para restauração.",
        status, busy
    ) {
        ActionButton("APLICAR 0,5X", !busy, { onApply(true) })
        ActionButton("RESTAURAR VALORES ORIGINAIS", !busy, { onApply(false) }, true)
    }
}

@Composable
private fun AngleLodScreen(
    shizukuStatus: String,
    shizukuGranted: Boolean,
    onRequestShizukuPermission: () -> Unit,
    operationStatus: String,
    isApplying: Boolean,
    onApplyLod: (Int) -> Unit,
    onRestoreOriginal: () -> Unit,
) {
    var selectedLod by remember { mutableIntStateOf(3) }
    var showInfo by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "MASSINHA",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        "TRICK",
                        color = Accent,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        "Painel de configurações",
                        color = Muted,
                        fontSize = 13.sp
                    )
                }

                Box(
                    Modifier
                        .size(54.dp)
                        .background(PanelAlt, RoundedCornerShape(16.dp))
                        .border(1.dp, Accent, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "FF",
                        color = Accent,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        "JOGO",
                        color = Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Free Fire",
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "com.dts.freefireth",
                        color = Muted,
                        fontSize = 12.sp
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "TEXTURE LOD",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Escolha um perfil para selecionar.",
                        color = Muted,
                        fontSize = 12.sp
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        (1..4).forEach { lod ->
                            val selected = selectedLod == lod

                            Column(
                                Modifier
                                    .weight(1f)
                                    .border(
                                        1.dp,
                                        if (selected) Accent else Color(0xFF343D4D),
                                        RoundedCornerShape(13.dp)
                                    )
                                    .background(
                                        if (selected) Accent.copy(alpha = 0.12f)
                                        else PanelAlt,
                                        RoundedCornerShape(13.dp)
                                    )
                                    .clickable { selectedLod = lod }
                                    .padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "LOD $lod",
                                    color = if (selected) Accent else Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    if (selected) "Selecionado" else "Perfil",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }

                    Text(
                        "Selecionado: LOD $selectedLod",
                        color = Accent,
                        fontSize = 12.sp
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        "PERMISSÕES",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Shizuku: $shizukuStatus",
                        color = if (shizukuGranted) Accent else Color(0xFFFFC857),
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = onRequestShizukuPermission,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (shizukuGranted) PanelAlt else Accent,
                            contentColor = if (shizukuGranted) Color.White else Color(0xFF07130D)
                        )
                    ) {
                        Text(
                            if (shizukuGranted) "VERIFICAR CONEXÃO" else "CONECTAR AO SHIZUKU",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = { showInfo = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Como funciona a autorização")
                    }
                }
            }

            Button(
                onClick = { onApplyLod(selectedLod) },
                enabled = shizukuGranted && !isApplying,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color(0xFF07130D)
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    if (isApplying) "APLICANDO…" else "APLICAR CONFIGURAÇÃO",
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = onRestoreOriginal,
                enabled = shizukuGranted && !isApplying,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text("DESATIVAR ANGLE — GRÁFICOS PADRÃO")
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = PanelAlt),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    operationStatus,
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "Massinha Trick • Integração Shizuku",
                    color = Color(0xFF697588),
                    fontSize = 10.sp
                )
                Text(
                    "Criador: Jean",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Instagram: @jeamcarlus",
                    color = Accent,
                    fontSize = 12.sp
                )
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("Autorização Shizuku") },
            text = {
                Text(
                    "Com Shizuku autorizado, o app configura o driver ANGLE para o pacote do Free Fire e aplica o perfil Texture LOD selecionado. " +
                    "O app salva os valores anteriores antes da primeira alteração. Restaurar recupera esses valores, em vez de aplicar um LOD fixo."
                )
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text("Entendi")
                }
            }
        )
    }
}
