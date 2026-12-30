package app.radinho.ptt.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.ui.components.BottomActionBar
import app.radinho.ptt.ui.components.IconActionButton
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.radinhoBackground
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.SectionLabel
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.ErrorRed
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2

@Composable
fun SettingsScreen(
    state: UiState,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onServerEdited: () -> Unit,
    onSaveServer: (String) -> Boolean,
    onTestServer: (String) -> Unit,
    onTapToTalkChange: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
) {
    var serverDraft by remember { mutableStateOf(state.serverUrl) }
    var serverSaved by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Cream,
        unfocusedTextColor = Cream,
        focusedContainerColor = Surface1,
        unfocusedContainerColor = Surface1,
        disabledContainerColor = Surface1,
        cursorColor = Orange,
        focusedBorderColor = Orange,
        unfocusedBorderColor = OutlineDark,
        errorBorderColor = ErrorRed,
        focusedLabelColor = Orange,
        unfocusedLabelColor = CreamMuted,
        focusedPlaceholderColor = CreamMuted,
        unfocusedPlaceholderColor = CreamMuted,
        focusedSupportingTextColor = CreamMuted,
        unfocusedSupportingTextColor = CreamMuted,
        errorSupportingTextColor = ErrorRed,
    )

    val scroll = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .radinhoBackground()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(
                icon = Icons.Rounded.ArrowBack,
                contentDescription = "Voltar",
                onClick = onBack,
                background = Surface1,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Configurações",
                style = MaterialTheme.typography.titleLarge,
                color = Cream,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
            )
        }

        Spacer(Modifier.height(24.dp))
        SectionLabel("Seu nome")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.name,
            onValueChange = { onNameChange(it.take(20)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Seu nome (aparece nas conversas)") },
            shape = RoundedCornerShape(18.dp),
            colors = fieldColors,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )

        Spacer(Modifier.height(20.dp))
        SectionLabel("Servidor de internet")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = serverDraft,
            onValueChange = {
                serverDraft = it
                serverSaved = false
                onServerEdited()
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(ServerUrl.PLACEHOLDER) },
            isError = state.serverError != null,
            supportingText = state.serverError?.let { error -> { Text(error) } },
            shape = RoundedCornerShape(18.dp),
            colors = fieldColors,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                if (onSaveServer(serverDraft)) {
                    serverDraft = ServerUrl.normalize(serverDraft, BuildConfig.DEBUG) ?: serverDraft
                    serverSaved = true
                }
            }),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = if (state.serverTest.testing) "Testando…" else "Testar",
                onClick = { onTestServer(serverDraft) },
                enabled = !state.serverTest.testing && serverDraft.isNotBlank(),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    if (onSaveServer(serverDraft)) {
                        serverDraft = ServerUrl.normalize(serverDraft, BuildConfig.DEBUG) ?: serverDraft
                        serverSaved = true
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Surface2,
                    contentColor = Cream,
                ),
            ) {
                Text("Salvar", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (state.serverTest.testing) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Testando…", style = MaterialTheme.typography.bodySmall, color = CreamMuted)
            }
        } else if (state.serverTest.ok != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.serverTest.message.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.serverTest.ok) Mint else ErrorRed,
            )
        }
        if (serverSaved && state.serverUrl.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text("Salvo", style = MaterialTheme.typography.bodySmall, color = Mint)
        }
        if (state.serverUrl.isNotBlank() && ServerUrl.isPlaintext(state.serverUrl)) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Sem TLS — use apenas em rede local",
                style = MaterialTheme.typography.bodySmall,
                color = Orange,
            )
        }

        Spacer(Modifier.height(24.dp))
        SectionLabel("Fala")
        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Surface1,
            border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.6f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = state.tapToTalk,
                        role = Role.Switch,
                        onValueChange = onTapToTalkChange,
                    )
                    .semantics(mergeDescendants = true) {}
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Toque para falar", style = MaterialTheme.typography.titleMedium, color = Cream)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Toque para iniciar e parar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CreamMuted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = state.tapToTalk,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Bg,
                        checkedTrackColor = Orange,
                        checkedBorderColor = Orange,
                        uncheckedThumbColor = CreamMuted,
                        uncheckedTrackColor = Surface2,
                        uncheckedBorderColor = OutlineDark,
                    ),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SectionLabel("Atualização")
        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Surface1,
            border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.6f)),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "Versão instalada: ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cream,
                )
                val latest = state.update.latest
                if (latest != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Nova versão ${latest.version} disponível",
                        style = MaterialTheme.typography.titleMedium,
                        color = Mint,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Baixe o APK e confirme a instalação no Android.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CreamMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (state.update.downloading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                progress = { state.update.progress / 100f },
                                modifier = Modifier.size(20.dp),
                                color = Mint,
                                strokeWidth = 2.5.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Baixando… ${state.update.progress}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = Mint,
                            )
                        }
                    } else {
                        PrimaryButton(
                            text = "Baixar e atualizar",
                            onClick = onDownloadUpdate,
                            icon = Icons.Rounded.Download,
                        )
                    }
                } else if (state.update.upToDate == true) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Você está na versão mais recente.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mint,
                    )
                }
                if (state.update.error != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = state.update.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed,
                    )
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = if (state.update.checking) "Verificando…" else "Verificar atualização",
                    onClick = onCheckUpdate,
                    enabled = !state.update.checking && !state.update.downloading,
                    icon = Icons.Rounded.SystemUpdate,
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SectionLabel("Privacidade")
        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Surface1,
            border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.6f)),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = Mint,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "O áudio não é gravado.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cream,
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SectionLabel("Bateria")
        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Surface1,
            border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.6f)),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "Mantenha o app em segundo plano para continuar ouvindo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cream,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    text = "Configurações de bateria",
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        } catch (_: Exception) {
                            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(28.dp))
        Text(
            text = "Radinho ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = CreamMuted.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        )
        Spacer(Modifier.height(84.dp))
    }
    BottomActionBar(modifier = Modifier.align(Alignment.BottomCenter)) {
        SecondaryButton(text = "Voltar", onClick = onBack)
    }
    }
}
