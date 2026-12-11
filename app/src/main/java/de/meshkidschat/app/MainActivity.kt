@file:OptIn(ExperimentalMaterial3Api::class)

package de.meshkidschat.app

import android.Manifest
import android.os.Build
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Battery3Bar
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private lateinit var bleManager: MeshCoreBleManager
    private lateinit var pinManager: AdminPinManager
    private val pendingOpenTargetId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        bleManager = MeshCoreForegroundService.getOrCreateSharedManager(applicationContext)
        pinManager = AdminPinManager(this)
        ChatThemeManager.init(this)
        AvatarSelectionManager.init(this)
        if (!bleManager.isManualDisconnect() && bleManager.hasSavedConnectionTarget()) {
            MeshCoreForegroundService.startService(applicationContext)
        }
        consumeOpenTargetIntent(intent)

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1E88E5),
                    secondary = Color(0xFF2E7D32),
                    background = Color(0xFFF4F8FB)
                )
            ) {
                MeshKidsApp(bleManager, pinManager, pendingOpenTargetId)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenTargetIntent(intent)
    }

    private fun consumeOpenTargetIntent(srcIntent: Intent?) {
        val targetId = srcIntent?.getStringExtra("open_target_id")?.trim()
        if (!targetId.isNullOrEmpty()) {
            pendingOpenTargetId.value = targetId
            srcIntent.removeExtra("open_target_id")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshKidsApp(
    bleManager: MeshCoreBleManager,
    pinManager: AdminPinManager,
    pendingOpenTargetId: kotlinx.coroutines.flow.StateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null)
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionsGranted by remember { mutableStateOf(false) }

    fun checkBlePermissionsGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                bleManager.appContext,
                Manifest.permission.BLUETOOTH_SCAN
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    bleManager.appContext,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                bleManager.appContext,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    val permContext = androidx.compose.ui.platform.LocalContext.current
    val connModeForPerms by bleManager.connectionMode.collectAsState()
    // Nach einer Ablehnung: System fragt nicht mehr, nur noch die App-Einstellungen helfen
    var permNeedsSettings by remember { mutableStateOf(false) }

    fun requiredPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun missingPermissions(): List<String> = requiredPermissions().filter {
        androidx.core.content.ContextCompat.checkSelfPermission(bleManager.appContext, it) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun findActivity(): android.app.Activity? {
        var c: android.content.Context? = permContext
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) return c
            c = c.baseContext
        }
        return null
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val allOk = checkBlePermissionsGranted()
        permissionsGranted = allOk
        val activity = findActivity()
        // Fehlt noch etwas und zeigt das System keine Begründung mehr, ist es dauerhaft verweigert
        permNeedsSettings = !allOk && activity != null && missingPermissions().none {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
        if (!bleManager.isManualDisconnect() && bleManager.hasSavedConnectionTarget()) {
            MeshCoreForegroundService.startService(bleManager.appContext)
        }
        if (allOk && !bleManager.isManualDisconnect()) {
            bleManager.autoConnectIfSaved()
        }
    }

    // Beim Drehen wird die Activity neu erzeugt: nur einmal pro Instanz und nur fehlende Rechte anfragen
    var permissionsRequested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        permissionsGranted = checkBlePermissionsGranted()
        if (!bleManager.isManualDisconnect() && bleManager.hasSavedConnectionTarget()) {
            MeshCoreForegroundService.startService(bleManager.appContext)
        }
        if (permissionsGranted && !bleManager.isManualDisconnect()) {
            bleManager.autoConnectIfSaved()
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty() && !permissionsRequested) {
            permissionsRequested = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    DisposableEffect(lifecycleOwner, permissionsGranted) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                // Rechte können in den App-Einstellungen geändert worden sein
                permissionsGranted = checkBlePermissionsGranted()
                if (permissionsGranted) {
                    permNeedsSettings = false
                    bleManager.autoConnectIfSaved()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isConnected by bleManager.isConnected.collectAsState()
    val connectionState by bleManager.connectionState.collectAsState()
    val allContacts by bleManager.contacts.collectAsState()
    val allChannels by bleManager.channels.collectAsState()
    val unreadTargetIds by bleManager.unreadTargetIds.collectAsState()
    val alertCounter by bleManager.incomingAlertCounter.collectAsState()
    val messages by bleManager.messages.collectAsState()
    val batteryPercent by bleManager.deviceBatteryPercent.collectAsState()
    val batteryMilliVolts by bleManager.deviceBatteryMilliVolts.collectAsState()
    val batteryUpdatedAtMs by bleManager.deviceBatteryUpdatedAtMs.collectAsState()
    val deviceNodeName by bleManager.deviceNodeName.collectAsState()
    var showBatteryInfoDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isConnected, batteryUpdatedAtMs) {
        if (!isConnected) return@LaunchedEffect
        while (true) {
            bleManager.expireStaleBatteryIfNeeded()
            delay(15_000L)
        }
    }

    val allowedTargets = remember(allContacts, allChannels, messages, unreadTargetIds) {
        val channelTargets = allChannels.filter { it.isAllowedForKid }.map {
            ChatTarget(
                type = ChatTargetType.CHANNEL,
                id = "ch_${it.index}",
                title = it.displayName,
                channel = it
            )
        }
        val contactTargets = allContacts.filter { it.isAllowedForKid }.map {
            ChatTarget(
                type = ChatTargetType.CONTACT,
                id = it.pubKeyPrefixHex,
                title = it.displayName,
                contact = it
            )
        }
        val latestTsByTarget = mutableMapOf<String, Long>()
        for (m in messages) {
            val prev = latestTsByTarget[m.targetId]
            if (prev == null || m.timestamp > prev) {
                latestTsByTarget[m.targetId] = m.timestamp
            }
        }
        (channelTargets + contactTargets).sortedWith(
            compareByDescending<ChatTarget> { unreadTargetIds.contains(it.id) }
                .thenByDescending { latestTsByTarget[it.id] ?: 0L }
        )
    }

    val quickReplies by bleManager.quickReplies.collectAsState()
    val roomLoginMap by bleManager.roomLogin.collectAsState()

    val requestedTargetId by pendingOpenTargetId.collectAsState()
    var selectedTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(requestedTargetId, allowedTargets) {
        val reqId = requestedTargetId
        if (!reqId.isNullOrEmpty() && allowedTargets.any { it.id == reqId }) {
            selectedTargetId = reqId
            if (pendingOpenTargetId is kotlinx.coroutines.flow.MutableStateFlow<String?>) {
                pendingOpenTargetId.value = null
            }
        }
    }
    val selectedTarget = remember(selectedTargetId, allowedTargets) {
        allowedTargets.firstOrNull { it.id == selectedTargetId }
    }

    val allowedTargetIds = remember(allowedTargets) {
        allowedTargets.map { it.id }.toSet()
    }
    val visibleUnreadTargetIds = remember(unreadTargetIds, allowedTargetIds) {
        unreadTargetIds.intersect(allowedTargetIds)
    }

    var showPinDialog by remember { mutableStateOf(false) }
    var showAdminSettings by remember { mutableStateOf(false) }
    // Name aus dem Gruppenchat (5 s gehalten): wird nach der PIN-Abfrage im Admin-Bereich als Alias-Vorlage eingetragen
    var pendingAliasName by remember { mutableStateOf<String?>(null) }

    // Aktiver Chat nur solange die App sichtbar ist: bei gesperrtem Handy oder im Hintergrund
    // soll eine neue Nachricht Ton und Benachrichtigung auslösen. Admin-Bereich und PIN-Dialog
    // schließen sich beim Verlassen, damit "Zuletzt verwendet" nicht ohne PIN in den Admin-Bereich führt.
    // (Ein Permission-Dialog löst nur ON_PAUSE aus, kein ON_STOP.)
    DisposableEffect(lifecycleOwner, selectedTarget?.id) {
        val activeId = selectedTarget?.id
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            bleManager.setActiveChatTargetId(activeId)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> bleManager.setActiveChatTargetId(activeId)
                Lifecycle.Event.ON_STOP -> {
                    bleManager.setActiveChatTargetId(null)
                    showAdminSettings = false
                    showPinDialog = false
                    // Keine alte Alias-Vorlage beim nächsten Öffnen des Admin-Bereichs
                    pendingAliasName = null
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (activeId != null) {
                bleManager.setActiveChatTargetId(null)
            }
        }
    }

    val languageContext = androidx.compose.ui.platform.LocalContext.current

    // Bei Sprachwechsel: Standard-Schnelltexte in der neuen Sprache anzeigen
    LaunchedEffect(AppLanguage.current) {
        bleManager.onLanguageChanged()
    }

    BackHandler(enabled = showAdminSettings || showPinDialog || selectedTargetId != null) {
        when {
            showAdminSettings -> {
                showAdminSettings = false
                pendingAliasName = null
            }
            showPinDialog -> {
                showPinDialog = false
                pendingAliasName = null
            }
            selectedTargetId != null -> selectedTargetId = null
        }
    }

    if (showBatteryInfoDialog) {
        val diagText = when {
            !isConnected -> tr("Keine aktive Verbindung zum Funkgerät ({0}).", connectionState)
            batteryMilliVolts == null || batteryPercent == null ->
                tr("Noch keine gültige Akku-Antwort vom Funkgerät erhalten.")
            else -> {
                val voltsFormatted = "%.2f V".format(batteryMilliVolts!! / 1000f)
                val ageSec = batteryUpdatedAtMs?.let { ((System.currentTimeMillis() - it) / 1000L).coerceAtLeast(0L) }
                val ageInfo = if (ageSec != null) tr(" (vor {0}s aktualisiert)", ageSec) else ""
                tr("Akkustand: {0}% ({1}){2}", batteryPercent, voltsFormatted, ageInfo)
            }
        }
        AlertDialog(
            onDismissRequest = { showBatteryInfoDialog = false },
            title = { Text(tr("Funkgerät-Akku")) },
            text = { Text(diagText) },
            confirmButton = {
                TextButton(onClick = { showBatteryInfoDialog = false }) {
                    Text("OK")
                }
            }
        )
    }

    if (showPinDialog) {
        AdminPinDialog(
            pinManager = pinManager,
            onDismiss = {
                showPinDialog = false
                pendingAliasName = null
            },
            onUnlocked = {
                showPinDialog = false
                showAdminSettings = true
                // Beim ersten Öffnen des Admin-Bereichs gilt die angezeigte Sprache als gewählt
                AppLanguage.confirmCurrent(languageContext)
            }
        )
    }

    if (showAdminSettings) {
        AdminSettingsScreen(
            bleManager = bleManager,
            pinManager = pinManager,
            checkBlePermissionsGranted = { checkBlePermissionsGranted() },
            requestBlePermissions = { perms -> permissionLauncher.launch(perms) },
            prefillAliasName = pendingAliasName,
            onBack = {
                showAdminSettings = false
                pendingAliasName = null
            }
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
        topBar = {
            Column {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selectedTarget != null) {
                            IconButton(onClick = { selectedTargetId = null }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Zurück"), tint = Color.White)
                            }
                        }
                        Column {
                            Text(
                                text = selectedTarget?.title ?: tr("Meine Nachrichten"),
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp,
                                color = Color.White
                            )
                            Text(
                                text = if (isConnected) tr("Funkgerät bereit") else connectionState,
                                fontSize = 13.sp,
                                color = if (isConnected) Color(0xFFB9F6CA) else Color(0xFFFFCDD2)
                            )
                        }
                    }
                },
                actions = {
                    val hasOtherUnread = remember(visibleUnreadTargetIds, selectedTarget?.id) {
                        visibleUnreadTargetIds.any { it != selectedTarget?.id }
                    }
                    if (hasOtherUnread) {
                        var beaconAngle by remember { mutableFloatStateOf(0f) }
                        LaunchedEffect(hasOtherUnread) {
                            while (true) {
                                beaconAngle = (beaconAngle + 15f) % 360f
                                delay(40L)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { selectedTargetId = null },
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                                val center = this.center
                                val outerRadius = size.minDimension / 2f
                                drawCircle(
                                    color = Color(0xFFFF5252).copy(alpha = 0.25f),
                                    radius = outerRadius,
                                    center = center
                                )
                                drawArc(
                                    color = Color(0xFFFFEB3B).copy(alpha = 0.92f),
                                    startAngle = beaconAngle - 35f,
                                    sweepAngle = 70f,
                                    useCenter = true
                                )
                                drawArc(
                                    color = Color(0xFFFF7043).copy(alpha = 0.78f),
                                    startAngle = (beaconAngle + 180f) - 30f,
                                    sweepAngle = 60f,
                                    useCenter = true
                                )
                                drawCircle(
                                    color = Color(0xFFD50000),
                                    radius = outerRadius * 0.34f,
                                    center = center
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = outerRadius * 0.14f,
                                    center = center
                                )
                            }
                        }
                    }
                    val pct = if (isConnected) batteryPercent else null
                    val batteryColor = when {
                        pct == null -> Color(0xFFB0BEC5)
                        pct <= 30 -> Color(0xFFFF5252)
                        else -> Color(0xFF69F0AE)
                    }
                    val batteryIcon = when {
                        pct == null -> Icons.Default.Battery3Bar
                        pct <= 30 -> Icons.Default.BatteryAlert
                        pct <= 70 -> Icons.Default.Battery3Bar
                        else -> Icons.Default.BatteryFull
                    }
                    val batteryDesc = when {
                        pct == null -> tr("Akku nicht verfügbar")
                        else -> tr("Akku {0} Prozent", pct)
                    }
                    Box(
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable { showBatteryInfoDialog = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = batteryIcon,
                            contentDescription = batteryDesc,
                            tint = batteryColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = { showPinDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = tr("Admin-Einstellungen"),
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
            // Im WLAN-Modus sind keine Bluetooth-Rechte nötig
            if (connModeForPerms != "WIFI" && !permissionsGranted) {
                Surface(color = Color(0xFFFFF3E0), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("Bluetooth-Berechtigung fehlt. Bitte einen Erwachsenen fragen."),
                            color = Color(0xFFE65100),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            if (permNeedsSettings) {
                                val intent = Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", permContext.packageName, null)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                permContext.startActivity(intent)
                            } else {
                                permissionLauncher.launch(missingPermissions().toTypedArray())
                            }
                        }) {
                            Text(tr("Erlauben"))
                        }
                    }
                }
            }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (selectedTarget == null) {
                KidTargetListScreen(
                    targets = allowedTargets,
                    messages = messages,
                    unreadTargetIds = visibleUnreadTargetIds,
                    alertCounter = alertCounter,
                    onSelectTarget = {
                        selectedTargetId = it.id
                        bleManager.markTargetRead(it.id)
                    }
                )
            } else {
                val lastReadTimestamps by bleManager.lastReadTimestamps.collectAsState()
                val chatOpenCutoffTs = remember(selectedTarget.id) {
                    lastReadTimestamps[selectedTarget.id] ?: 0L
                }
                val orderedTargetMessages = remember(messages, selectedTarget.id) {
                    val forTarget = messages.filter { it.targetId == selectedTarget.id }
                    // Roomserver: Reihenfolge wie auf dem Server (Beitrags-Zeitstempel), abgerufene und lokale Beiträge gemischt
                    if (selectedTarget.contact?.nodeType == 3) orderRoomMessages(forTarget) else forTarget
                }
                val firstUnreadMsgId = remember(orderedTargetMessages, chatOpenCutoffTs) {
                    if (chatOpenCutoffTs <= 0L) {
                        null
                    } else {
                        orderedTargetMessages.firstOrNull { !it.isFromMe && it.timestamp > chatOpenCutoffTs }?.id
                    }
                }
                val maxPayloadBytes = remember(selectedTarget.type, deviceNodeName) {
                    bleManager.maxPayloadBytesForTarget(selectedTarget.type)
                }
                val activeManualGroupAliases by bleManager.manualGroupAliases.collectAsState()
                KidChatScreen(
                    target = selectedTarget,
                    messages = orderedTargetMessages,
                    firstUnreadMessageId = firstUnreadMsgId,
                    quickReplies = quickReplies,
                    isConnected = isConnected,
                    maxPayloadBytes = maxPayloadBytes,
                    manualGroupAliases = activeManualGroupAliases,
                    onSendMessage = { text -> bleManager.sendMessage(selectedTarget, text) },
                    onRetryMessage = { m -> bleManager.retryMessage(selectedTarget, m.id) },
                    onSenderNameLongPress = { name ->
                        pendingAliasName = name
                        showPinDialog = true
                    },
                    roomStatusText = if (selectedTarget.contact?.nodeType == 3) {
                        roomLoginLabel(roomLoginMap[selectedTarget.id], bleManager.hasRoomPassword(selectedTarget.id))
                    } else {
                        null
                    },
                    onRefreshRoom = { bleManager.refreshRoomHistory(selectedTarget.id) }
                )
            }
        }
    }
}

@Composable
fun KidTargetListScreen(
    targets: List<ChatTarget>,
    messages: List<ChatMessage>,
    unreadTargetIds: Set<String>,
    alertCounter: Long,
    onSelectTarget: (ChatTarget) -> Unit
) {
    var blinkPhase by remember { mutableStateOf(false) }
    LaunchedEffect(unreadTargetIds, alertCounter) {
        if (unreadTargetIds.isEmpty()) {
            blinkPhase = false
        } else {
            while (true) {
                blinkPhase = !blinkPhase
                delay(450L)
            }
        }
    }

    val activeTheme = ChatThemeManager.current
    Box(modifier = Modifier.fillMaxSize()) {
        ChatThemedBackground(theme = activeTheme)
        if (targets.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(64.dp), tint = Color.Gray)
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = tr("Noch keine Chats freigegeben"),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = tr("Bitte den Admin, oben rechts auf das Zahnrad zu tippen, um Kontakte oder Gruppenchats freizugeben."),
                    fontSize = 16.sp,
                    color = Color.DarkGray
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(targets, key = { it.id }) { target ->
                    val lastMsg = messages.filter { it.targetId == target.id }.maxByOrNull { it.timestamp }
                    val isGroup = target.type == ChatTargetType.CHANNEL
                    val isUnread = unreadTargetIds.contains(target.id)
                    val isHighlightedNow = isUnread && blinkPhase
                    val containerColor = if (isHighlightedNow) Color(0xFFFFEE58) else activeTheme.incomingBubbleColor
                    val border = when {
                        isUnread -> BorderStroke(if (isHighlightedNow) 3.dp else 1.5.dp, Color(0xFFD32F2F))
                        activeTheme.bubbleBorderColor != null -> BorderStroke(activeTheme.bubbleBorderWidth, activeTheme.bubbleBorderColor)
                        else -> null
                    }

                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectTarget(target) },
                    shape = RoundedCornerShape(20.dp),
                    border = border,
                    elevation = CardDefaults.cardElevation(if (isHighlightedNow) 10.dp else 4.dp),
                    colors = CardDefaults.cardColors(containerColor = containerColor)
                ) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Gleicher Schlüssel wie im Admin-Bereich: Kanal = channel_<Nr>, Kontakt = pubKeyPrefixHex (target.id)
                        val overviewAvatarKey = if (isGroup && target.channel != null) {
                            "channel_${target.channel.index}"
                        } else {
                            target.id
                        }
                        if (activeTheme != ChatTheme.CLASSIC) {
                            ComicSenderAvatar(
                                senderKey = overviewAvatarKey,
                                fallbackName = target.title.ifBlank { target.id },
                                isGroup = isGroup || target.contact?.nodeType == 3,
                                isSelf = false,
                                theme = activeTheme,
                                modifier = Modifier.size(56.dp)
                            )
                        }
                        if (activeTheme == ChatTheme.CLASSIC) {
                            val isRoomServer = !isGroup && target.contact?.nodeType == 3
                            val classicBg = when {
                                isGroup -> Color(0xFFC8E6C9)
                                isRoomServer -> Color(0xFFE1BEE7)
                                else -> Color(0xFFBBDEFB)
                            }
                            val classicTint = when {
                                isGroup -> Color(0xFF2E7D32)
                                isRoomServer -> Color(0xFF6A1B9A)
                                else -> Color(0xFF1565C0)
                            }
                            val classicIcon = when {
                                isGroup -> Icons.Default.Groups
                                isRoomServer -> Icons.Default.Storage
                                else -> Icons.Default.Person
                            }
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(classicBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = classicIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                    tint = classicTint
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = target.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                if (isUnread) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        color = if (isHighlightedNow) Color(0xFFD32F2F) else Color(0xFFE57373),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = tr("NEU"),
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = lastMsg?.text ?: if (isGroup) tr("Gruppenchat") else tr("Tippe hier zum Schreiben!"),
                                fontSize = 15.sp,
                                fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isUnread) Color.Black else Color.Gray,
                                maxLines = 1
                            )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val LINK_REGEX = Regex("""(https?://[^\s]+|www\.[^\s]+)""", RegexOption.IGNORE_CASE)

private fun buildLinkAnnotatedText(text: String, baseColor: Color, linkColor: Color): AnnotatedString {
    return buildAnnotatedString {
        var lastIdx = 0
        for (match in LINK_REGEX.findAll(text)) {
            if (match.range.first > lastIdx) {
                withStyle(SpanStyle(color = baseColor)) {
                    append(text.substring(lastIdx, match.range.first))
                }
            }
            withStyle(
                SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                    fontWeight = FontWeight.Medium
                )
            ) {
                append(match.value)
            }
            lastIdx = match.range.last + 1
        }
        if (lastIdx < text.length) {
            withStyle(SpanStyle(color = baseColor)) {
                append(text.substring(lastIdx))
            }
        }
    }
}

private const val SENDER_NAME_LONG_PRESS_MS = 5_000L

@Composable
fun KidChatScreen(
    target: ChatTarget,
    messages: List<ChatMessage>,
    firstUnreadMessageId: String? = null,
    quickReplies: List<String>,
    isConnected: Boolean,
    maxPayloadBytes: Int = MeshCoreBleManager.MAX_TEXT_BYTES,
    manualGroupAliases: Map<String, String> = emptyMap(),
    onSendMessage: (String) -> Unit,
    onRetryMessage: (ChatMessage) -> Unit = {},
    onSenderNameLongPress: (String) -> Unit = {},
    roomStatusText: String? = null,
    onRefreshRoom: () -> Unit = {}
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    val clipboardManager = LocalClipboardManager.current
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var messageMenuMsg by remember { mutableStateOf<ChatMessage?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val currentOnSenderNameLongPress by rememberUpdatedState(onSenderNameLongPress)

    var replyTargetMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var replyDraftText by rememberSaveable { mutableStateOf("") }
    var copiedLinkText by remember { mutableStateOf<String?>(null) }

    val blueGroupColor = Color(0xFF1E88E5)
    val greenDeliveredColor = Color(0xFF2E7D32)
    val redPendingOrFailedColor = Color(0xFFD32F2F)
    val channelScope = target.channel?.regionScope?.trim().orEmpty()

    if (copiedLinkText != null) {
        AlertDialog(
            onDismissRequest = { copiedLinkText = null },
            title = { Text(tr("Link erkannt")) },
            text = {
                Text(
                    text = copiedLinkText!!,
                    color = Color(0xFF0D47A1),
                    textDecoration = TextDecoration.Underline
                )
            },
            confirmButton = {
                Button(onClick = {
                    clipboardManager.setText(AnnotatedString(copiedLinkText!!))
                    copiedLinkText = null
                }) {
                    Text(tr("Link kopieren"))
                }
            },
            dismissButton = {
                TextButton(onClick = { copiedLinkText = null }) {
                    Text(tr("Schließen"))
                }
            }
        )
    }

    if (replyTargetMsg != null) {
        val targetMessage = replyTargetMsg!!
        val displayAliasName = targetMessage.senderName?.trim().orEmpty()
            .ifBlank { targetMessage.rawSenderName?.trim().orEmpty() }
            .ifBlank { tr("Sender") }
        val meshCoreNodeName = targetMessage.rawSenderName?.trim().orEmpty()
            .ifBlank { displayAliasName }
        val mentionPrefixText = "@[$meshCoreNodeName] "
        val mentionPrefixBytes = mentionPrefixText.toByteArray(Charsets.UTF_8).size
        val maxReplyBodyBytes = (maxPayloadBytes - mentionPrefixBytes).coerceAtLeast(0)
        val currentReplyBytes = replyDraftText.toByteArray(Charsets.UTF_8).size
        AlertDialog(
            onDismissRequest = { replyTargetMsg = null },
            title = { Text(tr("Antwort an {0}", displayAliasName)) },
            text = {
                Column {
                    Text(
                        text = tr("Nachricht: {0}", targetMessage.text),
                        fontSize = 13.sp,
                        color = Color.DarkGray,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = replyDraftText,
                        onValueChange = { candidate ->
                            if (candidate.toByteArray(Charsets.UTF_8).size <= maxReplyBodyBytes) {
                                replyDraftText = candidate
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(tr("Antwort an {0}...", displayAliasName)) },
                        supportingText = {
                            Text(
                                text = "$currentReplyBytes / $maxReplyBodyBytes Bytes",
                                fontSize = 11.sp
                            )
                        },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isConnected && replyDraftText.trim().isNotEmpty(),
                    onClick = {
                        var body = replyDraftText.trim()
                        val bracketRawPrefix = "@[$meshCoreNodeName]"
                        val bracketAliasPrefix = "@[$displayAliasName]"
                        val aliasColonPrefix = "$displayAliasName:"
                        val rawColonPrefix = "$meshCoreNodeName:"
                        val atRawPrefix = "@$meshCoreNodeName"
                        val atAliasPrefix = "@$displayAliasName"
                        body = when {
                            body.startsWith(bracketRawPrefix, ignoreCase = true) ->
                                body.substring(bracketRawPrefix.length).trimStart(':', ' ')
                            body.startsWith(bracketAliasPrefix, ignoreCase = true) ->
                                body.substring(bracketAliasPrefix.length).trimStart(':', ' ')
                            body.startsWith(atRawPrefix, ignoreCase = true) ->
                                body.substring(atRawPrefix.length).trimStart(':', ' ')
                            body.startsWith(atAliasPrefix, ignoreCase = true) ->
                                body.substring(atAliasPrefix.length).trimStart(':', ' ')
                            body.startsWith(aliasColonPrefix, ignoreCase = true) ->
                                body.substring(aliasColonPrefix.length).trimStart()
                            body.startsWith(rawColonPrefix, ignoreCase = true) ->
                                body.substring(rawColonPrefix.length).trimStart()
                            else -> body
                        }
                        if (body.isNotBlank()) {
                            val safeBody = with(MeshCoreBleManager) { body.takeUtf8Bytes(maxReplyBodyBytes) }
                            val fullMsg = (mentionPrefixText + safeBody).let { with(MeshCoreBleManager) { it.takeUtf8Bytes(maxPayloadBytes) } }
                            onSendMessage(fullMsg)
                            replyTargetMsg = null
                            replyDraftText = ""
                        }
                    }
                ) {
                    Text(tr("Senden"))
                }
            },
            dismissButton = {
                TextButton(onClick = { replyTargetMsg = null }) {
                    Text(tr("Abbrechen"))
                }
            }
        )
    }

    if (messageMenuMsg != null) {
        val menuMsg = messageMenuMsg!!
        val canReplyFromMenu = !menuMsg.isFromMe && target.type == ChatTargetType.CHANNEL
        AlertDialog(
            onDismissRequest = { messageMenuMsg = null },
            title = { Text(tr("Nachricht")) },
            text = {
                Text(
                    menuMsg.text,
                    fontSize = 15.sp,
                    maxLines = 8,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboardManager.setText(AnnotatedString(menuMsg.text))
                    android.widget.Toast.makeText(appContext, tr("Text kopiert"), android.widget.Toast.LENGTH_SHORT).show()
                    messageMenuMsg = null
                }) {
                    Text(tr("Kopieren"))
                }
            },
            dismissButton = {
                Row {
                    if (canReplyFromMenu) {
                        TextButton(onClick = {
                            replyTargetMsg = menuMsg
                            replyDraftText = ""
                            messageMenuMsg = null
                        }) {
                            Text(tr("Antworten"))
                        }
                    }
                    TextButton(onClick = { messageMenuMsg = null }) {
                        Text(tr("Schließen"))
                    }
                }
            }
        )
    }

    val activeTheme = ChatThemeManager.current
    Box(modifier = Modifier.fillMaxSize()) {
        ChatThemedBackground(theme = activeTheme)
        Column(modifier = Modifier.fillMaxSize().imePadding()) {
        if (target.type == ChatTargetType.CONTACT && roomStatusText != null) {
            // Roomserver: Anmeldestatus und manueller Abruf der Beiträge
            Surface(color = Color(0xFFF3E5F5), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = roomStatusText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF4A148C),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onRefreshRoom,
                        enabled = isConnected,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text(tr("Roomserver aktualisieren"), fontSize = 12.sp)
                    }
                }
            }
        }
        if (target.type == ChatTargetType.CHANNEL) {
            Surface(
                color = Color(0xFFE3F2FD),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (channelScope.isNotEmpty()) tr("Scope / Region: {0}", channelScope) else tr("Scope / Region: Standard (kein Scope gesetzt)"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF0D47A1),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
        val chatListState = androidx.compose.foundation.lazy.rememberLazyListState()
        val lastMsg = messages.lastOrNull()
        val lastMessageKey = lastMsg?.id
        val lastIsFromMe = lastMsg?.isFromMe == true
        val firstUnreadIndex = remember(messages, firstUnreadMessageId) {
            if (firstUnreadMessageId == null) -1 else messages.indexOfFirst { it.id == firstUnreadMessageId }
        }
        LaunchedEffect(target.id, lastMessageKey, messages.size, firstUnreadIndex) {
            if (messages.isEmpty()) return@LaunchedEffect
            if (lastIsFromMe || firstUnreadIndex <= 0) {
                chatListState.scrollToItem(messages.lastIndex)
            } else {
                chatListState.scrollToItem(messages.lastIndex)
                kotlinx.coroutines.yield()
                val firstVisible = chatListState.firstVisibleItemIndex
                if (firstVisible > firstUnreadIndex) {
                    chatListState.scrollToItem(firstUnreadIndex)
                }
            }
        }
        LazyColumn(
            state = chatListState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                val isFirstUnread = (firstUnreadMessageId != null && msg.id == firstUnreadMessageId)
                val isGroupMsg = target.type == ChatTargetType.CHANNEL ||
                    msg.deliveryStatus == DeliveryStatus.GROUP_SENT ||
                    msg.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER ||
                    msg.deliveryStatus == DeliveryStatus.GROUP_REPEATER_HEARD
                val bubbleColor = when {
                    !msg.isFromMe -> activeTheme.incomingBubbleColor
                    msg.deliveryStatus == DeliveryStatus.FAILED -> redPendingOrFailedColor
                    msg.deliveryStatus == DeliveryStatus.GROUP_REPEATER_HEARD -> greenDeliveredColor
                    msg.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER -> Color(0xFFEF6C00)
                    isGroupMsg -> blueGroupColor
                    msg.deliveryStatus == DeliveryStatus.DELIVERED -> greenDeliveredColor
                    else -> redPendingOrFailedColor
                }
                val textColor = if (msg.isFromMe) Color.White else activeTheme.incomingTextColor
                val bubbleBorder = if (!msg.isFromMe && activeTheme.bubbleBorderColor != null) {
                    BorderStroke(activeTheme.bubbleBorderWidth, activeTheme.bubbleBorderColor)
                } else null
                val linkColor = if (msg.isFromMe) Color(0xFFFFF59D) else Color(0xFF1565C0)
                val foundLink = remember(msg.text) { LINK_REGEX.find(msg.text)?.value }
                val canReplyInGroup = !msg.isFromMe && target.type == ChatTargetType.CHANNEL

                val statusLabel = when {
                    msg.deliveryStatus == DeliveryStatus.FAILED && target.type == ChatTargetType.CHANNEL -> tr("Nicht gesendet")
                    msg.deliveryStatus == DeliveryStatus.GROUP_REPEATER_HEARD -> tr("Mesh aktiv")
                    msg.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER -> tr("Sende / warte auf Repeater...")
                    isGroupMsg -> tr("Gesendet (Gruppe)")
                    msg.deliveryStatus == DeliveryStatus.DELIVERED -> tr("Zugestellt")
                    msg.deliveryStatus == DeliveryStatus.ROOM_NOT_LOGGED_IN -> tr("Nicht gesendet – nicht am Roomserver angemeldet")
                    msg.deliveryStatus == DeliveryStatus.FAILED -> tr("Keine Zustellbestätigung")
                    else -> tr("Warte auf Zustellbestätigung...")
                }
                val statusColor = when {
                    msg.deliveryStatus == DeliveryStatus.FAILED -> redPendingOrFailedColor
                    msg.deliveryStatus == DeliveryStatus.GROUP_REPEATER_HEARD -> greenDeliveredColor
                    msg.deliveryStatus == DeliveryStatus.GROUP_WAITING_REPEATER -> Color(0xFFEF6C00)
                    isGroupMsg -> blueGroupColor
                    msg.deliveryStatus == DeliveryStatus.DELIVERED -> greenDeliveredColor
                    else -> redPendingOrFailedColor
                }

                if (isFirstUnread) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFFEF6C00))
                        Surface(
                            color = Color(0xFFFFF3E0),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFEF6C00))
                        ) {
                            Text(
                                text = tr("Ungelesene Nachrichten"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE65100),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFFEF6C00))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isFromMe) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (!msg.isFromMe) {
                        val isChannelMsg = target.type == ChatTargetType.CHANNEL
                        val resolvedGroupAvatar = if (isChannelMsg) {
                            val displaySender = msg.senderName?.trim().orEmpty()
                            val rawSender = msg.rawSenderName?.trim().orEmpty()
                            val matchedManualKey = manualGroupAliases.entries.firstOrNull { (_: String, aliasVal: String) ->
                                displaySender.isNotEmpty() && aliasVal.trim().equals(displaySender, ignoreCase = true)
                            }?.key
                            val candidateKeys = listOfNotNull(
                                matchedManualKey?.takeIf { it.isNotBlank() },
                                rawSender.takeIf { it.isNotBlank() },
                                displaySender.takeIf { it.isNotBlank() }
                            ).distinct()
                            val fallbackLabel = displaySender.ifBlank { rawSender.ifBlank { target.title.ifBlank { target.id } } }
                            candidateKeys.firstNotNullOfOrNull { key ->
                                val normKey = key.trim().lowercase()
                                val savedId = AvatarSelectionManager.contactAvatarsMap[normKey]
                                    ?: AvatarSelectionManager.contactAvatarsMap[key.trim()]
                                ComicAvatarOption.fromId(savedId)
                            } ?: ComicAvatarOption.defaultForKey(fallbackLabel, isGroup = false, isSelf = false)
                        } else {
                            // Gleicher Schlüssel wie im Admin-Bereich (pubKeyPrefixHex = target.id)
                            AvatarSelectionManager.getContactAvatar(
                                contactKey = target.id,
                                fallbackName = target.title.ifBlank { target.id },
                                isGroup = target.contact?.nodeType == 3
                            )
                        }
                        if (activeTheme != ChatTheme.CLASSIC) {
                            ComicAvatarBadge(
                                option = resolvedGroupAvatar,
                                modifier = Modifier.padding(end = 8.dp, bottom = 2.dp)
                            )
                        }
                    }
                    Column(horizontalAlignment = if (msg.isFromMe) Alignment.End else Alignment.Start) {
                        if (!msg.isFromMe && target.type == ChatTargetType.CHANNEL && !msg.senderName.isNullOrBlank()) {
                            // Roher Chat-Name (ohne Alias), falls vorhanden – dieser wird für einen neuen Alias gebraucht
                            val nameForAlias = (msg.rawSenderName ?: msg.senderName).orEmpty().trim()
                            Text(
                                text = msg.senderName,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1565C0),
                                modifier = Modifier
                                    .pointerInput(nameForAlias) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            // Wird innerhalb von 5 s losgelassen (oder scrollt die Liste), passiert nichts
                                            val releasedEarly = withTimeoutOrNull(SENDER_NAME_LONG_PRESS_MS) {
                                                waitForUpOrCancellation()
                                                true
                                            }
                                            if (releasedEarly == null && nameForAlias.isNotBlank()) {
                                                haptic.performHapticFeedback(
                                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                                )
                                                clipboardManager.setText(AnnotatedString(nameForAlias))
                                                android.widget.Toast.makeText(
                                                    appContext, tr("Name kopiert"), android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                                currentOnSenderNameLongPress(nameForAlias)
                                                waitForUpOrCancellation()
                                            }
                                        }
                                    }
                                    .padding(start = 6.dp, bottom = 2.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = bubbleColor,
                            border = bubbleBorder,
                            shadowElevation = if (activeTheme == ChatTheme.CLEAR_CONTRAST) 0.dp else 2.dp,
                            modifier = Modifier.pointerInput(msg.id, canReplyInGroup, foundLink) {
                                detectTapGestures(
                                    onTap = {
                                        if (foundLink != null) {
                                            copiedLinkText = foundLink
                                        }
                                    },
                                    onLongPress = {
                                        // Langer Druck: Menü mit „Kopieren“ (und „Antworten“ in Gruppen)
                                        messageMenuMsg = msg
                                    }
                                )
                            }
                        ) {
                            Text(
                                text = buildLinkAnnotatedText(msg.text, textColor, linkColor),
                                modifier = Modifier.padding(
                                    horizontal = activeTheme.bubbleHorizontalPadding,
                                    vertical = activeTheme.bubbleVerticalPadding
                                ),
                                fontSize = activeTheme.messageFontSize,
                                lineHeight = activeTheme.messageLineHeight
                            )
                        }
                        if (msg.isFromMe) {
                            val canRetry = target.type == ChatTargetType.CONTACT &&
                                (msg.deliveryStatus == DeliveryStatus.FAILED ||
                                    msg.deliveryStatus == DeliveryStatus.ROOM_NOT_LOGGED_IN)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = statusLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColor,
                                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)
                                )
                                if (canRetry) {
                                    OutlinedButton(
                                        onClick = { onRetryMessage(msg) },
                                        enabled = isConnected,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text(tr("Wiederholen"), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    if (msg.isFromMe) {
                        ComicSenderAvatar(
                            senderKey = "me",
                            isGroup = false,
                            isSelf = true,
                            theme = activeTheme,
                            modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)
                        )
                    }
                }
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickReplies) { reply ->
                AssistChip(
                    onClick = { if (isConnected) onSendMessage(reply) },
                    label = { Text(reply, fontSize = 15.sp) },
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= maxPayloadBytes) inputText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(tr("Nachricht an {0}...", target.title)) },
                shape = RoundedCornerShape(24.dp),
                singleLine = true
            )
            Spacer(modifier = Modifier.width(8.dp))
            FloatingActionButton(
                onClick = {
                    if (inputText.isNotBlank() && isConnected) {
                        onSendMessage(inputText)
                        inputText = ""
                    }
                },
                containerColor = if (isConnected) Color(0xFF2E7D32) else Color.Gray,
                shape = CircleShape
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr("Senden"), tint = Color.White)
            }
        }
        }
    }
}

@Composable
fun AdminPinDialog(
    pinManager: AdminPinManager,
    onDismiss: () -> Unit,
    onUnlocked: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val isFirstSetup = remember { !pinManager.isPinConfigured() }
    var enteredPin by remember { mutableStateOf("") }
    var confirmSetupPin by remember { mutableStateOf("") }
    var setupStepConfirm by remember { mutableStateOf(false) }
    var isProcessingPin by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lockoutSeconds by remember { mutableLongStateOf(pinManager.remainingLockoutSeconds()) }
    // Augen-Symbol: Eingabe im Klartext anzeigen
    var showPin by remember { mutableStateOf(false) }

    LaunchedEffect(lockoutSeconds) {
        if (lockoutSeconds > 0L) {
            while (true) {
                delay(1_000L)
                val rem = pinManager.remainingLockoutSeconds()
                lockoutSeconds = rem
                if (rem <= 0L) {
                    errorMessage = null
                    break
                }
            }
        }
    }

    fun submitPin() {
        if (isProcessingPin) return
        val rem = pinManager.remainingLockoutSeconds()
        if (rem > 0L) {
            lockoutSeconds = rem
            errorMessage = tr("Zu viele Fehlversuche. Bitte in {0} Sek. erneut versuchen.", rem)
            return
        }
        if (isFirstSetup) {
            if (!setupStepConfirm) {
                if (!AdminPinManager.isValidPin(enteredPin)) {
                    errorMessage = tr("Bitte zuerst eine eigene Admin-PIN (4–12 Ziffern) festlegen.")
                } else {
                    confirmSetupPin = enteredPin
                    enteredPin = ""
                    setupStepConfirm = true
                    showPin = false
                    errorMessage = tr("Bitte die neue Admin-PIN zur Bestätigung erneut eingeben.")
                }
            } else {
                if (enteredPin != confirmSetupPin) {
                    enteredPin = ""
                    confirmSetupPin = ""
                    setupStepConfirm = false
                    errorMessage = tr("Die beiden PINs stimmen nicht überein. Bitte neu starten.")
                } else {
                    val pinToSave = enteredPin
                    isProcessingPin = true
                    coroutineScope.launch {
                        val saved = pinManager.setPinAsync(pinToSave)
                        isProcessingPin = false
                        if (saved) {
                            onUnlocked()
                        } else {
                            errorMessage = tr("PIN konnte nicht gespeichert werden.")
                        }
                    }
                }
            }
            return
        }

        val pinToVerify = enteredPin
        isProcessingPin = true
        coroutineScope.launch {
            val res = pinManager.verifyPinDetailedAsync(pinToVerify)
            isProcessingPin = false
            if (res.success) {
                onUnlocked()
            } else {
                enteredPin = ""
                lockoutSeconds = res.remainingLockoutSeconds
                errorMessage = if (res.remainingLockoutSeconds > 0L) {
                    tr("Zu viele Fehlversuche. Bitte in {0} Sek. erneut versuchen.", res.remainingLockoutSeconds)
                } else {
                    tr("Falsche PIN! (Versuch {0})", res.failedAttempts)
                }
            }
        }
    }

    fun appendDigit(d: String) {
        if (lockoutSeconds > 0L || isProcessingPin) return
        if (enteredPin.length < AdminPinManager.MAX_PIN_LENGTH) {
            enteredPin += d
            if (lockoutSeconds <= 0L) {
                errorMessage = null
            }
        }
    }

    CompactAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isFirstSetup) tr("Admin-PIN festlegen") else tr("Admin-Bereich schützen"),
                fontSize = 20.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!AppLanguage.isChosen) {
                    LanguageChooser()
                    Spacer(modifier = Modifier.height(10.dp))
                }
                val promptText = when {
                    isFirstSetup && !setupStepConfirm ->
                        tr("Noch keine Admin-PIN gesetzt. Bitte eigene PIN (4–12 Ziffern) festlegen:")
                    isFirstSetup ->
                        tr("Bitte gewählte Admin-PIN wiederholen:")
                    else ->
                        tr("Bitte Admin-PIN eingeben:")
                }
                Text(
                    text = promptText,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                if (isFirstSetup) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = tr("Hinweis: Den Admin-Bereich richtet beim ersten Öffnen ein, wer ihn zuerst öffnet – bitte direkt nach der Installation festlegen."),
                        fontSize = 12.sp,
                        color = Color(0xFFE65100),
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.White,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = if (errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                enteredPin.isEmpty() -> "••••"
                                showPin -> enteredPin
                                else -> "•".repeat(enteredPin.length)
                            },
                            fontSize = 22.sp,
                            letterSpacing = 4.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (enteredPin.isEmpty()) Color.LightGray else Color.Black,
                            maxLines = 1
                        )
                        IconButton(
                            onClick = { showPin = !showPin },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Icon(
                                imageVector = if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPin) tr("PIN verbergen") else tr("PIN anzeigen"),
                                tint = Color.Gray
                            )
                        }
                    }
                }
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf(tr("Löschen"), "0", "OK")
                )
                rows.forEach { r ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        r.forEach { label ->
                            OutlinedButton(
                                enabled = lockoutSeconds <= 0L || label == tr("Löschen"),
                                onClick = {
                                    when (label) {
                                        tr("Löschen") -> {
                                            if (enteredPin.isNotEmpty()) {
                                                enteredPin = enteredPin.dropLast(1)
                                            }
                                        }
                                        "OK" -> submitPin()
                                        else -> appendDigit(label)
                                    }
                                },
                                modifier = Modifier.weight(1f).height(42.dp),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(label, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = lockoutSeconds <= 0L,
                onClick = { submitPin() }
            ) {
                Text(if (isFirstSetup) (if (setupStepConfirm) tr("Speichern") else tr("Weiter")) else tr("Entsperren"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("Abbrechen"))
            }
        }
    )
}

@Composable
fun AdminSettingsScreen(
    bleManager: MeshCoreBleManager,
    pinManager: AdminPinManager,
    checkBlePermissionsGranted: () -> Boolean,
    requestBlePermissions: (Array<String>) -> Unit,
    prefillAliasName: String? = null,
    onBack: () -> Unit
) {
    val devices by bleManager.discoveredDevices.collectAsState()
    val contacts by bleManager.contacts.collectAsState()
    val channels by bleManager.channels.collectAsState()
    val connectionState by bleManager.connectionState.collectAsState()

    val manualGroupAliases by bleManager.manualGroupAliases.collectAsState()
    var manualChatName by remember { mutableStateOf(prefillAliasName.orEmpty().take(48)) }
    var manualAliasName by remember { mutableStateOf("") }
    val deviceNodeName by bleManager.deviceNodeName.collectAsState()
    var kidName by remember { mutableStateOf(deviceNodeName) }
    var userEditedKidName by remember { mutableStateOf(false) }

    LaunchedEffect(deviceNodeName) {
        if (deviceNodeName.isNotBlank() && (!userEditedKidName || kidName.isBlank())) {
            kidName = deviceNodeName
            userEditedKidName = false
        }
    }
    var newPin by remember { mutableStateOf("") }
    var confirmNewPin by remember { mutableStateOf("") }
    var pinErrorPopupMessage by remember { mutableStateOf<String?>(null) }
    var scopePopupChannel by remember { mutableStateOf<MeshChannel?>(null) }

    var infoBanner by remember {
        mutableStateOf<String?>(
            if (!prefillAliasName.isNullOrBlank()) {
                tr("Name kopiert. Unten bei „Zusätzliche Alias-Namen“ den gewünschten Alias eintragen.")
            } else {
                null
            }
        )
    }
    val adminListState = androidx.compose.foundation.lazy.rememberLazyListState()

    // Chatverlauf löschen (je Chat im Admin-Bereich)
    val allMessagesForCounts by bleManager.messages.collectAsState()
    val messageCounts = remember(allMessagesForCounts) {
        allMessagesForCounts.groupingBy { it.targetId }.eachCount()
    }
    var clearHistoryTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    if (clearHistoryTarget != null) {
        val (clearId, clearName) = clearHistoryTarget!!
        val clearCount = messageCounts[clearId] ?: 0
        CompactAlertDialog(
            onDismissRequest = { clearHistoryTarget = null },
            title = { Text(tr("Chatverlauf löschen?")) },
            text = {
                Text(tr("Den gesamten Chatverlauf von „{0}“ ({1} Nachrichten) löschen? Das kann nicht rückgängig gemacht werden.", clearName, clearCount))
            },
            confirmButton = {
                Button(onClick = {
                    bleManager.clearChatHistory(clearId)
                    infoBanner = tr("Chatverlauf von „{0}“ gelöscht.", clearName)
                    clearHistoryTarget = null
                }) {
                    Text(tr("Löschen"))
                }
            },
            dismissButton = {
                TextButton(onClick = { clearHistoryTarget = null }) {
                    Text(tr("Abbrechen"))
                }
            }
        )
    }

    val roomLogin by bleManager.roomLogin.collectAsState()
    var roomPwContact by remember { mutableStateOf<MeshContact?>(null) }
    var roomPwInput by remember { mutableStateOf("") }
    var roomPwVisible by remember { mutableStateOf(false) }

    // Dialog öffnen: gespeichertes Passwort vorbelegen, sonst das übliche Gastpasswort "hello"
    val openRoomPasswordDialog: (MeshContact) -> Unit = { c ->
        val stored = bleManager.getRoomPasswordForAdmin(c.pubKeyPrefixHex)
        roomPwInput = stored ?: MeshCoreBleManager.DEFAULT_ROOM_GUEST_PASSWORD
        roomPwVisible = (stored == null)
        roomPwContact = c
    }

    if (roomPwContact != null) {
        val roomContact = roomPwContact!!
        CompactAlertDialog(
            onDismissRequest = {
                roomPwContact = null
                roomPwInput = ""
                roomPwVisible = false
            },
            title = { Text(tr("Roomserver freischalten")) },
            text = {
                Column {
                    Text(
                        tr("Passwort für „{0}“. ", roomContact.displayName) +
                            tr("Vorbelegt ist das übliche Gastpasswort „{0}“. ", MeshCoreBleManager.DEFAULT_ROOM_GUEST_PASSWORD) +
                            tr("Bei Bedarf ändern; leer = ohne Passwort."),
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    CompactTextField(
                        value = roomPwInput,
                        onValueChange = { roomPwInput = it.take(15) },
                        label = { Text(tr("Passwort (max. 15 Zeichen)")) },
                        singleLine = true,
                        visualTransformation = if (roomPwVisible) {
                            androidx.compose.ui.text.input.VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    TextButton(onClick = { roomPwVisible = !roomPwVisible }) {
                        Text(if (roomPwVisible) tr("Verbergen") else tr("Anzeigen"))
                    }
                    if (bleManager.hasRoomPassword(roomContact.pubKeyPrefixHex)) {
                        TextButton(onClick = {
                            bleManager.removeRoomPassword(roomContact.pubKeyPrefixHex)
                            infoBanner = tr("Roomserver-Passwort gelöscht. Ohne Passwort ist keine Anmeldung möglich.")
                            roomPwContact = null
                            roomPwInput = ""
                            roomPwVisible = false
                        }) {
                            Text(tr("Gespeichertes Passwort löschen"), color = Color(0xFFC62828))
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ok = bleManager.enableRoomContact(roomContact.pubKeyPrefixHex, roomPwInput)
                    infoBanner = if (ok) {
                        tr("Roomserver freigegeben, Anmeldung läuft …")
                    } else {
                        tr("Passwort konnte nicht sicher gespeichert werden.")
                    }
                    roomPwContact = null
                    roomPwInput = ""
                    roomPwVisible = false
                }) {
                    Text(tr("Freischalten & anmelden"))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    roomPwContact = null
                    roomPwInput = ""
                    roomPwVisible = false
                }) {
                    Text(tr("Abbrechen"))
                }
            }
        )
    }

    if (pinErrorPopupMessage != null) {
        CompactAlertDialog(
            onDismissRequest = { pinErrorPopupMessage = null },
            title = { Text(tr("Admin-PIN ungültig")) },
            text = { Text(pinErrorPopupMessage!!) },
            confirmButton = {
                Button(onClick = { pinErrorPopupMessage = null }) {
                    Text("OK")
                }
            }
        )
    }

    if (scopePopupChannel != null) {
        val targetCh = scopePopupChannel!!
        var popupScopeField by remember(targetCh.index) { mutableStateOf(targetCh.regionScope) }
        var popupMenuExpanded by remember(targetCh.index) { mutableStateOf(false) }
        val popupFilteredScopes = remember(popupScopeField) {
            val q = popupScopeField.trim().lowercase()
            if (q.isEmpty()) {
                MeshCoreBleManager.KNOWN_SCOPES.take(5)
            } else {
                val startsWithMatches = MeshCoreBleManager.KNOWN_SCOPES.filter {
                    it.lowercase().startsWith(q)
                }
                val containsMatches = MeshCoreBleManager.KNOWN_SCOPES.filter {
                    !it.lowercase().startsWith(q) && it.lowercase().contains(q)
                }
                (startsWithMatches + containsMatches).take(5)
            }
        }

        CompactAlertDialog(
            onDismissRequest = { scopePopupChannel = null },
            title = {
                Text(
                    text = tr("Kanal {0} freigegeben", targetCh.index),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFFFF8E1),
                    border = BorderStroke(1.5.dp, Color(0xFFF57C00))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = Color(0xFFEF6C00),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "SCOPE",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = tr("Region / Scope für {0}", targetCh.displayName),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE65100)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        ExposedDropdownMenuBox(
                            expanded = popupMenuExpanded && popupFilteredScopes.isNotEmpty(),
                            onExpandedChange = { expanded ->
                                popupMenuExpanded = expanded && popupFilteredScopes.isNotEmpty()
                            }
                        ) {
                            CompactTextField(
                                value = popupScopeField,
                                onValueChange = { raw ->
                                    if (raw.length <= 32) {
                                        popupScopeField = raw
                                        popupMenuExpanded = popupFilteredScopes.isNotEmpty()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor()
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused && popupFilteredScopes.isNotEmpty()) {
                                            popupMenuExpanded = true
                                        }
                                    },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedBorderColor = Color(0xFFEF6C00),
                                    unfocusedBorderColor = Color(0xFFFF9800)
                                ),
                                placeholder = { Text(tr("Scope eintippen oder wählen (z. B. de-nw, ruhrgebiet)")) },
                                singleLine = true
                            )
                            ExposedDropdownMenu(
                                expanded = popupMenuExpanded && popupFilteredScopes.isNotEmpty(),
                                onDismissRequest = { popupMenuExpanded = false },
                                modifier = Modifier.heightIn(max = 210.dp)
                            ) {
                                popupFilteredScopes.forEach { candidateScope ->
                                    DropdownMenuItem(
                                        text = { Text(candidateScope, fontSize = 14.sp) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        onClick = {
                                            popupScopeField = candidateScope
                                            popupMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    bleManager.setChannelRegionScope(targetCh.index, popupScopeField)
                    infoBanner = if (popupScopeField.isNotBlank()) {
                        tr("Scope '{0}' für Kanal {1} gespeichert.", popupScopeField.trim(), targetCh.index)
                    } else {
                        tr("Kanal {0} ohne Scope freigegeben.", targetCh.index)
                    }
                    scopePopupChannel = null
                }) {
                    Text(tr("Speichern"))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    bleManager.setChannelRegionScope(targetCh.index, "")
                    bleManager.applyChannelFloodScope("")
                    infoBanner = tr("Kanal {0} auf Standard (ohne Scope) zurückgesetzt.", targetCh.index)
                    scopePopupChannel = null
                }) {
                    Text(tr("Ohne Scope"))
                }
            }
        )
    }

    // Kam der Admin über einen 5 s gehaltenen Chat-Namen hierher: zum Alias-Formular scrollen
    LaunchedEffect(prefillAliasName) {
        if (!prefillAliasName.isNullOrBlank()) {
            delay(300)
            // Reihenfolge: [Hinweis] + Verbindung + Geräteliste + Kontakte-Überschrift + Kontakte-Karte → Alias-Formular
            val formIndex = (if (infoBanner != null) 1 else 0) + 1 + devices.size + 2
            adminListState.animateScrollToItem(formIndex)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(tr("Admin-Einstellungen"))
                        Text(
                            text = "MeshKidsChat v${MeshCoreBleManager.APP_VERSION}",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Zurück"))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            state = adminListState,
            // Scaffold-Padding enthält nur Systemleisten, kein IME: Tastatur separat abziehen (ohne Doppel-Padding der Navigationsleiste)
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (infoBanner != null) {
                item {
                    Surface(
                        color = Color(0xFFE8F5E9),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = infoBanner!!,
                            color = Color(0xFF1B5E20),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            item {
                val activeConnMode by bleManager.connectionMode.collectAsState()
                val savedWifiHost by bleManager.wifiHostOrDyndns.collectAsState()
                val savedWifiPort by bleManager.wifiPort.collectAsState()
                var wifiHostInput by rememberSaveable(savedWifiHost) { mutableStateOf(savedWifiHost) }
                var wifiPortInput by rememberSaveable(savedWifiPort) { mutableStateOf(savedWifiPort.toString()) }

                Text(tr("1. MeshCore Funkgerät koppeln ({0})", connectionState), fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activeConnMode == "BLE",
                        onClick = {
                            bleManager.setConnectionMode("BLE", connectNow = true)
                            infoBanner = tr("Verbindungsart: BLE")
                        },
                        label = { Text("BLE") }
                    )
                    FilterChip(
                        selected = activeConnMode == "WIFI",
                        onClick = {
                            bleManager.setConnectionMode("WIFI", connectNow = false)
                            if (wifiHostInput.isNotBlank()) {
                                val parsedPort = wifiPortInput.trim().toIntOrNull() ?: MeshCoreBleManager.DEFAULT_WIFI_PORT
                                bleManager.updateWifiEndpoint(wifiHostInput, parsedPort, connectNow = true)
                            }
                            infoBanner = tr("Verbindungsart: WLAN (TCP)")
                        },
                        label = { Text(tr("WLAN (TCP)")) }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                if (activeConnMode == "WIFI") {
                    CompactTextField(
                        value = wifiHostInput,
                        onValueChange = { wifiHostInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Lokale IP-Adresse oder Hostname")) },
                        placeholder = { Text(tr("z. B. 192.168.178.50 oder meshcore.local")) },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tr("Sicherheitshinweis: Bitte nur im lokalen Heimnetz verwenden und Port 5000 nicht per Portweiterleitung öffnen (keine Verschlüsselung/Anmeldung). Für unterwegs ein VPN (z. B. WireGuard oder Tailscale) nutzen."),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CompactTextField(
                            value = wifiPortInput,
                            onValueChange = { raw ->
                                wifiPortInput = raw.filter { it.isDigit() }.take(5)
                            },
                            modifier = Modifier.width(130.dp),
                            label = { Text("Port") },
                            placeholder = { Text("5000") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                val parsedPort = wifiPortInput.trim().toIntOrNull()
                                if (parsedPort == null || parsedPort !in 1..65535) {
                                    infoBanner = tr("Bitte einen gültigen Port (1–65535, Standard 5000) eingeben.")
                                } else if (wifiHostInput.isBlank()) {
                                    infoBanner = tr("Bitte eine lokale IP-Adresse oder einen Hostnamen eingeben.")
                                } else {
                                    bleManager.updateWifiEndpoint(wifiHostInput, parsedPort, connectNow = true)
                                    infoBanner = tr("WLAN-Ziel gespeichert und Verbindung gestartet.")
                                }
                            }
                        ) {
                            Text(tr("Verbinden"))
                        }
                        OutlinedButton(onClick = {
                            bleManager.sendAdvertNow()
                            infoBanner = tr("Gerätesignal (Advert) gesendet.")
                        }) {
                            Text("Advert")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(onClick = {
                        bleManager.disconnect()
                        infoBanner = tr("Verbindung getrennt und Hintergrunddienst beendet.")
                    }) {
                        Text(tr("Trennen"))
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (!checkBlePermissionsGranted()) {
                                val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                                } else {
                                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                                }
                                infoBanner = tr("Bitte Bluetooth-Berechtigungen erteilen...")
                                requestBlePermissions(perms)
                            } else {
                                val started = bleManager.startScan()
                                infoBanner = if (started) {
                                    tr("BLE-Suche läuft (8 Sek.)...")
                                } else {
                                    bleManager.connectionState.value
                                }
                            }
                        }) {
                            Text(tr("BLE suchen"))
                        }
                        OutlinedButton(onClick = {
                            bleManager.sendAdvertNow()
                            infoBanner = tr("Gerätesignal (Advert) gesendet.")
                        }) {
                            Text(tr("Advert senden"))
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(onClick = {
                        bleManager.disconnect()
                        infoBanner = tr("Verbindung getrennt und Hintergrunddienst beendet.")
                    }) {
                        Text(tr("Trennen"))
                    }
                }
            }

            items(devices) { device ->
                OutlinedButton(
                    onClick = { bleManager.connectToDevice(device) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${device.name ?: tr("MeshCore Gerät")} (${device.address})")
                }
            }

            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(tr("2. Kontakte & Alias-Namen (z. B. Mama, Papa)"), fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(onClick = { bleManager.syncContacts() }) {
                    Text(tr("Kontakte vom Funkgerät laden"))
                }
            }

            item {
                var contactSearch by rememberSaveable { mutableStateOf("") }
                var contactPage by rememberSaveable { mutableStateOf(0) }
                val pageSize = 10

                val sortedContacts = remember(contacts, contactSearch) {
                    val q = contactSearch.trim().lowercase()
                    contacts
                        .filter { c -> c.nodeType != 2 }
                        .filter { c ->
                            q.isEmpty() ||
                                c.displayName.lowercase().contains(q) ||
                                c.originalName.lowercase().contains(q) ||
                                c.pubKeyPrefixHex.lowercase().contains(q)
                        }
                        .sortedWith(
                            compareByDescending<MeshContact> { it.isAllowedForKid }
                                .thenBy { it.displayName.lowercase() }
                        )
                }

                val totalPages = ((sortedContacts.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                val safePage = contactPage.coerceIn(0, totalPages - 1)
                LaunchedEffect(totalPages) {
                    if (contactPage >= totalPages) contactPage = (totalPages - 1).coerceAtLeast(0)
                }

                val pageContacts = remember(sortedContacts, safePage) {
                    val fromIdx = safePage * pageSize
                    val toIdx = minOf(fromIdx + pageSize, sortedContacts.size)
                    if (fromIdx < toIdx) sortedContacts.subList(fromIdx, toIdx) else emptyList()
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF7FAFC))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        CompactTextField(
                            value = contactSearch,
                            onValueChange = {
                                contactSearch = it
                                contactPage = 0
                            },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(tr("Kontakte filtern (Name oder Hex)...")) },
                            singleLine = true
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { if (safePage > 0) contactPage = safePage - 1 },
                                enabled = safePage > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(tr("◀ Zurück"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                            }
                            Text(
                                text = tr("Seite {0} / {1} ({2} Kontakte)", safePage + 1, totalPages, sortedContacts.size),
                                modifier = Modifier.weight(1f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2
                            )
                            OutlinedButton(
                                onClick = { if (safePage < totalPages - 1) contactPage = safePage + 1 },
                                enabled = safePage < totalPages - 1,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(tr("Weiter ▶"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                            }
                        }

                        if (pageContacts.isEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = tr("Keine Kontakte gefunden."),
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                        } else {
                            pageContacts.forEach { contact ->
                                var aliasField by remember(contact.pubKeyPrefixHex, contact.aliasName) {
                                    mutableStateOf(contact.aliasName)
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            val typeTag = if (contact.nodeType == 3) tr(" • Roomserver") else ""
                                            Text(text = contact.displayName, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "${contact.originalName} (${contact.pubKeyPrefixHex})$typeTag",
                                                fontSize = 12.sp,
                                                color = Color.Gray
                                            )
                                        }
                                        Switch(
                                            checked = contact.isAllowedForKid,
                                            onCheckedChange = { checked ->
                                                if (checked && contact.nodeType == 3) {
                                                    openRoomPasswordDialog(contact)
                                                } else {
                                                    bleManager.toggleContactAllowed(contact.pubKeyPrefixHex, checked)
                                                }
                                            }
                                        )
                                    }
                                    if (contact.nodeType == 3 && contact.isAllowedForKid) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = roomLoginLabel(roomLogin[contact.pubKeyPrefixHex], bleManager.hasRoomPassword(contact.pubKeyPrefixHex)),
                                                fontSize = 12.sp,
                                                color = roomLoginColor(roomLogin[contact.pubKeyPrefixHex]),
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = {
                                                openRoomPasswordDialog(contact)
                                            }) {
                                                Text(tr("Passwort / Anmelden"), fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    var aliasFocused by remember(contact.pubKeyPrefixHex) { mutableStateOf(false) }
                                    CompactTextField(
                                        value = aliasField,
                                        onValueChange = { aliasField = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { focusState ->
                                                val nowFocused = focusState.isFocused
                                                if (aliasFocused && !nowFocused && aliasField != contact.aliasName) {
                                                    bleManager.setContactAlias(contact.pubKeyPrefixHex, aliasField)
                                                    infoBanner = tr("Alias für Kontakt gespeichert.")
                                                }
                                                aliasFocused = nowFocused
                                            },
                                        placeholder = { Text(tr("Alias (z. B. Mama) – wird beim Verlassen gespeichert")) },
                                        singleLine = true
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val contactAvatarCtx = androidx.compose.ui.platform.LocalContext.current
                                    val currentContactAvatar = AvatarSelectionManager.getContactAvatar(
                                        contactKey = contact.pubKeyPrefixHex,
                                        fallbackName = contact.aliasName.ifBlank { contact.originalName },
                                        isGroup = contact.nodeType == 3
                                    )
                                    Text(tr("Kontakt-Avatar"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.DarkGray)
                                    AvatarPickerRow(
                                        selectedOption = currentContactAvatar,
                                        allowAutoDefault = true,
                                        isAutoSelected = !AvatarSelectionManager.hasContactAvatar(contact.pubKeyPrefixHex),
                                        onSelectOption = { opt ->
                                            AvatarSelectionManager.setContactAvatar(contactAvatarCtx, contact.pubKeyPrefixHex, opt?.id)
                                            infoBanner = if (opt != null) {
                                                tr("Avatar '{0}' für Kontakt gespeichert.", tr(opt.label))
                                            } else {
                                                tr("Automatischer Avatar für Kontakt aktiviert.")
                                            }
                                        }
                                    )
                                    ClearHistoryButton(count = messageCounts[contact.pubKeyPrefixHex] ?: 0) {
                                        clearHistoryTarget = contact.pubKeyPrefixHex to contact.displayName
                                    }
                                }
                            }
                        }

                        if (totalPages > 1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { if (safePage > 0) contactPage = safePage - 1 },
                                    enabled = safePage > 0,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(tr("◀ Zurück"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                                }
                                Text(
                                    text = tr("Seite {0} / {1}", safePage + 1, totalPages),
                                    modifier = Modifier.weight(1f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                    maxLines = 2
                                )
                                OutlinedButton(
                                    onClick = { if (safePage < totalPages - 1) contactPage = safePage + 1 },
                                    enabled = safePage < totalPages - 1,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(tr("Weiter ▶"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(10.dp))
                Text(tr("Zusätzliche Alias-Namen nur für Gruppenchats (ohne Geräte-Kontakt)"), fontWeight = FontWeight.SemiBold)
                Text(tr("Falls ein Absender aus dem Chat nicht in der Geräte-Kontaktliste steht, hier Namen aus dem Chat und Alias eintragen."), fontSize = 12.sp, color = Color.Gray)
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = manualChatName,
                    onValueChange = { if (it.length <= 48) manualChatName = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(tr("Name aus dem Chat (z. B. NW-E-4711)")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompactTextField(
                        value = manualAliasName,
                        onValueChange = { if (it.length <= 24) manualAliasName = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(tr("Gewünschter Alias (z. B. Dieter)")) },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = {
                        if (manualChatName.isNotBlank() && manualAliasName.isNotBlank()) {
                            bleManager.addOrUpdateManualGroupAlias(manualChatName, manualAliasName)
                            infoBanner = tr("Gruppen-Alias '{0}' für '{1}' gespeichert.", manualAliasName.trim(), manualChatName.trim())
                            manualChatName = ""
                            manualAliasName = ""
                        }
                    }) {
                        Text(tr("Hinzufügen"))
                    }
                }
            }

            items(manualGroupAliases.entries.toList(), key = { "manual_${it.key}" }) { entry ->
                val manualAvatarCtx = androidx.compose.ui.platform.LocalContext.current
                val currentManualAvatar = AvatarSelectionManager.getContactAvatar(
                    contactKey = entry.key,
                    fallbackName = entry.value.ifBlank { entry.key },
                    isGroup = false
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ComicAvatarBadge(option = currentManualAvatar, modifier = Modifier.size(34.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = entry.value, fontWeight = FontWeight.SemiBold)
                                Text(text = tr("Chat-Name: {0}", entry.key), fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                        TextButton(onClick = {
                            bleManager.removeManualGroupAlias(entry.key)
                            infoBanner = tr("Gruppen-Alias für '{0}' entfernt.", entry.key)
                        }) {
                            Text(tr("Löschen"))
                        }
                    }
                    AvatarPickerRow(
                        selectedOption = currentManualAvatar,
                        allowAutoDefault = true,
                        isAutoSelected = !AvatarSelectionManager.hasContactAvatar(entry.key),
                        onSelectOption = { opt ->
                            AvatarSelectionManager.setContactAvatar(manualAvatarCtx, entry.key, opt?.id)
                            infoBanner = if (opt != null) {
                                tr("Avatar '{0}' für '{1}' gespeichert.", tr(opt.label), entry.value)
                            } else {
                                tr("Automatischer Avatar für '{0}' aktiviert.", entry.value)
                            }
                        }
                    )
                }
            }

            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(tr("3. Gruppenchat / Kanäle aus Gerät übernehmen"), fontWeight = FontWeight.Bold)
                Text(tr("Kanäle werden nur aus dem Funkgerät ausgelesen und nicht neu angelegt oder überschrieben. Du kannst hier einen Alias vergeben und den Chat freigeben."), fontSize = 13.sp, color = Color.Gray)
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = {
                    bleManager.syncChannelsFromDevice()
                    infoBanner = tr("Kanäle werden aus dem Funkgerät geladen...")
                }) {
                    Text(tr("Kanäle aus Gerät laden"))
                }
                if (channels.isEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = tr("Noch keine Kanäle vom Gerät übernommen. Bitte mit Funkgerät verbinden und auf 'Kanäle aus Gerät laden' tippen."),
                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }
            }

            item {
                var channelSearch by rememberSaveable { mutableStateOf("") }
                var channelPage by rememberSaveable { mutableStateOf(0) }
                val channelPageSize = 5

                val sortedChannels = remember(channels, channelSearch) {
                    val q = channelSearch.trim().lowercase()
                    channels
                        .filter { ch ->
                            q.isEmpty() ||
                                ch.displayName.lowercase().contains(q) ||
                                ch.originalName.lowercase().contains(q) ||
                                ch.regionScope.lowercase().contains(q) ||
                                ch.index.toString() == q
                        }
                        .sortedWith(
                            compareByDescending<MeshChannel> { it.isAllowedForKid }
                                .thenBy { it.index }
                        )
                }

                val totalChannelPages = ((sortedChannels.size + channelPageSize - 1) / channelPageSize).coerceAtLeast(1)
                val safeChannelPage = channelPage.coerceIn(0, totalChannelPages - 1)
                LaunchedEffect(totalChannelPages) {
                    if (channelPage >= totalChannelPages) channelPage = (totalChannelPages - 1).coerceAtLeast(0)
                }

                val pageChannels = remember(sortedChannels, safeChannelPage) {
                    val fromIdx = safeChannelPage * channelPageSize
                    val toIdx = minOf(fromIdx + channelPageSize, sortedChannels.size)
                    if (fromIdx < toIdx) sortedChannels.subList(fromIdx, toIdx) else emptyList()
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF7FAFC))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        CompactTextField(
                            value = channelSearch,
                            onValueChange = {
                                channelSearch = it
                                channelPage = 0
                            },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(tr("Kanäle filtern (Name, Scope oder Nr.)...")) },
                            singleLine = true
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { if (safeChannelPage > 0) channelPage = safeChannelPage - 1 },
                                enabled = safeChannelPage > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(tr("◀ Zurück"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                            }
                            Text(
                                text = tr("Seite {0} / {1} ({2} Kanäle)", safeChannelPage + 1, totalChannelPages, sortedChannels.size),
                                modifier = Modifier.weight(1f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2
                            )
                            OutlinedButton(
                                onClick = { if (safeChannelPage < totalChannelPages - 1) channelPage = safeChannelPage + 1 },
                                enabled = safeChannelPage < totalChannelPages - 1,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(tr("Weiter ▶"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                            }
                        }

                        if (pageChannels.isEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = tr("Keine Kanäle gefunden."),
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                        } else {
                            pageChannels.forEach { channel ->
                                var aliasField by remember(channel.index, channel.aliasName) {
                                    mutableStateOf(channel.aliasName)
                                }
                                var scopeField by remember(channel.index, channel.regionScope) {
                                    mutableStateOf(channel.regionScope)
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(text = tr("Kanal {0}: {1}", channel.index, channel.displayName), fontWeight = FontWeight.Bold)
                                            Text(
                                                text = tr("Gerätekanal: {0} • {1}", channel.originalName, if (channel.isEncryptedPskSet) tr("PSK im Gerät") else tr("Offen / kein PSK")),
                                                fontSize = 12.sp,
                                                color = Color.Gray
                                            )
                                            Text(
                                                text = tr("Scope / Region: {0}", channel.regionScope.ifBlank { tr("Standard") }),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF1565C0)
                                            )
                                        }
                                        Switch(
                                            checked = channel.isAllowedForKid,
                                            onCheckedChange = { enabled ->
                                                bleManager.toggleChannelAllowed(channel.index, enabled)
                                                if (enabled) {
                                                    scopePopupChannel = channel
                                                }
                                            }
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    var chAliasFocused by remember(channel.index) { mutableStateOf(false) }
                                    CompactTextField(
                                        value = aliasField,
                                        onValueChange = { aliasField = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { focusState ->
                                                val nowFocused = focusState.isFocused
                                                if (chAliasFocused && !nowFocused && aliasField != channel.aliasName) {
                                                    bleManager.setChannelAlias(channel.index, aliasField)
                                                    infoBanner = tr("Alias für Kanal {0} gespeichert.", channel.index)
                                                }
                                                chAliasFocused = nowFocused
                                            },
                                        placeholder = { Text(tr("Alias (z. B. Familie) – wird beim Verlassen gespeichert")) },
                                        singleLine = true
                                    )
                                    ClearHistoryButton(count = messageCounts["ch_${channel.index}"] ?: 0) {
                                        clearHistoryTarget = "ch_${channel.index}" to channel.displayName
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val chAvatarCtx = androidx.compose.ui.platform.LocalContext.current
                                    val chAvatarKey = "channel_${channel.index}"
                                    val currentChAvatar = AvatarSelectionManager.getContactAvatar(
                                        contactKey = chAvatarKey,
                                        fallbackName = channel.displayName,
                                        isGroup = true
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ComicAvatarBadge(option = currentChAvatar, modifier = Modifier.size(32.dp))
                                        Text(
                                            text = tr("Gruppen-Symbol: {0}", tr(currentChAvatar.label)),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(ComicAvatarOption.groupOptions, key = { it.id }) { gOpt ->
                                            val isSelected = currentChAvatar.id == gOpt.id
                                            Surface(
                                                onClick = {
                                                    AvatarSelectionManager.setContactAvatar(chAvatarCtx, chAvatarKey, gOpt.id)
                                                    infoBanner = tr("Gruppen-Symbol '{0}' für Kanal {1} gespeichert.", tr(gOpt.label), channel.index)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isSelected) gOpt.bgColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                                border = BorderStroke(
                                                    width = if (isSelected) 2.dp else 1.dp,
                                                    color = if (isSelected) gOpt.borderColor else Color(0xFFBDBDBD)
                                                )
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    ComicAvatarBadge(option = gOpt, modifier = Modifier.size(30.dp))
                                                    Text(
                                                        text = tr(gOpt.label),
                                                        fontSize = 10.sp,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    var scopeFocused by remember(channel.index) { mutableStateOf(false) }
                                    var scopeMenuExpanded by remember(channel.index) { mutableStateOf(false) }
                                    val filteredScopes = remember(scopeField) {
                                        val q = scopeField.trim().lowercase()
                                        if (q.isEmpty()) {
                                            MeshCoreBleManager.KNOWN_SCOPES.take(5)
                                        } else {
                                            val startsWithMatches = MeshCoreBleManager.KNOWN_SCOPES.filter {
                                                it.lowercase().startsWith(q)
                                            }
                                            val containsMatches = MeshCoreBleManager.KNOWN_SCOPES.filter {
                                                !it.lowercase().startsWith(q) && it.lowercase().contains(q)
                                            }
                                            (startsWithMatches + containsMatches).take(5)
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFFFFF8E1),
                                        border = BorderStroke(1.5.dp, Color(0xFFF57C00))
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    color = Color(0xFFEF6C00),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "SCOPE",
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                Text(
                                                    text = tr("Region / Scope für Kanal {0}", channel.index),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFE65100)
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            ExposedDropdownMenuBox(
                                                expanded = scopeMenuExpanded && filteredScopes.isNotEmpty(),
                                                onExpandedChange = { expanded ->
                                                    scopeMenuExpanded = expanded && filteredScopes.isNotEmpty()
                                                }
                                            ) {
                                                CompactTextField(
                                                    value = scopeField,
                                                    onValueChange = { raw ->
                                                        if (raw.length <= 32) {
                                                            scopeField = raw
                                                            scopeMenuExpanded = filteredScopes.isNotEmpty()
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .menuAnchor()
                                                        .onFocusChanged { focusState ->
                                                            val nowFocused = focusState.isFocused
                                                            if (nowFocused && filteredScopes.isNotEmpty()) {
                                                                scopeMenuExpanded = true
                                                            } else if (scopeFocused && !nowFocused) {
                                                                scopeMenuExpanded = false
                                                                if (scopeField != channel.regionScope) {
                                                                    bleManager.setChannelRegionScope(channel.index, scopeField)
                                                                    infoBanner = tr("Scope für Kanal {0} gespeichert.", channel.index)
                                                                }
                                                            }
                                                            scopeFocused = nowFocused
                                                        },
                                                    colors = OutlinedTextFieldDefaults.colors(
                                                        focusedContainerColor = Color.White,
                                                        unfocusedContainerColor = Color.White,
                                                        focusedBorderColor = Color(0xFFEF6C00),
                                                        unfocusedBorderColor = Color(0xFFFF9800)
                                                    ),
                                                    placeholder = { Text(tr("Scope eintippen oder wählen (z. B. de-nw, ruhrgebiet)")) },
                                                    singleLine = true
                                                )
                                                ExposedDropdownMenu(
                                                    expanded = scopeMenuExpanded && filteredScopes.isNotEmpty(),
                                                    onDismissRequest = { scopeMenuExpanded = false },
                                                    modifier = Modifier.heightIn(max = 210.dp)
                                                ) {
                                                    filteredScopes.forEach { candidateScope ->
                                                        DropdownMenuItem(
                                                            text = { Text(candidateScope, fontSize = 14.sp) },
                                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                            onClick = {
                                                                scopeField = candidateScope
                                                                scopeMenuExpanded = false
                                                                bleManager.setChannelRegionScope(channel.index, candidateScope)
                                                                infoBanner = tr("Scope '{0}' für Kanal {1} gespeichert.", candidateScope, channel.index)
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (totalChannelPages > 1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { if (safeChannelPage > 0) channelPage = safeChannelPage - 1 },
                                    enabled = safeChannelPage > 0,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(tr("◀ Zurück"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                                }
                                Text(
                                    text = tr("Seite {0} / {1}", safeChannelPage + 1, totalChannelPages),
                                    modifier = Modifier.weight(1f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                    maxLines = 2
                                )
                                OutlinedButton(
                                    onClick = { if (safeChannelPage < totalChannelPages - 1) channelPage = safeChannelPage + 1 },
                                    enabled = safeChannelPage < totalChannelPages - 1,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(tr("Weiter ▶"), maxLines = 1, softWrap = false, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(tr("4. Anzeigename des Kindes im Mesh"), fontWeight = FontWeight.Bold)
                Text(
                    text = if (deviceNodeName.isNotBlank()) {
                        tr("Aktueller Node-Name im Gerät: {0}", deviceNodeName)
                    } else {
                        tr("Aktueller Node-Name im Gerät: wird bei Verbindung ausgelesen...")
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompactTextField(
                        value = kidName,
                        onValueChange = {
                            kidName = it
                            userEditedKidName = true
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(tr("z. B. Leo")) },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = {
                        if (kidName.isNotBlank()) {
                            bleManager.setKidNodeName(kidName)
                            userEditedKidName = false
                            infoBanner = tr("Gerätename '{0}' gesetzt.", kidName)
                        }
                    }) {
                        Text(tr("Speichern"))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val selfAvatarCtx = androidx.compose.ui.platform.LocalContext.current
                val currentSelfAvatar = AvatarSelectionManager.getSelfAvatar()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComicAvatarBadge(option = currentSelfAvatar, modifier = Modifier.size(34.dp))
                    Text(tr("Eigener Avatar"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                AvatarPickerRow(
                    selectedOption = currentSelfAvatar,
                    allowAutoDefault = false,
                    onSelectOption = { opt ->
                        if (opt != null) {
                            AvatarSelectionManager.setSelfAvatar(selfAvatarCtx, opt)
                            infoBanner = tr("Eigener Avatar auf '{0}' geändert.", tr(opt.label))
                        }
                    }
                )
            }

            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                var showNewPin by remember { mutableStateOf(false) }
                val pinEyeIcon: @Composable () -> Unit = {
                    IconButton(onClick = { showNewPin = !showNewPin }) {
                        Icon(
                            imageVector = if (showNewPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showNewPin) tr("PIN verbergen") else tr("PIN anzeigen"),
                            tint = Color.Gray
                        )
                    }
                }
                Text(tr("5. Admin-PIN ändern"), fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = newPin,
                    onValueChange = { raw ->
                        newPin = raw.filter { it in '0'..'9' }.take(AdminPinManager.MAX_PIN_LENGTH)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (showNewPin) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(tr("Neue PIN (4–12 Ziffern)")) },
                    trailingIcon = pinEyeIcon,
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = confirmNewPin,
                    onValueChange = { raw ->
                        confirmNewPin = raw.filter { it in '0'..'9' }.take(AdminPinManager.MAX_PIN_LENGTH)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (showNewPin) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(tr("Neue PIN wiederholen")) },
                    trailingIcon = pinEyeIcon,
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                val settingsCoroutineScope = rememberCoroutineScope()
                var isSavingNewPin by remember { mutableStateOf(false) }
                Button(
                    enabled = !isSavingNewPin,
                    onClick = {
                        when {
                            !AdminPinManager.isValidPin(newPin) -> {
                                pinErrorPopupMessage = tr("Die Admin-PIN muss aus 4 bis 12 Ziffern (0–9) bestehen.")
                            }
                            newPin != confirmNewPin -> {
                                pinErrorPopupMessage = tr("Die beiden eingegebenen PINs stimmen nicht überein. Bitte beide Felder identisch ausfüllen.")
                            }
                            else -> {
                                val pinCandidate = newPin
                                isSavingNewPin = true
                                settingsCoroutineScope.launch {
                                    val saved = pinManager.setPinAsync(pinCandidate)
                                    isSavingNewPin = false
                                    if (saved) {
                                        newPin = ""
                                        confirmNewPin = ""
                                        pinErrorPopupMessage = null
                                        infoBanner = tr("Admin-PIN wurde geändert.")
                                    } else {
                                        pinErrorPopupMessage = tr("Die Admin-PIN konnte nicht gespeichert werden.")
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("PIN setzen"))
                }
            }

            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                val currentReplies by bleManager.quickReplies.collectAsState()
                var reply1 by rememberSaveable(currentReplies) { mutableStateOf(currentReplies.getOrElse(0) { "" }) }
                var reply2 by rememberSaveable(currentReplies) { mutableStateOf(currentReplies.getOrElse(1) { "" }) }
                var reply3 by rememberSaveable(currentReplies) { mutableStateOf(currentReplies.getOrElse(2) { "" }) }
                var reply4 by rememberSaveable(currentReplies) { mutableStateOf(currentReplies.getOrElse(3) { "" }) }

                Text(tr("6. Voreingestellte Schnelltexte (unten im Chat)"), fontWeight = FontWeight.Bold)
                Text(tr("Diese Felder erscheinen direkt über dem Eingabefeld im Chat und können angepasst werden."), fontSize = 13.sp, color = Color.Gray)
                Spacer(modifier = Modifier.height(8.dp))

                CompactTextField(
                    value = reply1,
                    onValueChange = { if (it.length <= 60) reply1 = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Feld 1")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = reply2,
                    onValueChange = { if (it.length <= 60) reply2 = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Feld 2")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = reply3,
                    onValueChange = { if (it.length <= 60) reply3 = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Feld 3")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = reply4,
                    onValueChange = { if (it.length <= 60) reply4 = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Feld 4")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        bleManager.setQuickReplies(listOf(reply1, reply2, reply3, reply4))
                        infoBanner = tr("Schnelltexte gespeichert.")
                    }) {
                        Text(tr("Schnelltexte speichern"))
                    }
                    OutlinedButton(onClick = {
                        bleManager.setQuickReplies(MeshCoreBleManager.DEFAULT_QUICK_REPLIES)
                        infoBanner = tr("Standard-Schnelltexte wiederhergestellt.")
                    }) {
                        Text(tr("Standard"))
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                val retrySec by bleManager.retryIntervalSec.collectAsState()
                var retryInput by rememberSaveable(retrySec) { mutableStateOf(retrySec.toString()) }
                Text(tr("7. Sendewiederholungen"), fontWeight = FontWeight.Bold)
                Text(
                    tr("Abstand zwischen den automatischen Wiederholungen einer nicht bestätigten Einzelnachricht (10–120 Sekunden). Kontakte: 3 Versuche, Roomserver: 6 Versuche."),
                    fontSize = 13.sp,
                    color = Color.Gray
                )
                Spacer(modifier = Modifier.height(6.dp))
                CompactTextField(
                    value = retryInput,
                    onValueChange = { raw -> retryInput = raw.filter { it in '0'..'9' }.take(3) },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(tr("Abstand in Sekunden")) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = {
                        val value = retryInput.toIntOrNull()
                        if (value == null || value < MeshCoreBleManager.MIN_RETRY_INTERVAL_SEC || value > MeshCoreBleManager.MAX_RETRY_INTERVAL_SEC) {
                            infoBanner = tr("Bitte eine Zahl zwischen {0} und {1} eingeben.", MeshCoreBleManager.MIN_RETRY_INTERVAL_SEC, MeshCoreBleManager.MAX_RETRY_INTERVAL_SEC)
                        } else {
                            bleManager.setRetryIntervalSec(value)
                            infoBanner = tr("Wiederholungsabstand gespeichert: {0} Sekunden.", value)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("Speichern"))
                }
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text("8. Sprache / Language", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                LanguageChooser()
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                val adminThemeContext = androidx.compose.ui.platform.LocalContext.current
                val selectedChatTheme = ChatThemeManager.current
                val kidsThemes = remember { ChatTheme.entries.filter { !it.isSeniorFriendly } }
                val seniorThemes = remember { ChatTheme.entries.filter { it.isSeniorFriendly } }
                Text(tr("9. Chat-Hintergrund & Lesbarkeit"), fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = tr("Kinder & Verspielt"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.DarkGray
                )
                Spacer(modifier = Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(kidsThemes, key = { it.id }) { theme ->
                        ThemeSelectionTile(
                            theme = theme,
                            isSelected = theme == selectedChatTheme,
                            onSelect = { ChatThemeManager.set(adminThemeContext, theme) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = tr("Senioren & Klar (Ruhig & Kontrastreich)"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF2E5A36)
                )
                Spacer(modifier = Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(seniorThemes, key = { it.id }) { theme ->
                        ThemeSelectionTile(
                            theme = theme,
                            isSelected = theme == selectedChatTheme,
                            onSelect = { ChatThemeManager.set(adminThemeContext, theme) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                val extraCtx = androidx.compose.ui.platform.LocalContext.current
                val extraIcons = remember {
                    listOf(
                        ComicAvatarOption.ICON_CAR,
                        ComicAvatarOption.ICON_TRUCK,
                        ComicAvatarOption.ICON_BIKE,
                        ComicAvatarOption.ICON_MAILBOX
                    )
                }
                var selectedExtraTargetKey by rememberSaveable { mutableStateOf("") }
                val candidateKeys = remember(contacts, channels) {
                    buildList {
                        channels.forEach { ch ->
                            add("channel_${ch.index}" to tr("Kanal {0}: {1}", ch.index, ch.displayName))
                        }
                        contacts.filter { it.nodeType != 2 }.forEach { c ->
                            add(c.pubKeyPrefixHex to c.displayName)
                        }
                    }
                }
                val activeTargetKey = selectedExtraTargetKey.ifBlank { candidateKeys.firstOrNull()?.first ?: "" }
                val currentAssignedAvatar = if (activeTargetKey.isNotBlank()) {
                    AvatarSelectionManager.getContactAvatar(activeTargetKey, fallbackName = activeTargetKey, isGroup = false)
                } else null

                Text(tr("10. Zusatz-Symbole (PKW, LKW, Fahrrad, Briefkasten)"), fontWeight = FontWeight.Bold)
                Text(
                    text = tr("Wähle einen Chat oder Kanal und weise eines der Symbole zu."),
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (candidateKeys.isEmpty()) {
                    Text(
                        text = tr("Noch keine Kontakte oder Kanäle vorhanden."),
                        fontSize = 12.sp,
                        color = Color.Gray
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(candidateKeys, key = { it.first }) { (tKey, tLabel) ->
                            val isChosen = activeTargetKey == tKey
                            FilterChip(
                                selected = isChosen,
                                onClick = { selectedExtraTargetKey = tKey },
                                label = { Text(tLabel, maxLines = 1, fontSize = 11.sp) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(extraIcons, key = { it.id }) { eOpt ->
                            val isSelected = currentAssignedAvatar?.id == eOpt.id
                            Surface(
                                onClick = {
                                    AvatarSelectionManager.setContactAvatar(extraCtx, activeTargetKey, eOpt.id)
                                    infoBanner = tr("Symbol '{0}' gespeichert.", tr(eOpt.label))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) eOpt.bgColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) eOpt.borderColor else Color(0xFFBDBDBD)
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    ComicAvatarBadge(option = eOpt, modifier = Modifier.size(32.dp))
                                    Text(
                                        text = tr(eOpt.label),
                                        fontSize = 10.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = tr("App-Version: {0}", MeshCoreBleManager.APP_VERSION),
                    fontSize = 13.sp,
                    color = Color.Gray
                )
            }
        }
    }
}

private fun roomLoginLabel(info: RoomLoginInfo?, hasPassword: Boolean): String {
    if (info == null) {
        return if (hasPassword) tr("Roomserver: nicht angemeldet") else tr("Roomserver: kein Passwort gespeichert")
    }
    return when (info.status) {
        RoomLoginStatus.LOGGING_IN -> tr("Roomserver: Anmeldung läuft …")
        RoomLoginStatus.LOGGED_IN -> tr("Roomserver: angemeldet")
        RoomLoginStatus.FAILED -> if (info.detail.isNotBlank()) {
            tr("Roomserver: Anmeldung fehlgeschlagen – {0}", info.detail)
        } else {
            tr("Roomserver: Anmeldung fehlgeschlagen")
        }
    }
}

private fun roomLoginColor(info: RoomLoginInfo?): Color = when (info?.status) {
    RoomLoginStatus.LOGGED_IN -> Color(0xFF2E7D32)
    RoomLoginStatus.FAILED -> Color(0xFFC62828)
    RoomLoginStatus.LOGGING_IN -> Color(0xFFEF6C00)
    null -> Color.Gray
}

/** Flaggen-Auswahl (Deutsch / English). Die Sprache gilt sofort und wird gespeichert. */
@Composable
fun LanguageChooser() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val lang = AppLanguage.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = lang == "de",
            onClick = { AppLanguage.set(ctx, "de") },
            label = { Text("\uD83C\uDDE9\uD83C\uDDEA  Deutsch", fontSize = 15.sp) }
        )
        FilterChip(
            selected = lang == "en",
            onClick = { AppLanguage.set(ctx, "en") },
            label = { Text("\uD83C\uDDEC\uD83C\uDDE7  English", fontSize = 15.sp) }
        )
    }
}

/** Randabstand von Dialogen im Admin-Bereich zum Bildschirmrand. */
private val ADMIN_DIALOG_OUTER_MARGIN = 8.dp

/** Innenabstand des Dialoginhalts im Admin-Bereich. */
private val ADMIN_DIALOG_INNER_PADDING = 12.dp

/**
 * Wie AlertDialog, aber mit schmalem Rand (8 dp zum Bildschirmrand, 12 dp Innenabstand) und fast voller Breite.
 * Parameter wie bei AlertDialog, damit Aufrufe einfach getauscht werden können.
 */
@Composable
fun CompactAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(ADMIN_DIALOG_OUTER_MARGIN)
        ) {
            Column(modifier = Modifier.padding(ADMIN_DIALOG_INNER_PADDING)) {
                if (title != null) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                if (text != null) {
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
private fun ClearHistoryButton(count: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = count > 0) {
        Text(
            text = tr("Chatverlauf löschen ({0})", count),
            fontSize = 12.sp,
            color = if (count > 0) Color(0xFFC62828) else Color.Gray
        )
    }
}

/** Innenabstand der Eingabefelder im Admin-Bereich (Standard von Material wäre 16 dp). */
private val ADMIN_FIELD_PADDING = 8.dp

/**
 * Wie OutlinedTextField, aber mit schmalem Innenabstand (8 dp statt 16 dp) und ohne die feste Mindesthöhe von 56 dp.
 * Platzhaltertext in kleinerer Schrift, damit er seltener umbricht.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors()
) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val styledPlaceholder: (@Composable () -> Unit)? = if (placeholder != null) {
        { ProvideTextStyle(MaterialTheme.typography.bodyMedium) { placeholder() } }
    } else {
        null
    }
    val textColor = if (focused) colors.focusedTextColor else colors.unfocusedTextColor
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.then(
            if (label != null) Modifier.padding(top = 8.dp) else Modifier
        ),
        enabled = enabled,
        textStyle = LocalTextStyle.current.copy(color = textColor),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = keyboardOptions,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        decorationBox = { innerTextField ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = value,
                innerTextField = innerTextField,
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = visualTransformation,
                interactionSource = interactionSource,
                label = label,
                placeholder = styledPlaceholder,
                trailingIcon = trailingIcon,
                colors = colors,
                contentPadding = PaddingValues(horizontal = ADMIN_FIELD_PADDING, vertical = ADMIN_FIELD_PADDING)
            )
        }
    )
}


@Composable
private fun ThemeSelectionTile(
    theme: ChatTheme,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(12.dp),
        color = theme.baseColor,
        border = BorderStroke(
            width = if (isSelected) 2.5.dp else 1.dp,
            color = if (isSelected) theme.accentColor else Color(0xFFBDBDBD)
        ),
        modifier = Modifier.width(128.dp)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(theme.accentColor)
            )
            Text(
                text = tr(theme.labelKey),
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = tr(theme.subtitleKey),
                fontSize = 11.sp,
                color = Color.DarkGray,
                maxLines = 1
            )
        }
    }
}
