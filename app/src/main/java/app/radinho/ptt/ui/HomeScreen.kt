package app.radinho.ptt.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.service.ChannelUiPolicy
import app.radinho.ptt.ui.components.IconActionButton
import app.radinho.ptt.ui.components.PanelCard
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.RadioMark
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.modeIcon
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OrangeSoft
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2

@Composable
fun HomeScreen(
    state: UiState,
    onSelectMode: (Mode) -> Unit,
    onRoomChange: (String) -> Unit,
    onCreateRoom: (Mode) -> Unit,
    onSelectRoom: (String) -> Unit,
    onEnterInternet: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWifiHost: () -> Unit,
    onOpenWifiJoin: () -> Unit,
    onOpenBluetoothHost: () -> Unit,
    onOpenBluetoothJoin: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onEndChannel: (String) -> Unit,
    onEnterAuto: (String?) -> Unit,
) {
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioMark(modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(9.dp))
            Text(
                text = "Radinho",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                color = Cream,
            )
            Spacer(Modifier.weight(1f))
            IconActionButton(
                icon = Icons.Rounded.Settings,
                contentDescription = "Configurações",
                onClick = onOpenSettings,
                background = Surface1,
            )
        }

        Spacer(Modifier.height(20.dp))
        Text(
            text = "Com quem você quer falar?",
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 29.sp, lineHeight = 34.sp),
            color = Cream,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(16.dp))
        // Com internet, o padrão é Internet e os modos locais ficam ocultos. Sem
        // internet, o app sugere apenas os modos que funcionam offline.
        val effectiveMode = if (state.online) Mode.INTERNET else state.mode.takeIf { it != Mode.INTERNET } ?: Mode.AUTO
        if (state.online) {
            ModeCard(
                mode = Mode.INTERNET,
                selected = true,
                onClick = { onSelectMode(Mode.INTERNET) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                text = "Sem internet — escolha uma opção local.",
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            Column(
                modifier = Modifier
                    .selectableGroup()
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ModeCard(
                        mode = Mode.AUTO,
                        selected = effectiveMode == Mode.AUTO,
                        onClick = { onSelectMode(Mode.AUTO) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    ModeCard(
                        mode = Mode.WIFI,
                        selected = effectiveMode == Mode.WIFI,
                        onClick = { onSelectMode(Mode.WIFI) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
                ModeCard(
                    mode = Mode.BLUETOOTH,
                    selected = effectiveMode == Mode.BLUETOOTH,
                    onClick = { onSelectMode(Mode.BLUETOOTH) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (state.channels.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            ActiveChannelsCard(
                channels = state.channels,
                focusedKey = state.channel?.key,
                onOpen = onOpenChannel,
                onEnd = onEndChannel,
            )
        }

        Spacer(Modifier.height(14.dp))
        AnimatedContent(
            targetState = effectiveMode,
            transitionSpec = { fadeIn(tween(170)) togetherWith fadeOut(tween(110)) },
            label = "modePanel",
        ) { mode ->
            when (mode) {
                Mode.AUTO -> AutoPanel(
                    state = state,
                    onEnter = onEnterAuto,
                    onRoomChange = onRoomChange,
                    onCreateRoom = onCreateRoom,
                    onSelectRoom = onSelectRoom,
                    onOpenSettings = onOpenSettings,
                )
                Mode.WIFI -> ShortPanel(
                    caption = "Mesma rede ou hotspot",
                    onOpenHost = onOpenWifiHost,
                    onOpenJoin = onOpenWifiJoin,
                )
                Mode.BLUETOOTH -> ShortPanel(
                    caption = "Celulares pareados",
                    onOpenHost = onOpenBluetoothHost,
                    onOpenJoin = onOpenBluetoothJoin,
                )
                Mode.INTERNET -> InternetPanel(
                    state = state,
                    onRoomChange = onRoomChange,
                    onCreateRoom = onCreateRoom,
                    onSelectRoom = onSelectRoom,
                    onEnter = onEnterInternet,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** Salas ativas: mostra todas conectadas, indica quem está falando e abre cada aba. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveChannelsCard(
    channels: List<ChannelUiState>,
    focusedKey: String?,
    onOpen: (String) -> Unit,
    onEnd: (String) -> Unit,
) {
    val focused = channels.firstOrNull { it.key == focusedKey } ?: channels.lastOrNull() ?: return
    val detail = if (channels.size > 1) {
        "${channels.size} salas ativas · ${ChannelUiPolicy.bannerDetail(focused)}"
    } else {
        ChannelUiPolicy.bannerDetail(focused)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = Surface1,
        border = BorderStroke(1.5.dp, Orange),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(
                            if (focused.session.reconnecting || focused.session.phase == ChannelPhase.CONNECTING) Orange else Mint,
                            CircleShape,
                        )
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (channels.size > 1) "${channels.size} salas ativas" else ChannelUiPolicy.BANNER_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    color = Cream,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = CreamMuted)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                channels.forEach { channel ->
                    val selected = channel.key == focused.key
                    val speaking = channel.session.receiving || channel.session.transmitting
                    Surface(
                        modifier = Modifier
                            .clickable(role = Role.Button) { onOpen(channel.key) }
                            .semantics {
                                contentDescription = "Abrir sala ${channel.tabLabel}" +
                                    if (speaking) ", alguém falando" else ""
                            },
                        shape = RoundedCornerShape(50),
                        color = if (selected) OrangeSoft else Surface2,
                        border = BorderStroke(1.dp, if (selected) Orange else OutlineDark),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(
                                        when {
                                            speaking -> Mint
                                            selected -> Orange
                                            else -> CreamMuted
                                        },
                                        CircleShape,
                                    )
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = channel.tabLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) Orange else Cream,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            PrimaryButton(text = "Voltar ao canal", onClick = { onOpen(focused.key) })
            Spacer(Modifier.height(10.dp))
            SecondaryButton(text = "Encerrar sala em foco", onClick = { onEnd(focused.key) })
        }
    }
}

@Composable
private fun ModeCard(
    mode: Mode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) Orange else OutlineDark,
        animationSpec = tween(170),
        label = "modeBorder",
    )
    val container by animateColorAsState(
        targetValue = if (selected) Color(0xFF1F1B16) else Surface1,
        animationSpec = tween(170),
        label = "modeContainer",
    )
    Surface(
        modifier = modifier
            .heightIn(min = 80.dp)
            .clip(RoundedCornerShape(22.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(22.dp),
        color = container,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Orange else Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = modeIcon(mode),
                        contentDescription = null,
                        tint = if (selected) Bg else Cream,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = mode.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                    color = Cream,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = mode.legend,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = if (selected) CreamMuted else CreamMuted.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AutoPanel(
    state: UiState,
    onEnter: (String?) -> Unit,
    onRoomChange: (String) -> Unit,
    onCreateRoom: (Mode) -> Unit,
    onSelectRoom: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val complete = state.roomInput.length == 6
    val partial = state.roomInput.isNotEmpty() && !complete
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RoomPicker(
                state = state,
                optional = true,
                onRoomChange = onRoomChange,
                onSelectRoom = onSelectRoom,
                onDone = { if (complete) onEnter(state.roomInput) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    text = if (state.savedRooms.isEmpty()) "Criar sala" else "Criar outra",
                    onClick = { onCreateRoom(Mode.AUTO) },
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = if (complete) "Entrar na sala" else "Entrar",
                    onClick = { onEnter(state.roomInput.takeIf { complete }) },
                    enabled = !partial,
                    modifier = Modifier.weight(1.2f),
                )
            }
            if (state.roomInput.isEmpty()) {
                Text(
                    text = "Sem código: entra na sala aberta do Automático.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                )
            }
            if (state.serverUrl.isBlank()) {
                TextButton(
                    onClick = onOpenSettings,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "Configurar internet",
                        style = MaterialTheme.typography.labelMedium,
                        color = CreamMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShortPanel(
    caption: String,
    onOpenHost: () -> Unit,
    onOpenJoin: () -> Unit,
) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted,
            )
            PrimaryButton(text = "Abrir canal", onClick = onOpenHost)
            SecondaryButton(text = "Entrar em um canal", onClick = onOpenJoin, icon = Icons.Rounded.Search)
        }
    }
}

@Composable
private fun InternetPanel(
    state: UiState,
    onRoomChange: (String) -> Unit,
    onCreateRoom: (Mode) -> Unit,
    onSelectRoom: (String) -> Unit,
    onEnter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (state.serverUrl.isBlank()) {
        PanelCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Internet precisa de servidor",
                    style = MaterialTheme.typography.titleMedium,
                    color = Cream,
                )
                PrimaryButton(text = "Configurar", onClick = onOpenSettings)
            }
        }
        return
    }
    val complete = state.roomInput.length == 6
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RoomPicker(
                state = state,
                optional = false,
                onRoomChange = onRoomChange,
                onSelectRoom = onSelectRoom,
                onDone = { if (complete) onEnter() },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    text = if (state.savedRooms.isEmpty()) "Criar sala" else "Criar outra",
                    onClick = { onCreateRoom(Mode.INTERNET) },
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = if (complete) "Entrar na sala" else "Entrar",
                    onClick = onEnter,
                    enabled = complete,
                    modifier = Modifier.weight(1.2f),
                )
            }
            ServerLine(state.serverUrl)
        }
    }
}

/**
 * Campo de sala + lista de salas criadas. Fica visível para deixar evidente que dá para
 * digitar um código de 6 dígitos, escolher uma sala já criada ou criar outra.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomPicker(
    state: UiState,
    optional: Boolean,
    onRoomChange: (String) -> Unit,
    onSelectRoom: (String) -> Unit,
    onDone: () -> Unit,
) {
    val complete = state.roomInput.length == 6
    Text(
        text = if (optional) "Sala (opcional)" else "Sala",
        style = MaterialTheme.typography.titleMedium,
        color = Cream,
    )
    Text(
        text = if (optional) {
            "Digite o código, escolha uma sala criada ou crie outra."
        } else {
            "Digite o código de 6 dígitos ou crie uma sala."
        },
        style = MaterialTheme.typography.bodySmall,
        color = CreamMuted,
    )
    CodeInput(
        value = state.roomInput,
        onValueChange = onRoomChange,
        onDone = onDone,
    )
    if (state.roomInput.isNotEmpty() && !complete) {
        Text(
            text = "Código incompleto",
            style = MaterialTheme.typography.bodySmall,
            color = Orange,
        )
    }
    if (state.savedRooms.isNotEmpty()) {
        Text(
            text = "Minhas salas",
            style = MaterialTheme.typography.labelMedium,
            color = CreamMuted,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.savedRooms.asReversed().forEach { room ->
                val selected = room.code == state.roomInput
                Surface(
                    modifier = Modifier
                        .clickable(role = Role.Button) { onSelectRoom(room.code) }
                        .semantics {
                            contentDescription = "Sala ${room.code}, modo ${room.mode.title}"
                        },
                    shape = RoundedCornerShape(50),
                    color = if (selected) OrangeSoft else Surface1,
                    border = BorderStroke(1.dp, if (selected) Orange else OutlineDark),
                ) {
                    Text(
                        text = room.chipLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) Orange else Cream,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun ServerLine(serverUrl: String, modifier: Modifier = Modifier) {
    val plaintext = ServerUrl.isPlaintext(serverUrl)
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .background(if (plaintext) Orange else Mint, RoundedCornerShape(50))
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Servidor: $serverUrl",
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (plaintext) {
            Text(
                text = "Sem TLS — use apenas em rede local",
                style = MaterialTheme.typography.bodySmall,
                color = Orange,
            )
        }
    }
}

/** Campo de código de 6 dígitos com teclado numérico; teclas não numéricas são filtradas. */
@Composable
fun CodeInput(
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { ch -> ch.isDigit() }.take(6)) },
        singleLine = true,
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            onDone()
            focusManager.clearFocus()
        }),
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "Código do canal, 6 dígitos"
                stateDescription = if (value.isEmpty()) {
                    "0 de 6 dígitos"
                } else {
                    "${value.length} de 6 dígitos: $value"
                }
            },
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (i in 0 until 6) {
                        val digit = value.getOrNull(i)?.toString().orEmpty()
                        val activeSlot = focused && i == value.length.coerceAtMost(5)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(60.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(if (digit.isNotEmpty()) Surface2 else Surface1)
                                .border(
                                    width = if (activeSlot) 2.dp else 1.dp,
                                    color = if (activeSlot) Orange else OutlineDark,
                                    shape = RoundedCornerShape(15.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = digit,
                                color = Cream,
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                // Campo real transparente sobre os espaços: recebe toque, foco e teclado.
                Box(Modifier.matchParentSize()) { innerTextField() }
            }
        },
    )
}
