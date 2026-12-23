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
                    onApplyLod = { lod -> applyLod(lod) }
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

    private fun applyLod(lod: Int) {
        if (lod !in 2..4) return

        try {
            if (!Shizuku.pingBinder() ||
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                operationStatus = "Shizuku não está conectado ou autorizado. Verifique a permissão."
                refreshShizukuStatus()
                return
            }
        } catch (exception: Exception) {
            operationStatus = "Não foi possível validar o Shizuku: ${exception.message ?: "erro desconhecido"}"
            return
        }

        isApplying = true
        operationStatus = "Aplicando LOD $lod ao Free Fire…"

        Thread {
            var process: Process? = null
            try {
                val script = """
                    set -e
                    settings put global angle_gl_driver_selection_pkgs com.dts.freefireth
                    settings put global angle_gl_driver_selection_values angle
                    setprop debug.angle.feature_overrides_enabled forceTextureLodOffset$lod
                    test "$(settings get global angle_gl_driver_selection_pkgs)" = "com.dts.freefireth"
                    test "$(settings get global angle_gl_driver_selection_values)" = "angle"
                    test "$(getprop debug.angle.feature_overrides_enabled)" = "forceTextureLodOffset$lod"
                    echo "OK: LOD $lod"
                """.trimIndent()

                process = Shizuku.newProcess(arrayOf("sh", "-c", script), null, null)
                val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
                val exitCode = process.waitFor()

                runOnUiThread {
                    isApplying = false
                    operationStatus = if (exitCode == 0 && output.contains("OK: LOD $lod")) {
                        "LOD $lod aplicado e verificado para com.dts.freefireth. Feche e abra o Free Fire para testar."
                    } else {
                        "Falha ao aplicar LOD $lod (código $exitCode). ${output.ifBlank { "Sem detalhes retornados pelo sistema." }}"
                    }
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    isApplying = false
                    operationStatus = "Erro ao executar pelo Shizuku: ${exception.message ?: exception.javaClass.simpleName}"
                }
            } finally {
                try {
                    process?.destroy()
                } catch (_: Exception) {
                }
            }
        }.apply {
            name = "FFGraphics-Shizuku"
            isDaemon = true
            start()
        }
    }
}

@Composable
private fun GraphicsControlScreen(
    shizukuStatus: String,
    shizukuGranted: Boolean,
    onRequestShizukuPermission: () -> Unit,
    operationStatus: String,
    isApplying: Boolean,
    onApplyLod: (Int) -> Unit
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
                        (2..4).forEach { lod ->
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
                onClick = {
                    selectedLod = 3
                    onApplyLod(3)
                },
                enabled = shizukuGranted && !isApplying,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text("RESTAURAR PADRÃO (LOD 3)")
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

            Text(
                "FF Graphics Control • Integração Shizuku",
                color = Color(0xFF697588),
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("Autorização Shizuku") },
            text = {
                Text(
                    "Com Shizuku autorizado, o app configura o driver ANGLE para o pacote do Free Fire e aplica o perfil Texture LOD selecionado. " +
                    "Depois de aplicar, feche e abra o jogo para testar. O perfil padrão do botão de restauração é LOD 3."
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
