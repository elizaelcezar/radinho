package app.radinho.ptt.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.service.AutoPolicy
import app.radinho.ptt.ui.components.BottomActionBar
import app.radinho.ptt.ui.components.Dot
import app.radinho.ptt.ui.components.IconActionButton
import app.radinho.ptt.ui.components.PanelCard
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.radinhoBackground
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.SectionLabel
import app.radinho.ptt.ui.components.modeIcon
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.ErrorRed
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.MintSoft
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OrangeSoft
import app.radinho.ptt.ui.theme.PrivateBlue
import app.radinho.ptt.ui.theme.PrivateBlueSoft
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private data class OwnerConfirmState(
    val title: String,
    val text: String,
    val confirmLabel: String,
    val action: () -> Unit,
)

@Composable
fun ChannelScreen(
    channel: ChannelUiState,
    channels: List<ChannelUiState>,
    tapToTalk: Boolean,
    pttHintSeen: Boolean,
    onMinimize: () -> Unit,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit,
    onToggle: () -> Unit,
    onSelectDirectTarget: (Int?) -> Unit,
    onKickPeer: (Int) -> Unit,
    onBlockPeer: (Int) -> Unit,
    onDeleteRoom: () -> Unit,
    onSelectChannel: (String) -> Unit,
    onChangeConnection: (Mode) -> Unit,
    onCopy: (text: String, message: String) -> Unit,
) {
    val session = channel.session
    var ownerConfirm by remember { mutableStateOf<OwnerConfirmState?>(null) }
    var showHub by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun shareChannelToWhatsApp() {
        val code = channel.room ?: return
        val link = RADINHO_SHARE_PAGE_URL
        val message = "Entre no meu canal no Radinho! Código: $code. Baixe aqui: $link"
        val base = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }
        val launched = runCatching { context.startActivity(Intent(base).setPackage("com.whatsapp")) }.isSuccess ||
            runCatching { context.startActivity(Intent(base).setPackage("com.whatsapp.w4b")) }.isSuccess
        if (!launched) {
            runCatching { context.startActivity(Intent.createChooser(base, "Compartilhar canal")) }
        }
    }
    val autoInternet = channel.mode == Mode.AUTO && channel.transport == Mode.INTERNET
    val infoText = when (channel.mode) {
        Mode.AUTO -> when (channel.transport) {
            Mode.WIFI -> "via Wi-Fi local"
            Mode.BLUETOOTH -> "via Bluetooth"
            Mode.INTERNET -> "via Internet"
            else -> "procurando…"
        }
        Mode.INTERNET -> channel.room?.let { "Código $it" } ?: "Internet"
        Mode.WIFI -> if (channel.isHost) channel.hostAddress ?: "Abrindo o canal…" else channel.partnerName ?: "Wi-Fi local"
        Mode.BLUETOOTH -> if (channel.isHost) channel.hostName ?: "Bluetooth" else channel.partnerName ?: "Bluetooth"
    }
    val usesCode = channel.mode == Mode.INTERNET || autoInternet
    val copyText: String? = when {
        usesCode -> channel.room
        channel.mode == Mode.WIFI && channel.isHost -> channel.hostAddress?.takeIf { it.contains(':') }
        else -> null
    }
    val copyDescription = if (usesCode) "Copiar código do canal" else "Copiar endereço do canal"
    val copyMessage = if (usesCode) "Código copiado" else "Endereço copiado"
    // Durante a espera, Internet e host Wi-Fi mostram o botão de copiar dentro do cartão.
    val copyInWaitingCard = session.phase == ChannelPhase.WAITING &&
        (usesCode || (channel.isHost && channel.mode == Mode.WIFI))
    val topBarCopyText = if (copyInWaitingCard) null else copyText

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .radinhoBackground()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val compact = maxHeight < 640.dp || fontScale > 1.3f
        val pttSize = if (compact) 160.dp else 200.dp
        Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text(
                    text = channel.mode.title.uppercase() + if (channel.isOwner) " · PROPRIETÁRIO" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = Orange,
                    letterSpacing = 1.2.sp,
                )
                Text(
                    text = infoText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Cream,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Enquanto o Automático procura alguém, não mostra chip de si mesmo nem "1/16".
            if (channel.mode == Mode.AUTO && channel.transport == null) {
                Spacer(Modifier.height(4.dp))
            } else {
                Spacer(Modifier.height(10.dp))
                PeersFlow(
                    channel = channel,
                    onSelectDirectTarget = onSelectDirectTarget,
                    onAskKick = { peer ->
                        ownerConfirm = OwnerConfirmState(
                            title = "Remover ${peer.name}?",
                            text = "A pessoa será desconectada deste canal, mas poderá entrar novamente.",
                            confirmLabel = "Remover",
                            action = { onKickPeer(peer.id) },
                        )
                    },
                    onAskBlock = { peer ->
                        ownerConfirm = OwnerConfirmState(
                            title = "Bloquear ${peer.name}?",
                            text = "A pessoa será removida e não poderá voltar a este canal com o mesmo id/nome.",
                            confirmLabel = "Bloquear",
                            action = { onBlockPeer(peer.id) },
                        )
                    },
                )
            }

            // Dica curta ao entrar no canal (não intrusiva, some sozinha).
            val hintKey = "${channel.mode}|${channel.room}|${channel.hostAddress}|${channel.partnerName}"
            var showHint by remember(hintKey) { mutableStateOf(!pttHintSeen) }
            LaunchedEffect(hintKey) {
                kotlinx.coroutines.delay(7000)
                showHint = false
            }
            AnimatedVisibility(
                visible = showHint && !pttHintSeen,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(300)),
            ) {
                Text(
                    text = "Pode fechar o app — você continua ouvindo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    StatusBlock(channel = channel, tapToTalk = tapToTalk, pttHintSeen = pttHintSeen)
                    Spacer(Modifier.height(if (compact) 2.dp else 8.dp))
                    AnimatedVisibility(
                        visible = session.notice != null,
                        enter = fadeIn(tween(110)) + expandVertically(tween(140)),
                        exit = fadeOut(tween(150)) + shrinkVertically(tween(150)),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Surface2,
                            border = BorderStroke(1.dp, Orange),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                        ) {
                            Text(
                                text = session.notice.orEmpty(),
                                color = Orange,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(if (session.notice != null) 6.dp else 2.dp))
                    PttButton(
                        channel = channel,
                        tapToTalk = tapToTalk,
                        onPressStart = onPressStart,
                        onPressEnd = onPressEnd,
                        onToggle = onToggle,
                        pttSize = pttSize,
                    )
                    Spacer(Modifier.height(if (compact) 0.dp else 4.dp))
                    VoiceWaveBars(
                        active = session.transmitting || session.receiving,
                        color = when {
                            session.receiving -> Mint
                            channel.directTargetName != null -> PrivateBlue
                            else -> Orange
                        },
                    )
                }
            }

            ChannelBottomInfo(channel = channel, onCopy = onCopy)
            if (channels.size > 1) {
                Spacer(Modifier.height(8.dp))
                ChannelTabs(channels = channels, selectedKey = channel.key, onSelect = onSelectChannel)
            }
            Spacer(Modifier.height(4.dp))
        }
        BottomActionBar(modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(
                text = "Menu",
                icon = Icons.Rounded.Menu,
                onClick = { showHub = true },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        }
    }
    if (showHub) {
        ChannelHubSheet(
            channel = channel,
            copyText = copyText,
            copyDescription = copyDescription,
            onDismiss = { showHub = false },
            onCopy = { text, message ->
                showHub = false
                onCopy(text, message)
            },
            onShare = {
                showHub = false
                shareChannelToWhatsApp()
            },
            onMinimize = {
                showHub = false
                onMinimize()
            },
            onChangeConnection = { mode ->
                showHub = false
                onChangeConnection(mode)
            },
            onDelete = {
                showHub = false
                ownerConfirm = OwnerConfirmState(
                    title = "Excluir canal?",
                    text = "Todos os participantes serão desconectados e o canal será encerrado.",
                    confirmLabel = "Excluir canal",
                    action = onDeleteRoom,
                )
            },
        )
    }
    ownerConfirm?.let { pending ->
        AlertDialog(
            onDismissRequest = { ownerConfirm = null },
            containerColor = Surface1,
            titleContentColor = Cream,
            textContentColor = CreamMuted,
            title = { Text(pending.title) },
            text = { Text(pending.text) },
            confirmButton = {
                TextButton(onClick = {
                    ownerConfirm = null
                    pending.action()
                }) {
                    Text(pending.confirmLabel, color = ErrorRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { ownerConfirm = null }) {
                    Text("Cancelar", color = CreamMuted)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelHubSheet(
    channel: ChannelUiState,
    copyText: String?,
    copyDescription: String,
    onDismiss: () -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: () -> Unit,
    onMinimize: () -> Unit,
    onChangeConnection: (Mode) -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val code = channel.room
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
                text = if (code != null) "Canal $code" else "Menu do canal",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                color = Cream,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            if (channel.room != null) {
                ChannelHubRow(
                    icon = Icons.Rounded.ContentCopy,
                    title = "Copiar código $code",
                    tint = Orange,
                    onClick = { onCopy(channel.room.orEmpty(), "Código copiado") },
                )
                ChannelHubRow(
                    icon = Icons.Rounded.Share,
                    title = "Compartilhar no WhatsApp",
                    tint = Mint,
                    onClick = onShare,
                )
            } else if (copyText != null) {
                ChannelHubRow(
                    icon = Icons.Rounded.ContentCopy,
                    title = copyDescription,
                    tint = Orange,
                    onClick = { onCopy(copyText, if (copyDescription.contains("endereço")) "Endereço copiado" else "Código copiado") },
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Tipo de conexão",
                style = MaterialTheme.typography.labelMedium,
                color = Orange,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            listOf(
                Mode.AUTO to "Automático (melhor conexão)",
                Mode.INTERNET to "Internet",
                Mode.WIFI to "Wi-Fi local",
                Mode.BLUETOOTH to "Bluetooth",
            ).forEach { (m, label) ->
                ChannelHubRow(
                    icon = modeIcon(m),
                    title = if (channel.mode == m) "$label ✓" else label,
                    tint = if (channel.mode == m) Orange else Cream,
                    onClick = { onChangeConnection(m) },
                )
            }
            Spacer(Modifier.height(2.dp))
            ChannelHubRow(
                icon = Icons.Rounded.ArrowBack,
                title = "Voltar",
                tint = Cream,
                onClick = onMinimize,
            )
            if (channel.isOwner) {
                ChannelHubRow(
                    icon = Icons.Rounded.Delete,
                    title = "Excluir canal",
                    tint = ErrorRed,
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun ChannelHubRow(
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

@Composable
private fun ChannelActionBar(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Surface2, Surface1)))
            .border(1.dp, OutlineDark.copy(alpha = 0.9f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun ChannelPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color,
) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(Surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ChannelBarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .heightIn(min = 54.dp)
            .clip(shape)
            .background(Surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 4.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, lineHeight = 13.sp),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusBlock(channel: ChannelUiState, tapToTalk: Boolean, pttHintSeen: Boolean) {
    val session = channel.session
    val privateMode = channel.directTargetName != null
    val privateName = channel.directTargetName
    val accent = if (privateMode) PrivateBlue else Orange
    val autoSearching = channel.mode == Mode.AUTO && channel.transport == null && channel.autoStatus == null
    val autoTransportSub = when (channel.transport) {
        Mode.WIFI -> "Wi-Fi local"
        Mode.BLUETOOTH -> "Bluetooth"
        Mode.INTERNET -> "Internet"
        else -> AutoPolicy.SEARCHING_SUBTITLE
    }
    val status = when {
        channel.autoStatus != null -> channel.autoStatus!!
        autoSearching -> AutoPolicy.SEARCHING_TEXT
        session.reconnecting -> "Tentando reconectar…"
        session.phase == ChannelPhase.CONNECTING -> "Conectando…"
        session.phase == ChannelPhase.WAITING -> when {
            session.others.any { !it.online } -> "Aguardando alguém voltar…"
            else -> "Só você no canal"
        }
        session.transmitting -> privateName?.let { "Falando só com $it" } ?: "Falando para todos"
        session.receiving && session.receivingDirect ->
            channel.remoteSpeakerName?.let { "$it está falando em privado" } ?: "Alguém está falando em privado"
        session.receiving -> channel.remoteSpeakerName?.let { "$it está falando para o canal" } ?: "Alguém está falando para o canal"
        privateName != null -> "Privado para $privateName"
        pttHintSeen -> "Pronto para falar"
        tapToTalk -> "Toque para falar para todos"
        else -> "Segure para falar para todos"
    }
    val sub = when {
        channel.autoStatus != null -> autoTransportSub
        autoSearching -> AutoPolicy.SEARCHING_SUBTITLE
        session.reconnecting -> "Sem conexão. Tentando reconectar…"
        session.phase == ChannelPhase.CONNECTING -> if (channel.mode == Mode.AUTO) autoTransportSub else "Abrindo o canal"
        session.phase == ChannelPhase.WAITING -> when {
            channel.mode == Mode.INTERNET || (channel.mode == Mode.AUTO && channel.transport == Mode.INTERNET) ->
                if (session.others.any { !it.online }) "Aguardando reconexão" else "Compartilhe o código para alguém entrar"
            channel.mode == Mode.AUTO -> autoTransportSub
            else -> if (session.others.any { !it.online }) "Aguardando reconexão" else "A outra pessoa entra pelo mesmo modo"
        }
        session.transmitting -> when {
            privateName != null -> "Só $privateName está ouvindo — modo privado"
            tapToTalk -> "Toque para todos — o canal inteiro está ouvindo"
            else -> "Solte para parar — todos no canal estão ouvindo"
        }
        session.receiving && session.receivingDirect -> "Áudio privado recebido"
        session.receiving -> "Recebendo áudio para o canal"
        pttHintSeen && privateName == null -> null
        privateName != null -> "Toque em \"Todos\" para voltar a falar com o canal"
        tapToTalk -> "Um toque para começar, outro para parar"
        else -> "Mantenha pressionado enquanto fala"
    }
    val color = when {
        session.transmitting -> if (privateMode) PrivateBlue else Orange
        session.receiving -> Mint
        else -> Cream
    }
    val pillColor by animateColorAsState(
        targetValue = if (privateMode) PrivateBlueSoft else OrangeSoft,
        animationSpec = tween(180),
        label = "modePillColor",
    )
    val pillBorder by animateColorAsState(
        targetValue = if (privateMode) PrivateBlue else Orange,
        animationSpec = tween(180),
        label = "modePillBorder",
    )
    val pillText = when {
        session.transmitting && privateName != null -> "FALANDO EM PRIVADO · SÓ $privateName OUVE"
        session.transmitting -> "FALANDO PARA TODOS"
        privateName != null -> "MODO PRIVADO · SÓ $privateName OUVE"
        else -> "MODO SALA · TODOS OUVEM"
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = pillColor,
            border = BorderStroke(1.5.dp, pillBorder),
            modifier = Modifier.semantics {
                contentDescription = if (privateMode) "Modo privado ativo" else "Modo para todos ativo"
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (privateMode) Icons.Rounded.Lock else Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = pillText,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        AnimatedContent(
            targetState = status,
            transitionSpec = { fadeIn(tween(130)) togetherWith fadeOut(tween(100)) },
            label = "status",
            contentAlignment = Alignment.Center,
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp, lineHeight = 29.sp),
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (sub != null) {
            Spacer(Modifier.height(4.dp))
            AnimatedContent(
                targetState = sub,
                transitionSpec = { fadeIn(tween(130)) togetherWith fadeOut(tween(100)) },
                label = "subStatus",
                contentAlignment = Alignment.Center,
            ) { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CreamMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }
        val lastSpoke = channel.lastSpokeText
        if (lastSpoke != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Último a falar: $lastSpoke",
                style = MaterialTheme.typography.bodySmall,
                color = CreamMuted.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
@Composable
private fun ChannelTabs(
    channels: List<ChannelUiState>,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        channels.forEach { ch ->
            val active = ch.key == selectedKey
            val speaking = ch.session.receiving || ch.session.transmitting
            val pulse by rememberInfiniteTransition(label = "tabPulse").animateFloat(
                initialValue = 1f,
                targetValue = if (speaking) 1.35f else 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(520, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "tabDot",
            )
            val bg by animateColorAsState(
                targetValue = when {
                    speaking -> MintSoft
                    active -> OrangeSoft
                    else -> Surface1
                },
                animationSpec = tween(180),
                label = "tabBg",
            )
            val borderColor by animateColorAsState(
                targetValue = when {
                    speaking -> Mint
                    active -> Orange
                    else -> OutlineDark
                },
                animationSpec = tween(180),
                label = "tabBorder",
            )
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(role = Role.Tab) { onSelect(ch.key) }
                    .semantics {
                        contentDescription = "Canal ${ch.tabLabel}" +
                            if (speaking) ", alguém falando agora" else ""
                        stateDescription = if (active) "Selecionada" else "Não selecionada"
                    },
                shape = RoundedCornerShape(50),
                color = bg,
                border = BorderStroke(if (active || speaking) 1.5.dp else 1.dp, borderColor),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .graphicsLayer {
                                scaleX = if (speaking) pulse else 1f
                                scaleY = if (speaking) pulse else 1f
                            }
                            .background(
                                when {
                                    speaking -> Mint
                                    active -> Orange
                                    else -> CreamMuted
                                },
                                CircleShape,
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = ch.tabLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when {
                            speaking -> Mint
                            active -> Orange
                            else -> Cream
                        },
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeersFlow(
    channel: ChannelUiState,
    onSelectDirectTarget: (Int?) -> Unit,
    onAskKick: (PeerInfo) -> Unit,
    onAskBlock: (PeerInfo) -> Unit,
) {
    val owner = channel.isOwner
    val session = channel.session
    val peers = channel.peers.ifEmpty { listOf(PeerInfo(session.myId, session.myName)) }
    val selectedTarget = session.directTargetId
    val allSelected = selectedTarget == null
    val listState = rememberLazyListState()
    val activeSpeakerId = session.remoteSpeakerId ?: session.myId.takeIf { session.transmitting }
    // Carrossel: mantém uma única linha e rola automaticamente até quem está falando.
    LaunchedEffect(activeSpeakerId) {
        if (activeSpeakerId != null) {
            val idx = peers.indexOfFirst { it.id == activeSpeakerId }
            if (idx >= 0) listState.animateScrollToItem(idx + 1, scrollOffset = -24)
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Atalho permanente para a sala toda: deixa explícito o modo "Todos".
        item(key = "todos") {
        val todosColor by animateColorAsState(
            targetValue = if (allSelected) OrangeSoft else Surface1,
            animationSpec = tween(180),
            label = "todosColor",
        )
        val todosBorder by animateColorAsState(
            targetValue = if (allSelected) Orange else OutlineDark,
            animationSpec = tween(180),
            label = "todosBorder",
        )
        Surface(
            modifier = Modifier
                .width(136.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button) { onSelectDirectTarget(null) }
                .semantics {
                    contentDescription = "Falar para todos no canal"
                    stateDescription = if (allSelected) "Selecionado" else "Não selecionado"
                },
            shape = RoundedCornerShape(20.dp),
            color = todosColor,
            border = BorderStroke(if (allSelected) 2.dp else 1.dp, todosBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = if (allSelected) Orange else CreamMuted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(9.dp))
                Column {
                    Text(
                        text = "Todos",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (allSelected) Orange else Cream,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        text = "para o canal",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (allSelected) Orange else CreamMuted,
                        maxLines = 1,
                    )
                }
            }
        }
        }

        items(peers, key = { it.id }) { peer ->
            val isSelf = peer.id == session.myId
            val offline = !isSelf && !peer.online
            val speaking = !offline && ((session.receiving && session.remoteSpeakerId == peer.id) ||
                (isSelf && session.transmitting))
            val direct = !isSelf && !offline && selectedTarget == peer.id
            val bg by animateColorAsState(
                targetValue = when {
                    offline -> Surface1
                    speaking -> MintSoft
                    direct -> PrivateBlueSoft
                    isSelf -> Surface2
                    else -> Surface1
                },
                animationSpec = tween(180),
                label = "peerBg",
            )
            val borderColor by animateColorAsState(
                targetValue = when {
                    offline -> OutlineDark
                    speaking -> Mint
                    direct -> PrivateBlue
                    else -> OutlineDark
                },
                animationSpec = tween(180),
                label = "peerBorder",
            )
            val accent = when {
                offline -> CreamMuted
                speaking -> Mint
                direct -> PrivateBlue
                isSelf -> Orange
                else -> Cream
            }
            val chipModifier = if (isSelf || offline) {
                Modifier
            } else {
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button) {
                        onSelectDirectTarget(if (direct) null else peer.id)
                    }
            }
            Surface(
                modifier = chipModifier
                    .width(154.dp)
                    .height(64.dp)
                    .semantics {
                        contentDescription = when {
                            isSelf -> "${peer.name}, você"
                            offline -> "${peer.name}, offline"
                            direct -> "${peer.name}, privado selecionado"
                            else -> "Falar em privado com ${peer.name}"
                        }
                        if (!isSelf) stateDescription = when {
                            offline -> "Offline"
                            direct -> "Selecionado"
                            else -> "Não selecionado"
                        }
                    },
                shape = RoundedCornerShape(20.dp),
                color = bg,
                border = BorderStroke(if (direct || speaking) 2.dp else 1.dp, borderColor),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(
                                when {
                                    offline -> Surface2.copy(alpha = 0.5f)
                                    speaking -> Mint.copy(alpha = 0.22f)
                                    direct -> PrivateBlue.copy(alpha = 0.22f)
                                    isSelf -> OrangeSoft
                                    else -> Surface2
                                },
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = peer.name.trim().take(1).uppercase().ifEmpty { "?" },
                            style = MaterialTheme.typography.titleMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = peer.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = accent,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (direct) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = PrivateBlue,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (owner && !isSelf && direct) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(ErrorRed.copy(alpha = 0.16f))
                                            .clickable(role = Role.Button) { onAskKick(peer) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PersonRemove,
                                            contentDescription = "Remover ${peer.name} do canal",
                                            tint = ErrorRed,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(OrangeSoft)
                                            .clickable(role = Role.Button) { onAskBlock(peer) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Block,
                                            contentDescription = "Bloquear ${peer.name}",
                                            tint = Orange,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Text(
                                        text = "Privado",
                                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                                        color = PrivateBlue,
                                        maxLines = 1,
                                    )
                                }
                            } else {
                                Text(
                                    text = when {
                                        offline -> "Offline"
                                        isSelf -> if (speaking) "Você está falando" else "Você"
                                        speaking -> "Falando agora"
                                        else -> "Tocar p/ privado"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    color = when {
                                        offline -> CreamMuted.copy(alpha = 0.7f)
                                        speaking -> Mint
                                        else -> CreamMuted
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "count") {
            Surface(shape = RoundedCornerShape(50), color = Color.Transparent) {
                Text(
                    text = "${peers.size}/${app.radinho.ptt.protocol.Validation.MAX_PARTICIPANTS}",
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                )
            }
        }
    }
}
@Composable
private fun PttButton(
    channel: ChannelUiState,
    tapToTalk: Boolean,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit,
    onToggle: () -> Unit,
    pttSize: Dp,
) {
    val session = channel.session
    val transmitting = session.transmitting
    val receiving = session.receiving
    val phase = session.phase
    val privateMode = channel.directTargetName != null
    val privateName = channel.directTargetName
    val accent = if (privateMode) PrivateBlue else Orange
    val accentSoft = if (privateMode) PrivateBlueSoft else OrangeSoft
    val interactive = transmitting || (phase == ChannelPhase.ACTIVE && !receiving)
    val ringArea = pttSize + 64.dp

    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed || (transmitting && !tapToTalk)) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pttScale",
    )
    val haptic = LocalHapticFeedback.current
    val currentTap by rememberUpdatedState(tapToTalk)
    val currentInteractive by rememberUpdatedState(interactive)
    val currentStart by rememberUpdatedState(onPressStart)
    val currentEnd by rememberUpdatedState(onPressEnd)
    val currentToggle by rememberUpdatedState(onToggle)

    val activeColor = if (receiving) Mint else accent

    val icon = when {
        transmitting -> if (privateMode) Icons.Rounded.Lock else Icons.Rounded.Mic
        receiving -> Icons.Rounded.GraphicEq
        !interactive -> Icons.Rounded.Lock
        privateMode -> Icons.Rounded.Lock
        else -> Icons.Rounded.Mic
    }
    val innerLabel = when {
        transmitting -> if (privateMode) "Privado" else "Falando"
        receiving -> "Recebendo"
        session.reconnecting -> "Reconectando"
        phase == ChannelPhase.CONNECTING -> "Conectando"
        phase == ChannelPhase.WAITING -> "Aguardando"
        privateMode -> "Privado"
        else -> "Falar"
    }
    val contentColor = when {
        transmitting -> Bg
        receiving -> Mint
        interactive -> accent
        else -> CreamMuted
    }
    val containerColor = when {
        transmitting -> accent
        receiving -> MintSoft
        interactive -> accentSoft
        else -> Surface1
    }
    val borderColor = when {
        transmitting -> accent
        receiving -> Mint
        interactive -> accent.copy(alpha = 0.7f)
        else -> OutlineDark
    }
    val description = buildString {
        append(
            if (tapToTalk) {
                "Botão de falar. Toque para falar; com leitor de tela, toque duas vezes para iniciar e parar."
            } else {
                "Botão de falar. Segure para falar; com leitor de tela, toque duas vezes para iniciar e parar."
            }
        )
        when {
            transmitting && privateMode -> append(" Transmitindo em privado só para $privateName.")
            transmitting -> append(" Transmitindo para todos no canal.")
            receiving -> append(" Alguém está falando, aguarde.")
            session.reconnecting -> append(" Tentando reconectar.")
            phase != ChannelPhase.ACTIVE -> append(" Aguardando participantes.")
            privateMode -> append(" Modo privado para $privateName.")
            else -> append(" Modo para todos no canal.")
        }
    }
    val stateText = when {
        transmitting && privateMode -> "Transmitindo em privado para $privateName"
        transmitting -> "Transmitindo para todos"
        receiving -> "Recebendo áudio; aguarde"
        session.reconnecting -> "Tentando reconectar"
        phase == ChannelPhase.CONNECTING -> "Conectando"
        phase == ChannelPhase.WAITING -> "Aguardando participantes"
        privateMode -> "Privado para $privateName"
        else -> "Pronto para falar para todos"
    }
    val clickLabel = when {
        transmitting -> "Parar de falar"
        privateMode -> "Falar em privado com $privateName"
        else -> "Falar para todos"
    }

    Box(Modifier.size(ringArea), contentAlignment = Alignment.Center) {
        // Órbitas de radar sempre presentes (mais intensas quando há fala).
        PttRings(
            activeColor = if (transmitting || receiving) activeColor else accent.copy(alpha = 0.38f),
            pttSize = pttSize,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            modifier = Modifier
                .size(pttSize)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(
                    elevation = if (transmitting || receiving) 30.dp else 16.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = activeColor.copy(alpha = 0.55f),
                    spotColor = activeColor.copy(alpha = 0.55f),
                )
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            when {
                                transmitting -> accent.copy(alpha = 0.92f)
                                receiving -> Mint.copy(alpha = 0.28f)
                                interactive -> accent.copy(alpha = 0.20f)
                                else -> Color(0xFF2A3345)
                            },
                            Color(0xFF0C1119),
                        )
                    )
                )
                .border(2.dp, borderColor, CircleShape)
                .then(
                    if (interactive) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    if (!currentInteractive) return@detectTapGestures
                                    pressed = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (currentTap) {
                                        // Toque para falar: alterna já no pressionar.
                                        currentToggle()
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            pressed = false
                                        }
                                    } else {
                                        currentStart()
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            pressed = false
                                            currentEnd()
                                        }
                                    }
                                }
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = description
                    stateDescription = stateText
                    onClick(label = clickLabel) {
                        currentToggle()
                        true
                    }
                    if (!interactive) disabled()
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = innerLabel,
                    color = contentColor,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun VoiceWaveBars(
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val phase by rememberInfiniteTransition(label = "voiceWave").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(760, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "voiceWavePhase",
    )
    Canvas(modifier = modifier.size(width = 178.dp, height = 32.dp)) {
        val bars = 17
        val step = size.width / (bars + 1)
        val barWidth = 3.dp.toPx()
        val mid = size.height / 2f
        for (i in 0 until bars) {
            val p = (phase + i * 0.115f) % 1f
            val amp = if (active) {
                0.22f + 0.78f * abs(sin(p * PI)).toFloat()
            } else {
                0.16f + ((i % 3) * 0.045f)
            }
            val h = size.height * amp
            drawRoundRect(
                color = color.copy(alpha = if (active) 0.95f else 0.35f),
                topLeft = Offset(step * (i + 0.5f) - barWidth / 2f, mid - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth, barWidth),
            )
        }
    }
}

@Composable
private fun PttRings(
    activeColor: Color,
    pttSize: Dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "pttRings")
    val ring1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "ring1",
    )
    val ring2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, delayMillis = 650, easing = LinearEasing), RepeatMode.Restart),
        label = "ring2",
    )
    Canvas(modifier) {
        val maxR = size.minDimension / 2f - 2.dp.toPx()
        val minR = (pttSize / 2).toPx()
        listOf(ring1, ring2).forEach { progress ->
            drawCircle(
                color = activeColor.copy(alpha = (1f - progress) * 0.42f),
                radius = minR + (maxR - minR) * progress,
                style = Stroke(width = 2.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun ChannelBottomInfo(channel: ChannelUiState, onCopy: (String, String) -> Unit) {
    val session = channel.session
    val usesCode = channel.mode == Mode.INTERNET ||
        (channel.mode == Mode.AUTO && channel.transport == Mode.INTERNET)
    when {
        session.phase == ChannelPhase.WAITING && channel.isHost && channel.mode == Mode.WIFI -> {
            PanelCard {
                Column {
                    Column {
                        SectionLabel("Endereço do canal")
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = channel.hostAddress ?: "Abrindo…",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = Cream,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Aguardando alguém…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Mint,
                    )
                    Text(
                        text = "Mesma rede ou hotspot",
                        style = MaterialTheme.typography.bodySmall,
                        color = CreamMuted,
                    )
                }
            }
        }
        session.phase == ChannelPhase.WAITING && channel.isHost && channel.mode == Mode.BLUETOOTH -> {
            PanelCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(color = Orange, size = 8.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Aparelho: ${channel.hostName ?: "Radinho"}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Cream,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Aguardando celular pareado…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Mint,
                    )
                }
            }
        }
        channel.mode == Mode.AUTO && channel.transport == null -> Unit
        session.phase == ChannelPhase.WAITING -> {
            Text(
                text = if (session.others.any { !it.online }) "Aguardando alguém voltar…" else "Só você no canal",
                style = MaterialTheme.typography.bodyMedium,
                color = CreamMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        else -> Unit
    }
}
