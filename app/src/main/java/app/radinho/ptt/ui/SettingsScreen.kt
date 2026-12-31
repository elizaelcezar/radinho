package app.radinho.ptt.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.ui.components.BottomActionBar
import app.radinho.ptt.ui.components.IconActionButton
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.radinhoBackground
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
    onTapToTalkChange: (Boolean) -> Unit,
    onUiSoundsChange: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
) {
    val context = LocalContext.current
    var nameDraft by remember { mutableStateOf(state.name) }
    var nameSavedTick by remember { mutableStateOf(false) }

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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .radinhoBackground()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        val compact = maxHeight < 700.dp
        val gap = if (compact) 6.dp else 10.dp
        val sectionGap = if (compact) 10.dp else 16.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
            Text(
                text = "Configurações",
                style = MaterialTheme.typography.titleLarge,
                color = Cream,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
            )

            Spacer(Modifier.height(sectionGap))
            CompactLabel("Seu nome")
            Spacer(Modifier.height(gap))
            val cleanName = nameDraft.trim()
            val hasNameChanges = cleanName != state.name
            val canSaveName = cleanName.isNotEmpty() && hasNameChanges
            OutlinedTextField(
                value = nameDraft,
                onValueChange = {
                    nameDraft = it.take(20)
                    nameSavedTick = false
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Seu nome (aparece nas conversas)") },
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors,
                trailingIcon = {
                    TextButton(
                        onClick = {
                            onNameChange(cleanName)
                            nameSavedTick = true
                        },
                        enabled = canSaveName,
                        modifier = Modifier.heightIn(min = 38.dp),
                    ) {
                        Text(
                            text = "Salvar",
                            color = if (canSaveName) Orange else CreamMuted,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (canSaveName) {
                        onNameChange(cleanName)
                        nameSavedTick = true
                    }
                }),
            )
            Spacer(Modifier.height(gap))
            Text(
                text = when {
                    hasNameChanges && cleanName.isEmpty() -> "Digite um nome"
                    hasNameChanges -> "Alteração não salva"
                    state.name.isNotBlank() -> if (nameSavedTick) "Nome salvo ✓" else "Salvo: ${state.name}"
                    else -> "Defina seu nome"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    hasNameChanges -> Orange
                    state.name.isNotBlank() -> Mint
                    else -> CreamMuted
                },
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(sectionGap))
            CompactLabel("Fala e sons")
            Spacer(Modifier.height(gap))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleCard(
                    title = "Toque para falar",
                    subtitle = "Um toque inicia, outro para.",
                    checked = state.tapToTalk,
                    onChange = onTapToTalkChange,
                    modifier = Modifier.weight(1f),
                )
                ToggleCard(
                    title = "Sons da interface",
                    subtitle = "PTT, entrar/sair, criar canal.",
                    checked = state.uiSounds,
                    onChange = onUiSoundsChange,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(sectionGap))
            CompactLabel("Atualização")
            Spacer(Modifier.height(gap))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Surface1,
                border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.75f)),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Versão ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Cream,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val latest = state.update.latest
                            when {
                                latest != null -> Text(
                                    text = "Nova versão ${latest.version} disponível",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Mint,
                                    fontWeight = FontWeight.Bold,
                                )
                                state.update.upToDate == true -> Text(
                                    text = "Versão mais recente",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Mint,
                                )
                                state.update.error != null -> Text(
                                    text = state.update.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ErrorRed,
                                )
                                state.update.checking -> Text(
                                    text = "Verificando…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CreamMuted,
                                )
                                else -> Text(
                                    text = "Toque para verificar",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CreamMuted,
                                )
                            }
                        }
                        TextButton(
                            onClick = onCheckUpdate,
                            enabled = !state.update.checking && !state.update.downloading,
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Orange, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Verificar", color = Orange, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    val latest = state.update.latest
                    if (latest != null) {
                        Spacer(Modifier.height(4.dp))
                        if (state.update.downloading) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    progress = { state.update.progress / 100f },
                                    modifier = Modifier.size(16.dp),
                                    color = Mint,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Baixando… ${state.update.progress}%", style = MaterialTheme.typography.bodySmall, color = Mint)
                            }
                        } else {
                            CompactButton(
                                text = "Baixar e atualizar",
                                onClick = onDownloadUpdate,
                                icon = true,
                                primary = true,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(sectionGap))
            CompactLabel("Privacidade e bateria")
            Spacer(Modifier.height(gap))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Surface1,
                border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.75f)),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = Mint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("O áudio não é gravado.", style = MaterialTheme.typography.bodySmall, color = Cream)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Manter ouvindo em segundo plano",
                            style = MaterialTheme.typography.bodySmall,
                            color = Cream,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                } catch (_: Exception) {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                }
                            },
                            modifier = Modifier.heightIn(min = 38.dp),
                        ) {
                            Text("Bateria", color = Orange, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(sectionGap))
            CompactLabel("Compartilhar")
            Spacer(Modifier.height(gap))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Surface1,
                border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.75f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(Orange.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, tint = Orange, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Indicar para um amigo",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Cream,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Envia o ícone e o link do Radinho pelo WhatsApp.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CreamMuted,
                        )
                    }
                    TextButton(
                        onClick = { shareRadinhoToWhatsApp(context) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Text("Compartilhar", color = Orange, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Radinho ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted.copy(alpha = 0.75f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            Spacer(Modifier.height(72.dp))
        }
        BottomActionBar(modifier = Modifier.align(Alignment.BottomCenter)) {
            SecondaryButton(text = "Voltar", onClick = onBack)
        }
    }
}

@Composable
private fun CompactLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = CreamMuted,
        letterSpacing = 1.sp,
    )
}

@Composable
private fun CompactButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    icon: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) Orange else Surface2,
            contentColor = if (primary) Bg else Cream,
            disabledContainerColor = Surface2,
            disabledContentColor = CreamMuted,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (icon) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Surface1,
        border = BorderStroke(1.dp, OutlineDark.copy(alpha = 0.75f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Cream, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp), color = CreamMuted, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Switch(
                checked = checked,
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
}
