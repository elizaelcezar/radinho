package app.radinho.ptt.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.radinho.ptt.ui.components.copyToClipboard
import app.radinho.ptt.ui.theme.Bg
import app.radinho.ptt.ui.theme.Cream
import app.radinho.ptt.ui.theme.CreamMuted
import app.radinho.ptt.ui.theme.Orange
import app.radinho.ptt.ui.theme.Surface1
import app.radinho.ptt.ui.theme.Surface2
import androidx.compose.ui.text.font.FontWeight

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun RadinhoApp(vm: RadinhoViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.restoreActiveChannelsIfNeeded()
        vm.events.collect { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    // Tela ligada enquanto o usuário está vendo o canal.
    val inChannel = state.screen == Screen.CHANNEL
    DisposableEffect(inChannel) {
        if (inChannel) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (inChannel) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // ---------- Permissões em tempo de execução ----------
    var pendingPermissionAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingRequired by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingAll by remember { mutableStateOf<List<String>>(emptyList()) }
    var showPermissionDialog by remember { mutableStateOf(false) }
    var dialogNeedsBluetooth by remember { mutableStateOf(false) }
    var deniedAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var deniedRequired by remember { mutableStateOf<List<String>>(emptyList()) }
    var deniedAll by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingNameAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var nameDraft by remember { mutableStateOf("") }
    var pendingNewRoom by remember { mutableStateOf<Pair<String, Mode>?>(null) }

    fun withName(action: () -> Unit) {
        if (state.name.isNotBlank()) action() else pendingNameAction = action
    }

    fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun finishGranted(all: List<String>, action: (() -> Unit)?) {
        if (Build.VERSION.SDK_INT >= 33 &&
            Manifest.permission.POST_NOTIFICATIONS in all &&
            !isGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            vm.showEvent("Notificações desativadas: o canal ativo fica oculto na barra de notificações.")
        }
        deniedAction = null
        deniedRequired = emptyList()
        deniedAll = emptyList()
        action?.invoke()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val action = pendingPermissionAction
        val required = pendingRequired
        val all = pendingAll
        pendingPermissionAction = null
        pendingRequired = emptyList()
        pendingAll = emptyList()
        if (required.all { isGranted(it) }) {
            showPermissionDialog = false
            finishGranted(all, action)
        } else {
            deniedAction = action
            deniedRequired = required
            deniedAll = all
            dialogNeedsBluetooth = required.any { it == Manifest.permission.BLUETOOTH_CONNECT }
            showPermissionDialog = true
        }
    }

    fun launchPermissions(all: List<String>, required: List<String>, action: () -> Unit) {
        val distinctAll = all.distinct()
        val missing = distinctAll.filterNot { isGranted(it) }
        if (missing.isEmpty()) {
            action()
            return
        }
        pendingRequired = required
        pendingAll = distinctAll
        pendingPermissionAction = action
        permissionLauncher.launch(missing.toTypedArray())
    }

    /** Microfone (obrigatório) + notificações (opcional, API 33+) + permissões extras do modo. */
    fun withChannelPermissions(extraRequired: List<String> = emptyList(), action: () -> Unit) {
        val required = (listOf(Manifest.permission.RECORD_AUDIO) + extraRequired).distinct()
        val optional = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
        launchPermissions(required + optional, required, action)
    }

    // ---------- Bluetooth: permissão + ativação ----------
    var pendingEnableAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val action = pendingEnableAction
        pendingEnableAction = null
        if (result.resultCode == Activity.RESULT_OK) {
            action?.invoke()
        } else {
            vm.showEvent("Ative o Bluetooth para usar este modo.")
        }
    }

    // No Automático o Bluetooth é opcional: se recusar/desligar, Wi‑Fi local e Internet seguem.
    var pendingAutoEnableAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val enableBluetoothAutoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val action = pendingAutoEnableAction
        pendingAutoEnableAction = null
        action?.invoke()
    }

    fun startAutoChannel(code: String?) {
        val action = { vm.startAutoChannel(code) }
        val all = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        withName {
            launchPermissions(all, listOf(Manifest.permission.RECORD_AUDIO)) {
                val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                val btAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    isGranted(Manifest.permission.BLUETOOTH_CONNECT)
                val btEnabled = try {
                    adapter?.isEnabled == true
                } catch (_: SecurityException) {
                    false
                }
                if (adapter != null && btAllowed && !btEnabled) {
                    pendingAutoEnableAction = action
                    try {
                        enableBluetoothAutoLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    } catch (_: Exception) {
                        pendingAutoEnableAction = null
                        action()
                    }
                } else {
                    action()
                }
            }
        }
    }

    fun withBluetooth(action: () -> Unit) {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null) {
            vm.showEvent("Este aparelho não tem Bluetooth.")
            return
        }
        val connectPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }
        launchPermissions(connectPermissions, connectPermissions) {
            val enabled = try {
                adapter.isEnabled
            } catch (_: SecurityException) {
                false
            }
            if (enabled) {
                action()
            } else {
                pendingEnableAction = action
                try {
                    enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (_: Exception) {
                    pendingEnableAction = null
                    vm.showEvent("Ative o Bluetooth nos ajustes do aparelho.")
                }
            }
        }
    }

    // Segundo plano (ON_STOP): para apenas a captura; o serviço em primeiro plano continua o canal.
    var joinSheet by remember { mutableStateOf<Mode?>(null) }
    var localJoin by remember { mutableStateOf(false) }
    val currentJoinSheet by rememberUpdatedState(joinSheet)
    val currentLocalJoin by rememberUpdatedState(localJoin)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
                Lifecycle.Event.ON_RESUME -> {
                    vm.restoreActiveChannelsIfNeeded()
                    vm.refreshUpdateOnForeground()
                    if (currentJoinSheet == Mode.BLUETOOTH || currentLocalJoin) vm.refreshPairedDevices()
                    // Voltou dos ajustes com as permissões concedidas: retoma a ação pendente.
                    val action = deniedAction
                    if (action != null && deniedRequired.isNotEmpty() && deniedRequired.all { isGranted(it) }) {
                        showPermissionDialog = false
                        finishGranted(deniedAll, action)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openBluetoothSettings = {
        try {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: Exception) {
            vm.showEvent("Não foi possível abrir os Ajustes de Bluetooth.")
        }
    }

    fun createRoomAndEnter(mode: Mode) {
        when (mode) {
            Mode.AUTO, Mode.INTERNET -> withName {
                // Primeiro mostra o código no modal; só cria/abre após confirmar.
                pendingNewRoom = vm.previewRoomCode() to Mode.AUTO
            }
            Mode.WIFI -> withName { withChannelPermissions { vm.startWifiHost() } }
            Mode.BLUETOOTH -> withName {
                withBluetooth { withChannelPermissions { vm.startBluetoothHost() } }
            }
        }
    }

    val bluetoothConnect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        emptyList()
    }

    BackHandler(enabled = state.screen == Screen.CHANNEL) { vm.minimizeChannel() }
    BackHandler(enabled = state.screen == Screen.SETTINGS) { vm.closeSettings() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg),
    ) {
        AnimatedContent(
            targetState = state.screen,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.HOME -> HomeScreen(
                    state = state,
                    onSelectMode = vm::selectMode,
                    onRoomChange = vm::setRoomInput,
                    onCreateRoom = { mode -> createRoomAndEnter(mode) },
                    onSelectRoom = vm::selectRoom,
                    onEnterInternet = {
                        withName { withChannelPermissions { vm.startInternetChannel() } }
                    },
                    onOpenSettings = vm::openSettings,
                    onOpenContacts = vm::openContacts,
                    onOpenWifiHost = {
                        withName { withChannelPermissions { vm.startWifiHost() } }
                    },
                    onOpenWifiJoin = { withName { joinSheet = Mode.WIFI } },
                    onOpenBluetoothHost = {
                        withName {
                            withBluetooth {
                                withChannelPermissions { vm.startBluetoothHost() }
                            }
                        }
                    },
                    onOpenBluetoothJoin = {
                        withName {
                            withBluetooth {
                                vm.refreshPairedDevices()
                                joinSheet = Mode.BLUETOOTH
                            }
                        }
                    },
                    onOpenLocalJoin = { withName { localJoin = true } },
                    onOpenChannel = { key -> vm.openChannel(key) },
                    onEndChannel = { key -> vm.leaveChannel(key) },
                    onDeleteChannel = { key -> vm.deleteRoom(key) },
                    onEnterAuto = { code -> startAutoChannel(code) },
                    update = state.update,
                    onDownloadUpdate = vm::downloadUpdate,
                    onToggleRoomMuted = vm::setRoomMuted,
                )

                Screen.CHANNEL -> {
                    val channel = state.channel
                    if (channel != null) {
                        ChannelScreen(
                            channel = channel,
                            channels = state.channels.ifEmpty { listOf(channel) },
                            tapToTalk = state.tapToTalk,
                            pttHintSeen = state.pttHintSeen,
                            onMinimize = vm::minimizeChannel,
                            onPressStart = vm::startTalking,
                            onPressEnd = vm::stopTalking,
                            onToggle = vm::toggleTalking,
                            onSelectDirectTarget = vm::setDirectTarget,
                            onKickPeer = vm::kickPeer,
                            onBlockPeer = vm::blockPeer,
                            onDeleteRoom = vm::deleteRoom,
                            onSelectChannel = vm::selectActiveChannel,
                            onChangeConnection = { mode ->
                                when (mode) {
                                    Mode.WIFI -> withChannelPermissions { vm.changeChannelConnection(mode) }
                                    Mode.BLUETOOTH -> withName {
                                        withBluetooth { withChannelPermissions { vm.changeChannelConnection(mode) } }
                                    }
                                    else -> vm.changeChannelConnection(mode)
                                }
                            },
                            onCopy = { text, message ->
                                copyToClipboard(context, text, "Radinho")
                                vm.showEvent(message)
                            },
                        )
                    } else {
                        Box(Modifier.fillMaxSize().background(Bg))
                    }
                }

                Screen.CONTACTS -> ContactsScreen(
                    state = state,
                    onBack = vm::closeContacts,
                    onCall = vm::callContact,
                    onOpenChannel = vm::openContactChannel,
                )

                Screen.SETTINGS -> SettingsScreen(
                    state = state,
                    onBack = vm::closeSettings,
                    onNameChange = vm::updateName,
                    onTapToTalkChange = vm::setTapToTalk,
                    onUiSoundsChange = vm::setUiSounds,
                    onCheckUpdate = { vm.checkForUpdate(manual = true) },
                    onDownloadUpdate = vm::downloadUpdate,
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Surface2,
                contentColor = Cream,
                shape = RoundedCornerShape(16.dp),
            )
        }
    }

    // ---------- Folhas de entrada em canal ----------
    if (state.screen == Screen.HOME) {
        when (joinSheet) {
            Mode.WIFI -> WifiJoinSheet(
                state = state,
                onDismiss = { joinSheet = null },
                onDiscover = vm::startWifiDiscovery,
                onStopDiscover = vm::stopWifiDiscovery,
                onConnectHost = { host ->
                    withName {
                        joinSheet = null
                        withChannelPermissions { vm.startWifiClient(host.host, host.port, host.name) }
                    }
                },
                onConnectManual = { host, port ->
                    withName {
                        joinSheet = null
                        withChannelPermissions { vm.startWifiClient(host, port, null) }
                    }
                },
            )

            Mode.BLUETOOTH -> BluetoothJoinSheet(
                state = state,
                onDismiss = { joinSheet = null },
                onRefresh = vm::refreshPairedDevices,
                onOpenBluetoothSettings = openBluetoothSettings,
                onSelectDevice = { device ->
                    withName {
                        joinSheet = null
                        withChannelPermissions(extraRequired = bluetoothConnect) {
                            vm.startBluetoothClient(device.address, device.name)
                        }
                    }
                },
            )

            else -> Unit
        }
    }

    if (state.screen == Screen.HOME && localJoin) {
        LocalJoinSheet(
            state = state,
            initialTab = Mode.WIFI,
            onDismiss = {
                localJoin = false
                vm.stopWifiDiscovery()
            },
            onDiscover = vm::startWifiDiscovery,
            onStopDiscover = vm::stopWifiDiscovery,
            onConnectHost = { host ->
                withName {
                    localJoin = false
                    withChannelPermissions { vm.startWifiClient(host.host, host.port, host.name) }
                }
            },
            onConnectManual = { host, port ->
                withName {
                    localJoin = false
                    withChannelPermissions { vm.startWifiClient(host, port, null) }
                }
            },
            onRefreshPaired = vm::refreshPairedDevices,
            onOpenBluetoothSettings = openBluetoothSettings,
            onSelectDevice = { device ->
                withName {
                    localJoin = false
                    withChannelPermissions(extraRequired = bluetoothConnect) {
                        vm.startBluetoothClient(device.address, device.name)
                    }
                }
            },
        )
    }

    if (state.name.isBlank() || pendingNameAction != null) {
        val trimmed = nameDraft.trim()
        val canConfirm = trimmed.isNotEmpty()
        AlertDialog(
            onDismissRequest = {
                if (state.name.isNotBlank()) pendingNameAction = null
            },
            containerColor = Surface1,
            titleContentColor = Cream,
            textContentColor = CreamMuted,
            title = { Text("Como você quer aparecer?") },
            text = {
                Column {
                    Text(
                        "Defina seu nome antes de entrar nos canais. Ele aparece para os outros participantes.",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = CreamMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it.take(20) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("Seu nome") },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Cream,
                            unfocusedTextColor = Cream,
                            focusedContainerColor = Surface2,
                            unfocusedContainerColor = Surface2,
                            cursorColor = Orange,
                            focusedBorderColor = Orange,
                            unfocusedBorderColor = Surface2,
                            focusedPlaceholderColor = CreamMuted,
                            unfocusedPlaceholderColor = CreamMuted,
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = {
                            if (canConfirm) {
                                vm.updateName(trimmed)
                                val act = pendingNameAction
                                pendingNameAction = null
                                act?.invoke()
                            }
                        }),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canConfirm,
                    onClick = {
                        vm.updateName(trimmed)
                        val act = pendingNameAction
                        pendingNameAction = null
                        act?.invoke()
                    },
                ) {
                    Text("Continuar", color = if (canConfirm) Orange else CreamMuted, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    pendingNewRoom?.let { (code, mode) ->
        AlertDialog(
            onDismissRequest = { pendingNewRoom = null },
            containerColor = Surface1,
            titleContentColor = Cream,
            textContentColor = CreamMuted,
            title = { Text("Criar canal") },
            text = {
                Column {
                    Text(
                        text = "Código do canal",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = CreamMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = code,
                        style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 4.sp,
                        color = Orange,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Confirme para criar e abrir o canal. Compartilhe este código com quem vai participar.",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = CreamMuted,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val created = vm.createRoom(mode, code)
                        pendingNewRoom = null
                        startAutoChannel(created)
                    },
                ) {
                    Text("Criar e abrir", color = Orange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingNewRoom = null }) {
                    Text("Cancelar", color = CreamMuted)
                }
            },
        )
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionDialog = false },
            containerColor = Surface1,
            titleContentColor = Cream,
            textContentColor = CreamMuted,
            title = { Text("Permissão necessária") },
            text = {
                Text(
                    if (dialogNeedsBluetooth) {
                        "O Radinho precisa do microfone para transmitir sua voz e do Bluetooth para este modo. Você pode liberar as permissões nos ajustes do aparelho."
                    } else {
                        "O Radinho precisa do microfone para transmitir sua voz. Você pode liberar a permissão nos ajustes do aparelho."
                    }
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        val action = deniedAction
                        val required = deniedRequired
                        val all = deniedAll
                        showPermissionDialog = false
                        deniedAction = null
                        deniedRequired = emptyList()
                        deniedAll = emptyList()
                        if (action == null) return@TextButton
                        val missing = all.distinct().filterNot { isGranted(it) }
                        if (missing.isEmpty()) {
                            finishGranted(all, action)
                        } else {
                            pendingRequired = required
                            pendingAll = all
                            pendingPermissionAction = action
                            permissionLauncher.launch(missing.toTypedArray())
                        }
                    }) {
                        Text("Tentar novamente", color = Orange)
                    }
                    TextButton(onClick = {
                        showPermissionDialog = false
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                            )
                        }
                    }) {
                        Text("Abrir ajustes", color = CreamMuted)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPermissionDialog = false
                    deniedAction = null
                    deniedRequired = emptyList()
                    deniedAll = emptyList()
                }) {
                    Text("Agora não", color = CreamMuted)
                }
            },
        )
    }
}
