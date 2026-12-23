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
    private var compatibilityStatus by mutableStateOf("Aguardando verificação de compatibilidade…")

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST) {
                refreshShizukuStatus()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    shizukuStatus = "Autorização concedida. Shizuku conectado."
                } else {
                    shizukuStatus = "Autorização negada. Você pode tentar novamente."
                }
                refreshCompatibilityStatus()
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
        refreshCompatibilityStatus()

        setContent {
            FFGraphicsControlTheme {
                GraphicsControlScreen(
                    shizukuStatus = shizukuStatus,
                    shizukuGranted = shizukuGranted,
                    compatibilityStatus = compatibilityStatus,
                    onRequestShizukuPermission = { requestShizukuPermission() },
                    operationStatus = operationStatus,
                    isApplying = isApplying,
                    onApplyLod = { lod -> applyLod(lod) },
                    onRestoreOriginal = { restoreOriginal() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuStatus()
        refreshCompatibilityStatus()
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


    private fun refreshCompatibilityStatus() {
        if (!shizukuGranted) {
            compatibilityStatus = "Conecte e autorize o Shizuku para consultar a ROM."
            return
        }

        Thread {
            try {
                val (_, output) = runShell("getprop ro.gfx.angle.supported")
                val value = output.trim().lowercase()
                val status = when (value) {
                    "true" -> "ANGLE presente na ROM. O efeito do LOD no Free Fire ainda precisa ser testado."
                    "false" -> "A ROM informa que não inclui suporte ao ANGLE. Os perfis podem não funcionar."
                    else -> "A ROM não informa suporte ao ANGLE. Compatibilidade não confirmada."
                }
                runOnUiThread { compatibilityStatus = status }
            } catch (exception: Exception) {
                runOnUiThread {
                    compatibilityStatus = "Não foi possível consultar o suporte ao ANGLE: ${exception.message ?: "erro desconhecido"}"
                }
            }
        }.apply { name = "FFGraphics-Compatibility"; isDaemon = true; start() }
    }

    private fun runShell(script: String): Pair<Int, String> {
        val process = Shizuku.newProcess(arrayOf("sh", "-c", script), null, null)
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        process.destroy()
        return exitCode to output
    }

    private fun applyLod(lod: Int) {
        if (lod !in 2..4) return
        if (!hasShizukuPermission()) return

        isApplying = true
        operationStatus = "Salvando configuração original e aplicando LOD $lod…"

        Thread {
            try {
                val (exitCode, output) = runShell("""
                    set -e
                    settings put global angle_gl_driver_selection_pkgs com.dts.freefireth
                    settings put global angle_gl_driver_selection_values angle
                    setprop debug.angle.feature_overrides_enabled forceTextureLodOffset$lod
                    test "$(settings get global angle_gl_driver_selection_pkgs)" = "com.dts.freefireth"
                    test "$(settings get global angle_gl_driver_selection_values)" = "angle"
                    test "$(getprop debug.angle.feature_overrides_enabled)" = "forceTextureLodOffset$lod"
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
                val script = """
                    set -e

                    # Remove somente o pacote do Free Fire das listas de seleção ANGLE,
                    # preservando configurações de outros aplicativos.
                    PKGS="$(settings get global angle_gl_driver_selection_pkgs)"
                    VALUES="$(settings get global angle_gl_driver_selection_values)"

                    if [ "$PKGS" != "null" ] && [ -n "$PKGS" ]; then
                        NEW_PKGS=""
                        NEW_VALUES=""
                        OLD_IFS="$IFS"
                        IFS=','
                        set -- $PKGS
                        PKG_LIST="$*"
                        IFS="$OLD_IFS"

                        # Percorre os pacotes e mantém o valor de driver correspondente.
                        OLD_PKGS="$PKGS"
                        OLD_VALUES="$VALUES"
                        while [ -n "$OLD_PKGS" ]; do
                            PKG="${OLD_PKGS%%,*}"
                            if [ "$OLD_PKGS" = "$PKG" ]; then OLD_PKGS=""; else OLD_PKGS="${OLD_PKGS#*,}"; fi

                            VALUE=""
                            if [ "$OLD_VALUES" != "null" ] && [ -n "$OLD_VALUES" ]; then
                                VALUE="${OLD_VALUES%%,*}"
                                if [ "$OLD_VALUES" = "$VALUE" ]; then OLD_VALUES=""; else OLD_VALUES="${OLD_VALUES#*,}"; fi
                            fi

                            if [ "$PKG" != "com.dts.freefireth" ]; then
                                if [ -n "$NEW_PKGS" ]; then NEW_PKGS="$NEW_PKGS,$PKG"; NEW_VALUES="$NEW_VALUES,$VALUE";
                                else NEW_PKGS="$PKG"; NEW_VALUES="$VALUE"; fi
                            fi
                        done

                        if [ -n "$NEW_PKGS" ]; then
                            settings put global angle_gl_driver_selection_pkgs "$NEW_PKGS"
                            settings put global angle_gl_driver_selection_values "$NEW_VALUES"
                        else
                            settings delete global angle_gl_driver_selection_pkgs
                            settings delete global angle_gl_driver_selection_values
                        fi
                    fi

                    # Limpa o override de Texture LOD criado pelo aplicativo.
                    setprop debug.angle.feature_overrides_enabled ""

                    # Confirma que o Free Fire não está mais selecionado para ANGLE
                    # e que não existe override LOD ativo.
                    FINAL_PKGS="$(settings get global angle_gl_driver_selection_pkgs)"
                    FINAL_LOD="$(getprop debug.angle.feature_overrides_enabled)"
                    case ",$FINAL_PKGS," in
                        *,com.dts.freefireth,*) echo "ERRO: Free Fire ainda aparece na lista ANGLE"; exit 2 ;;
                    esac
                    if [ -n "$FINAL_LOD" ]; then echo "ERRO: override LOD ainda ativo: $FINAL_LOD"; exit 3; fi
                    echo RESTORE_DEFAULT_OK
                """.trimIndent()

                val (exitCode, output) = runShell(script)
                runOnUiThread {
                    isApplying = false
                    operationStatus = if (exitCode == 0 && output.contains("RESTORE_DEFAULT_OK")) {
                        "ANGLE desativado para o Free Fire e override LOD limpo. O jogo voltará a usar o driver padrão do Android."
                    } else {
                        "Não foi possível confirmar a restauração (código $exitCode). ${output.ifBlank { "Sem detalhes do sistema." }}"
                    }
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
    compatibilityStatus: String,
    onRequestShizukuPermission: () -> Unit,
    operationStatus: String,
    isApplying: Boolean,
    onApplyLod: (Int) -> Unit,
    onRestoreOriginal: () -> Unit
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
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        "COMPATIBILIDADE",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        compatibilityStatus,
                        color = Muted,
                        fontSize = 12.sp
                    )
                    Text(
                        "Essa leitura verifica apenas se a ROM declara suporte ao ANGLE; não comprova que o driver ou o ajuste LOD esteja ativo no jogo.",
                        color = Color(0xFF78869A),
                        fontSize = 10.sp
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
