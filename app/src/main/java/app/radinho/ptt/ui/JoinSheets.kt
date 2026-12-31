package app.radinho.ptt.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.ui.components.PrimaryButton
import app.radinho.ptt.ui.components.SecondaryButton
import app.radinho.ptt.ui.components.SectionLabel
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.ErrorRed
import app.radinho.ptt.ui.theme.Mint
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.OutlineDark
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2

private val sheetFieldColors
    @Composable get() = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Cream,
        unfocusedTextColor = Cream,
        focusedContainerColor = Surface1,
        unfocusedContainerColor = Surface1,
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


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiJoinSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onDiscover: () -> Unit,
    onStopDiscover: () -> Unit,
    onConnectHost: (Discovery.HostInfo) -> Unit,
    onConnectManual: (host: String, port: Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = Cream,
        dragHandle = { BottomSheetDefaults.DragHandle(color = OutlineDark) },
    ) {
        WifiJoinContent(
            state = state,
            onDiscover = onDiscover,
            onStopDiscover = onStopDiscover,
            onConnectHost = onConnectHost,
            onConnectManual = onConnectManual,
        )
    }
}

@Composable
private fun WifiJoinContent(
    state: UiState,
    onDiscover: () -> Unit,
    onStopDiscover: () -> Unit,
    onConnectHost: (Discovery.HostInfo) -> Unit,
    onConnectManual: (host: String, port: Int) -> Unit,
) {
    var manual by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    val pasted = remember { clipboard.getText()?.text?.let { extractHostCandidate(it) } }

    LaunchedEffect(Unit) { onDiscover() }
    DisposableEffect(Unit) { onDispose { onStopDiscover() } }

    fun submitManual() {
        val parsed = Discovery.parseHostPort(manual)
        if (parsed == null) {
            manualError = "Endereço inválido. Use algo como 192.168.0.10 ou 192.168.0.10:8989."
        } else {
            manualError = null
            focusManager.clearFocus()
            onConnectManual(parsed.host, parsed.port)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Text(
            text = "Entrar em um canal",
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp),
            color = Cream,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Wi-Fi local · mesma rede ou hotspot",
            style = MaterialTheme.typography.bodyMedium,
            color = CreamMuted,
        )
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.discovery.searching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = Mint,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text("Buscando canais na rede…", style = MaterialTheme.typography.bodyMedium, color = CreamMuted)
            } else {
                Text(
                    text = when {
                        state.discovery.hosts.isNotEmpty() -> "Toque em um canal para entrar"
                        else -> "Nenhum canal encontrado ainda"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = CreamMuted,
                )
            }
        }

        state.discovery.hosts.forEach { host ->
            HostRow(
                icon = Icons.Rounded.Wifi,
                title = host.name,
                subtitle = "${host.host}:${host.port}",
                iconTint = Mint,
                onClick = {
                    focusManager.clearFocus()
                    onConnectHost(host)
                },
            )
        }
        state.discovery.error?.let { error ->
            Spacer(Modifier.height(8.dp))
            Text(error, style = MaterialTheme.typography.bodySmall, color = ErrorRed)
        }
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            text = "Buscar canais",
            onClick = onDiscover,
            enabled = !state.discovery.searching,
            icon = Icons.Rounded.Refresh,
        )

        Spacer(Modifier.height(22.dp))
        SectionLabel("Ou digite o endereço")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = manual,
            onValueChange = {
                manual = it
                manualError = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("IP ou IP:porta") },
            placeholder = { Text("192.168.0.10 ou 192.168.0.10:8989") },
            isError = manualError != null,
            supportingText = {
                Text(manualError ?: "Porta padrão: 8989")
            },
            shape = RoundedCornerShape(18.dp),
            colors = sheetFieldColors,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submitManual() }),
        )
        if (pasted != null && pasted != manual) {
            Spacer(Modifier.height(6.dp))
            SecondaryButton(
                text = "Colar $pasted",
                onClick = {
                    manual = pasted
                    manualError = null
                },
                icon = Icons.Rounded.ContentPaste,
            )
        }
        Spacer(Modifier.height(8.dp))
        PrimaryButton(
            text = "Entrar",
            onClick = { submitManual() },
            enabled = manual.isNotBlank(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

private fun extractHostCandidate(text: String): String? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    Regex("""(?:\d{1,3}\.){3}\d{1,3}(?::\d{2,5})?""").find(trimmed)?.let { return it.value }
    return if (Discovery.parseHostPort(trimmed) != null) trimmed.take(64) else null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothJoinSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onSelectDevice: (PairedDevice) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = Cream,
        dragHandle = { BottomSheetDefaults.DragHandle(color = OutlineDark) },
    ) {
        BluetoothJoinContent(
            state = state,
            onRefresh = onRefresh,
            onOpenBluetoothSettings = onOpenBluetoothSettings,
            onSelectDevice = onSelectDevice,
        )
    }
}

@Composable
private fun BluetoothJoinContent(
    state: UiState,
    onRefresh: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onSelectDevice: (PairedDevice) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding(),
    ) {
        Text(
            text = "Entrar em um canal",
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp),
            color = Cream,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Bluetooth · aparelhos já pareados",
            style = MaterialTheme.typography.bodyMedium,
            color = CreamMuted,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Escolha o aparelho que está com o canal aberto. O pareamento é feito nos Ajustes de Bluetooth do sistema.",
            style = MaterialTheme.typography.bodySmall,
            color = CreamMuted,
        )
        Spacer(Modifier.height(14.dp))

        when {
            state.pairedDevicesError != null -> {
                Text(state.pairedDevicesError, style = MaterialTheme.typography.bodyMedium, color = ErrorRed)
            }
            !state.pairedDevicesLoaded -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Carregando aparelhos pareados…", style = MaterialTheme.typography.bodyMedium, color = CreamMuted)
                }
            }
            state.pairedDevices.isEmpty() -> {
                Text(
                    text = "Nenhum aparelho pareado encontrado. Toque em Abrir Ajustes de Bluetooth, pareie com o outro celular e volte.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CreamMuted,
                )
            }
            else -> {
                state.pairedDevices.forEach { device ->
                    HostRow(
                        icon = Icons.Rounded.Bluetooth,
                        title = device.name,
                        subtitle = device.address,
                        iconTint = Orange,
                        onClick = { onSelectDevice(device) },
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = "Abrir Ajustes de Bluetooth",
                onClick = onOpenBluetoothSettings,
                icon = Icons.Rounded.BluetoothSearching,
            )
            SecondaryButton(
                text = "Buscar canais",
                onClick = onRefresh,
                icon = Icons.Rounded.Refresh,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Busca local unificada: Wi-Fi (rede/hotspot) e Bluetooth (aparelhos pareados). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalJoinSheet(
    state: UiState,
    initialTab: Mode,
    onDismiss: () -> Unit,
    onDiscover: () -> Unit,
    onStopDiscover: () -> Unit,
    onConnectHost: (Discovery.HostInfo) -> Unit,
    onConnectManual: (host: String, port: Int) -> Unit,
    onRefreshPaired: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onSelectDevice: (PairedDevice) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableStateOf(if (initialTab == Mode.BLUETOOTH) Mode.BLUETOOTH else Mode.WIFI) }
    LaunchedEffect(tab) {
        if (tab == Mode.BLUETOOTH) onRefreshPaired()
    }
    DisposableEffect(Unit) { onDispose { onStopDiscover() } }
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
                .padding(horizontal = 20.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetTabButton(
                    label = "Wi-Fi",
                    icon = Icons.Rounded.Wifi,
                    selected = tab == Mode.WIFI,
                    onClick = { tab = Mode.WIFI },
                    modifier = Modifier.weight(1f),
                )
                SheetTabButton(
                    label = "Bluetooth",
                    icon = Icons.Rounded.Bluetooth,
                    selected = tab == Mode.BLUETOOTH,
                    onClick = { tab = Mode.BLUETOOTH },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            if (tab == Mode.WIFI) {
                WifiJoinContent(
                    state = state,
                    onDiscover = onDiscover,
                    onStopDiscover = onStopDiscover,
                    onConnectHost = onConnectHost,
                    onConnectManual = onConnectManual,
                )
            } else {
                BluetoothJoinContent(
                    state = state,
                    onRefresh = onRefreshPaired,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onSelectDevice = onSelectDevice,
                )
            }
        }
    }
}

@Composable
private fun SheetTabButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) Orange.copy(alpha = 0.18f) else Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) Orange else CreamMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) Orange else CreamMuted,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}


@Composable
private fun HostRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Surface2,
        border = BorderStroke(1.dp, OutlineDark),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(Surface1, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Cream,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = CreamMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = CreamMuted,
            )
        }
    }
}
