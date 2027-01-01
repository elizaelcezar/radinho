package app.radinho.ptt.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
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
import app.radinho.ptt.service.ChannelUiPolicy
import app.radinho.ptt.ui.components.BottomActionBar
import app.radinho.ptt.ui.components.IconActionButton
import app.radinho.ptt.ui.components.PanelCard
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.RadioMark
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.modeIcon
import app.radinho.ptt.ui.components.radinhoBackground
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.ErrorRed
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OrangeSoft
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2
import app.radinho.ptt.ui.theme.Surface3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun HomeScreen(
    state: UiState,
    onSelectMode: (Mode) -> Unit,
    onRoomChange: (String) -> Unit,
    onCreateRoom: (Mode) -> Unit,
    onSelectRoom: (String) -> Unit,
    onEnterInternet: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenWifiHost: () -> Unit,
    onOpenWifiJoin: () -> Unit,
    onOpenBluetoothHost: () -> Unit,
    onOpenBluetoothJoin: () -> Unit,
    onOpenLocalJoin: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onEndChannel: (String) -> Unit,
    onDeleteChannel: (String) -> Unit,
    onEnterAuto: (String?) -> Unit,
    update: UpdateUi,
    onDownloadUpdate: () -> Unit,
    onToggleRoomMuted: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var addingRoom by remember { mutableStateOf(false) }
    var showHub by remember { mutableStateOf(false) }
    var confirmEndKey by remember { mutableStateOf<String?>(null) }
    val hasActive = state.channels.isNotEmpty()
    // Histórico mostra só canais em que não estou ativo agora (ao sair, voltam a aparecer).
    val activeRoomCodes = state.channels.mapNotNull { it.room }.toSet()
    val historyRooms = state.savedRooms.filterNot { it.code in activeRoomCodes }
    val effectiveMode = if (state.online) Mode.INTERNET else state.mode.takeIf { it != Mode.INTERNET } ?: Mode.AUTO
    val complete = state.roomInput.length == 6
    val partial = state.roomInput.isNotEmpty() && !complete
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
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        val brandPulse by rememberInfiniteTransition(label = "brandPulse").animateFloat(
            initialValue = 0.90f,
            targetValue = 1.14f,
            animationSpec = infiniteRepeatable(
                animation = tween(2100, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "brandGlow",
        )
        Box(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(98.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(96.dp)
                            .graphicsLayer {
                                scaleX = brandPulse
                                scaleY = brandPulse
                            }
                            .background(
                                Brush.radialGradient(
                                    listOf(Orange.copy(alpha = 0.34f), Orange.copy(alpha = 0.10f), Color.Transparent)
                                ),
                                CircleShape,
                            )
                    )
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(23.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFFFAD34), Color(0xFFFF6800)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        RadioMark(modifier = Modifier.size(44.dp), color = Color(0xFF1B0E04), dotColor = Color(0xFF1B0E04))
                    }
                }
                Text(
                    text = "Radinho",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 29.sp,
                    letterSpacing = (-1).sp,
                    color = Cream,
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        if (update.latest != null || update.downloading || update.error != null) {
            Spacer(Modifier.height(10.dp))
            UpdateBanner(update = update, onDownload = onDownloadUpdate)
        }

        if (!hasActive) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Com quem você quer falar?",
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 29.sp, lineHeight = 34.sp),
                color = Cream,
                modifier = Modifier.fillMaxWidth(),
            )

            if (historyRooms.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                ChannelHistorySection(
                    rooms = historyRooms,
                    onSelectRoom = { code ->
                        onSelectRoom(code)
                        addingRoom = true
                    },
                )
            }
            Spacer(Modifier.height(12.dp))
            // Com internet, o padrão é Internet e os modos locais ficam ocultos. Sem
            // internet, o app sugere apenas os modos que funcionam offline.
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
        } else {
            // Com salas ativas: um cartão por sala (informações + Encerrar/Abrir no cartão).
            Spacer(Modifier.height(12.dp))
            state.channels.forEach { active ->
                ActiveRoomCard(
                    channel = active,
                    isFocused = active.key == state.channel?.key,
                    onOpen = { onOpenChannel(active.key) },
                    onAskEnd = { confirmEndKey = active.key },
                    onToggleMute = { onToggleRoomMuted(active.key, !active.muted) },
                )
                Spacer(Modifier.height(10.dp))
            }
            if (historyRooms.isNotEmpty()) {
                ChannelHistorySection(
                    rooms = historyRooms,
                    onSelectRoom = { code ->
                        onSelectRoom(code)
                        addingRoom = true
                    },
                )
            }
        }
        Spacer(Modifier.height(104.dp))
    }
    BottomActionBar(modifier = Modifier.align(Alignment.BottomCenter)) {
        PrimaryButton(
            text = "Menu",
            icon = Icons.Rounded.Menu,
            onClick = { showHub = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    }
    if (addingRoom) {
        AddChannelSheet(
            state = state,
            mode = effectiveMode,
            onDismiss = {
                addingRoom = false
                onRoomChange("")
            },
            onRoomChange = onRoomChange,
            onSelectRoom = onSelectRoom,
            onEnterInternet = onEnterInternet,
            onEnterAuto = onEnterAuto,
            onOpenWifiHost = onOpenWifiHost,
            onOpenWifiJoin = onOpenWifiJoin,
            onOpenBluetoothHost = onOpenBluetoothHost,
            onOpenBluetoothJoin = onOpenBluetoothJoin,
        )
    }
    if (showHub) {
        HomeHubSheet(
            hasActive = hasActive,
            mode = effectiveMode,
            roomInput = state.roomInput,
            onDismiss = { showHub = false },
            onSearchLocal = {
                showHub = false
                onOpenLocalJoin()
            },
            onCreate = {
                showHub = false
                when (effectiveMode) {
                    Mode.WIFI -> onOpenWifiHost()
                    Mode.BLUETOOTH -> onOpenBluetoothHost()
                    else -> onCreateRoom(effectiveMode)
                }
            },
            onEnter = { code ->
                showHub = false
                if (code != null) onRoomChange(code)
                addingRoom = true
            },
            onContacts = {
                showHub = false
                onOpenContacts()
            },
            onSettings = {
                showHub = false
                onOpenSettings()
            },
            onShare = {
                showHub = false
                shareRadinhoToWhatsApp(context)
            },
        )
    }
    confirmEndKey?.let { key ->
        val isOwner = state.channels.firstOrNull { it.key == key }?.isOwner == true
        AlertDialog(
            onDismissRequest = { confirmEndKey = null },
            containerColor = Surface1,
            titleContentColor = Cream,
            textContentColor = CreamMuted,
            title = { Text(if (isOwner) "Sair ou excluir o canal?" else "Sair do canal?") },
            text = {
                Text(
                    if (isOwner) {
                        "Sair mantém o canal ativo para os outros participantes. Excluir encerra o canal para todos e remove o código."
                    } else {
                        "Você sairia deste canal e deixaria de ouvir e falar com os participantes. Se houver outras pessoas, o canal continua ativo para elas."
                    }
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        confirmEndKey = null
                        onEndChannel(key)
                    }) {
                        Text("Sair", color = if (isOwner) Cream else ErrorRed, fontWeight = FontWeight.Bold)
                    }
                    if (isOwner) {
                        TextButton(onClick = {
                            confirmEndKey = null
                            onDeleteChannel(key)
                        }) {
                            Text("Excluir", color = ErrorRed, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEndKey = null }) {
                    Text("Cancelar", color = CreamMuted)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeHubSheet(
    hasActive: Boolean,
    mode: Mode,
    roomInput: String,
    onDismiss: () -> Unit,
    onSearchLocal: () -> Unit,
    onCreate: () -> Unit,
    onEnter: (String?) -> Unit,
    onContacts: () -> Unit,
    onSettings: () -> Unit,
    onShare: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val detectedCode = extractRoomCode(clipboard.getText()?.text) ?: roomInput.takeIf { it.length == 6 }
    val modeLabel = when (mode) {
        Mode.INTERNET -> "Internet"
        Mode.AUTO -> "Automático"
        Mode.WIFI -> "Wi-Fi local"
        Mode.BLUETOOTH -> "Bluetooth"
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = Cream,
        dragHandle = { BottomSheetDefaults.DragHandle(color = OutlineDark) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Menu",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                color = Cream,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            HubActionRow(
                icon = Icons.Rounded.Search,
                title = "Buscar canais locais",
                tint = Mint,
                onClick = onSearchLocal,
            )
            HubActionRow(
                icon = Icons.Rounded.Add,
                title = "Criar canal",
                tint = Orange,
                onClick = onCreate,
            )
            HubActionRow(
                icon = Icons.Rounded.Login,
                title = if (detectedCode != null) "Entrar no canal $detectedCode" else "Entrar no canal",
                tint = Orange,
                onClick = { onEnter(detectedCode) },
            )
            Spacer(Modifier.height(4.dp))
            HubActionRow(
                icon = Icons.Rounded.People,
                title = "Contatos",
                tint = Cream,
                onClick = onContacts,
            )
            HubActionRow(
                icon = Icons.Rounded.Settings,
                title = "Configurações",
                tint = Cream,
                onClick = onSettings,
            )
            HubActionRow(
                icon = Icons.Rounded.Share,
                title = "Indicar para um amigo",
                tint = Cream,
                onClick = onShare,
            )
        }
    }
}

@Composable
private fun HubActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        color = Surface2,
        border = BorderStroke(1.dp, OutlineDark),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(Surface1, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Cream,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = CreamMuted,
            )
        }
    }
}

/** Cartão de nova versão com download/instalação do APK. */
@Composable
private fun UpdateBanner(update: UpdateUi, onDownload: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF1B2A1E), Surface1)))
            .border(1.5.dp, Mint.copy(alpha = 0.75f), shape)
            .padding(16.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = Mint,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = update.latest?.let { "Nova versão ${it.version} disponível" } ?: "Atualização do Radinho",
                        style = MaterialTheme.typography.titleMedium,
                        color = Cream,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            update.downloading -> "Baixando APK… ${update.progress}%"
                            update.error != null -> update.error
                            else -> "Baixe e instale o APK mais recente."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (update.error != null) Color(0xFFFFA6AE) else CreamMuted,
                    )
                }
            }
            if (update.latest != null) {
                Spacer(Modifier.height(12.dp))
                if (update.downloading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            progress = { update.progress / 100f },
                            modifier = Modifier.size(22.dp),
                            color = Mint,
                            strokeWidth = 2.5.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "${update.progress}% baixado",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Mint,
                        )
                    }
                } else {
                    PrimaryButton(
                        text = "Baixar e atualizar",
                        onClick = onDownload,
                        icon = Icons.Rounded.Download,
                    )
                }
            }
        }
    }
}

/** Salas ativas: mostra todas conectadas, indica quem está falando e abre cada aba. */
@Composable
private fun ActiveRoomCard(
    channel: ChannelUiState,
    isFocused: Boolean,
    onOpen: () -> Unit,
    onAskEnd: () -> Unit,
    onToggleMute: () -> Unit,
) {
    val session = channel.session
    val others = channel.peers.filter { it.id != session.myId }
    val onlineOthers = others.filter { it.online }
    val speaker = channel.remoteSpeakerName
    val info = when {
        session.reconnecting -> "Tentando reconectar…"
        session.phase == ChannelPhase.CONNECTING -> "Conectando…"
        session.phase == ChannelPhase.WAITING -> when {
            others.any { !it.online } -> "Aguardando alguém voltar…"
            else -> "Só você no canal"
        }
        speaker != null -> "$speaker está falando"
        session.transmitting -> "Você está falando"
        others.isEmpty() -> "Só você no canal"
        else -> "${others.size + 1}/${app.radinho.ptt.protocol.Validation.MAX_PARTICIPANTS} participantes"
    }
    val names = when {
        others.isEmpty() -> "Sem outros participantes"
        else -> "Com: " + others.joinToString(", ") { peer ->
            if (peer.online) peer.name else "${peer.name} (offline)"
        }
    }
    val transport = when (channel.mode) {
        Mode.INTERNET -> "Internet"
        Mode.AUTO -> when (channel.transport) {
            Mode.WIFI -> "Automático · Wi-Fi local"
            Mode.BLUETOOTH -> "Automático · Bluetooth"
            Mode.INTERNET -> "Automático · Internet"
            else -> "Automático"
        }
        Mode.WIFI -> "Wi-Fi local"
        Mode.BLUETOOTH -> "Bluetooth"
    }
    val title = when {
        !channel.room.isNullOrBlank() -> "Canal ${channel.room}"
        else -> transport
    }
    val speakingNow = session.receiving || session.transmitting
    // Pulso animado só enquanto há fala; canais parados não gastam animação.
    val roomPulse: Float = if (speakingNow) {
        val t = rememberInfiniteTransition(label = "roomPulse")
        val v by t.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(620, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "roomPulseAnim",
        )
        v
    } else {
        1f
    }
    val statusDot = when {
        speakingNow -> Mint
        session.reconnecting || session.phase == ChannelPhase.CONNECTING || session.phase == ChannelPhase.WAITING -> Orange
        else -> Mint
    }
    val shape = RoundedCornerShape(22.dp)
    val borderColor by animateColorAsState(
        targetValue = when {
            speakingNow -> Mint.copy(alpha = 0.45f + 0.55f * roomPulse)
            isFocused -> Orange
            else -> OutlineDark
        },
        animationSpec = tween(180),
        label = "roomBorder",
    )
    val cardBrush = if (speakingNow) {
        Brush.linearGradient(
            listOf(
                Mint.copy(alpha = 0.10f + 0.10f * roomPulse),
                Surface1,
            )
        )
    } else {
        Brush.linearGradient(listOf(Surface2, Surface1))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = if (speakingNow) 1f + 0.008f * roomPulse else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(cardBrush)
            .border(if (speakingNow) 2.dp else if (isFocused) 1.5.dp else 1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = if (isFocused) "Voltar ao canal $title" else "Abrir canal $title" }
            .padding(14.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(if (speakingNow) 12.dp else 10.dp)
                        .graphicsLayer {
                            if (speakingNow) {
                                scaleX = 0.9f + 0.35f * roomPulse
                                scaleY = 0.9f + 0.35f * roomPulse
                            }
                        }
                        .background(statusDot, CircleShape)
                )
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Cream,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (channel.isOwner) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "PROPRIETÁRIO",
                                style = MaterialTheme.typography.labelMedium,
                                color = Orange,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (speakingNow) {
                            RoomSpeakingBars(color = Mint, phase = roomPulse)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            text = "$transport · ${if (session.phase == ChannelPhase.WAITING) "aguardando" else info}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (speakingNow) Mint else CreamMuted,
                            fontWeight = if (speakingNow) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconActionButton(
                    icon = if (channel.muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    contentDescription = if (channel.muted) "Reativar som do canal" else "Silenciar canal temporariamente",
                    onClick = onToggleMute,
                    background = if (channel.muted) OrangeSoft else Surface2,
                    tint = if (channel.muted) Orange else CreamMuted,
                    size = 38.dp,
                )
                Spacer(Modifier.width(6.dp))
                IconActionButton(
                    icon = Icons.Rounded.Logout,
                    contentDescription = "Sair do canal",
                    onClick = onAskEnd,
                    background = Surface2,
                    tint = ErrorRed,
                    size = 38.dp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (channel.muted) "Silenciado · $names" else names,
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            channel.lastSpokeText?.let { last ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Último a falar: $last",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RoomSpeakingBars(color: Color, phase: Float) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(4) { i ->
            val p = (i / 4f) + phase * 0.5f
            val amp = 0.35f + 0.65f * abs(sin(p * PI)).toFloat()
            Box(
                Modifier
                    .size(width = 3.dp, height = 13.dp)
                    .graphicsLayer {
                        scaleY = amp
                    }
                    .background(color, RoundedCornerShape(3.dp))
            )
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
    val containerBrush = if (selected) {
        Brush.linearGradient(listOf(Color(0xFF2A1C12), Color(0xFF11151D)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF171D29), Color(0xFF0C1119)))
    }
    val cardScale by animateFloatAsState(
        targetValue = if (selected) 1.02f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "modeScale",
    )
    Box(
        modifier = modifier
            .heightIn(min = 104.dp)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .clip(RoundedCornerShape(22.dp))
            .background(containerBrush)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(22.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(
                        if (selected) {
                            Brush.linearGradient(listOf(Color(0xFFFFAD34), Color(0xFFFF6800)))
                        } else {
                            Brush.linearGradient(listOf(Surface3, Surface2))
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = modeIcon(mode),
                    contentDescription = null,
                    tint = if (selected) Color(0xFF1B0E04) else Cream,
                    modifier = Modifier.size(23.dp),
                )
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = mode.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
                color = Cream,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = mode.legend,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                color = CreamMuted,
                textAlign = TextAlign.Center,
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
            if (state.roomInput.isEmpty()) {
                Text(
                    text = "Sem código: entra no canal aberto do Automático.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                )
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddChannelSheet(
    state: UiState,
    mode: Mode,
    onDismiss: () -> Unit,
    onRoomChange: (String) -> Unit,
    onSelectRoom: (String) -> Unit,
    onEnterInternet: () -> Unit,
    onEnterAuto: (String?) -> Unit,
    onOpenWifiHost: () -> Unit,
    onOpenWifiJoin: () -> Unit,
    onOpenBluetoothHost: () -> Unit,
    onOpenBluetoothJoin: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val complete = state.roomInput.length == 6
    val partial = state.roomInput.isNotEmpty() && !complete
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = Cream,
        dragHandle = { BottomSheetDefaults.DragHandle(color = OutlineDark) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Entrar no canal",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                color = Cream,
                fontWeight = FontWeight.Bold,
            )
            when (mode) {
                Mode.INTERNET, Mode.AUTO -> {
                    RoomPicker(
                        state = state,
                        optional = mode == Mode.AUTO,
                        onRoomChange = onRoomChange,
                        onSelectRoom = onSelectRoom,
                        onDone = {
                            if (mode == Mode.INTERNET) {
                                if (complete) onEnterInternet()
                            } else {
                                onEnterAuto(state.roomInput.takeIf { complete })
                            }
                        },
                    )
                    PrimaryButton(
                        text = "Entrar",
                        onClick = {
                            if (mode == Mode.INTERNET) onEnterInternet()
                            else onEnterAuto(state.roomInput.takeIf { complete })
                        },
                        enabled = if (mode == Mode.INTERNET) complete else !partial,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Mode.WIFI -> {
                    Text(
                        text = "Mesma rede ou hotspot",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CreamMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SecondaryButton("Buscar canais", onOpenWifiJoin, icon = Icons.Rounded.Search, modifier = Modifier.weight(1f))
                        PrimaryButton("Abrir", onOpenWifiHost, modifier = Modifier.weight(1f))
                    }
                }
                Mode.BLUETOOTH -> {
                    Text(
                        text = "Celulares pareados",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CreamMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SecondaryButton("Buscar canais", onOpenBluetoothJoin, icon = Icons.Rounded.Search, modifier = Modifier.weight(1f))
                        PrimaryButton("Abrir", onOpenBluetoothHost, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Canais em que o usuário já participou/criou: aparecem sem precisar digitar o código. */
@Composable
private fun SavedChannelsRow(
    rooms: List<app.radinho.ptt.data.SavedRoom>,
    onSelectRoom: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Seus canais",
            style = MaterialTheme.typography.titleMedium,
            color = Cream,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rooms.forEach { room ->
                Surface(
                    onClick = { onSelectRoom(room.code) },
                    shape = RoundedCornerShape(14.dp),
                    color = Surface2,
                    contentColor = Cream,
                    border = BorderStroke(1.dp, OutlineDark),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = modeIcon(room.mode),
                            contentDescription = null,
                            tint = Orange,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = room.code,
                            style = MaterialTheme.typography.titleSmall,
                            color = Cream,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

/** Histórico de canais já acessados, recolhido por padrão, abaixo dos canais ativos. */
@Composable
private fun ChannelHistorySection(
    rooms: List<app.radinho.ptt.data.SavedRoom>,
    onSelectRoom: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Surface1,
        border = BorderStroke(1.dp, OutlineDark),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = Orange,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Histórico de canais",
                    style = MaterialTheme.typography.titleSmall,
                    color = Cream,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = rooms.size.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Recolher histórico" else "Mostrar histórico",
                    tint = CreamMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rooms.asReversed().forEach { room ->
                        Surface(
                            onClick = { onSelectRoom(room.code) },
                            shape = RoundedCornerShape(12.dp),
                            color = Surface2,
                            contentColor = Cream,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = modeIcon(room.mode),
                                    contentDescription = null,
                                    tint = Orange,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = room.code,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Cream,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = room.mode.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CreamMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Campo do código do canal + ação de criar. Os canais salvos aparecem em "Seus canais". */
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
        text = if (optional) "Canal (opcional)" else "Canal",
        style = MaterialTheme.typography.titleMedium,
        color = Cream,
    )
    Text(
        text = if (optional) {
            "Digite o código de 6 dígitos."
        } else {
            "Digite o código de 6 dígitos."
        },
        style = MaterialTheme.typography.bodySmall,
        color = CreamMuted,
    )
    CodeInput(
        value = state.roomInput,
        onValueChange = onRoomChange,
        onDone = onDone,
    )
    if (state.roomInput.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = { onRoomChange("") },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    text = "Limpar campo",
                    style = MaterialTheme.typography.bodySmall,
                    color = Orange,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    if (state.savedRooms.isNotEmpty()) {
        SavedChannelsRow(rooms = state.savedRooms, onSelectRoom = onSelectRoom)
    }
    val clipboard = LocalClipboardManager.current
    val pastedCode = remember { extractRoomCode(clipboard.getText()?.text) }
    if (pastedCode != null && pastedCode != state.roomInput) {
        SecondaryButton(
            text = "Colar código $pastedCode",
            onClick = { onRoomChange(pastedCode) },
            icon = Icons.Rounded.ContentPaste,
        )
    }
    if (state.roomInput.isNotEmpty() && !complete) {
        Text(
            text = "Código incompleto",
            style = MaterialTheme.typography.bodySmall,
            color = Orange,
        )
    }

}

private fun extractRoomCode(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val trimmed = text.trim()
    if (trimmed.length == 6 && trimmed.all { it.isDigit() }) return trimmed
    return Regex("""(?<!\d)(\d{6})(?!\d)""").findAll(trimmed)
        .map { it.groupValues[1] }
        .lastOrNull()
}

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
