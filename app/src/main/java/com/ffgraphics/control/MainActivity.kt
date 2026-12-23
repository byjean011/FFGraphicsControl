package com.ffgraphics.control

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import kotlinx.coroutines.launch
import com.ffgraphics.control.ui.theme.FFGraphicsControlTheme
import rikka.shizuku.Shizuku

private const val SHIZUKU_PERMISSION_REQUEST = 1001

private val Background = Color(0xFF0D1017)
private val Panel = Color(0xFF171C26)
private val PanelAlt = Color(0xFF202736)
private val Accent = Color(0xFF39D98A)
private val Muted = Color(0xFF9AA6B8)

class MainActivity : ComponentActivity() {

    private var shizukuStatus by mutableStateOf("Verificando serviço Shizuku…")
    private var shizukuGranted by mutableStateOf(false)
    private var operationStatus by mutableStateOf("Nenhuma configuração foi aplicada.")
    private var isApplying by mutableStateOf(false)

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
                    onFpsControl = { enabled -> applyFpsControl(enabled) },
                    onAnimations = { enabled -> applyAnimations(enabled) },
                    onCompileProfile = { compileSpeedProfile() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuStatus()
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
    }

    private fun applyFpsControl(enable: Boolean) {
        if (!hasShizukuPermission()) return
        isApplying = true
        operationStatus = "Configurando intervenção de FPS…"
        Thread {
            try {
                val prefs = getSharedPreferences("optimization_backup", MODE_PRIVATE)
                if (!prefs.getBoolean("fps_saved", false)) {
                    val (_, current) = runShell("device_config get game_overlay com.dts.freefireth")
                    prefs.edit().putString("fps_original", current.trim()).putBoolean("fps_saved", true).apply()
                }
                val script = if (enable) {
                    "device_config put game_overlay com.dts.freefireth 'mode=2,fps=60'"
                } else {
                    val original = prefs.getString("fps_original", "null") ?: "null"
                    if (original.isBlank() || original == "null") {
                        "device_config delete game_overlay com.dts.freefireth"
                    } else {
                        "device_config put game_overlay com.dts.freefireth ${shellQuote(original)}"
                    }
                }
                val (code, output) = runShell(script)
                val (_, current) = runShell("device_config get game_overlay com.dts.freefireth")
                runOnUiThread {
                    isApplying = false
                    operationStatus = if (code == 0) {
                        if (enable) "Intervenção solicitada: alvo de 60 FPS. Valor atual: $current. O suporte depende do Android/OEM."
                        else "Configuração anterior de FPS restaurada. Valor atual: $current."
                    } else "Falha no controle de FPS (código $code). ${output.ifBlank { "Sem detalhes do sistema." }}"
                }
            } catch (e: Exception) {
                runOnUiThread { isApplying = false; operationStatus = "Erro no controle de FPS: ${e.message}" }
            }
        }.apply { name = "FFGraphics-FPS"; isDaemon = true; start() }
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
                        if (enable) "Animações ajustadas para 0,5x. Isso deixa a interface mais ágil, mas não aumenta diretamente o FPS do jogo."
                        else "Valores originais das animações restaurados."
                    } else "Falha nas animações (código $code). ${output.ifBlank { "Sem detalhes do sistema." }}"
                }
            } catch (e: Exception) {
                runOnUiThread { isApplying = false; operationStatus = "Erro nas animações: ${e.message}" }
            }
        }.apply { name = "FFGraphics-Animations"; isDaemon = true; start() }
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
    shizukuStatus: String,
    shizukuGranted: Boolean,
    onRequestShizukuPermission: () -> Unit,
    operationStatus: String,
    isApplying: Boolean,
    onApplyLod: (Int) -> Unit,
    onRestoreOriginal: () -> Unit,
    onGameMode: (String) -> Unit,
    onFpsControl: (Boolean) -> Unit,
    onAnimations: (Boolean) -> Unit,
    onCompileProfile: () -> Unit,
) {
    val destinations = listOf(
        "Início",
        "ANGLE / Texture LOD",
        "Game Mode",
        "FPS Control",
        "Speed Profile",
        "Animações do sistema"
    )
    var selectedPage by remember { mutableStateOf("Início") }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Panel,
                drawerContentColor = Color.White
            ) {
                Text(
                    "FF GRAPHICS CONTROL",
                    color = Accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 6.dp)
                )
                Text(
                    "Menu de otimizações",
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 20.dp, bottom = 18.dp)
                )
                destinations.forEach { destination ->
                    NavigationDrawerItem(
                        label = { Text(destination, fontWeight = if (selectedPage == destination) FontWeight.Bold else FontWeight.Normal) },
                        selected = selectedPage == destination,
                        onClick = {
                            selectedPage = destination
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = Accent.copy(alpha = 0.16f),
                            selectedTextColor = Accent,
                            unselectedTextColor = Color.White
                        )
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "As opções experimentais só serão ativadas após validação no aparelho.",
                    color = Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { scope.launch { drawerState.open() } }) {
                        Text("☰  MENU", color = Accent, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        selectedPage,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                when (selectedPage) {
                    "Início" -> HomeDashboard(
                        onOpenMenu = { scope.launch { drawerState.open() } },
                        onOpenGraphics = { selectedPage = "ANGLE / Texture LOD" }
                    )
                    "ANGLE / Texture LOD" -> AngleLodScreen(
                        shizukuStatus, shizukuGranted, onRequestShizukuPermission,
                        operationStatus, isApplying, onApplyLod, onRestoreOriginal
                    )
                    "Game Mode" -> GameModeScreen(operationStatus, isApplying, onGameMode)
                    "FPS Control" -> FpsControlScreen(operationStatus, isApplying, onFpsControl)
                    "Speed Profile" -> SpeedProfileScreen(operationStatus, isApplying, onCompileProfile)
                    "Animações do sistema" -> AnimationsScreen(operationStatus, isApplying, onAnimations)
                    else -> PlannedOptimizationPage(title = selectedPage)
                }
            }
        }
    }
}

@Composable
private fun HomeDashboard(
    onOpenMenu: () -> Unit,
    onOpenGraphics: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("FF GRAPHICS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("CONTROL", color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Black)
                Text(
                    "Controle suas configurações gráficas e ferramentas de otimização do Android em um só lugar.",
                    color = Color.White, fontSize = 14.sp
                )
                Text(
                    "Projeto independente • Android • Integração Shizuku",
                    color = Muted, fontSize = 11.sp
                )
            }
        }
        Text("SOBRE O PROJETO", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(
            "O FF Graphics Control reúne ajustes destinados ao Free Fire, com foco em controle gráfico, testes de compatibilidade e configurações reversíveis. O aplicativo não promete FPS extra: os resultados dependem do aparelho, da versão do Android e do próprio jogo.",
            color = Muted, fontSize = 13.sp
        )
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("OTIMIZAÇÃO DISPONÍVEL", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("ANGLE • Texture LOD", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Seleção do driver ANGLE e perfis LOD, com opção para voltar à seleção padrão do Android.", color = Muted, fontSize = 12.sp)
                Button(
                    onClick = onOpenGraphics,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF07130D))
                ) { Text("ABRIR CONFIGURAÇÕES", fontWeight = FontWeight.Bold) }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = PanelAlt), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("COMO NAVEGAR", color = Color.White, fontWeight = FontWeight.Bold)
                Text("Use o botão MENU no topo para abrir o painel lateral e acessar cada seção. As funções ainda em avaliação aparecem identificadas como planejadas.", color = Muted, fontSize = 12.sp)
            }
        }
        Text("FF Graphics Control • Criado por Jean", color = Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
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
private fun FpsControlScreen(status: String, busy: Boolean, onApply: (Boolean) -> Unit) {
    OptimizationScaffold(
        "FPS Control", "Solicita uma intervenção experimental com alvo de 60 FPS pelo Game Mode do Android. Não desbloqueia FPS e pode não ser suportada pelo fabricante.",
        status, busy
    ) {
        ActionButton("SOLICITAR ALVO DE 60 FPS", !busy, { onApply(true) })
        ActionButton("RESTAURAR CONFIGURAÇÃO ANTERIOR", !busy, { onApply(false) }, true)
    }
}

@Composable
private fun SpeedProfileScreen(status: String, busy: Boolean, onCompile: () -> Unit) {
    OptimizationScaffold(
        "Speed Profile", "Solicita ao gerenciador de pacotes uma compilação baseada no perfil de uso. Pode melhorar a execução de código, mas não garante aumento de FPS. A compilação não tem reversão exata para o estado anterior.",
        status, busy
    ) {
        ActionButton("COMPILAR FREE FIRE", !busy, onCompile)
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
                        "FF GRAPHICS",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        "CONTROL",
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
                    "FF Graphics Control • Integração Shizuku",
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
