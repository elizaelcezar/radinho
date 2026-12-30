package app.radinho.ptt.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Lock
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
import app.radinho.ptt.ui.components.IconActionButton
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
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
            label = { Text("Nome no canal") },
            placeholder = { Text("Meu celular") },
            supportingText = { Text("${state.name.length}/20 caracteres") },
            shape = RoundedCornerShape(18.dp),
            colors = fieldColors,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )

        Spacer(Modifier.height(18.dp))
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
            label = { Text("Servidor de internet") },
            placeholder = { Text(ServerUrl.PLACEHOLDER) },
            isError = state.serverError != null,
            supportingText = {
                Text(
                    state.serverError
                        ?: "Auto-hospedado (veja o README). Use wss://seu-host/ws; ws:// só em rede local."
                )
            },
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
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                if (onSaveServer(serverDraft)) {
                    serverDraft = ServerUrl.normalize(serverDraft, BuildConfig.DEBUG) ?: serverDraft
                    serverSaved = true
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Surface2,
                contentColor = Cream,
            ),
        ) {
            Text("Salvar servidor", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
            text = if (state.serverTest.testing) "Testando…" else "Testar conexão",
            onClick = { onTestServer(serverDraft) },
            enabled = !state.serverTest.testing && serverDraft.isNotBlank(),
        )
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
            Text(
                text = "Servidor salvo: ${state.serverUrl}",
                style = MaterialTheme.typography.bodySmall,
                color = Mint,
            )
        }
        if (state.serverUrl.isNotBlank()) {
            val plaintext = ServerUrl.isPlaintext(state.serverUrl)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(if (plaintext) Orange else Mint, RoundedCornerShape(50))
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (plaintext) "Sem TLS — use apenas em rede local" else "Conexão segura (wss://)",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (plaintext) Orange else Mint,
                )
            }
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
                        "Toque uma vez para começar e outra para parar. Desligado: segure o botão para falar.",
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
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(Surface2, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = Mint,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "O áudio não é gravado. No Wi-Fi local, quem está na mesma rede pode entrar. Na internet, o áudio passa pelo servidor configurado, sem criptografia de ponta a ponta.",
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
                    text = "O canal continua ouvindo com o app fechado, mas o Android pode encerrá-lo se a economia de bateria do aparelho for agressiva. Permita o Radinho em segundo plano para evitar interrupções.",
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
            text = "Radinho 1.0.0",
            style = MaterialTheme.typography.bodySmall,
            color = CreamMuted.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        )
    }
}
