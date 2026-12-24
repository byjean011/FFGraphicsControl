package com.ffgraphics.control

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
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

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST) {
                refreshShizukuStatus()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    shizukuStatus = "Autorização concedida. Shizuku conectado."
                } else {
                    shizukuStatus = "Autorização negada. Você pode tentar novamente."
                }
            }
        }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshShizukuStatus() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shizukuGranted = false
        shizukuStatus = "Conexão Shizuku perdida. Verifique se o serviço está ativo."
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
                )
            }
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
                val (_, output) = runShell("""
                    printf 'PKGS=%s\\n' "$(settings get global angle_gl_driver_selection_pkgs)"
                    printf 'LOD=%s\\n' "$(getprop debug.angle.feature_overrides_enabled)"
                    printf 'DNSMODE=%s\\n' "$(settings get global private_dns_mode)"
                    printf 'DNSHOST=%s\\n' "$(settings get global private_dns_specifier)"
                    printf 'WINDOW=%s\\n' "$(settings get global window_animation_scale)"
                    printf 'TRANSITION=%s\\n' "$(settings get global transition_animation_scale)"
                    printf 'ANIMATOR=%s\\n' "$(settings get global animator_duration_scale)"
                """.trimIndent())
                val values = output.lines().mapNotNull {
                    val p = it.split("=", limit = 2)
                    if (p.size == 2) p[0] to p[1] else null
                }.toMap()
                val active = mutableListOf<String>()
                val packages = values["PKGS"].orEmpty().split(',')
                val lod = values["LOD"].orEmpty()
                if ("com.dts.freefireth" in packages) active += "ANGLE • Driver do Free Fire"
                if (lod.startsWith("forceTextureLodOffset")) active += "Texture LOD • $lod"
                if (values["DNSMODE"] == "hostname" && values["DNSHOST"].orEmpty().isNotBlank() && values["DNSHOST"] != "null") {
                    active += "DNS privado • ${values["DNSHOST"]}"
                }
                val scales = listOf("WINDOW", "TRANSITION", "ANIMATOR").map { values[it] }
                if (scales.any { it != null && it != "null" && it != "1" && it != "1.0" }) {
                    active += "Animações do sistema • escalas personalizadas"
                }
                val gameMode = getSharedPreferences("optimization_backup", MODE_PRIVATE).getString("game_mode", "standard")
                if (gameMode == "performance") active += "Game Mode • Performance"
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
                    } else {
                        appendLine("settings delete global angle_gl_driver_selection_pkgs")
                        appendLine("settings delete global angle_gl_driver_selection_values")
                        appendLine("setprop debug.angle.feature_overrides_enabled ''")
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
                    appendLine("cmd game mode standard com.dts.freefireth || true")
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

    private fun requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                refreshShizukuStatus()
                return
            }

            if (Shizuku.isPreV11()) {
                shizukuStatus = "Atualize o Shizuku para uma versão compatível."
                return
            }

            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshShizukuStatus()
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

    private fun runOptimization(title: String, script: String) {
        if (!hasShizukuPermission()) return
        isApplying = true
        operationStatus = "$title em execução…"
        Thread {
            try {
                val (code, output) = runShell(script)
                runOnUiThread {
                    isApplying = false
                    operationStatus = if (code == 0) "$title concluído. ${output.ifBlank { "Comando finalizado sem saída adicional." }}"
                    else "$title falhou (código $code). ${output.ifBlank { "O Android não forneceu detalhes." }}"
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
            "cmd game mode $mode com.dts.freefireth"
        )
        getSharedPreferences("optimization_backup", MODE_PRIVATE).edit()
            .putString("game_mode", mode).apply()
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
    onResetAll: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf("Início") }
    var selectedTool by remember { mutableStateOf<String?>(null) }
    var lastBackPressed by remember { mutableLongStateOf(0L) }
    var showResetConfirmation by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTab, selectedTool) {
        if (selectedTab == "Início" && selectedTool == null) onRefreshResources()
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
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("MASSINHA", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text("TRICK", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Black, lineHeight = 18.sp)
                }
                Text(if (shizukuGranted) "● CONECTADO" else "● SHIZUKU", color = if (shizukuGranted) Color(0xFF35C979) else Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    selectedTool == "ANGLE / Texture LOD" -> AngleLodScreen(shizukuStatus, shizukuGranted, onRequestShizukuPermission, operationStatus, isApplying, onApplyLod, onRestoreOriginal)
                    selectedTool == "DNS" -> DnsScreen(operationStatus, isApplying, onApplyDns, onRestoreDns)
                    selectedTool == "Game Mode" -> GameModeScreen(operationStatus, isApplying, onGameMode)
                    selectedTool == "Speed Profile" -> SpeedProfileScreen(operationStatus, isApplying, onCompileProfile)
                    selectedTool == "Animações do sistema" -> AnimationsScreen(operationStatus, isApplying, onAnimations)
                    selectedTool == null -> when (selectedTab) {
                        "Início" -> HomeDashboard(shizukuGranted, operationStatus, activeResources, { selectedTab = "Recursos" }, { selectedTab = "Otimizar" }, onRefreshResources, { showResetConfirmation = true }, isApplying)
                        "Recursos" -> FeatureMenu("RECURSOS", "Ajustes gráficos e de rede.", listOf(
                            "ANGLE / Texture LOD" to "Driver gráfico e perfis de textura",
                            "DNS" to "DNS privado e resolução de domínios"
                        )) { selectedTool = it }
                        "Otimizar" -> FeatureMenu("OTIMIZAR", "Ferramentas de otimização do sistema.", listOf(
                            "Game Mode" to "Perfil de desempenho do Android",
                            "Speed Profile" to "Compilação baseada no uso",
                            "Animações do sistema" to "Ajuste das animações da interface"
                        )) { selectedTool = it }
                        "Status" -> StatusDashboard(shizukuStatus, shizukuGranted, operationStatus, isApplying, onRequestShizukuPermission)
                        else -> ProfileDashboard()
                    }
                }
            }
            NavigationBar(containerColor = Color(0xFF171313), contentColor = Color.White, tonalElevation = 0.dp) {
                listOf("Início", "Recursos", "Otimizar", "Status", "Perfil").forEach { tab ->
                    val glyph = when (tab) { "Início" -> "⌂"; "Recursos" -> "◈"; "Otimizar" -> "➤"; "Status" -> "▤"; else -> "●" }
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
            text = { Text("O app vai restaurar os valores salvos antes das alterações de ANGLE/LOD, DNS e animações, e voltar o Game Mode ao padrão. O Speed Profile é uma ação pontual e não pode ser desfeita por este botão.") },
            confirmButton = { TextButton(onClick = { showResetConfirmation = false; onResetAll() }) { Text("REDEFINIR", color = Accent) } },
            dismissButton = { TextButton(onClick = { showResetConfirmation = false }) { Text("CANCELAR") } }
        )
    }
}

@Composable
private fun HomeDashboard(
    shizukuGranted: Boolean,
    operationStatus: String,
    activeResources: List<String>,
    onOpenResources: () -> Unit,
    onOpenOptimize: () -> Unit,
    onRefresh: () -> Unit,
    onReset: () -> Unit,
    busy: Boolean
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            Modifier.fillMaxWidth().border(1.dp, Accent.copy(alpha = 0.38f), RoundedCornerShape(20.dp)),
            colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("CENTRAL DE CONTROLE", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
                Text("OTIMIZAÇÃO\nGRÁFICA", color = Color.White, fontSize = 25.sp, lineHeight = 28.sp, fontWeight = FontWeight.Black)
                Text("Controle suas configurações e ferramentas de otimização.", color = Muted, fontSize = 13.sp)
                Button(onClick = onOpenResources, colors = ButtonDefaults.buttonColors(containerColor = Accent), shape = RoundedCornerShape(11.dp)) {
                    Text("⚙  ABRIR RECURSOS", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile("◉", "ANGLE", "Driver", Modifier.weight(1f), onOpenResources)
            QuickTile("▧", "LOD", "Texturas", Modifier.weight(1f), onOpenResources)
            QuickTile("◎", "DNS", "Rede", Modifier.weight(1f), onOpenResources)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("RECURSOS EM USO", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = !busy) { Text("ATUALIZAR", color = Accent, fontSize = 10.sp) }
        }
        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (activeResources.isEmpty()) {
                    Text(
                        if (shizukuGranted) "Nenhum ajuste do Massinha Trick detectado como ativo." else "Conecte e autorize o Shizuku para consultar os ajustes ativos.",
                        color = Muted, fontSize = 12.sp
                    )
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
                    enabled = activeResources.isNotEmpty() && shizukuGranted && !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)
                ) { Text(if (busy) "AGUARDE…" else "REDEFINIR AJUSTES", fontWeight = FontWeight.Bold) }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("FERRAMENTAS DO SISTEMA", color = Accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Gerencie os perfis e ajustes disponíveis no Android.", color = Color.White, fontSize = 13.sp)
                Button(onClick = onOpenOptimize, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent)) {
                    Text("GERENCIAR FERRAMENTAS", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text("MASSINHA TRICK • ANDROID", color = Muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("STATUS DO SISTEMA", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SHIZUKU", color = Accent, fontWeight = FontWeight.Bold)
                Text(shizukuStatus, color = Color.White, fontSize = 13.sp)
                ActionButton(if (shizukuGranted) "ATUALIZAR STATUS" else "AUTORIZAR SHIZUKU", !busy, onRequestPermission)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ÚLTIMA OPERAÇÃO", color = Accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(operationStatus, color = Color.White, fontSize = 12.sp)
            }
        }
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
