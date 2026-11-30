package ai.anya.companion.core.data.repository

import ai.anya.companion.core.domain.download.PhoneTaskActivity
import ai.anya.companion.core.domain.download.SessionTaskStatus
import ai.anya.companion.core.model.session.RemoteTaskStatus
import ai.anya.companion.core.common.di.ApplicationScope
import ai.anya.companion.core.common.di.IoDispatcher
import ai.anya.companion.core.common.result.AnyaError
import ai.anya.companion.core.common.result.userMessage
import ai.anya.companion.core.common.result.AnyaResult
import ai.anya.companion.core.domain.repository.ApprovalRepository
import ai.anya.companion.core.domain.repository.ConnectionRepository
import ai.anya.companion.core.domain.repository.ConnectionState
import ai.anya.companion.core.domain.repository.SessionRepository
import ai.anya.companion.core.domain.repository.WorkspaceRepository
import ai.anya.companion.core.data.local.AttachCatalogStore
import ai.anya.companion.core.data.local.ImageGenComposeStore
import ai.anya.companion.core.data.local.InboxResultStore
import ai.anya.companion.core.data.local.HistoryPage
import ai.anya.companion.core.data.local.SessionHistoryStore
import ai.anya.companion.core.model.inbox.InboxResultKind
import ai.anya.companion.core.model.inbox.InboxResultRecord
import ai.anya.companion.core.data.local.CredentialStore
import ai.anya.companion.core.data.local.CompanionIdentityStore
import ai.anya.companion.core.model.approval.ApprovalDecision
import ai.anya.companion.core.model.approval.ApprovalKind
import ai.anya.companion.core.model.approval.AskUserQuestion
import ai.anya.companion.core.model.approval.PendingApproval
import ai.anya.companion.core.model.protocol.ApprovalDecisionWire
import ai.anya.companion.core.model.protocol.ClientMessage
import ai.anya.companion.core.model.protocol.DeviceCredential
import ai.anya.companion.core.model.protocol.HostDisplayName
import ai.anya.companion.core.model.protocol.PairingPayload
import ai.anya.companion.core.model.protocol.ServerMessage
import ai.anya.companion.core.model.session.AgentRunState
import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatMode
import ai.anya.companion.core.model.session.ChatModelInfo
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.ChatSessionSummary
import ai.anya.companion.core.model.session.CodeChangeEntry
import ai.anya.companion.core.model.session.ContextUsageSnapshot
import ai.anya.companion.core.model.image.ImageGenCompose
import ai.anya.companion.core.model.image.ImageGenOptions
import ai.anya.companion.core.model.protocol.ImageGenWire
import ai.anya.companion.core.model.session.MessageCacheUsage
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.PlanTaskItem
import ai.anya.companion.core.model.session.SessionCheckpoint
import ai.anya.companion.core.model.session.SessionCompose
import ai.anya.companion.core.model.session.SessionSearchHit
import ai.anya.companion.core.model.session.SessionSearchMatchKind
import ai.anya.companion.core.model.session.ToolActivity
import ai.anya.companion.core.model.session.ToolApprovalMode
import ai.anya.companion.core.model.session.ToolPreviewPayload
import ai.anya.companion.core.model.session.ChatSharedFile
import ai.anya.companion.core.model.session.ChatSharedUrl
import ai.anya.companion.core.model.session.SharedFileStatus
import ai.anya.companion.core.model.session.WorkTimelineItem
import ai.anya.companion.core.model.session.appendTimelineText
import ai.anya.companion.core.model.session.appendTimelineTool
import ai.anya.companion.core.model.session.wireValue
import ai.anya.companion.core.model.workspace.CompanionFileOffer
import ai.anya.companion.core.model.workspace.CompanionUrlOffer
import ai.anya.companion.core.model.workspace.DownloadedWorkspaceFile
import ai.anya.companion.core.model.workspace.EnvironmentContext
import ai.anya.companion.core.model.workspace.UploadedCompanionFile
import ai.anya.companion.core.model.workspace.FileContent
import ai.anya.companion.core.model.workspace.McpServerSummary
import ai.anya.companion.core.model.workspace.SkillSummary
import ai.anya.companion.core.model.workspace.WorkspaceFilesCatalog
import ai.anya.companion.core.model.workspace.WorkspaceSnapshot
import ai.anya.companion.core.model.workspace.WorkspaceSummary
import ai.anya.companion.core.model.workspace.downloadPathCandidates
import ai.anya.companion.core.model.workspace.normalizeSharedFilePath
import ai.anya.companion.core.network.gateway.GatewaySocketState
import ai.anya.companion.core.network.gateway.RemoteGatewayClient
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
public class DefaultConnectionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val credentialStore: CredentialStore,
    private val identityStore: CompanionIdentityStore,
    private val gateway: RemoteGatewayClient,
    @ApplicationScope private val appScope: CoroutineScope,
) : ConnectionRepository {

    private val _connectionState = MutableStateFlow(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    /** Installed versionName, reported in `hello.appVersion` so the desktop can log/gate clients. */
    private val appVersion: String by lazy {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: RemoteGatewayClient.UNKNOWN_APP_VERSION
    }

    /** Label shown on the desktop paired-device list. */
    private val deviceName: String by lazy {
        runCatching {
            android.provider.Settings.Global
                .getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: android.os.Build.MODEL.trim().takeIf { it.isNotEmpty() }
            ?: "Android"
    }

    private val _credential = MutableStateFlow<DeviceCredential?>(null)
    override val credential: StateFlow<DeviceCredential?> = _credential.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<DeviceCredential>>(emptyList())
    override val pairedDevices: StateFlow<List<DeviceCredential>> = _pairedDevices.asStateFlow()

    /** When true, keep trying to stay online whenever a credential exists. */
    private val preferences = context.getSharedPreferences("anya_connection", Context.MODE_PRIVATE)
    private val wantConnected = MutableStateFlow(preferences.getBoolean("connect", true))
    override val backgroundConnectionRequested: Flow<Boolean> =
        combine(credentialStore.credentialFlow, wantConnected) { paired, enabled -> paired != null && enabled }
            .distinctUntilChanged()

    private fun setConnectionDesired(enabled: Boolean) {
        wantConnected.value = enabled
        preferences.edit().putBoolean("connect", enabled).apply()
    }
    private val connectMutex = Mutex()
    private var reconnectJob: Job? = null
    private val lastAttempt = java.util.concurrent.atomic.AtomicReference<DeviceCredential?>(null)
    private val lastGoodEndpoint = java.util.concurrent.atomic.AtomicReference<String?>(null)

    /** The startup cancel action applies only before the first successful hello. */
    private val sessionReachedConnected = java.util.concurrent.atomic.AtomicBoolean(false)

    private companion object {
        /** No server ping within this window ⇒ treat the socket as half-open. */
        const val STALE_DEADLINE_MS: Long = 45_000L
        /** Phone → desktop keep-alive so proxies see bidirectional traffic. */
        const val CLIENT_HEARTBEAT_MS: Long = 20_000L
        /** How often to check for a stale link. */
        const val STALE_POLL_MS: Long = 5_000L
        /** Desktop hello window is 20s; wait a bit less so we can still fallback. */
        const val HELLO_TIMEOUT_MS: Long = 15_000L
    }

    init {
        appScope.launch {
            credentialStore.rosterFlow.collect { roster ->
                val previousKey = _credential.value?.rosterKey()
                val saved = roster.active()
                _pairedDevices.value = roster.devices
                _credential.value = saved
                saved?.lastGoodEndpointKey()?.let { lastGoodEndpoint.compareAndSet(null, it) }
                if (saved == null) {
                    sessionReachedConnected.set(false)
                    lastGoodEndpoint.set(null)
                    lastAttempt.set(null)
                    reconnectJob?.cancel()
                    gateway.disconnect()
                    _connectionState.value = ConnectionState.Disconnected
                } else if (saved.rosterKey() != previousKey) {
                    lastGoodEndpoint.set(saved.lastGoodEndpointKey())
                    lastAttempt.set(null)
                    if (previousKey != null) {
                        sessionReachedConnected.set(false)
                        reconnectJob?.cancel()
                        gateway.disconnect()
                    }
                    if (wantConnected.value) {
                        ensureConnected(saved)
                    }
                } else if (wantConnected.value) {
                    ensureConnected(saved)
                }
            }
        }
        appScope.launch {
            gateway.state.collect { socketState ->
                when (socketState) {
                    GatewaySocketState.Connecting -> {
                        if (_connectionState.value != ConnectionState.Reconnecting) {
                            _connectionState.value = ConnectionState.Connecting
                        }
                    }
                    GatewaySocketState.Open -> {
                        // Authenticated Connected is set only after hello.ok.
                        if (_connectionState.value != ConnectionState.Connected &&
                            _connectionState.value != ConnectionState.Reconnecting
                        ) {
                            _connectionState.value = ConnectionState.Connecting
                        }
                    }
                    GatewaySocketState.Failed -> {
                        _connectionState.value = if (shouldKeepRetrying()) {
                            ConnectionState.Reconnecting
                        } else {
                            ConnectionState.Error
                        }
                        if (shouldKeepRetrying()) {
                            scheduleReconnect()
                        } else {
                            reconnectJob?.cancel()
                        }
                    }
                    GatewaySocketState.Idle,
                    GatewaySocketState.Closed,
                    GatewaySocketState.Closing,
                    -> {
                        if (shouldKeepRetrying()) {
                            if (_connectionState.value == ConnectionState.Connected) {
                                _connectionState.value = ConnectionState.Reconnecting
                            }
                            scheduleReconnect()
                        } else if (!wantConnected.value) {
                            _connectionState.value = ConnectionState.Disconnected
                        } else {
                            reconnectJob?.cancel()
                            _connectionState.value = ConnectionState.Error
                        }
                    }
                }
            }
        }
        appScope.launch {
            gateway.incoming.collect { message ->
                when (message) {
                    is ServerMessage.HelloOk -> {
                        sessionReachedConnected.set(true)
                        reconnectJob?.cancel()
                        _connectionState.value = ConnectionState.Connected
                        lastAttempt.get()?.let { rememberLastGood(it) }
                    }
                    is ServerMessage.HelloError -> {
                        _connectionState.value = ConnectionState.Error
                        setConnectionDesired(false)
                        gateway.disconnect()
                    }
                    else -> Unit
                }
            }
        }
        registerNetworkCallback()
        startClientHeartbeat()
        startStaleWatchdog()
        // Safety net: if we ever sit in Connecting/Reconnecting for too long — e.g. a
        // socket opens but, for whatever reason, nothing ends up sending hello for it —
        // don't leave the user staring at "连接中" forever (or until they notice and
        // manually disconnect/reconnect). Force a clean restart of the connect flow.
        appScope.launch {
            var stuckWatchdog: Job? = null
            connectionState.collect { current ->
                stuckWatchdog?.cancel()
                if (current == ConnectionState.Connecting || current == ConnectionState.Reconnecting) {
                    stuckWatchdog = launch {
                        delay(15_000)
                        if (_connectionState.value != current) return@launch
                        if (!wantConnected.value) return@launch
                        // Handshake / LAN?public fallback can take >15s. Only recycle a
                        // socket that opened but never finished hello.
                        if (gateway.state.value != GatewaySocketState.Open) return@launch
                        Timber.w("Connection stuck in %s for 15s with socket open; forcing a clean reconnect", current)
                        gateway.disconnect()
                        reconnectJob?.cancel()
                        if (shouldKeepRetrying()) {
                            scheduleReconnect()
                        } else {
                            _connectionState.value = ConnectionState.Error
                        }
                    }
                }
            }
        }
    }

    /** Phone-initiated keep-alive: proxies that only forward client?server traffic stay warm. */
    private fun startClientHeartbeat() {
        appScope.launch {
            while (isActive) {
                delay(CLIENT_HEARTBEAT_MS)
                if (!wantConnected.value) continue
                if (_connectionState.value != ConnectionState.Connected) continue
                if (gateway.state.value != GatewaySocketState.Open) continue
                gateway.send(ClientMessage.Pong(System.currentTimeMillis()))
            }
        }
    }

    /**
     * If the desktop's 15s app-level pings stop arriving, the socket is almost certainly
     * half-open (carrier NAT / tunnel blip). Recycle immediately instead of waiting for
     * the next failed send.
     */
    private fun startStaleWatchdog() {
        appScope.launch {
            while (isActive) {
                delay(STALE_POLL_MS)
                if (!wantConnected.value) continue
                if (_connectionState.value != ConnectionState.Connected) continue
                if (gateway.state.value != GatewaySocketState.Open) continue
                val idle = gateway.inboundIdleMillis()
                if (idle < STALE_DEADLINE_MS) continue
                Timber.w("No server traffic for %dms; recycling gateway socket", idle)
                gateway.disconnect()
                reconnectJob?.cancel()
                scheduleReconnect()
            }
        }
    }

    override suspend fun pair(
        payload: PairingPayload,
        replaceDeviceId: String?,
    ): AnyaResult<DeviceCredential> {
        val existing = matchExistingDevice(_pairedDevices.value, payload, replaceDeviceId)
        val displayName = HostDisplayName.orFallback(
            payload.displayName ?: existing?.displayName ?: HostDisplayName.suggest(
                host = payload.host,
                lanHost = payload.lanHost,
                deviceName = payload.deviceName,
                existing = existing?.displayName,
            ),
        )
        // Stable phone identity for desktop; desktopKey keeps multi-PC roster slots distinct.
        val phoneId = existing?.deviceId ?: identityStore.getOrCreate()
        val desktopKey = existing?.rosterKey() ?: java.util.UUID.randomUUID().toString()
        val credential = DeviceCredential(
            deviceId = phoneId,
            credential = payload.pairingToken,
            host = payload.host,
            port = payload.port,
            scheme = payload.scheme,
            pairedAtEpochMs = existing?.pairedAtEpochMs ?: System.currentTimeMillis(),
            lanHost = payload.lanHost ?: existing?.lanHost,
            lanPort = payload.lanPort ?: existing?.lanPort,
            displayName = displayName,
            desktopKey = desktopKey,
        )
        sessionReachedConnected.set(false)
        lastGoodEndpoint.set(null)
        lastAttempt.set(null)
        reconnectJob?.cancel()
        gateway.disconnect()
        setConnectionDesired(true)
        credentialStore.upsert(credential, makeActive = true)
        _credential.value = credential
        _pairedDevices.update { list ->
            list.filterNot { it.rosterKey() == credential.rosterKey() } + credential
        }
        ensureConnected(credential)
        return AnyaResult.Success(credential)
    }

    override suspend fun switchDevice(deviceId: String): AnyaResult<Unit> {
        val target = _pairedDevices.value.find { it.rosterKey() == deviceId }
            ?: return AnyaResult.Failure(AnyaError.NotPaired())
        if (target.rosterKey() == _credential.value?.rosterKey()) {
            return connect()
        }
        setConnectionDesired(true)
        sessionReachedConnected.set(false)
        lastGoodEndpoint.set(target.lastGoodEndpointKey())
        lastAttempt.set(null)
        reconnectJob?.cancel()
        gateway.disconnect()
        _connectionState.value = ConnectionState.Connecting
        _credential.value = target
        credentialStore.setActive(deviceId)
        return ensureConnected(target)
    }

    override suspend fun renameDevice(deviceId: String, displayName: String) {
        val current = _pairedDevices.value.find { it.rosterKey() == deviceId } ?: return
        val name = HostDisplayName.orFallback(displayName)
        if (current.displayName == name) return
        val updated = current.copy(displayName = name)
        credentialStore.upsert(
            updated,
            makeActive = current.rosterKey() == _credential.value?.rosterKey(),
        )
        _pairedDevices.update { list ->
            list.map { if (it.rosterKey() == deviceId) updated else it }
        }
        if (_credential.value?.rosterKey() == deviceId) {
            _credential.value = updated
        }
    }

    override suspend fun removeDevice(deviceId: String) {
        val wasActive = _credential.value?.rosterKey() == deviceId
        credentialStore.remove(deviceId)
        _pairedDevices.update { list -> list.filterNot { it.rosterKey() == deviceId } }
        if (!wasActive) return
        sessionReachedConnected.set(false)
        lastGoodEndpoint.set(null)
        lastAttempt.set(null)
        reconnectJob?.cancel()
        gateway.disconnect()
        val next = _pairedDevices.value.maxByOrNull { it.pairedAtEpochMs }
        _credential.value = next
        if (next == null) {
            setConnectionDesired(true)
            _connectionState.value = ConnectionState.Disconnected
        } else {
            setConnectionDesired(true)
            _connectionState.value = ConnectionState.Connecting
            ensureConnected(next)
        }
    }

    override suspend fun connect(): AnyaResult<Unit> {
        val credential = _credential.value
            ?: return AnyaResult.Failure(AnyaError.NotPaired())
        setConnectionDesired(true)
        reconnectJob?.cancel()
        return ensureConnected(credential)
    }

    override suspend fun disconnect() {
        setConnectionDesired(false)
        reconnectJob?.cancel()
        gateway.disconnect()
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun clearPairing() {
        val activeId = _credential.value?.deviceId
        if (activeId != null) {
            removeDevice(activeId)
        } else {
            disconnect()
            credentialStore.clear()
            _credential.value = null
            _pairedDevices.value = emptyList()
        }
    }

    override fun nudge() {
        if (!wantConnected.value || _credential.value == null) return
        if (isSocketHealthy() || isHandshakeInProgress()) return
        reconnectJob?.cancel()
        scheduleReconnect()
    }

    override fun abandonUnreachableBoot() {
        if (sessionReachedConnected.get()) return
        setConnectionDesired(false)
        reconnectJob?.cancel()
        gateway.disconnect()
        _connectionState.value = ConnectionState.Error
    }

    private fun shouldKeepRetrying(): Boolean =
        wantConnected.value && _credential.value != null

    /**
     * Reconnect immediately on real default-network transitions (Wi-Fi ↔ cellular).
     * OEM devices often emit a new [android.net.Network] handle on resume without
     * changing transport; tearing down a live Cloudflare socket for that is what
     * made the link drop for a moment after leaving the app.
     */
    private fun registerNetworkCallback() {
        val connectivity =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
        val lastNetwork = java.util.concurrent.atomic.AtomicReference<android.net.Network?>(null)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                val previous = lastNetwork.getAndSet(network)
                if (!wantConnected.value || _credential.value == null) return
                val pathChanged = previous != null &&
                    !sameDefaultPath(connectivity, previous, network)
                if (pathChanged) {
                    Timber.i("Default network path changed; recycling gateway socket")
                    gateway.disconnect()
                    reconnectJob?.cancel()
                    scheduleReconnect()
                    return
                }
                if (isSocketHealthy() || isHandshakeInProgress()) return
                reconnectJob?.cancel()
                scheduleReconnect()
            }

            override fun onLost(network: android.net.Network) {
                lastNetwork.compareAndSet(network, null)
                // Don't flip UI to Reconnecting: OEMs fire onLost when backgrounding
                // even though the socket is still alive. Closed/Failed + stale watchdog
                // cover a real drop.
            }
        }
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure { Timber.w(it, "registerDefaultNetworkCallback failed") }
    }

    private fun isSocketHealthy(): Boolean =
        _connectionState.value == ConnectionState.Connected &&
            gateway.state.value == GatewaySocketState.Open

    private fun isHandshakeInProgress(): Boolean {
        val socket = gateway.state.value
        val conn = _connectionState.value
        return socket == GatewaySocketState.Connecting ||
            (socket == GatewaySocketState.Open &&
                (conn == ConnectionState.Connecting || conn == ConnectionState.Reconnecting))
    }

    private fun sameDefaultPath(
        connectivity: ConnectivityManager,
        previous: android.net.Network,
        current: android.net.Network,
    ): Boolean {
        if (previous == current) return true
        val prevCaps = connectivity.getNetworkCapabilities(previous) ?: return true
        val currCaps = connectivity.getNetworkCapabilities(current) ?: return true
        return defaultTransports(prevCaps) == defaultTransports(currCaps)
    }

    private fun defaultTransports(caps: NetworkCapabilities): Set<Int> = buildSet {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            add(NetworkCapabilities.TRANSPORT_WIFI)
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            add(NetworkCapabilities.TRANSPORT_CELLULAR)
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            add(NetworkCapabilities.TRANSPORT_ETHERNET)
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            add(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    @Synchronized
    private fun scheduleReconnect() {
        if (!shouldKeepRetrying()) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = appScope.launch {
            var attempt = 0
            while (isActive && shouldKeepRetrying()) {
                val credential = _credential.value ?: return@launch
                if (isSocketHealthy()) return@launch
                if (isHandshakeInProgress()) {
                    delay(500)
                    continue
                }
                _connectionState.value = ConnectionState.Reconnecting
                attempt += 1
                // Faster first retries help Cloudflare Tunnel blips recover quickly.
                val backoffMs = when (attempt) {
                    1 -> 300L
                    2 -> 700L
                    3 -> 1_500L
                    4 -> 3_000L
                    5 -> 8_000L
                    6 -> 15_000L
                    else -> 30_000L
                }
                delay(backoffMs)
                if (!shouldKeepRetrying()) return@launch
                if (isSocketHealthy()) return@launch
                if (isHandshakeInProgress()) continue
                if (_credential.value?.rosterKey() != credential.rosterKey()) continue
                ensureConnected(credential)
                if (isSocketHealthy()) return@launch
            }

        }
    }

    // NOTE: deliberately does NOT cancel `reconnectJob` here — `scheduleReconnect()`'s
    // own retry loop calls this function on every attempt, and it *is* running inside
    // that same job. Cancelling it from in here would cancel its own coroutine mid-call,
    // silently killing the retry loop after a single attempt (it would throw out of this
    // very suspend call via CancellationException). Callers that need to supersede a
    // pending reconnect loop (e.g. an explicit user-initiated connect) cancel it themselves
    // before calling in.
    private suspend fun ensureConnected(credential: DeviceCredential): AnyaResult<Unit> =
        connectMutex.withLock {
            when (gateway.state.value) {
                GatewaySocketState.Open -> {
                    if (_connectionState.value == ConnectionState.Connected) {
                        AnyaResult.Success(Unit)
                    } else {
                        awaitHello()
                    }
                }
                GatewaySocketState.Connecting -> {
                    val ready = waitForOpenOrFail()
                    if (ready is AnyaResult.Failure) return@withLock ready
                    awaitHello()
                }
                else -> {
                    if (_connectionState.value != ConnectionState.Reconnecting) {
                        _connectionState.value = ConnectionState.Connecting
                    }
                    openWithFallback(credential)
                }
            }
        }

    /**
     * Try last-good endpoint first, then LAN (when on Wi-Fi), then the public host.
     * Same-Wi-Fi phones skip Cloudflare entirely — much more stable in China.
     */
    private suspend fun openWithFallback(credential: DeviceCredential): AnyaResult<Unit> {
        val candidates = orderedCandidates(credential)
        if (candidates.isEmpty()) {
            _connectionState.value = ConnectionState.Error
            return AnyaResult.Failure(AnyaError.Network("No reachable gateway endpoint"))
        }
        var lastFailure: AnyaResult.Failure? = null
        for ((index, candidate) in candidates.withIndex()) {
            Timber.i(
                "Gateway connect attempt %d/%d → %s://%s:%d",
                index + 1,
                candidates.size,
                candidate.scheme,
                candidate.host,
                candidate.port,
            )
            lastAttempt.set(candidate)
            val timeoutMs = connectTimeoutMs(credential, candidate, candidates.size)
            val handshakeTries = 1
            var openedOk = false
            handshake@ for (tryIndex in 0 until handshakeTries) {
                val opened = gateway.connect(candidate, timeoutMs, appVersion, deviceName)
                if (opened is AnyaResult.Failure) {
                    lastFailure = opened
                    continue
                }
                val startedAt = System.currentTimeMillis()
                when (val ready = waitForOpenOrFail(timeoutMs)) {
                    is AnyaResult.Success -> {
                        openedOk = true
                        break@handshake
                    }
                    is AnyaResult.Failure -> {
                        lastFailure = ready
                        val elapsed = System.currentTimeMillis() - startedAt
                        if (tryIndex < handshakeTries - 1 && elapsed < 4_000L) {
                            Timber.w(
                                "Public gateway handshake dropped in %dms; retrying same endpoint",
                                elapsed,
                            )
                            delay(250)
                        }
                    }
                }
            }
            if (!openedOk) continue
            // Always hello with the stored credential identity (deviceId / token);
            // only the transport endpoint differs per candidate.
            when (val hello = awaitHello()) {
                is AnyaResult.Success -> return hello
                is AnyaResult.Failure -> {
                    lastFailure = hello
                    if (!wantConnected.value) break
                    Timber.w(
                        "hello failed on %s://%s:%d — trying next candidate",
                        candidate.scheme,
                        candidate.host,
                        candidate.port,
                    )
                    gateway.disconnect()
                }
            }
        }
        if (shouldKeepRetrying()) {
            _connectionState.value = ConnectionState.Reconnecting
            scheduleReconnect()
        } else {
            _connectionState.value = ConnectionState.Error
        }
        return lastFailure ?: AnyaResult.Failure(AnyaError.Network("Gateway connect failed"))
    }

    private fun matchExistingDevice(
        devices: List<DeviceCredential>,
        payload: PairingPayload,
        replaceDeviceId: String?,
    ): DeviceCredential? {
        if (!replaceDeviceId.isNullOrBlank()) {
            devices.find { it.rosterKey() == replaceDeviceId }?.let { return it }
        }
        val lan = payload.lanHost?.trim()?.takeIf { it.isNotEmpty() }
        if (lan != null) {
            devices.find { it.lanHost?.trim().equals(lan, ignoreCase = true) }?.let { return it }
        }
        val host = payload.host.trim()
        devices.find { it.host.equals(host, ignoreCase = true) }?.let { return it }
        // Tunnel hostname rotates often; if only one desktop is stored, treat re-scan as repair.
        if (devices.size == 1) return devices.first()
        return null
    }

    private fun orderedCandidates(credential: DeviceCredential): List<DeviceCredential> {
        var list = credential.connectCandidates()
        if (!shouldProbeLan()) {
            val lan = credential.lanHost?.trim().orEmpty()
            if (lan.isNotEmpty()) {
                list = list.filterNot { it.host == lan && it.scheme == "ws" }
            }
        }
        val prefer = lastGoodEndpoint.get() ?: credential.lastGoodEndpointKey()
        if (prefer != null) {
            val sticky = list.filter { it.endpointKey() == prefer }
            val rest = list.filter { it.endpointKey() != prefer }
            list = sticky + rest
        }
        return list
    }

    private fun shouldProbeLan(): Boolean {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun connectTimeoutMs(
        credential: DeviceCredential,
        candidate: DeviceCredential,
        candidateCount: Int,
    ): Long {
        val lan = credential.lanHost?.trim().orEmpty()
        val lanProbe = candidateCount > 1 &&
            candidate.scheme == "ws" &&
            lan.isNotEmpty() &&
            candidate.host == lan
        return if (lanProbe) {
            RemoteGatewayClient.LAN_CONNECT_TIMEOUT_MS
        } else {
            RemoteGatewayClient.CONNECT_TIMEOUT_MS
        }
    }

    private fun rememberLastGood(candidate: DeviceCredential) {
        lastGoodEndpoint.set(candidate.endpointKey())
        val current = _credential.value ?: return
        if (current.lastGoodHost == candidate.host &&
            current.lastGoodPort == candidate.port &&
            current.lastGoodScheme == candidate.scheme
        ) {
            return
        }
        val updated = current.copy(
            lastGoodHost = candidate.host,
            lastGoodPort = candidate.port,
            lastGoodScheme = candidate.scheme,
        )
        _credential.value = updated
        _pairedDevices.update { list ->
            list.map { if (it.rosterKey() == updated.rosterKey()) updated else it }
        }
        appScope.launch { credentialStore.upsert(updated, makeActive = true) }
    }

    private suspend fun awaitHello(): AnyaResult<Unit> {
        val authed = withTimeoutOrNull(HELLO_TIMEOUT_MS) {
            combine(connectionState, gateway.state) { connection, socket ->
                when {
                    socket != GatewaySocketState.Open -> ConnectionState.Disconnected
                    connection == ConnectionState.Connected || connection == ConnectionState.Error -> connection
                    else -> null
                }
            }.first { it != null }
        }
        return when (authed) {
            ConnectionState.Connected -> AnyaResult.Success(Unit)
            ConnectionState.Disconnected -> AnyaResult.Failure(AnyaError.Network("connection dropped during hello"))
            ConnectionState.Error -> {
                val socket = gateway.state.value
                if (socket == GatewaySocketState.Failed || socket == GatewaySocketState.Closed) {
                    AnyaResult.Failure(AnyaError.Network("connection dropped during hello"))
                } else {
                    AnyaResult.Failure(AnyaError.Unauthorized("hello rejected"))
                }
            }
            else -> AnyaResult.Failure(AnyaError.Network("hello timed out"))
        }
    }

    private suspend fun waitForOpenOrFail(
        timeoutMs: Long = RemoteGatewayClient.CONNECT_TIMEOUT_MS,
    ): AnyaResult<Unit> {
        val terminal = withTimeoutOrNull(timeoutMs) {
            gateway.state.first {
                it == GatewaySocketState.Open ||
                    it == GatewaySocketState.Failed ||
                    it == GatewaySocketState.Closed
            }
        }
        return when (terminal) {
            GatewaySocketState.Open -> AnyaResult.Success(Unit)
            null -> {
                gateway.disconnect()
                AnyaResult.Failure(AnyaError.Network("连接超时，已自动断开并重试"))
            }
            else -> AnyaResult.Failure(AnyaError.Network("Gateway connect failed"))
        }
    }
}

@Singleton
public class DefaultSessionRepository @Inject constructor(
    private val gateway: RemoteGatewayClient,
    private val json: Json,
    private val connectionRepository: ConnectionRepository,
    @ApplicationContext private val context: Context,
    @ApplicationScope private val appScope: CoroutineScope,
    private val completionNotifier: dagger.Lazy<ai.anya.companion.core.domain.download.CompletionNotifier>,
    private val inboxResultStore: InboxResultStore,
    private val imageGenComposeStore: ImageGenComposeStore,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val sessionHistoryStore: SessionHistoryStore,
) : SessionRepository {

    private val _sessions = MutableStateFlow<List<ChatSessionSummary>>(emptyList())
    override val sessions: StateFlow<List<ChatSessionSummary>> = _sessions.asStateFlow()

    private val _archivedSessions = MutableStateFlow<List<ChatSessionSummary>>(emptyList())
    override val archivedSessions: StateFlow<List<ChatSessionSummary>> = _archivedSessions.asStateFlow()

    private val _workspaces = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    override val workspaces: StateFlow<List<WorkspaceSummary>> = _workspaces.asStateFlow()

    private val _archivedWorkspaces = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    override val archivedWorkspaces: StateFlow<List<WorkspaceSummary>> = _archivedWorkspaces.asStateFlow()

    private val _imageGenOptions = MutableStateFlow(ImageGenOptions())
    override val imageGenOptions: StateFlow<ImageGenOptions> = _imageGenOptions.asStateFlow()

    override val imageGenCompose: Flow<ImageGenCompose> = imageGenComposeStore.flow

    override suspend fun saveImageGenCompose(compose: ImageGenCompose) {
        imageGenComposeStore.save(compose)
    }

    /**
     * `session.listArchived` / `workspace.listArchived` replies look like the live snapshot
     * (`{sessions}` / `{workspaces}`); track their request ids so [handleRpc] does not swap
     * the main lists for the archived ones.
     */
    private val archivedSessionRequests: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val archivedWorkspaceRequests: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val _fileOffers = MutableSharedFlow<CompanionFileOffer>(extraBufferCapacity = 8)
    override val fileOffers: SharedFlow<CompanionFileOffer> = _fileOffers.asSharedFlow()
    private val _urlOffers = MutableSharedFlow<CompanionUrlOffer>(extraBufferCapacity = 8)
    override val urlOffers: SharedFlow<CompanionUrlOffer> = _urlOffers.asSharedFlow()
    override val inboxResults: StateFlow<List<InboxResultRecord>> = combine(
        inboxResultStore.records,
        connectionRepository.credential,
    ) { records, cred ->
        val id = cred?.deviceId.orEmpty()
        if (id.isBlank()) records else records.filter { it.deviceId.isBlank() || it.deviceId == id }
    }.stateIn(appScope, SharingStarted.Eagerly, emptyList())

    private val messagesBySession = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    private val taskOwners = context.getSharedPreferences("anya_phone_task_owners", Context.MODE_PRIVATE)
    @Volatile private var taskOwner = ""
    @Volatile private var supportsTaskStatus = false
    private val phoneTasks = PhoneTaskTracker(::saveTaskOwner) { session, message, state, started ->
        completionNotifier.get().taskActivity(session, message, state, started)
    }
    override val activeTaskStatuses: StateFlow<Map<String, SessionTaskStatus>> = phoneTasks.phases
    override fun taskPhase(sessionId: String): Flow<PhoneTaskActivity?> =
        activeTaskStatuses.map { it[sessionId]?.state }.distinctUntilChanged()
    private val phoneSendRequests = java.util.concurrent.ConcurrentHashMap<String, Pair<String, PhoneTaskTracker.Send>>()
    private var taskAudit: Job? = null
    /** Companion-only shared-file cards; survive desktop history reloads. */
    private val localSharedBySession = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    private val deliveryWakeup = Channel<Unit>(Channel.CONFLATED)
    private val scheduledTurns = ScheduledTurnNotifications()
    private val scheduledReceipts = context.getSharedPreferences("anya_scheduled_notice_receipts", Context.MODE_PRIVATE)
    private val scheduledNoticeLock = Any()

    private fun notifyScheduled(owner: String, session: String, message: String, preview: String?) {
        if (owner.isBlank() || session.isBlank() || message.isBlank()) return
        synchronized(scheduledNoticeLock) {
            if (owner != historyOwner()) return
            val key = "${session.length}:$session$message"
            val receipts = scheduledReceipts.getString(owner, null)?.let {
                runCatching { json.decodeFromString<List<String>>(it) }.getOrNull()
            }.orEmpty()
            if (key in receipts) return
            val title = _sessions.value.firstOrNull { it.id == session }?.title
            if (completionNotifier.get().scheduled(session, message, title, preview)) {
                scheduledReceipts.edit().putString(owner, json.encodeToString((receipts + key).takeLast(512))).apply()
            }
        }
    }
    private val composeBySession = MutableStateFlow<Map<String, SessionCompose>>(emptyMap())
    private val stagedBySession = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val stagedFlushing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val tasksBySession = MutableStateFlow<Map<String, List<PlanTaskItem>>>(emptyMap())
    private val checkpointsBySession = MutableStateFlow<Map<String, List<SessionCheckpoint>>>(emptyMap())
    private val cacheUsageBySession =
        MutableStateFlow<Map<String, Map<String, MessageCacheUsage>>>(emptyMap())
    private val desktopCache = context.getSharedPreferences("anya_desktop_compose_cache", Context.MODE_PRIVATE)
    private val _desktopDefaults = MutableStateFlow(readDesktopDefaults(currentDeviceId()))
    override val desktopDefaults: StateFlow<SessionCompose> = _desktopDefaults.asStateFlow()
    private val _models = MutableStateFlow(readCachedModels(currentDeviceId()))

    init {
        appScope.launch {
            combine(connectionRepository.connectionState, connectionRepository.credential) { state, credential ->
                credential?.takeIf { state == ConnectionState.Connected }?.let { it.rosterKey() to it.deviceId }
            }.distinctUntilChanged().collectLatest { paired ->
                if (paired == null) return@collectLatest
                val (owner, deviceId) = paired
                while (isActive) {
                    try {
                        if (!syncDeliveries(owner, deviceId)) break
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.w(error, "Delivery sync failed")
                    }
                    withTimeoutOrNull(30_000) { deliveryWakeup.receive() }
                }
            }
        }
        appScope.launch {
            var seen = false
            var lastId: String? = null
            connectionRepository.credential
                .map { it?.rosterKey() }
                .distinctUntilChanged()
                .collect { id ->
                    if (seen && lastId != null && lastId != id) {
                        resetLocalProjection()
                    }
                    if (id != null && _sessions.value.isEmpty()) {
                        desktopCache.getString("$id.sessionCatalog", null)?.let { raw ->
                            runCatching {
                                val catalog = json.parseToJsonElement(raw) as JsonObject
                                val sessions = json.decodeFromJsonElement<List<ChatSessionSummary>>(catalog.getValue("sessions"))
                                val workspaces = json.decodeFromJsonElement<List<WorkspaceSummary>>(catalog.getValue("workspaces"))
                                if (historyOwner() == id) {
                                    _sessions.compareAndSet(emptyList(), sessions.map { it.copy(runState = AgentRunState.Idle) })
                                    _workspaces.compareAndSet(emptyList(), workspaces)
                                }
                            }.onFailure { Timber.w(it, "Could not restore local session list") }
                        }
                    }
                    _desktopDefaults.value = readDesktopDefaults(currentDeviceId())
                    _models.value = readCachedModels(currentDeviceId())
                    seen = true
                    lastId = id
                }
        }
        appScope.launch {
            gateway.incoming.collect { message ->
                when (message) {
                    is ServerMessage.HelloOk -> {
                        // Desktop also pushes session.snapshot after hello; pull explicitly
                        // so a missed event still fills the home list after cold start.
                        taskOwner = historyOwner()
                        supportsTaskStatus = message.supportsTaskStatus
                        phoneTasks.newConnection()
                        startTaskAudit()
                        appScope.launch {
                            coroutineScope {
                                launch { refreshSessions() }
                                launch { refreshModels() }
                                launch { refreshArchivedSessions() }
                                launch { refreshArchivedWorkspaces() }
                            }
                            settleIdleStreaming()
                        }
                    }
                    is ServerMessage.Event -> handleEvent(message.name, message.data)
                    is ServerMessage.RpcResult -> handleRpc(message)
                    else -> Unit
                }
            }
        }
        appScope.launch {
            gateway.state.collect { socket ->
                if (socket != GatewaySocketState.Open) phoneTasks.offline()
            }
        }
    }

    override fun messages(sessionId: String): Flow<List<ChatMessage>> = channelFlow {
        launch {
            val owner = connectionRepository.credential.first { it != null }!!.rosterKey()
            if (olderCursors.value.containsKey(sessionId)) return@launch
            val cached = sessionHistoryStore.loadPage(owner, sessionId) ?: return@launch
            if (owner != historyOwner() || olderCursors.value.containsKey(sessionId)) return@launch
            messagesBySession.update { map ->
                if (owner != historyOwner() || olderCursors.value.containsKey(sessionId)) return@update map
                map + (sessionId to mergeOlderPage(map[sessionId].orEmpty(), cached.messages))
            }
            olderCursors.update { cursors ->
                if (owner != historyOwner() || sessionId in cursors) cursors else cursors +
                    (sessionId to cached.messages.firstOrNull()?.id?.takeIf { cached.hasMore })
            }
        }
        val sessionRows = messagesBySession.map { it[sessionId].orEmpty() }.distinctUntilChanged()
        combine(sessionRows, localSharedBySession, inboxResults, olderCursor(sessionId)) { rows, local, inbox, cursor ->
            val cards = local[sessionId].orEmpty().associateBy { it.id }.toMutableMap()
            for (record in inbox) {
                if (record.syncedDelivery && record.sessionId == sessionId) {
                    val card = deliveryCard(record)
                    val previous = cards[card.id]
                    cards[card.id] = if (previous == null) card else mergeSharedMessagePreserveDownloads(previous, card)
                }
            }
            val firstTime = rows.firstOrNull { it.id == cursor }?.createdAtEpochMs
            val visibleCards = cards.values.filter { firstTime == null || it.createdAtEpochMs >= firstTime }
            val merged = mergeRemoteAndLocal(rows, visibleCards)
            if (sessionId.startsWith("session-task-")) scheduledFileBubbles(merged) else merged
        }.collect { send(it) }
    }.conflate()

    private fun historyOwner(): String = connectionRepository.credential.value?.rosterKey().orEmpty()
    private val olderCursors = MutableStateFlow<Map<String, String?>>(emptyMap())
    override fun olderCursor(sessionId: String): Flow<String?> = olderCursors.map { it[sessionId] }.distinctUntilChanged()

    private fun setCursor(sessionId: String, page: HistoryPage) {
        olderCursors.update { it + (sessionId to page.messages.firstOrNull()?.id?.takeIf { page.hasMore }) }
    }

    override fun requestDeliverySync() {
        deliveryWakeup.trySend(Unit)
    }

    private suspend fun syncDeliveries(owner: String, deviceId: String): Boolean {
        val legacyCursor = deviceId.takeIf { connectionRepository.pairedDevices.value.count { it.deviceId == deviceId } == 1 }
        var after = inboxResultStore.deliveryCursor(owner, legacyCursor)
        while (historyOwner() == owner) {
            val requestId = UUID.randomUUID().toString()
            val result = gateway.request(ClientMessage.DeliveryList(requestId, after, completions = true), requestId)
            if (result !is AnyaResult.Success) return true
            val rpc = result.data
            if (!rpc.ok) return rpc.error != "unsupported method: delivery.list"
            val page = rpc.data as? JsonObject ?: error("Invalid delivery page")
            val next = page["next"]?.jsonPrimitive?.longOrNull ?: error("Missing delivery cursor")
            val items = page["items"] as? JsonArray ?: error("Missing delivery items")
            if (items.isEmpty()) return true
            check(next > after) { "Delivery cursor did not advance" }
            if (historyOwner() != owner) return true
            val records = items.mapNotNull { item ->
                val entry = item as JsonObject
                if (entry.string("kind") != "completion") return@mapNotNull decodeDelivery(entry, deviceId)
                val data = entry.getValue("data") as JsonObject
                val session = requireNotNull(data.string("sessionId"))
                val message = requireNotNull(data.string("messageId"))
                phoneTasks.end(session, message)
                if (data.string("requestOrigin") == "scheduled") {
                    notifyScheduled(owner, session, message, data.string("preview"))
                } else {
                    completionNotifier.get().completed(session, message)
                }
                null
            }
            inboxResultStore.saveDeliveryPage(owner, next, records)
            after = next
            if (page["hasMore"]?.jsonPrimitive?.booleanOrNull != true) return true
        }
        return true
    }

    private fun decodeDelivery(item: JsonObject, deviceId: String): InboxResultRecord {
        val data = item["data"] as? JsonObject ?: error("Missing delivery payload")
        val kind = when (item.string("kind")) {
            "file" -> InboxResultKind.File
            "url" -> InboxResultKind.Url
            else -> error("Unknown delivery kind")
        }
        val sessionId = requireNotNull(data.string("sessionId"))
        val session = _sessions.value.find { it.id == sessionId }
        return InboxResultRecord(
            id = requireNotNull(data.string("offerId")),
            kind = kind,
            sessionId = sessionId,
            sessionTitle = session?.title?.takeIf { it.isNotBlank() },
            workspaceName = session?.workspaceName,
            createdAtEpochMs = data["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            name = (data.string("name") ?: data.string("label")).orEmpty(),
            path = data.string("path")?.let(::normalizeSharedFilePath).orEmpty(),
            mime = data.string("mime").orEmpty(),
            size = data["size"]?.jsonPrimitive?.longOrNull ?: 0L,
            publicUrl = data.string("publicUrl").orEmpty(),
            originUrl = data.string("originUrl").orEmpty(),
            deviceId = deviceId,
            workspaceId = data.string("workspaceId"),
            syncedDelivery = true,
        )
    }

    private fun deliveryCard(record: InboxResultRecord): ChatMessage {
        val file = record.kind == InboxResultKind.File
        return ChatMessage(
            id = if (file) "shared-${record.id}" else "shared-url-${record.id}",
            sessionId = record.sessionId,
            role = ChatRole.System,
            content = "",
            status = MessageStatus.Complete,
            createdAtEpochMs = record.createdAtEpochMs,
            sharedFiles = if (file) listOf(
                ChatSharedFile(
                    offerId = record.id,
                    path = record.path,
                    name = record.name,
                    mime = record.mime,
                    size = record.size,
                    status = if (record.fileStatus == SharedFileStatus.Pending) {
                        SharedFileStatus.Offered
                    } else record.fileStatus,
                    localPath = record.localPath,
                    workspaceId = record.workspaceId,
                ),
            ) else emptyList(),
            sharedUrls = if (file) emptyList() else listOf(
                ChatSharedUrl(record.id, record.name, record.publicUrl, record.originUrl),
            ),
        )
    }

    override fun compose(sessionId: String): Flow<SessionCompose> =
        composeBySession.map { it[sessionId] ?: SessionCompose() }

    override fun stagedMessages(sessionId: String): Flow<List<String>> =
        stagedBySession.map { it[sessionId].orEmpty() }

    override suspend fun refreshStaged(sessionId: String): AnyaResult<List<String>> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionStagedGet(requestId = requestId, sessionId = sessionId),
                requestId,
                timeoutMs = 15_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.staged.get failed"))
                } else {
                    val messages = parseStagedMessages(rpc.data as? JsonObject)
                    stagedBySession.update { it + (sessionId to messages) }
                    AnyaResult.Success(messages)
                }
            }
        }
    }

    override suspend fun pushStaged(sessionId: String, message: String): AnyaResult<List<String>> {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return AnyaResult.Success(stagedBySession.value[sessionId].orEmpty())
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionStagedPush(
                    requestId = requestId,
                    sessionId = sessionId,
                    message = trimmed,
                ),
                requestId,
                timeoutMs = 15_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.staged.push failed"))
                } else {
                    val messages = parseStagedMessages(rpc.data as? JsonObject)
                    stagedBySession.update { it + (sessionId to messages) }
                    AnyaResult.Success(messages)
                }
            }
        }
    }

    override suspend fun removeStaged(sessionId: String, index: Int): AnyaResult<List<String>> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionStagedRemove(
                    requestId = requestId,
                    sessionId = sessionId,
                    index = index,
                ),
                requestId,
                timeoutMs = 15_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.staged.remove failed"))
                } else {
                    val messages = parseStagedMessages(rpc.data as? JsonObject)
                    stagedBySession.update { it + (sessionId to messages) }
                    AnyaResult.Success(messages)
                }
            }
        }
    }

    override suspend fun guideStaged(sessionId: String, index: Int): AnyaResult<Unit> {
        val preview = stagedBySession.value[sessionId]?.getOrNull(index)?.trim().orEmpty()
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionStagedGuide(
                    requestId = requestId,
                    sessionId = sessionId,
                    index = index,
                ),
                requestId,
                timeoutMs = 30_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.staged.guide failed"))
                } else {
                    // Soft inject is not broadcast as chat.started — show locally.
                    if (preview.isNotEmpty()) {
                        upsertMessage(
                            sessionId,
                            ChatMessage(
                                id = "local-inject-$requestId",
                                sessionId = sessionId,
                                role = ChatRole.User,
                                content = "<!--peek:soft-inject-->\n$preview",
                                status = MessageStatus.Complete,
                                createdAtEpochMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                    refreshStaged(sessionId)
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun popStaged(sessionId: String): AnyaResult<String?> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionStagedPop(requestId = requestId, sessionId = sessionId),
                requestId,
                timeoutMs = 15_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.staged.pop failed"))
                } else {
                    val obj = rpc.data as? JsonObject
                    val messages = parseStagedMessages(obj)
                    stagedBySession.update { it + (sessionId to messages) }
                    val message = obj?.string("message")?.takeIf { it.isNotBlank() }
                    AnyaResult.Success(message)
                }
            }
        }
    }

    private fun parseStagedMessages(obj: JsonObject?): List<String> {
        val arr = obj?.get("messages")?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el -> el.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() } }
    }

    private suspend fun flushStagedAfterTurn(sessionId: String) {
        if (!stagedFlushing.add(sessionId)) return
        try {
            // Wait briefly so desktop flush and ours don't both see a still-busy assistant.
            kotlinx.coroutines.delay(120)
            when (val popped = popStaged(sessionId)) {
                is AnyaResult.Failure -> Unit
                is AnyaResult.Success -> {
                    val content = popped.data?.trim().orEmpty()
                    if (content.isNotEmpty()) {
                        sendMessage(
                            sessionId = sessionId,
                            message = content,
                            chatMode = null,
                            toolApprovalMode = null,
                            chatModel = null,
                            chatModelProvider = null,
                            workspaceId = null,
                            imageGen = null,
                        )
                    }
                }
            }
        } finally {
            stagedFlushing.remove(sessionId)
        }
    }

    override fun models(): StateFlow<List<ChatModelInfo>> = _models.asStateFlow()

    override fun planTasks(sessionId: String): Flow<List<PlanTaskItem>> =
        tasksBySession.map { it[sessionId].orEmpty() }

    override suspend fun refreshSessions(): AnyaResult<List<ChatSessionSummary>> {
        val requestId = UUID.randomUUID().toString()
        return when (val result = gateway.request(ClientMessage.SessionList(requestId), requestId)) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.list failed"))
                } else {
                    // handleRpc() (fed by gateway.incoming) applies the same payload to
                    // _sessions as a side effect of this same response; by the time we
                    // get here that update has already happened, but read defensively.
                    AnyaResult.Success(_sessions.value)
                }
            }
        }
    }

    private val historyLocks = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Mutex>()

    override suspend fun loadHistory(sessionId: String): AnyaResult<List<ChatMessage>> = withContext(ioDispatcher) {
        val owner = historyOwner()
        val lock = historyLocks.computeIfAbsent(owner to sessionId) { Mutex() }
        lock.withLock {
            if (owner.isEmpty() || owner != historyOwner()) return@withLock AnyaResult.Failure(AnyaError.Network("Desktop disconnected"))
            val cached = sessionHistoryStore.loadPage(owner, sessionId)
            requestHistory(owner, sessionId, cached, null, HISTORY_PAGE_SIZE).map { it.messages }
        }
    }

    private suspend fun requestHistory(
        owner: String,
        sessionId: String,
        cached: HistoryPage?,
        before: String?,
        limit: Int,
        project: Boolean = true,
    ): AnyaResult<HistoryPage> {
        val baseline = cached?.messages.orEmpty()
        val atRequest = messagesBySession.value[sessionId].orEmpty().associateBy { it.id }
        val requestId = UUID.randomUUID().toString()
        val requestStartedAt = System.currentTimeMillis()
        return when (
            val result = gateway.request(
                ClientMessage.SessionHistory(
                    requestId = requestId,
                    sessionId = sessionId,
                    detail = HISTORY_DETAIL_REPLY,
                    limit = limit,
                    beforeMessageId = before,
                    knownRevisions = baseline.associate { it.id to it.historyRevision.orEmpty() },
                    includeProgress = true,
                ),
                requestId,
                timeoutMs = 60_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.history failed"))
                } else {
                    applyHistoryPayload(
                        sessionId = sessionId,
                        payload = rpc.data as? JsonObject,
                        requestStartedAt = requestStartedAt,
                        atRequest = atRequest,
                        owner = owner,
                        cached = cached,
                        before = before,
                        limit = limit,
                        project = project,
                    )
                }
            }
        }
    }

    /**
     * Decodes and applies a `session.history` payload off the main thread.
     *
     * A long session arrives as several MB of JSON; decoding it, merging it against the in-memory
     * projection and hydrating shared cards used to run on the caller's dispatcher (usually
     * `Dispatchers.Main.immediate` via `viewModelScope`), which stalled the first frame.
     */
    private suspend fun applyHistoryPayload(
        sessionId: String,
        payload: JsonObject?,
        requestStartedAt: Long,
        atRequest: Map<String, ChatMessage>,
        owner: String,
        cached: HistoryPage?,
        before: String?,
        limit: Int,
        project: Boolean,
    ): AnyaResult<HistoryPage> = withContext(ioDispatcher) {
        val baseline = cached?.messages.orEmpty()
        if (owner != historyOwner() || payload?.string("sessionId") != sessionId) {
            return@withContext AnyaResult.Failure(AnyaError.Protocol("Session changed during history sync"))
        }
        val changed: List<ChatMessage>
        val removed: Set<String>?
        try {
            changed = json.decodeFromJsonElement(payload.getValue("messages"))
            removed = payload["removedIds"]?.let { json.decodeFromJsonElement<Set<String>>(it) }
        } catch (error: Exception) {
            return@withContext AnyaResult.Failure(AnyaError.Unknown("Invalid session history", error))
        }
        val all = if (removed == null) changed else applyHistoryDelta(baseline, changed, removed)
        val ids = payload["pageIds"] as? JsonArray
        val ordered = if (ids == null) all else {
            val byId = all.associateBy { it.id }
            ids.map { byId[it.jsonPrimitive.content] ?: return@withContext AnyaResult.Failure(AnyaError.Protocol("Incomplete history page")) }
        }
        // Older desktops ignore the cursor and return the complete transcript.
        val window = if (before != null && ordered.any { it.id == before }) ordered.takeWhile { it.id != before } else ordered
        val includesProgress = payload["includesProgress"]?.jsonPrimitive?.booleanOrNull == true
        val localRows = messagesBySession.value[sessionId].orEmpty().associateBy { it.id }
        val page = HistoryPage(window.takeLast(limit).map { row ->
            val local = localRows[row.id] ?: return@map row
            if (local.streamAttempt != (atRequest[row.id]?.streamAttempt ?: 0) &&
                (row.status == MessageStatus.Pending || row.status == MessageStatus.Streaming)
            ) return@map local.copy(historyRevision = null)
            mergePublicProgress(row, local, atRequest[row.id], includesProgress)
        }, window.size > limit || payload["hasMore"]?.jsonPrimitive?.booleanOrNull == true)
        if (before != null && page.messages.firstOrNull()?.id == before) return@withContext AnyaResult.Failure(AnyaError.Protocol("Invalid history cursor"))
        if (page.hasMore && page.messages.isEmpty()) return@withContext AnyaResult.Failure(AnyaError.Protocol("Empty history page"))
        if (owner != historyOwner()) return@withContext AnyaResult.Failure(AnyaError.Protocol("Desktop changed"))
        if (page != cached) {
            try {
                sessionHistoryStore.savePage(owner, sessionId, before, page)
            } catch (error: java.io.IOException) {
                return@withContext AnyaResult.Failure(AnyaError.Unknown("Could not save chat history", error))
            }
        }
        if (!project) return@withContext AnyaResult.Success(page)
        val mergeStartedAt = System.currentTimeMillis()
        val runState = _sessions.value.find { it.id == sessionId }?.runState
        val previousCursor = olderCursors.value[sessionId]
        val expanded = before == null && cached != null && previousCursor != cached.messages.firstOrNull()?.id
        var keptPrefix = false
        messagesBySession.update { map ->
            val local = map[sessionId].orEmpty()
            val boundary = before ?: page.messages.firstOrNull()?.id
            val index = local.indexOfFirst { it.id == boundary }
            val rows = when {
                before != null && index >= 0 -> page.messages + local.drop(index)
                before != null -> local
                expanded && page.hasMore && index > 0 -> local.take(index) + page.messages
                else -> page.messages
            }
            keptPrefix = before == null && expanded && page.hasMore && index > 0
            map + (sessionId to mergeHistory(local, rows.distinctBy { it.id }, runState, atRequest, includesProgress))
        }
        if (!keptPrefix) setCursor(sessionId, page)
        hydrateSharedCardsFromHistory(sessionId, changed)
        payload["checkpoints"]?.let { element ->
            runCatching { json.decodeFromJsonElement<List<SessionCheckpoint>>(element) }
                .getOrNull()
                ?.let { list -> checkpointsBySession.update { it + (sessionId to list) } }
        }
        payload["messageCacheUsages"]?.let { element ->
            runCatching { json.decodeFromJsonElement<List<MessageCacheUsage>>(element) }
                .getOrNull()
                ?.let { list ->
                    cacheUsageBySession.update { map ->
                        map + (sessionId to list.associateBy { it.messageId })
                    }
                }
        }
        Timber.d(
            "session.history %s: %d messages, rpc %d ms, decode+merge %d ms",
            sessionId,
            page.messages.size,
            mergeStartedAt - requestStartedAt,
            System.currentTimeMillis() - mergeStartedAt,
        )
        AnyaResult.Success(page)
    }

    /**
     * Fetches the full detail of [messageIds] and merges it into the in-memory projection.
     *
     * Light history strips each turn's execution process, so this is what the companion calls when
     * the user expands a turn.
     */
    override suspend fun loadMessageDetail(
        sessionId: String,
        messageIds: List<String>,
    ): AnyaResult<List<ChatMessage>> {
        val owner = historyOwner()
        val revisions = messagesBySession.value[sessionId].orEmpty().associate { it.id to it.historyRevision }
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionMessageDetail(
                    requestId = requestId,
                    sessionId = sessionId,
                    messageIds = messageIds,
                ),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.messageDetail failed"))
                } else {
                    val detailed = withContext(ioDispatcher) {
                        (rpc.data as? JsonObject)?.get("messages")?.let { element ->
                            runCatching { json.decodeFromJsonElement<List<ChatMessage>>(element) }
                                .onFailure { error ->
                                    Timber.w(error, "session.messageDetail decode failed for %s", sessionId)
                                }
                                .getOrNull()
                        }
                    }.orEmpty()
                    if (detailed.isNotEmpty() && owner == historyOwner()) {
                        val byId = detailed.associate { it.id to it.copy(historyRevision = revisions[it.id]) }
                        messagesBySession.update { map ->
                            val local = map[sessionId].orEmpty()
                            map + (sessionId to local.map { message -> byId[message.id]?.takeIf { it.historyRevision == message.historyRevision } ?: message })
                        }
                        // Keep the expanded detail across later light refreshes and cold starts.
                        sessionHistoryStore.saveDetail(owner, sessionId, byId.values.toList())
                    }
                    AnyaResult.Success(detailed)
                }
            }
        }
    }

    override suspend fun readCodePreview(sessionId: String, activityId: String): AnyaResult<String> {
        val requestId = UUID.randomUUID().toString()
        return when (val result = gateway.request(
            ClientMessage.SessionReadCodePreview(requestId, sessionId, activityId), requestId,
        )) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.readCodePreview failed"))
                else AnyaResult.Success((rpc.data as? JsonObject)?.string("content").orEmpty())
            }
        }
    }

    override suspend fun loadOlderHistory(
        sessionId: String,
        beforeMessageId: String,
        limit: Int,
    ): AnyaResult<Boolean> = withContext(ioDispatcher) {
        val owner = historyOwner()
        historyLocks.computeIfAbsent(owner to sessionId) { Mutex() }.withLock {
            if (olderCursors.value[sessionId] != beforeMessageId) {
                return@withLock AnyaResult.Success(olderCursors.value[sessionId] != null)
            }
            val cached = sessionHistoryStore.loadPage(owner, sessionId, beforeMessageId)
            if (connectionRepository.connectionState.value == ConnectionState.Connected) {
                val result = requestHistory(owner, sessionId, cached, beforeMessageId, limit)
                if (result is AnyaResult.Failure && result.error.userMessage == "history cursor no longer exists") {
                    val head = sessionHistoryStore.loadPage(owner, sessionId)
                    return@withLock requestHistory(owner, sessionId, head, null, limit).map { it.hasMore }
                }
                if (result is AnyaResult.Success || cached == null) return@withLock result.map { it.hasMore }
            }
            if (cached == null || historyOwner() != owner) {
                return@withLock AnyaResult.Failure(AnyaError.Network("Earlier messages are available when the desktop reconnects"))
            }
            messagesBySession.update { map -> map + (sessionId to mergeOlderPage(map[sessionId].orEmpty(), cached.messages)) }
            setCursor(sessionId, cached)
            AnyaResult.Success(cached.hasMore)
        }
    }

    override suspend fun refreshArchivedSessions(): AnyaResult<List<ChatSessionSummary>> {
        val requestId = UUID.randomUUID().toString()
        archivedSessionRequests += requestId
        return when (
            val result = gateway.request(ClientMessage.SessionListArchived(requestId), requestId)
        ) {
            is AnyaResult.Failure -> {
                archivedSessionRequests -= requestId
                result
            }
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.listArchived failed"))
                } else {
                    // handleRpc() already applied it via the request-id set; read the result.
                    applyArchivedSessions(rpc.data as? JsonObject)
                    AnyaResult.Success(_archivedSessions.value)
                }
            }
        }
    }

    private fun applyArchivedSessions(payload: JsonObject?) {
        val element = payload?.get("sessions") ?: return
        runCatching { json.decodeFromJsonElement<List<ChatSessionSummary>>(element) }
            .onSuccess { _archivedSessions.value = it }
            .onFailure { Timber.w(it, "Failed to decode archived sessions") }
    }

    override suspend fun archiveSession(sessionId: String, archived: Boolean): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionArchive(requestId, sessionId, archived),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.archive failed"))
                } else {
                    // Desktop broadcasts both snapshots; move the row now so the UI does not flash.
                    val moving = (_sessions.value + _archivedSessions.value).firstOrNull { it.id == sessionId }
                    if (archived) {
                        _sessions.update { list -> list.filterNot { it.id == sessionId } }
                        if (moving != null) _archivedSessions.update { list -> list.filterNot { it.id == sessionId } + moving }
                    } else {
                        _archivedSessions.update { list -> list.filterNot { it.id == sessionId } }
                        if (moving != null) _sessions.update { list -> list.filterNot { it.id == sessionId } + moving }
                    }
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun renameSession(sessionId: String, title: String): AnyaResult<String> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionRename(requestId, sessionId, title.trim()),
                requestId,
                timeoutMs = 8_000,
            )
        ) {
            is AnyaResult.Failure -> AnyaResult.Failure(
                mapDesktopMinVersionError("session.rename", result.error),
            )
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(
                        mapDesktopMinVersionError(
                            "session.rename",
                            AnyaError.Network(rpc.error ?: "session.rename failed"),
                        ),
                    )
                } else {
                    val saved = (rpc.data as? JsonObject)
                        ?.get("title")
                        ?.let { runCatching { json.decodeFromJsonElement<String>(it) }.getOrNull() }
                        ?: title.trim()
                    val apply: (ChatSessionSummary) -> ChatSessionSummary = { session ->
                        if (session.id == sessionId) session.copy(title = saved) else session
                    }
                    _sessions.update { list -> list.map(apply) }
                    _archivedSessions.update { list -> list.map(apply) }
                    AnyaResult.Success(saved)
                }
            }
        }
    }

    override suspend fun refreshArchivedWorkspaces(): AnyaResult<List<WorkspaceSummary>> {
        val requestId = UUID.randomUUID().toString()
        archivedWorkspaceRequests += requestId
        return when (
            val result = gateway.request(ClientMessage.WorkspaceListArchived(requestId), requestId)
        ) {
            is AnyaResult.Failure -> {
                archivedWorkspaceRequests -= requestId
                result
            }
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "workspace.listArchived failed"))
                } else {
                    applyArchivedWorkspaces(rpc.data as? JsonObject)
                    AnyaResult.Success(_archivedWorkspaces.value)
                }
            }
        }
    }

    private fun applyArchivedWorkspaces(payload: JsonObject?) {
        val element = payload?.get("workspaces") ?: return
        runCatching { json.decodeFromJsonElement<List<WorkspaceSummary>>(element) }
            .onSuccess { list -> _archivedWorkspaces.value = list.map { it.copy(archived = true) } }
            .onFailure { Timber.w(it, "Failed to decode archived workspaces") }
    }

    /** Old desktops drop unknown RPC frames; timeout — ask user to upgrade. */
    private fun mapDesktopMinVersionError(rpc: String, error: AnyaError): AnyaError {
        val raw = when (error) {
            is AnyaError.Network -> error.message
            is AnyaError.Unauthorized -> error.message
            is AnyaError.Protocol -> error.message
            is AnyaError.NotPaired -> error.message
            is AnyaError.Unknown -> error.message
        }
        val unsupported = raw.contains("timed out", ignoreCase = true) ||
            raw.contains("unsupported", ignoreCase = true) ||
            raw.contains("unknown", ignoreCase = true)
        return if (unsupported) {
            AnyaError.Network("桌面端需 Anya ≥ 0.2.23（$rpc）")
        } else {
            error
        }
    }

    override suspend fun archiveWorkspace(workspaceId: String, archived: Boolean): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceArchive(requestId, workspaceId, archived),
                requestId,
                timeoutMs = 20_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "workspace.archive failed"))
                } else {
                    val moving = (_workspaces.value + _archivedWorkspaces.value).firstOrNull { it.id == workspaceId }
                    if (archived) {
                        _workspaces.update { list -> list.filterNot { it.id == workspaceId } }
                        if (moving != null) {
                            _archivedWorkspaces.update { list ->
                                list.filterNot { it.id == workspaceId } + moving.copy(archived = true)
                            }
                        }
                    } else {
                        _archivedWorkspaces.update { list -> list.filterNot { it.id == workspaceId } }
                        if (moving != null) {
                            _workspaces.update { list -> list.filterNot { it.id == workspaceId } + moving.copy(archived = false) }
                        }
                    }
                    // Session membership follows the workspace; both snapshots arrive right after.
                    coroutineScope {
                        launch { refreshSessions() }
                        launch { refreshArchivedSessions() }
                    }
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun pinWorkspace(workspaceId: String, pinned: Boolean): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspacePin(requestId, workspaceId, pinned),
                requestId,
                timeoutMs = 8_000,
            )
        ) {
            is AnyaResult.Failure -> AnyaResult.Failure(
                mapDesktopMinVersionError("workspace.pin", result.error),
            )
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(
                        mapDesktopMinVersionError(
                            "workspace.pin",
                            AnyaError.Network(rpc.error ?: "workspace.pin failed"),
                        ),
                    )
                } else {
                    val apply: (WorkspaceSummary) -> WorkspaceSummary = { workspace ->
                        if (workspace.id == workspaceId) workspace.copy(pinned = pinned) else workspace
                    }
                    _workspaces.update { list -> list.map(apply) }
                    _archivedWorkspaces.update { list -> list.map(apply) }
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun updateWorkspace(workspaceId: String, name: String): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceUpdate(requestId, workspaceId, name.trim()),
                requestId,
                timeoutMs = 8_000,
            )
        ) {
            is AnyaResult.Failure -> AnyaResult.Failure(
                mapDesktopMinVersionError("workspace.update", result.error),
            )
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(
                        mapDesktopMinVersionError(
                            "workspace.update",
                            AnyaError.Network(rpc.error ?: "workspace.update failed"),
                        ),
                    )
                } else {
                    val saved = (rpc.data as? JsonObject)
                        ?.get("name")
                        ?.let { runCatching { json.decodeFromJsonElement<String>(it) }.getOrNull() }
                        ?: name.trim()
                    val apply: (WorkspaceSummary) -> WorkspaceSummary = { workspace ->
                        if (workspace.id == workspaceId) workspace.copy(name = saved) else workspace
                    }
                    _workspaces.update { list -> list.map(apply) }
                    _archivedWorkspaces.update { list -> list.map(apply) }
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun workingTreeDiff(workspaceId: String?): AnyaResult<String> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceWorkingTreeDiff(requestId, workspaceId),
                requestId,
                timeoutMs = 12_000,
            )
        ) {
            is AnyaResult.Failure -> AnyaResult.Failure(
                mapDesktopMinVersionError("workspace.workingTreeDiff", result.error),
            )
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(
                        mapDesktopMinVersionError(
                            "workspace.workingTreeDiff",
                            AnyaError.Network(rpc.error ?: "workspace.workingTreeDiff failed"),
                        ),
                    )
                } else {
                    val diff = (rpc.data as? JsonObject)
                        ?.get("diff")
                        ?.let { runCatching { json.decodeFromJsonElement<String>(it) }.getOrNull() }
                        .orEmpty()
                    AnyaResult.Success(diff)
                }
            }
        }
    }

    override suspend fun environmentContext(): AnyaResult<EnvironmentContext> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.ContextEnvironment(requestId),
                requestId,
                timeoutMs = 8_000,
            )
        ) {
            is AnyaResult.Failure -> AnyaResult.Failure(
                mapDesktopMinVersionError("context.environment", result.error),
            )
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(
                        mapDesktopMinVersionError(
                            "context.environment",
                            AnyaError.Network(rpc.error ?: "context.environment failed"),
                        ),
                    )
                } else {
                    val element = rpc.data
                        ?: return AnyaResult.Failure(AnyaError.Protocol("context.environment returned no payload"))
                    runCatching { json.decodeFromJsonElement<EnvironmentContext>(element) }
                        .fold(
                            onSuccess = { AnyaResult.Success(it) },
                            onFailure = {
                                AnyaResult.Failure(
                                    AnyaError.Protocol("context.environment decode failed: ${it.message}"),
                                )
                            },
                        )
                }
            }
        }
    }

    override suspend fun refreshImageGenOptions(): AnyaResult<ImageGenOptions> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(ClientMessage.ImageGenOptions(requestId), requestId)
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> decodeImageGenOptions(result.data, "imageGen.options")
        }
    }

    override suspend fun setImageGenModel(provider: String, model: String): AnyaResult<ImageGenOptions> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(ClientMessage.ImageGenSetModel(requestId, provider, model), requestId)
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> decodeImageGenOptions(result.data, "imageGen.setModel")
        }
    }

    private fun decodeImageGenOptions(rpc: ServerMessage.RpcResult, op: String): AnyaResult<ImageGenOptions> {
        if (!rpc.ok) return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "$op failed"))
        val element = rpc.data ?: return AnyaResult.Failure(AnyaError.Protocol("$op returned no payload"))
        return runCatching { json.decodeFromJsonElement<ImageGenOptions>(element) }
            .fold(
                onSuccess = { options ->
                    _imageGenOptions.value = options
                    AnyaResult.Success(options)
                },
                onFailure = { AnyaResult.Failure(AnyaError.Protocol("$op decode failed: ${it.message}")) },
            )
    }

    override fun checkpoints(sessionId: String): Flow<List<SessionCheckpoint>> =
        checkpointsBySession.map { it[sessionId].orEmpty() }

    override fun cacheUsages(sessionId: String): Flow<Map<String, MessageCacheUsage>> =
        cacheUsageBySession.map { it[sessionId].orEmpty() }

    override suspend fun rewindSession(sessionId: String, turn: Int): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionRewind(requestId, sessionId, turn),
                requestId,
                timeoutMs = 30_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.rewind failed"))
                } else {
                    when (val reload = loadHistory(sessionId)) {
                        is AnyaResult.Failure -> reload
                        is AnyaResult.Success -> AnyaResult.Success(Unit)
                    }
                }
            }
        }
    }

    override suspend fun deleteSession(sessionId: String): AnyaResult<Unit> {
        val owner = historyOwner()
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(ClientMessage.SessionDelete(requestId, sessionId), requestId)
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.delete failed"))
                } else {
                    // Desktop broadcasts a fresh snapshot too; drop local state now
                    // so the row disappears without waiting for the round trip.
                    _sessions.update { list -> list.filterNot { it.id == sessionId } }
                    historyLocks.computeIfAbsent(owner to sessionId) { Mutex() }.withLock {
                        if (owner == historyOwner()) messagesBySession.update { it - sessionId }
                        sessionHistoryStore.remove(owner, sessionId)
                    }
                    localSharedBySession.update { it - sessionId }
                    composeBySession.update { it - sessionId }
                    tasksBySession.update { it - sessionId }
                    inboxResultStore.removeSessions(setOf(sessionId))
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun findSessionsByMessage(
        query: String,
        excludeSessionIds: Set<String>,
    ): List<SessionSearchHit> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val targets = (_sessions.value + _archivedSessions.value)
            .distinctBy { it.id }
            .filter { it.id !in excludeSessionIds }
        if (targets.isEmpty()) return emptyList()
        val gate = Semaphore(permits = 4)
        return coroutineScope {
            targets.map { session ->
                async {
                    gate.withPermit {
                        // Search every cached session locally so a sweep does not fan out into a
                        // full RPC per session.
                        val owner = historyOwner()
                        var before: String? = null
                        val seen = mutableSetOf<String?>()
                        var match: ChatMessage? = null
                        while (match == null && seen.add(before) && owner == historyOwner()) {
                            val page = sessionHistoryStore.loadPage(owner, session.id, before)
                                ?: if (connectionRepository.connectionState.value == ConnectionState.Connected) {
                                    (requestHistory(owner, session.id, null, before, HISTORY_PAGE_SIZE, project = false) as? AnyaResult.Success)?.data
                                } else null
                            if (page == null) break
                            match = page.messages.firstOrNull { message ->
                                message.content.contains(needle, ignoreCase = true) ||
                                    message.reasoning.orEmpty().contains(needle, ignoreCase = true)
                            }
                            before = page.messages.firstOrNull()?.id
                            if (!page.hasMore || before == null) break
                        }
                        match ?: return@withPermit null
                        val source = if (match.content.contains(needle, ignoreCase = true)) {
                            match.content
                        } else {
                            match.reasoning.orEmpty()
                        }
                        SessionSearchHit(
                            session = session,
                            matchKind = SessionSearchMatchKind.Message,
                            snippet = snippetAround(source, needle),
                            messageId = match.id,
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    override suspend fun sendMessage(
        sessionId: String?,
        message: String,
        chatMode: ChatMode?,
        toolApprovalMode: ToolApprovalMode?,
        chatModel: String?,
        chatModelProvider: String?,
        workspaceId: String?,
        imageGen: ImageGenWire?,
    ): AnyaResult<String> {
        val requestId = UUID.randomUUID().toString()
        val targetSession = sessionId?.takeIf { it.isNotBlank() } ?: "session-${UUID.randomUUID()}"
        val optimistic = ChatMessage(
            id = "local-$requestId",
            sessionId = targetSession,
            role = ChatRole.User,
            content = message,
            status = MessageStatus.Pending,
            createdAtEpochMs = System.currentTimeMillis(),
        )
        upsertMessage(targetSession, optimistic)
        val clientMessage = ClientMessage.ChatSend(
            requestId = requestId,
            sessionId = targetSession,
            message = message,
            workspaceId = workspaceId,
            chatMode = chatMode?.wireValue(),
            toolApprovalMode = toolApprovalMode?.wireValue(),
            chatModel = chatModel,
            chatModelProvider = chatModelProvider,
            imageGen = imageGen,
        )
        var confirmedId: String? = null
        val owner = historyOwner()
        phoneTasks.begin(targetSession, chatMode)?.let { phoneSendRequests[requestId] = owner to it }
        try {
            val rpc = when (val result = gateway.request(clientMessage, requestId, timeoutMs = 30_000)) {
                is AnyaResult.Failure -> return result
                is AnyaResult.Success -> result.data
            }
            if (!rpc.ok) return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "chat.send failed"))
            val payload = rpc.data as? JsonObject
            confirmedId = payload?.string("userMessageId")
                ?: return AnyaResult.Failure(AnyaError.Protocol("chat.send returned no userMessageId"))
            return AnyaResult.Success(if (sessionId.isNullOrBlank()) targetSession else requestId)
        } finally {
            if (confirmedId == null) {
                phoneSendRequests.remove(requestId)?.let { phoneTasks.acknowledged(it.second, null) }
            }
            val serverId = confirmedId
            messagesBySession.update { map ->
                val current = map[targetSession].orEmpty()
                map + (targetSession to reconcileSentMessage(current, optimistic, serverId))
            }
        }
    }

    override suspend fun cancel(messageId: String): AnyaResult<Unit> {
        val result = gateway.send(
            ClientMessage.ChatCancel(
                requestId = UUID.randomUUID().toString(),
                messageId = messageId,
            ),
        )
        if (result is AnyaResult.Success) {
            messagesBySession.update { map ->
                map.mapValues { (_, messages) ->
                    messages.map { message ->
                        if (message.id == messageId &&
                            (message.status == MessageStatus.Streaming || message.status == MessageStatus.Pending)
                        ) {
                            message.copy(status = MessageStatus.Cancelled)
                        } else {
                            message
                        }
                    }
                }
            }
            val sessionId = messagesBySession.value.entries
                .firstOrNull { (_, messages) -> messages.any { it.id == messageId } }
                ?.key ?: phoneTasks.activeMessages().entries.firstOrNull { it.value == messageId }?.key
            if (sessionId != null) {
                phoneTasks.end(sessionId, messageId)
                patchRunState(sessionId, AgentRunState.Idle)
            }
        }
        return result
    }

    override suspend fun refreshCompose(sessionId: String): AnyaResult<SessionCompose> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.SessionComposeGet(requestId, sessionId),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.compose.get failed"))
                } else {
                    val payload = rpc.data as? JsonObject
                    val compose = payload?.get("compose")?.let { element ->
                        runCatching { json.decodeFromJsonElement<SessionCompose>(element) }.getOrNull()
                    }
                    if (compose != null) {
                        composeBySession.update { it + (sessionId to compose) }
                        AnyaResult.Success(compose)
                    } else {
                        AnyaResult.Success(composeBySession.value[sessionId] ?: SessionCompose())
                    }
                }
            }
        }
    }

    override suspend fun setCompose(
        sessionId: String,
        chatMode: ChatMode?,
        toolApprovalMode: ToolApprovalMode?,
        chatModel: String?,
        chatModelProvider: String?,
        chatModelLabel: String?,
        reasoningEffort: String?,
    ): AnyaResult<SessionCompose> {
        val requestId = UUID.randomUUID().toString()
        val current = composeBySession.value[sessionId] ?: SessionCompose()
        val optimistic = current.copy(
            chatMode = chatMode ?: current.chatMode,
            toolApprovalMode = toolApprovalMode ?: current.toolApprovalMode,
            chatModel = chatModel ?: current.chatModel,
            chatModelProvider = chatModelProvider ?: current.chatModelProvider,
            chatModelLabel = chatModelLabel ?: current.chatModelLabel,
            reasoningEffort = reasoningEffort ?: current.reasoningEffort,
        )
        composeBySession.update { it + (sessionId to optimistic) }
        return when (
            val result = gateway.request(
                ClientMessage.SessionComposeSet(
                    requestId = requestId,
                    sessionId = sessionId,
                    chatMode = chatMode?.wireValue(),
                    toolApprovalMode = toolApprovalMode?.wireValue(),
                    chatModel = chatModel,
                    chatModelProvider = chatModelProvider,
                    chatModelLabel = chatModelLabel,
                    reasoningEffort = reasoningEffort,
                ),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "session.compose.set failed"))
                } else {
                    val payload = rpc.data as? JsonObject
                    val compose = payload?.get("compose")?.let { element ->
                        runCatching { json.decodeFromJsonElement<SessionCompose>(element) }.getOrNull()
                    } ?: optimistic
                    composeBySession.update {
                        it + (sessionId to mergeCompose(optimistic, compose, reasoningEffort))
                    }
                    AnyaResult.Success(mergeCompose(optimistic, compose, reasoningEffort))
                }
            }
        }
    }

    override suspend fun refreshModels(): AnyaResult<List<ChatModelInfo>> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.ModelsList(requestId),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "models.list failed"))
                } else {
                    val payload = rpc.data as? JsonObject
                    if (payload != null) applyModelsPayload(payload)
                    AnyaResult.Success(_models.value)
                }
            }
        }
    }

    override suspend fun refreshContextUsage(
        sessionId: String?,
        draftMessage: String?,
        modelId: String?,
    ): AnyaResult<ContextUsageSnapshot> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.ContextUsage(
                    requestId = requestId,
                    sessionId = sessionId?.takeIf { it.isNotBlank() },
                    draftMessage = draftMessage?.takeIf { it.isNotBlank() },
                    modelId = modelId?.takeIf { it.isNotBlank() },
                ),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "context.usage failed"))
                } else {
                    val usage = (rpc.data as? JsonObject)?.let { element ->
                        runCatching { json.decodeFromJsonElement<ContextUsageSnapshot>(element) }.getOrNull()
                    } ?: ContextUsageSnapshot()
                    AnyaResult.Success(usage)
                }
            }
        }
    }

    override suspend fun approvePlan(sessionId: String): AnyaResult<Unit> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.PlanApprove(requestId, sessionId),
                requestId,
                timeoutMs = 30_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "plan.approve failed"))
                } else {
                    // Optimistic bubble — Desktop persists the same text via resumePlan send.
                    val approveText =
                        "计划已批准。现在按批准的计划执行，本回合写操作已解除限制。"
                    upsertMessage(
                        sessionId,
                        ChatMessage(
                            id = "local-user-plan-$requestId",
                            sessionId = sessionId,
                            role = ChatRole.User,
                            content = approveText,
                            status = MessageStatus.Complete,
                            createdAtEpochMs = System.currentTimeMillis(),
                        ),
                    )
                    touchSession(sessionId)
                    patchRunState(sessionId, AgentRunState.Streaming)
                    AnyaResult.Success(Unit)
                }
            }
        }
    }

    override fun upsertLocalSharedMessage(message: ChatMessage) {
        val sessionId = message.sessionId
        if (sessionId.isBlank()) return
        localSharedBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val idx = current.indexOfFirst { it.id == message.id }
            if (idx >= 0) {
                current[idx] = mergeSharedMessagePreserveDownloads(current[idx], message)
            } else {
                current.add(message)
            }
            map + (sessionId to current)
        }
        captureInboxResults(message)
    }

    override fun patchLocalSharedFile(
        sessionId: String,
        offerId: String,
        transform: (ChatSharedFile) -> ChatSharedFile,
    ) {
        val synced = inboxResults.value.firstOrNull {
            it.syncedDelivery && it.id == offerId && it.sessionId == sessionId && it.kind == InboxResultKind.File
        }
        if (synced != null) {
            val file = localSharedBySession.value[sessionId].orEmpty()
                .flatMap { it.sharedFiles }.firstOrNull { it.offerId == offerId }
                ?: deliveryCard(synced).sharedFiles.single()
            val updated = transform(file)
            val card = deliveryCard(synced).copy(sharedFiles = listOf(updated))
            localSharedBySession.update { map ->
                map + (sessionId to (map[sessionId].orEmpty().filterNot { it.id == card.id } + card))
            }
            inboxResultStore.patchFile(offerId, updated)
            return
        }
        localSharedBySession.update { map ->
            val current = map[sessionId].orEmpty()
            if (current.isEmpty()) return@update map
            val next = current.map { message ->
                if (message.sharedFiles.none { it.offerId == offerId }) {
                    message
                } else {
                    message.copy(
                        sharedFiles = message.sharedFiles.map { file ->
                            if (file.offerId == offerId) transform(file) else file
                        },
                    )
                }
            }
            map + (sessionId to next)
        }
        val updated = localSharedBySession.value[sessionId].orEmpty()
            .asSequence()
            .flatMap { it.sharedFiles.asSequence() }
            .firstOrNull { it.offerId == offerId }
        if (updated != null) {
            inboxResultStore.patchFile(offerId, updated)
        }
    }

    override fun markInboxUrlViewed(offerId: String) {
        inboxResultStore.markUrlViewed(offerId)
    }

    override fun deleteInboxResult(offerId: String) {
        inboxResultStore.delete(offerId)
    }

    override fun clearInboxResults() {
        inboxResultStore.clear()
    }

    private fun mergeRemoteAndLocal(
        remote: List<ChatMessage>,
        local: List<ChatMessage>,
    ): List<ChatMessage> {
        if (local.isEmpty()) return remote
        val remoteIds = remote.mapTo(HashSet()) { it.id }
        val extras = local.filter { it.id !in remoteIds }
        if (extras.isEmpty()) return remote
        return (remote + extras).sortedBy { it.createdAtEpochMs }
    }

    private fun mergeSharedMessagePreserveDownloads(
        previous: ChatMessage,
        incoming: ChatMessage,
    ): ChatMessage {
        val previousFiles = previous.sharedFiles.associateBy { it.offerId }
        val files = incoming.sharedFiles.map { file ->
            val old = previousFiles[file.offerId] ?: return@map file
            val keepLocal = old.localPath != null ||
                old.status == SharedFileStatus.Ready ||
                old.status == SharedFileStatus.Pending
            if (!keepLocal) {
                file
            } else {
                old.copy(
                    path = file.path.ifBlank { old.path },
                    name = file.name.ifBlank { old.name },
                    mime = file.mime.takeIf {
                        it.isNotBlank() && it != "application/octet-stream"
                    } ?: old.mime,
                    size = if (file.size > 0L) file.size else old.size,
                    workspaceId = file.workspaceId ?: old.workspaceId,
                )
            }
        }.ifEmpty { previous.sharedFiles }
        val urls = incoming.sharedUrls.ifEmpty { previous.sharedUrls }
        return incoming.copy(sharedFiles = files, sharedUrls = urls)
    }

    private fun captureInboxResults(message: ChatMessage) {
        if (message.sharedFiles.isEmpty() && message.sharedUrls.isEmpty()) return
        val session = _sessions.value.find { it.id == message.sessionId }
        val createdAt = message.createdAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val title = session?.title?.takeIf { it.isNotBlank() }
        val workspace = session?.workspaceName?.takeIf { it.isNotBlank() }
        for (file in message.sharedFiles) {
            if (file.offerId.isBlank()) continue
            inboxResultStore.upsert(
                InboxResultRecord(
                    id = file.offerId,
                    kind = InboxResultKind.File,
                    sessionId = message.sessionId,
                    sessionTitle = title,
                    workspaceName = workspace,
                    createdAtEpochMs = createdAt,
                    name = file.name,
                    path = file.path,
                    mime = file.mime,
                    size = file.size,
                    fileStatus = file.status,
                    localPath = file.localPath,
                    deviceId = currentDeviceId(),
                ),
            )
        }
        for (url in message.sharedUrls) {
            if (url.offerId.isBlank()) continue
            inboxResultStore.upsert(
                InboxResultRecord(
                    id = url.offerId,
                    kind = InboxResultKind.Url,
                    sessionId = message.sessionId,
                    sessionTitle = title,
                    workspaceName = workspace,
                    createdAtEpochMs = createdAt,
                    name = url.label.ifBlank { "Preview" },
                    publicUrl = url.publicUrl,
                    originUrl = url.originUrl,
                    deviceId = currentDeviceId(),
                ),
            )
        }
    }

    private fun handleEvent(name: String, data: JsonObject) {
        when (name) {
            "session.snapshot" -> applySnapshot(data)
            "task.status" -> if (supportsTaskStatus) {
                val status = json.decodeFromJsonElement<RemoteTaskStatus>(data)
                status.sessionId?.let { applyRemoteTask(it, status) }
            }
            "session.status" -> {
                val sessionId = data.string("sessionId") ?: return
                val runState = data.string("runState")?.let { runCatching {
                    AgentRunState.valueOf(it)
                }.getOrNull() } ?: return
                if (!supportsTaskStatus) phoneTasks.status(sessionId, runState)
                patchRunState(sessionId, runState)
            }
            "session.title" -> {
                val sessionId = data.string("sessionId") ?: return
                val title = data.string("title") ?: return
                _sessions.update { list ->
                    list.map { session ->
                        if (session.id == sessionId) session.copy(title = title) else session
                    }
                }
            }
            "session.compose" -> {
                val sessionId = data.string("sessionId") ?: return
                val composeElement = data["compose"] ?: return
                val compose = runCatching {
                    json.decodeFromJsonElement<SessionCompose>(composeElement)
                }.getOrNull() ?: return
                composeBySession.update { map ->
                    val previous = map[sessionId]
                    map + (sessionId to mergeIncomingCompose(previous, compose))
                }
            }
            "session.staged" -> {
                val sessionId = data.string("sessionId") ?: return
                stagedBySession.update { it + (sessionId to parseStagedMessages(data)) }
            }
            "session.tasks" -> {
                val sessionId = data.string("sessionId") ?: return
                val tasksElement = data["tasks"] ?: return
                val tasks = runCatching {
                    json.decodeFromJsonElement<List<PlanTaskItem>>(tasksElement)
                }.getOrElse { emptyList() }
                tasksBySession.update { it + (sessionId to tasks) }
                messagesBySession.update { map ->
                    val current = map[sessionId].orEmpty().toMutableList()
                    val idx = current.indexOfLast {
                        it.role == ChatRole.Assistant &&
                            (it.status == MessageStatus.Streaming || it.status == MessageStatus.Pending)
                    }
                    if (idx >= 0) {
                        current[idx] = current[idx].copy(planTasks = tasks)
                    }
                    map + (sessionId to current)
                }
            }
            "chat.started" -> {
                val sessionId = data.string("sessionId") ?: return
                (data["assistantMessage"] as? JsonObject)?.string("id")?.let { message ->
                    scheduledTurns.started(sessionId, message, data["userMessage"] == kotlinx.serialization.json.JsonNull)
                }
                if (!sessionId.startsWith("plugin:") && "-sub-" !in sessionId &&
                    _sessions.value.none { it.id == sessionId }
                ) {
                    appScope.launch { refreshSessions() }
                }
                data["userMessage"]?.let { element ->
                    runCatching { json.decodeFromJsonElement<ChatMessage>(element) }
                        .getOrNull()
                        ?.let { upsertMessage(sessionId, it) }
                }
                data["assistantMessage"]?.let { element ->
                    runCatching { json.decodeFromJsonElement<ChatMessage>(element) }
                        .getOrNull()
                        ?.let {
                            if (!supportsTaskStatus) phoneTasks.started(sessionId, it.id, it.createdAtEpochMs)
                            upsertMessage(sessionId, it)
                        }
                }
                touchSession(sessionId)
                patchRunState(sessionId, AgentRunState.Streaming)
            }
            "chat.delta", "ChatDelta" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                val delta = data.string("delta").orEmpty()
                if (!supportsTaskStatus) phoneTasks.output(sessionId, messageId, thinking = false)
                upsertAssistantDelta(sessionId, messageId, delta)
                patchRunState(sessionId, AgentRunState.Streaming)
            }
            "chat.reasoning" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                val delta = data.string("content").orEmpty()
                if (!supportsTaskStatus) phoneTasks.output(sessionId, messageId, thinking = true)
                upsertAssistantReasoningDelta(sessionId, messageId, delta)
                patchRunState(sessionId, AgentRunState.Streaming)
            }
            "chat.status", "ChatStatus" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                applyChatStatus(sessionId, messageId, data)
            }
            "chat.tokenUsage", "ChatTokenUsage" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                val input = data["inputTokens"]?.jsonPrimitive?.longOrNull ?: 0L
                val cached = data["cacheReadTokens"]?.jsonPrimitive?.longOrNull ?: return
                cacheUsageBySession.update { map ->
                    val current = map[sessionId].orEmpty()
                    val previous = current[messageId]
                    // Several model runs can land on one message; accumulate like the desktop.
                    val merged = MessageCacheUsage(
                        messageId = messageId,
                        inputTokens = (previous?.inputTokens ?: 0L) + input,
                        cacheReadTokens = (previous?.cacheReadTokens ?: 0L) + cached,
                    )
                    map + (sessionId to (current + (messageId to merged)))
                }
            }
            "session.archived.snapshot" -> applyArchivedSessions(data)
            "workspace.archived.snapshot" -> applyArchivedWorkspaces(data)
            "settings.defaults" -> {
                applyDesktopDefaults(data)
                appScope.launch { refreshModels() }
            }
            "session.rewound" -> {
                val sessionId = data.string("sessionId") ?: return
                // Another client rolled the session back; refetch the truncated history.
                appScope.launch { loadHistory(sessionId) }
            }
            "chat.userContent", "ChatUserContent" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                val content = data.string("content") ?: return
                messagesBySession.update { map ->
                    val current = map[sessionId].orEmpty().toMutableList()
                    val index = current.indexOfFirst { it.id == messageId }
                    if (index >= 0) current[index] = current[index].copy(content = content)
                    map + (sessionId to current)
                }
            }
            "delivery.ready" -> requestDeliverySync()
            "chat.completion" -> {
                val session = data.string("sessionId") ?: return
                val message = data.string("messageId") ?: return
                phoneTasks.end(session, message)
                if (data.string("requestOrigin") == "scheduled") {
                    notifyScheduled(historyOwner(), session, message, data.string("preview"))
                }
            }
            "chat.finished", "ChatFinished" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId") ?: return
                val content = data.string("content").orEmpty()
                val reasoning = data.string("reasoning")
                val completedAt = data["completedAtEpochMs"]?.jsonPrimitive?.longOrNull
                    ?: System.currentTimeMillis()
                finalizeAssistant(sessionId, messageId, content, reasoning, completedAt)
                if (!supportsTaskStatus) phoneTasks.end(sessionId, messageId, allowWaiting = true)
                // Desktop emits `session.status` right before `chat.finished`; when a plan
                // gate or tool approval is pending it says WaitingApproval and the turn is
                // not really over, so only fall back to Idle when nothing is blocking.
                val current = _sessions.value.firstOrNull { it.id == sessionId }?.runState
                if (scheduledTurns.finished(sessionId, messageId, data.string("requestOrigin"), current, content)) {
                    notifyScheduled(historyOwner(), sessionId, messageId, content.trim().take(160))
                }
                if (current != AgentRunState.WaitingApproval && current != AgentRunState.WaitingAskUser) {
                    patchRunState(sessionId, AgentRunState.Idle)
                }
                // Full history carries server-computed codeChanges/planTasks per message.
                appScope.launch { loadHistory(sessionId) }
                // Shared queue with desktop: whoever wins the atomic pop sends the next turn.
                appScope.launch { flushStagedAfterTurn(sessionId) }
            }
            "chat.error", "ChatError" -> {
                val sessionId = data.string("sessionId") ?: return
                val messageId = data.string("messageId")
                if (messageId != null) {
                    phoneTasks.end(sessionId, messageId)
                    messagesBySession.update { map ->
                        val current = map[sessionId].orEmpty().toMutableList()
                        val index = current.indexOfFirst { it.id == messageId }
                        if (index >= 0) {
                            current[index] = current[index].copy(status = MessageStatus.Error)
                        }
                        map + (sessionId to current)
                    }
                }
                patchRunState(sessionId, AgentRunState.Error)
                if (messageId == null) phoneTasks.status(sessionId, AgentRunState.Error)
            }
            "tool.approval", "tool-approval", "path.permission", "path-permission", "PathPermission" -> {
                val sessionId = data.string("sessionId") ?: return
                if (!supportsTaskStatus) phoneTasks.status(sessionId, AgentRunState.WaitingApproval)
                patchRunState(sessionId, AgentRunState.WaitingApproval)
            }
            "tool.started", "tool-started", "ToolStarted" -> {
                upsertToolActivity(data, finished = false)
            }
            "tool.finished", "tool-finished", "ToolFinished" -> {
                upsertToolActivity(data, finished = true)
            }
            "AskUser", "ask.user", "ask-user" -> {
                val sessionId = data.string("sessionId") ?: return
                if (!supportsTaskStatus) phoneTasks.status(sessionId, AgentRunState.WaitingAskUser)
                patchRunState(sessionId, AgentRunState.WaitingAskUser)
                // Ask interrupts generation — stop treating the assistant bubble as streaming.
                messagesBySession.update { map ->
                    val current = map[sessionId].orEmpty().toMutableList()
                    val idx = current.indexOfLast {
                        it.role == ChatRole.Assistant &&
                            (it.status == MessageStatus.Streaming || it.status == MessageStatus.Pending)
                    }
                    if (idx >= 0) {
                        current[idx] = current[idx].copy(status = MessageStatus.Complete)
                    }
                    map + (sessionId to current)
                }
            }
            "interaction.resolved", "interaction-resolved" -> {
                // Desktop or another client answered — leave WaitingAskUser / WaitingApproval.
                _sessions.update { list ->
                    list.map { session ->
                        when (session.runState) {
                            AgentRunState.WaitingAskUser,
                            AgentRunState.WaitingApproval,
                            -> session.copy(runState = AgentRunState.Idle)
                            else -> session
                        }
                    }
                }
            }
            "file.offer", "file-offer", "FileOffer" -> {
                deliveryWakeup.trySend(Unit)
                val sessionId = data.string("sessionId") ?: return
                val path = data.string("path")?.let(::normalizeSharedFilePath).orEmpty()
                if (path.isEmpty()) return
                val offer = CompanionFileOffer(
                    sessionId = sessionId,
                    offerId = data.string("offerId").orEmpty(),
                    path = path,
                    name = data.string("name")
                        ?: path.replace('\\', '/').substringAfterLast('/'),
                    mime = data.string("mime"),
                    size = data["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                    workspaceId = data.string("workspaceId"),
                )
                _fileOffers.tryEmit(offer)
                val session = _sessions.value.find { it.id == sessionId }
                inboxResultStore.upsert(
                    InboxResultRecord(
                        id = offer.offerId.ifBlank { return },
                        kind = InboxResultKind.File,
                        sessionId = sessionId,
                        sessionTitle = session?.title?.takeIf { it.isNotBlank() },
                        workspaceName = session?.workspaceName?.takeIf { it.isNotBlank() },
                        createdAtEpochMs = System.currentTimeMillis(),
                        name = offer.name,
                        path = offer.path,
                        mime = offer.mime.orEmpty(),
                        size = offer.size,
                        fileStatus = SharedFileStatus.Offered,
                        deviceId = currentDeviceId(),
                    ),
                )
            }
            "url.offer", "url-offer", "UrlOffer" -> {
                deliveryWakeup.trySend(Unit)
                val sessionId = data.string("sessionId") ?: return
                val publicUrl = data.string("publicUrl") ?: return
                val offer = CompanionUrlOffer(
                    sessionId = sessionId,
                    offerId = data.string("offerId").orEmpty(),
                    label = data.string("label").orEmpty().ifBlank { "Preview" },
                    publicUrl = publicUrl,
                    originUrl = data.string("originUrl").orEmpty(),
                )
                _urlOffers.tryEmit(offer)
                val session = _sessions.value.find { it.id == sessionId }
                inboxResultStore.upsert(
                    InboxResultRecord(
                        id = offer.offerId.ifBlank { return },
                        kind = InboxResultKind.Url,
                        sessionId = sessionId,
                        sessionTitle = session?.title?.takeIf { it.isNotBlank() },
                        workspaceName = session?.workspaceName?.takeIf { it.isNotBlank() },
                        createdAtEpochMs = System.currentTimeMillis(),
                        name = offer.label,
                        publicUrl = offer.publicUrl,
                        originUrl = offer.originUrl,
                        deviceId = currentDeviceId(),
                    ),
                )
            }
            else -> Unit
        }
    }

    private fun handleRpc(result: ServerMessage.RpcResult) {
        // Apply send acknowledgements on the same ordered observer as chat.finished.
        // The RPC waiter's coroutine may already be running ahead of earlier gateway frames.
        phoneSendRequests.remove(result.requestId)?.let { (owner, task) ->
            val payload = result.data as? JsonObject
            val accepted = result.ok && owner == historyOwner() && payload?.string("sessionId") == task.session &&
                !payload.string("userMessageId").isNullOrBlank()
            phoneTasks.acknowledged(task, if (accepted) payload?.string("assistantMessageId") else null)
            return
        }
        if (archivedSessionRequests.remove(result.requestId)) {
            if (result.ok) applyArchivedSessions(result.data as? JsonObject)
            return
        }
        if (archivedWorkspaceRequests.remove(result.requestId)) {
            if (result.ok) applyArchivedWorkspaces(result.data as? JsonObject)
            return
        }
        if (!result.ok) return
        val payload = result.data ?: return
        if (payload is JsonObject) {
            // imageGen.options / setModel carry `choices`; never confuse them with a snapshot.
            if (payload.containsKey("choices") && payload.containsKey("model")) return
            if (payload.containsKey("sessions") || payload.containsKey("workspaces")) {
                applySnapshot(payload)
                return
            }
            // History, detail, older pages and staged queues all use "messages".
            // Each request applies its own response with the appropriate merge semantics.
            if (payload.containsKey("messages")) return
            if (payload.containsKey("compose")) {
                val sessionId = payload.string("sessionId") ?: return
                val compose = runCatching {
                    json.decodeFromJsonElement<SessionCompose>(payload["compose"]!!)
                }.getOrNull() ?: return
                composeBySession.update { it + (sessionId to compose) }
                return
            }
            if (payload.containsKey("models")) {
                applyModelsPayload(payload)
                return
            }
        }
        runCatching {
            val list = json.decodeFromJsonElement<List<ChatSessionSummary>>(payload)
            val previousIds = _sessions.value.map { it.id }.toSet()
            _sessions.value = list
            if (previousIds.isNotEmpty()) {
                inboxResultStore.removeSessions(previousIds - list.map { it.id }.toSet())
            }
        }
    }

    private fun applySnapshot(data: JsonObject) {
        val previousIds = _sessions.value.map { it.id }.toSet()
        runCatching {
            data["sessions"]?.let { element ->
                _sessions.value = json.decodeFromJsonElement(element)
                reconcileTaskSnapshot(data["taskRevision"]?.jsonPrimitive?.longOrNull)
            }
            data["workspaces"]?.let { element ->
                _workspaces.value = json.decodeFromJsonElement(element)
            }
            val owner = historyOwner()
            if (owner.isNotEmpty() && data.containsKey("sessions") && data.containsKey("workspaces")) {
                desktopCache.edit().putString("$owner.sessionCatalog", data.toString()).apply()
            }
        }.onFailure { error ->
            Timber.w(error, "Failed to apply session snapshot")
        }
        if (previousIds.isNotEmpty()) {
            // Archived sessions leave the main list but keep their received files.
            val nextIds = _sessions.value.map { it.id }.toSet()
            val archivedIds = _archivedSessions.value.map { it.id }.toSet()
            inboxResultStore.removeSessions(previousIds - nextIds - archivedIds)
        }
        settleIdleStreaming()
    }

    private fun saveTaskOwner(session: String, message: String?, started: Long) {
        val owner = taskOwner.takeIf { it.isNotBlank() } ?: historyOwner().takeIf { it.isNotBlank() } ?: return
        val key = "$owner/$session"
        val edit = taskOwners.edit()
        if (message == null) edit.remove(key) else edit.putString(key, "$started:$message")
        edit.apply()
    }

    private fun savedTaskOwners(): Map<String, String> {
        val prefix = "$taskOwner/"
        return taskOwners.all.entries.filter { it.key.startsWith(prefix) && it.value is String }
            .associate { it.key.removePrefix(prefix) to (it.value as String) }
    }

    private fun applyRemoteTask(session: String, status: RemoteTaskStatus, renewLease: Boolean = false) {
        val saved = taskOwners.getString("$taskOwner/$session", null)
        val message = saved?.substringAfter(':')
        val resolved = if (status.startedAtEpochMs == null && saved != null && status.messageId == message) {
            status.copy(startedAtEpochMs = saved.substringBefore(':').toLongOrNull())
        } else status
        val auditedTurn = if (renewLease && status.phase == "idle") {
            activeTaskStatuses.value[session]?.messageId
        } else null
        if (!phoneTasks.authoritative(session, resolved, renewLease)) return
        // A missed finish leaves the composer locked and the final text missing even
        // after the activity card closes. Fetch the latest page once on this transition.
        if (auditedTurn != null && (status.messageId == null || status.messageId == auditedTurn) &&
            activeTaskStatuses.value[session] == null) {
            val runState = _sessions.value.firstOrNull { it.id == session }?.runState
            if (runState != AgentRunState.Error) patchRunState(session, AgentRunState.Idle)
            messagesBySession.update { all ->
                val rows = all[session] ?: return@update all
                val index = rows.indexOfFirst { it.id == auditedTurn &&
                    (it.status == MessageStatus.Streaming || it.status == MessageStatus.Pending) }
                if (index < 0) return@update all
                val closed = if (runState == AgentRunState.Error) MessageStatus.Error else MessageStatus.Complete
                all + (session to rows.toMutableList().apply { this[index] = this[index].copy(status = closed) })
            }
            appScope.launch { loadHistory(session) }
        }
        if (saved == null) return
        if (status.phase != "idle" && status.messageId == message) {
            phoneTasks.restoreOwnership(session, requireNotNull(message))
        } else if (status.phase != "idle" || status.messageId == null || status.messageId == message) {
            saveTaskOwner(session, null, 0)
        }
    }

    private fun reconcileTaskSnapshot(revision: Long?) {
        val active = phoneTasks.activeMessages()
        val sessions = _sessions.value.associateBy { it.id }
        if (supportsTaskStatus) {
            if (revision == null) return
            for (id in sessions.keys + active.keys + savedTaskOwners().keys) {
                val task = sessions[id]?.activeTask ?: RemoteTaskStatus(phase = "idle", revision = revision)
                applyRemoteTask(id, task)
            }
        } else {
            for ((session, message) in active) {
                phoneTasks.reconcile(session, message, sessions[session]?.runState, null)
            }
            for ((session, saved) in savedTaskOwners()) {
                val state = sessions[session]?.runState
                if (state == null || state == AgentRunState.Idle || state == AgentRunState.Error) {
                    saveTaskOwner(session, null, 0)
                } else if (active[session] == saved.substringAfter(':')) {
                    phoneTasks.renew(session)
                }
            }
        }
    }

    private suspend fun restoreLegacyTasks(owner: String, verified: MutableSet<String>) {
        // Old gateways cannot identify their active turn in session.list. Verify the most
        // recent assistant id once per connection before restoring a persisted activity.
        for ((session, saved) in savedTaskOwners()) {
            if (session in verified || owner != historyOwner()) continue
            val state = _sessions.value.firstOrNull { it.id == session }?.runState ?: continue
            if (state == AgentRunState.Idle || state == AgentRunState.Error) continue
            val id = UUID.randomUUID().toString()
            val result = gateway.request(ClientMessage.SessionHistory(id, session, detail = HISTORY_DETAIL_REPLY, limit = 2), id)
            val rpc = (result as? AnyaResult.Success)?.data ?: continue
            if (!rpc.ok || owner != historyOwner() || taskOwners.getString("$owner/$session", null) != saved) continue
            val rows = (rpc.data as? JsonObject)?.get("messages") ?: continue
            val reply = json.decodeFromJsonElement<List<ChatMessage>>(rows).lastOrNull { it.role == ChatRole.Assistant }
            val message = saved.substringAfter(':')
            val current = _sessions.value.firstOrNull { it.id == session }?.runState
            val waiting = current == AgentRunState.WaitingApproval || current == AgentRunState.WaitingAskUser
            if (reply?.id == message && (waiting || (current == AgentRunState.Streaming &&
                    (reply.status == MessageStatus.Streaming || reply.status == MessageStatus.Pending)))) {
                phoneTasks.started(session, message, saved.substringBefore(':').toLongOrNull() ?: reply.createdAtEpochMs)
                phoneTasks.status(session, requireNotNull(current))
                phoneTasks.restoreOwnership(session, message)
            } else {
                phoneTasks.end(session, message)
                saveTaskOwner(session, null, 0)
            }
            verified.add(session)
        }
    }

    private fun startTaskAudit() {
        taskAudit?.cancel()
        val owner = taskOwner
        taskAudit = appScope.launch {
            val legacyVerified = mutableSetOf<String>()
            while (isActive && owner == historyOwner() && gateway.state.value == GatewaySocketState.Open) {
                val sessions = (phoneTasks.activeMessages().keys + savedTaskOwners().keys).toList()
                if (sessions.isNotEmpty()) {
                    if (supportsTaskStatus) {
                        val id = UUID.randomUUID().toString()
                        val reply = gateway.request(ClientMessage.TaskStatusGet(id, sessions), id)
                        val rpc = (reply as? AnyaResult.Success)?.data
                        if (rpc?.ok == true && owner == historyOwner()) {
                            val tasks = (rpc.data as? JsonObject)?.get("tasks") as? JsonArray
                            tasks?.forEach { item ->
                                val task = runCatching { json.decodeFromJsonElement<RemoteTaskStatus>(item) }
                                    .getOrNull() ?: return@forEach
                                task.sessionId?.let { applyRemoteTask(it, task, renewLease = true) }
                            }
                        }
                    } else {
                        refreshSessions()
                        restoreLegacyTasks(owner, legacyVerified)
                    }
                }
                delay(30_000)
            }
        }
    }

    /** Desktop runState is Idle/Error: local Streaming bubbles were missed `chat.finished`. */
    private fun settleIdleStreaming() {
        val byId = _sessions.value.associateBy { it.id }
        messagesBySession.update { map ->
            map.mapValues { (sessionId, messages) ->
                val runState = byId[sessionId]?.runState ?: return@mapValues messages
                if (runState == AgentRunState.Streaming ||
                    runState == AgentRunState.WaitingApproval ||
                    runState == AgentRunState.WaitingAskUser
                ) {
                    return@mapValues messages
                }
                val terminal = if (runState == AgentRunState.Error) {
                    MessageStatus.Error
                } else {
                    MessageStatus.Complete
                }
                messages.map { message ->
                    if (message.status == MessageStatus.Streaming ||
                        message.status == MessageStatus.Pending
                    ) {
                        message.copy(status = terminal)
                    } else {
                        message
                    }
                }
            }
        }
    }

    private fun patchRunState(sessionId: String, runState: AgentRunState) {
        _sessions.update { list ->
            val index = list.indexOfFirst { it.id == sessionId }
            if (index < 0 || list[index].runState == runState) return@update list
            list.toMutableList().apply { this[index] = this[index].copy(runState = runState) }
        }
    }

    /** Bump session in the home inbox so approval / new turns surface at the top. */
    private fun touchSession(sessionId: String) {
        val now = System.currentTimeMillis()
        _sessions.update { list ->
            list.map { session ->
                if (session.id == sessionId) session.copy(updatedAtEpochMs = now) else session
            }.sortedByDescending { it.updatedAtEpochMs }
        }
    }

    private fun upsertMessage(sessionId: String, message: ChatMessage) {
        messagesBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val index = current.indexOfFirst { it.id == message.id }
            if (index >= 0) {
                val previous = current[index]
                current[index] = if (message.role == ChatRole.Assistant && message.status == MessageStatus.Streaming &&
                    (previous.workTimeline.isNotEmpty() || previous.completedAtEpochMs != null)
                ) previous.copy(createdAtEpochMs = message.createdAtEpochMs) else message
            } else {
                current += message
            }
            map + (sessionId to current.sortedBy { it.createdAtEpochMs })
        }
    }

    private fun upsertAssistantDelta(sessionId: String, messageId: String, delta: String) {
        messagesBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val index = current.indexOfFirst { it.id == messageId }
            if (index >= 0) {
                val old = current[index]
                current[index] = old.copy(
                    content = old.content + delta,
                    status = MessageStatus.Streaming,
                    workTimeline = old.workTimeline.appendTimelineText(delta, reasoning = false),
                )
            } else {
                current += ChatMessage(
                    id = messageId,
                    sessionId = sessionId,
                    role = ChatRole.Assistant,
                    content = delta,
                    status = MessageStatus.Streaming,
                    createdAtEpochMs = System.currentTimeMillis(),
                    workTimeline = emptyList<WorkTimelineItem>().appendTimelineText(delta, reasoning = false),
                )
            }
            map + (sessionId to current)
        }
    }

    private fun upsertAssistantReasoningDelta(sessionId: String, messageId: String, delta: String) {
        messagesBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val index = current.indexOfFirst { it.id == messageId }
            if (index >= 0) {
                val old = current[index]
                current[index] = old.copy(
                    reasoning = old.reasoning.orEmpty() + delta,
                    status = MessageStatus.Streaming,
                    workTimeline = old.workTimeline.appendTimelineText(delta, reasoning = true),
                )
            } else {
                current += ChatMessage(
                    id = messageId,
                    sessionId = sessionId,
                    role = ChatRole.Assistant,
                    content = "",
                    reasoning = delta,
                    status = MessageStatus.Streaming,
                    createdAtEpochMs = System.currentTimeMillis(),
                    workTimeline = emptyList<WorkTimelineItem>().appendTimelineText(delta, reasoning = true),
                )
            }
            map + (sessionId to current)
        }
    }

    /**
     * Mirrors the desktop store: a stream retry wipes partial text and keeps only finished
     * tools; `context_compacted*` / blank clears the label; anything else is shown as-is.
     */
    private fun applyChatStatus(sessionId: String, messageId: String, data: JsonObject) {
        val kind = data.string("kind").orEmpty()
        val note = kind.takeIf { it.startsWith("agent_progress:") }?.substringAfter(':')?.trim()
        val snapshot = data["snapshot"] as? JsonObject
        val retryTimeline = (snapshot?.get("workTimeline") as? JsonArray)?.let {
            runCatching { json.decodeFromJsonElement<List<WorkTimelineItem>>(it) }.getOrNull()
        }
        messagesBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val index = current.indexOfFirst { it.id == messageId }
            if (!note.isNullOrEmpty()) {
                val message = current.getOrNull(index) ?: ChatMessage(
                    id = messageId, sessionId = sessionId, role = ChatRole.Assistant, content = "",
                    status = MessageStatus.Streaming, createdAtEpochMs = System.currentTimeMillis(),
                )
                val next = message.withPublicProgress(data.string("progressId"), note)
                if (next === message) return@update map
                if (index < 0) current.add(next) else current[index] = next
                return@update map + (sessionId to current)
            }
            if (note != null) return@update map
            if (index < 0) return@update map
            val old = current[index]
            current[index] = if (kind.startsWith("stream_retry")) {
                old.copy(
                    content = snapshot?.string("content").orEmpty(),
                    reasoning = snapshot?.string("reasoning"),
                    workTimeline = retryTimeline.orEmpty(),
                    historyRevision = null,
                    streamAttempt = old.streamAttempt + 1,
                    toolActivities = old.toolActivities.filter { it.status != "running" },
                    activityStatus = kind,
                    status = MessageStatus.Streaming,
                )
            } else {
                val status = if (kind.startsWith("context_compacted") || kind.isBlank()) null else kind
                if (old.activityStatus == status) return@update map
                old.copy(activityStatus = status)
            }
            map + (sessionId to current)
        }
    }

    private fun finalizeAssistant(
        sessionId: String,
        messageId: String,
        content: String,
        reasoning: String?,
        completedAtEpochMs: Long,
    ) {
        messagesBySession.update { map ->
            map + (sessionId to completeAssistantMessage(
                map[sessionId].orEmpty(), sessionId, messageId, content, reasoning, completedAtEpochMs,
            ))
        }
    }

    private fun upsertToolActivity(data: JsonObject, finished: Boolean) {
        val sessionId = data.string("sessionId") ?: return
        val messageId = data.string("messageId") ?: return
        val activityId = data.string("activityId") ?: return
        val toolName = data.string("toolName").orEmpty()
        val title = data.string("title").orEmpty().ifBlank { toolName }
        val kind = data.string("kind").orEmpty().ifBlank { "other" }
        if (!supportsTaskStatus) phoneTasks.tool(sessionId, messageId, activityId, kind, toolName, finished)
        val detail = data.string("detail")
        val result = data.string("result")
        val success = data["success"]?.jsonPrimitive?.booleanOrNull ?: true
        val status = data.string("status")
            ?: if (finished) {
                if (success) "done" else "error"
            } else {
                "running"
            }
        val arguments = data["arguments"] as? JsonObject
        val preview = data["preview"]?.let { element ->
            runCatching { json.decodeFromJsonElement<ToolPreviewPayload>(element) }.getOrNull()
        }
        val activity = ToolActivity(
            id = activityId,
            subagentId = data.string("subagentId"),
            parentActivityId = data.string("parentActivityId"),
            toolName = toolName,
            title = title,
            kind = kind,
            detail = detail,
            arguments = arguments,
            result = result,
            preview = preview,
            success = success,
            status = status,
        )

        messagesBySession.update { map ->
            val current = map[sessionId].orEmpty().toMutableList()
            val index = current.indexOfFirst { it.id == messageId }
            if (index >= 0) {
                val old = current[index]
                val activities = old.toolActivities.toMutableList()
                val existing = activities.indexOfFirst { it.id == activityId }
                if (existing >= 0) {
                    activities[existing] = activity
                } else {
                    activities += activity
                }
                val codeChanges = if (finished && success) {
                    mergeCodeChanges(old.codeChanges, messageId, activity)
                } else {
                    old.codeChanges
                }
                current[index] = old.copy(
                    toolActivities = activities,
                    codeChanges = codeChanges,
                    status = if (old.status == MessageStatus.Complete) {
                        old.status
                    } else {
                        MessageStatus.Streaming
                    },
                    workTimeline = old.workTimeline.appendTimelineTool(activityId),
                )
            } else {
                current += ChatMessage(
                    id = messageId,
                    sessionId = sessionId,
                    role = ChatRole.Assistant,
                    content = "",
                    status = MessageStatus.Streaming,
                    createdAtEpochMs = System.currentTimeMillis(),
                    toolActivities = listOf(activity),
                    codeChanges = if (finished && success) {
                        mergeCodeChanges(emptyList(), messageId, activity)
                    } else {
                        emptyList()
                    },
                    workTimeline = emptyList<WorkTimelineItem>().appendTimelineTool(activityId),
                )
            }
            map + (sessionId to current)
        }
        if (finished && success) {
            ingestSharedCardFromActivity(
                sessionId = sessionId,
                activity = activity,
                createdAtEpochMs = System.currentTimeMillis(),
            )
        }
        patchRunState(sessionId, AgentRunState.Streaming)
    }

    private fun mergeCodeChanges(
        existing: List<CodeChangeEntry>,
        messageId: String,
        activity: ToolActivity,
    ): List<CodeChangeEntry> {
        val fromPreview = codeChangesFromActivity(messageId, activity)
        if (fromPreview.isEmpty()) return existing
        val byId = existing.associateBy { it.id }.toMutableMap()
        fromPreview.forEach { entry -> byId[entry.id] = entry }
        return byId.values.toList()
    }

    private fun codeChangesFromActivity(messageId: String, activity: ToolActivity): List<CodeChangeEntry> {
        val preview = activity.preview
        if (preview != null && preview.path.isNotBlank()) {
            val (added, removed) = countDiffLines(preview.unifiedDiff)
            val out = mutableListOf(
                CodeChangeEntry(
                    id = "$messageId:${activity.id}",
                    path = preview.path,
                    added = added,
                    removed = removed,
                ),
            )
            preview.affectedPaths
                .filter { it.isNotBlank() && it != preview.path }
                .forEach { path ->
                    out += CodeChangeEntry(
                        id = "$messageId:${activity.id}:$path",
                        path = path,
                        added = 0,
                        removed = 0,
                    )
                }
            return out
        }
        val path = activity.arguments?.string("path").orEmpty()
        if (path.isBlank()) return emptyList()
        val mutableTools = setOf(
            "write_file",
            "replace_in_file",
            "replace_many_in_file",
            "apply_patch",
        )
        if (activity.toolName !in mutableTools && activity.kind !in setOf("create", "edit", "delete", "move")) {
            return emptyList()
        }
        return listOf(
            CodeChangeEntry(
                id = "$messageId:${activity.id}",
                path = path,
                added = 0,
                removed = 0,
            ),
        )
    }

    private fun countDiffLines(diff: String): Pair<Int, Int> {
        var added = 0
        var removed = 0
        diff.lineSequence().forEach { line ->
            when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") -> Unit
                line.startsWith("+") -> added += 1
                line.startsWith("-") -> removed += 1
            }
        }
        return added to removed
    }

    private fun snippetAround(text: String, needle: String, radius: Int = 36): String {
        val normalized = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return ""
        val idx = normalized.indexOf(needle, ignoreCase = true)
        if (idx < 0) return normalized.take(80)
        val start = (idx - radius).coerceAtLeast(0)
        val end = (idx + needle.length + radius).coerceAtMost(normalized.length)
        return buildString {
            if (start > 0) append('…')
            append(normalized.substring(start, end))
            if (end < normalized.length) append('…')
        }
    }

    private fun hydrateSharedCardsFromHistory(sessionId: String, messages: List<ChatMessage>) {
        val workspaceId = _sessions.value.find { it.id == sessionId }?.workspaceId
        val seen = localSharedOfferIds(sessionId).toMutableSet()
        for (message in messages) {
            for (activity in message.toolActivities) {
                ingestSharedCardFromActivity(
                    sessionId = sessionId,
                    activity = activity,
                    createdAtEpochMs = message.createdAtEpochMs,
                    workspaceId = workspaceId,
                    seenOfferIds = seen,
                )
            }
        }
    }

    private fun ingestSharedCardFromActivity(
        sessionId: String,
        activity: ToolActivity,
        createdAtEpochMs: Long,
        workspaceId: String? = _sessions.value.find { it.id == sessionId }?.workspaceId,
        seenOfferIds: MutableSet<String>? = null,
    ) {
        if (!activity.success) return
        val status = activity.status.lowercase()
        if (status.isNotEmpty() && status != "done" && status != "complete" && status != "completed") {
            return
        }
        when (activity.toolName) {
            "share_to_companion" -> {
                val path = extractSharePath(activity.arguments, activity.result)
                if (path.isEmpty()) return
                val offerId = extractOfferId(activity.result, activity.id)
                if (!markNewOffer(sessionId, offerId, seenOfferIds)) return
                val name = activity.arguments?.string("label")?.trim()?.ifBlank { null }
                    ?: path.replace('\\', '/').substringAfterLast('/').ifBlank { path }
                val result = activity.result.orEmpty()
                val mime = SHARE_MIME_RE.find(result)?.groupValues?.getOrNull(1)
                    ?.takeIf { it.isNotBlank() }
                    ?: "application/octet-stream"
                val size = SHARE_SIZE_RE.find(result)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                upsertLocalSharedMessage(
                    ChatMessage(
                        id = "shared-$offerId",
                        sessionId = sessionId,
                        role = ChatRole.System,
                        content = "",
                        status = MessageStatus.Complete,
                        createdAtEpochMs = createdAtEpochMs.takeIf { it > 0L }
                            ?: System.currentTimeMillis(),
                        sharedFiles = listOf(
                            ChatSharedFile(
                                offerId = offerId,
                                path = path,
                                name = name,
                                mime = mime,
                                size = size,
                                status = SharedFileStatus.Offered,
                                workspaceId = workspaceId,
                            ),
                        ),
                    ),
                )
            }
            "share_preview_url" -> {
                val result = activity.result.orEmpty()
                val publicUrl = SHARE_URL_RE.find(result)?.value
                    ?.trimEnd(',', '.', ')', ']', '"')
                    ?.takeIf { it.isNotBlank() }
                    ?: return
                val offerId = extractOfferId(activity.result, activity.id)
                if (!markNewOffer(sessionId, offerId, seenOfferIds)) return
                val label = activity.arguments?.string("label")?.trim()?.ifBlank { null } ?: "Preview"
                val originUrl = activity.arguments?.string("url").orEmpty()
                upsertLocalSharedMessage(
                    ChatMessage(
                        id = "shared-url-$offerId",
                        sessionId = sessionId,
                        role = ChatRole.System,
                        content = "",
                        status = MessageStatus.Complete,
                        createdAtEpochMs = createdAtEpochMs.takeIf { it > 0L }
                            ?: System.currentTimeMillis(),
                        sharedUrls = listOf(
                            ChatSharedUrl(
                                offerId = offerId,
                                label = label,
                                publicUrl = publicUrl,
                                originUrl = originUrl,
                            ),
                        ),
                    ),
                )
            }
            else -> Unit
        }
    }

    private fun markNewOffer(
        sessionId: String,
        offerId: String,
        seenOfferIds: MutableSet<String>?,
    ): Boolean {
        if (offerId.isBlank()) return false
        if (seenOfferIds != null) {
            if (offerId in seenOfferIds) return false
            seenOfferIds += offerId
            return true
        }
        return offerId !in localSharedOfferIds(sessionId)
    }

    private fun localSharedOfferIds(sessionId: String): Set<String> =
        localSharedBySession.value[sessionId].orEmpty().flatMap { message ->
            message.sharedFiles.map { it.offerId } + message.sharedUrls.map { it.offerId }
        }.toSet()

    private fun extractSharePath(arguments: JsonObject?, result: String?): String {
        val fromArgs = arguments?.string("path")?.let(::normalizeSharedFilePath).orEmpty()
        if (fromArgs.isNotEmpty()) return fromArgs
        val match = SHARE_PATH_RE.find(result.orEmpty()) ?: return ""
        val raw = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
        return normalizeSharedFilePath(raw)
    }

    private fun extractOfferId(result: String?, fallback: String): String {
        val fromResult = result?.let { SHARE_OFFER_ID_RE.find(it)?.groupValues?.getOrNull(1) }
        return fromResult?.ifBlank { null } ?: fallback
    }

    private fun currentDeviceId(): String =
        connectionRepository.credential.value?.deviceId.orEmpty()

    private fun readDesktopDefaults(deviceId: String): SessionCompose =
        desktopCache.getString("$deviceId.defaults", null)?.let { raw ->
            runCatching { json.decodeFromString<SessionCompose>(raw) }.getOrNull()
        } ?: SessionCompose()

    private fun readCachedModels(deviceId: String): List<ChatModelInfo> =
        desktopCache.getString("$deviceId.models", null)?.let { raw ->
            runCatching { json.decodeFromString<List<ChatModelInfo>>(raw) }.getOrNull()
        } ?: emptyList()

    private fun applyDesktopDefaults(element: kotlinx.serialization.json.JsonElement) {
        val defaults = runCatching { json.decodeFromJsonElement<SessionCompose>(element) }
            .getOrElse { error ->
                Timber.w(error, "Failed to decode desktop compose defaults")
                return
            }
        saveDesktopDefaults(defaults)
    }

    private fun saveDesktopDefaults(defaults: SessionCompose) {
        _desktopDefaults.value = defaults
        currentDeviceId().takeIf { it.isNotBlank() }?.let { id ->
            desktopCache.edit().putString("$id.defaults", json.encodeToString(defaults)).apply()
        }
    }

    private fun applyModelsPayload(payload: JsonObject) {
        payload["defaults"]?.takeUnless { it is kotlinx.serialization.json.JsonNull }
            ?.let(::applyDesktopDefaults)
        val models = payload["models"]?.let { element ->
            runCatching { json.decodeFromJsonElement<List<ChatModelInfo>>(element) }
                .getOrElse { error ->
                    Timber.w(error, "Failed to decode desktop models")
                    return
                }
        } ?: return
        _models.value = models
        // Desktop's composer chooses the first configured model when no default was saved.
        // Mirror that effective selection for a brand-new phone conversation.
        if (_desktopDefaults.value.chatModel.isBlank()) {
            models.firstOrNull()?.let { first ->
                saveDesktopDefaults(
                    _desktopDefaults.value.copy(
                        chatModel = first.id,
                        chatModelProvider = first.provider,
                        chatModelLabel = first.label,
                    ),
                )
            }
        }
        currentDeviceId().takeIf { it.isNotBlank() }?.let { id ->
            desktopCache.edit().putString("$id.models", json.encodeToString(models)).apply()
        }
    }

    private fun resetLocalProjection() {
        scheduledTurns.clear()
        phoneSendRequests.clear()
        taskAudit?.cancel()
        taskOwner = ""
        phoneTasks.clear()
        _sessions.value = emptyList()
        _workspaces.value = emptyList()
        olderCursors.value = emptyMap()
        messagesBySession.value = emptyMap()
        localSharedBySession.value = emptyMap()
        composeBySession.value = emptyMap()
        stagedBySession.value = emptyMap()
        tasksBySession.value = emptyMap()
        _models.value = emptyList()
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private companion object {
        /** `session.history` detail level that skips each turn's execution process. */
        const val HISTORY_DETAIL_REPLY = "reply"
        const val HISTORY_PAGE_SIZE = 40
        val SHARE_OFFER_ID_RE = Regex("""offerId=([A-Za-z0-9-]+)""")
        val SHARE_MIME_RE = Regex("""mime=([^,\s)]+)""")
        val SHARE_SIZE_RE = Regex("""size=(\d+)""")
        // Do not stop at spaces — Windows paths often contain them.
        val SHARE_PATH_RE = Regex(
            """path\s*=\s*(?:"([^"]+)"|'([^']+)'|(.+?))(?=\s*,\s*(?:mime|size|offerId)\s*=|\s*\)\s*$|$)""",
            RegexOption.IGNORE_CASE,
        )
        val SHARE_URL_RE = Regex("""https?://\S+""")
    }
}

@Singleton
public class DefaultApprovalRepository @Inject constructor(
    private val gateway: RemoteGatewayClient,
    private val json: Json,
    private val connectionRepository: ConnectionRepository,
    @ApplicationScope private val appScope: CoroutineScope,
) : ApprovalRepository {

    private val _pending = MutableStateFlow<List<PendingApproval>>(emptyList())
    override val pending: StateFlow<List<PendingApproval>> = _pending.asStateFlow()

    init {
        appScope.launch {
            var seen = false
            var lastId: String? = null
            connectionRepository.credential
                .map { it?.deviceId }
                .distinctUntilChanged()
                .collect { id ->
                    if (seen && lastId != id) {
                        _pending.value = emptyList()
                    }
                    seen = true
                    lastId = id
                }
        }
        appScope.launch {
            gateway.incoming.collect { message ->
                when (message) {
                    is ServerMessage.HelloOk -> {
                        // Old desktops have no interaction.snapshot; drop stale cards
                        // so replay (or the snapshot that follows) is the authority.
                        _pending.value = emptyList()
                    }
                    is ServerMessage.Event -> when (message.name) {
                    "interaction.snapshot", "interaction-snapshot" -> {
                        applyInteractionSnapshot(message.data)
                    }
                    "tool.approval", "tool-approval", "AskUser", "ask.user", "ask-user",
                    "path.permission", "path-permission", "PathPermission",
                    -> {
                        val requestId = message.data.string("requestId") ?: return@collect
                        val sessionId = message.data.string("sessionId").orEmpty()
                        val title = message.data.string("title")
                            ?: message.data.string("toolName")
                            ?: "需要审批"
                        val kind = when (message.name) {
                            "AskUser", "ask.user", "ask-user" -> ApprovalKind.AskUser
                            "path.permission", "path-permission", "PathPermission" ->
                                ApprovalKind.PathPermission
                            else -> ApprovalKind.Tool
                        }
                        val questions = message.data["questions"]?.let { element ->
                            runCatching {
                                json.decodeFromJsonElement<List<AskUserQuestion>>(element)
                            }.getOrElse { emptyList() }
                        }.orEmpty()
                        _pending.update { list ->
                            list.filterNot { it.requestId == requestId } + PendingApproval(
                                requestId = requestId,
                                sessionId = sessionId,
                                kind = kind,
                                title = title,
                                toolName = message.data.string("toolName"),
                                previewSummary = message.data.string("preview"),
                                questions = questions,
                                createdAtEpochMs = System.currentTimeMillis(),
                            )
                        }
                    }
                    "interaction.resolved", "interaction-resolved" -> {
                        val requestId = message.data.string("requestId") ?: return@collect
                        _pending.update { list -> list.filterNot { it.requestId == requestId } }
                    }
                    else -> Unit
                    }
                    else -> Unit
                }
            }
        }
    }

    override suspend fun respond(requestId: String, decision: ApprovalDecision): AnyaResult<Unit> {
        val wire = when (decision) {
            ApprovalDecision.AllowOnce -> ApprovalDecisionWire.AllowOnce
            ApprovalDecision.AllowSession -> ApprovalDecisionWire.AllowSession
            ApprovalDecision.Deny -> ApprovalDecisionWire.Deny
        }
        val result = gateway.send(
            ClientMessage.ApprovalRespond(
                requestId = UUID.randomUUID().toString(),
                approvalRequestId = requestId,
                decision = wire,
            ),
        )
        if (result is AnyaResult.Success) {
            _pending.update { list -> list.filterNot { it.requestId == requestId } }
        }
        return result
    }

    override suspend fun respondAsk(requestId: String, answer: String): AnyaResult<Unit> {
        val result = gateway.send(
            ClientMessage.AskRespond(
                requestId = UUID.randomUUID().toString(),
                askRequestId = requestId,
                answer = answer,
            ),
        )
        if (result is AnyaResult.Success) {
            _pending.update { list -> list.filterNot { it.requestId == requestId } }
        }
        return result
    }

    private fun applyInteractionSnapshot(data: JsonObject) {
        val items = data["pending"]?.let { element ->
            runCatching { json.decodeFromJsonElement<List<JsonObject>>(element) }.getOrNull()
        }.orEmpty()
        val now = System.currentTimeMillis()
        _pending.value = items.mapNotNull { obj ->
            val requestId = obj.string("requestId") ?: return@mapNotNull null
            val kind = when (obj.string("kind").orEmpty().lowercase()) {
                "ask_user", "ask-user", "askuser" -> ApprovalKind.AskUser
                "path_permission", "path-permission", "pathpermission" -> ApprovalKind.PathPermission
                else -> ApprovalKind.Tool
            }
            val questions = obj["questions"]?.let { element ->
                runCatching { json.decodeFromJsonElement<List<AskUserQuestion>>(element) }
                    .getOrElse { emptyList() }
            }.orEmpty()
            PendingApproval(
                requestId = requestId,
                sessionId = obj.string("sessionId").orEmpty(),
                kind = kind,
                title = obj.string("title")
                    ?: obj.string("toolName")
                    ?: "需要审批",
                toolName = obj.string("toolName"),
                previewSummary = obj.string("preview"),
                questions = questions,
                createdAtEpochMs = now,
            )
        }
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}

@Singleton
public class DefaultWorkspaceRepository @Inject constructor(
    private val gateway: RemoteGatewayClient,
    private val json: Json,
    private val okHttpClient: OkHttpClient,
    private val attachCatalogStore: AttachCatalogStore,
    private val connectionRepository: ConnectionRepository,
    @ApplicationScope private val appScope: CoroutineScope,
    @ApplicationContext private val context: Context,
) : WorkspaceRepository {

    private val _snapshot = MutableStateFlow<WorkspaceSnapshot?>(null)
    override val snapshot: StateFlow<WorkspaceSnapshot?> = _snapshot.asStateFlow()

    private val _filesCatalog = MutableStateFlow<WorkspaceFilesCatalog?>(null)
    override val filesCatalog: StateFlow<WorkspaceFilesCatalog?> = _filesCatalog.asStateFlow()

    private val _skills = MutableStateFlow<List<SkillSummary>>(emptyList())
    override val skills: StateFlow<List<SkillSummary>> = _skills.asStateFlow()

    private val _mcpServers = MutableStateFlow<List<McpServerSummary>>(emptyList())
    override val mcpServers: StateFlow<List<McpServerSummary>> = _mcpServers.asStateFlow()

    init {
        appScope.launch {
            var seen = false
            var lastId: String? = null
            connectionRepository.credential
                .map { it?.deviceId }
                .distinctUntilChanged()
                .collect { id ->
                    if (seen && lastId != id) {
                        _snapshot.value = null
                        _filesCatalog.value = null
                        _skills.value = emptyList()
                        _mcpServers.value = emptyList()
                    }
                    seen = true
                    lastId = id
                }
        }
    }

    private companion object {
        const val MAX_UPLOAD_BYTES: Long = 500L * 1024L * 1024L
        const val UPLOAD_CHUNK_BYTES: Int = 512 * 1024
        const val DOWNLOAD_CHUNK_BYTES: Int = 512 * 1024
        const val DOWNLOAD_CHUNK_TIMEOUT_MS: Long = 60_000
        /** Concurrent in-flight upload chunks (pipelined over the socket). */
        const val UPLOAD_CONCURRENCY: Int = 4
        /** Parallel HTTP Range segments for downloads. */
        const val DOWNLOAD_SEGMENTS: Int = 4
        const val DOWNLOAD_PARALLEL_MIN_BYTES: Long = 4L * 1024L * 1024L
    }

    override suspend fun refresh(sessionId: String?): AnyaResult<WorkspaceSnapshot> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceSnapshot(requestId = requestId, sessionId = sessionId),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "workspace.snapshot failed"))
                }
                val payload = rpc.data
                val snapshot = if (payload is JsonObject) {
                    runCatching { json.decodeFromJsonElement<WorkspaceSnapshot>(payload) }
                        .getOrElse {
                            WorkspaceSnapshot(
                                workspaceId = payload.string("workspaceId"),
                                name = payload.string("name"),
                                rootPath = payload.string("rootPath"),
                                sessionId = sessionId,
                            )
                        }
                } else {
                    WorkspaceSnapshot(sessionId = sessionId)
                }
                _snapshot.value = snapshot
                AnyaResult.Success(snapshot)
            }
        }
    }

    override suspend fun readFile(path: String): AnyaResult<FileContent> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceReadFile(requestId = requestId, path = path),
                requestId,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    AnyaResult.Failure(AnyaError.Network(rpc.error ?: "workspace.readFile failed"))
                } else {
                    val payload = rpc.data as? JsonObject
                    AnyaResult.Success(
                        FileContent(
                            path = payload?.string("path") ?: path,
                            content = payload?.string("content").orEmpty(),
                            truncated = payload?.get("truncated")?.jsonPrimitive?.booleanOrNull ?: false,
                            size = payload?.get("size")?.jsonPrimitive?.longOrNull ?: 0L,
                        ),
                    )
                }
            }
        }
    }

    override suspend fun downloadFile(
        path: String,
        sessionId: String?,
        workspaceId: String?,
        onProgress: ((Long, Long) -> Unit)?,
    ): AnyaResult<DownloadedWorkspaceFile> = withContext(Dispatchers.IO) {
        if (_snapshot.value?.rootPath.isNullOrBlank() && _filesCatalog.value?.rootPath.isNullOrBlank()) {
            runCatching { refresh(sessionId) }
        }
        val root = _snapshot.value?.rootPath ?: _filesCatalog.value?.rootPath
        val candidates = downloadPathCandidates(path, root)
        if (candidates.isEmpty()) {
            return@withContext AnyaResult.Failure(AnyaError.Unknown("empty download path"))
        }
        var lastError: Throwable? = null
        for (candidate in candidates) {
            val http = runCatching {
                downloadViaHttp(candidate, sessionId, workspaceId, onProgress)
            }
            http.getOrNull()?.let { return@withContext AnyaResult.Success(it) }
            lastError = http.exceptionOrNull()
            Timber.w(lastError, "HTTP download failed for %s", candidate)
            if (lastError?.message?.let(::isRetryableDownloadError) == false) break
        }
        for (candidate in candidates) {
            val streamed = runCatching {
                downloadViaReadFile(candidate, sessionId, workspaceId, onProgress)
            }
            streamed.getOrNull()?.let { return@withContext AnyaResult.Success(it) }
            lastError = streamed.exceptionOrNull()
            Timber.w(lastError, "workspace.readFile download failed for %s", candidate)
            if (lastError?.message?.let(::isRetryableDownloadError) == false) break
        }
        AnyaResult.Failure(AnyaError.Unknown(lastError?.message ?: "缓存文件失败"))
    }

    private suspend fun downloadViaHttp(
        path: String,
        sessionId: String?,
        workspaceId: String?,
        onProgress: ((Long, Long) -> Unit)?,
    ): DownloadedWorkspaceFile {
        var dest: File? = null
        try {
            val beginId = UUID.randomUUID().toString()
            val begun = gateway.request(
                ClientMessage.FileDownloadBegin(
                    requestId = beginId,
                    path = path,
                    sessionId = sessionId,
                    workspaceId = workspaceId,
                ),
                beginId,
                timeoutMs = 30_000,
            )
            val beginRpc = when (begun) {
                is AnyaResult.Failure -> error(begun.error.toString())
                is AnyaResult.Success -> begun.data
            }
            if (!beginRpc.ok) {
                error(beginRpc.error ?: "file.download.begin failed")
            }
            val payload = beginRpc.data as? JsonObject
                ?: error("file.download.begin returned no payload")
            val rawUrl = payload.string("url")
                ?: error("file.download.begin returned no url")
            val connected = gateway.connectedCredential()
                ?: connectionRepository.credential.value?.transportEndpoint()
                ?: error("gateway is not connected")
            val url = connected.rewriteHttpUrl(rawUrl)
            if (url != rawUrl) {
                Timber.i("Rewrote download URL %s → %s", rawUrl, url)
            }
            val size = payload["size"]?.jsonPrimitive?.longOrNull ?: 0L
            if (size > MAX_UPLOAD_BYTES) {
                error("file too large: $size bytes (max $MAX_UPLOAD_BYTES)")
            }
            val name = payload.string("name")
                ?: path.replace('\\', '/').substringAfterLast('/').ifBlank { "file.bin" }
            val mime = payload.string("mime") ?: "application/octet-stream"
            val created = uniqueSharedCacheFile(name)
            dest = created

            val downloadClient = okHttpClient.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
            val segments = if (size >= DOWNLOAD_PARALLEL_MIN_BYTES) DOWNLOAD_SEGMENTS else 1
            val downloadedBytes = AtomicLong(0L)
            RandomAccessFile(created, "rw").use { raf ->
                raf.setLength(size)
                val channel = raf.channel
                coroutineScope {
                    (0 until segments).map { idx ->
                        val start = idx * size / segments
                        val end = (idx + 1) * size / segments - 1
                        async {
                            var pos = start
                            var attempts = 0
                            while (pos <= end) {
                                try {
                                    val request = Request.Builder()
                                        .url(url)
                                        .header("Range", "bytes=$pos-$end")
                                        .build()
                                    downloadClient.newCall(request).execute().use { resp ->
                                        val rangeOk = resp.code == 206
                                        val fullOk = segments == 1 && resp.code == 200
                                        if (!rangeOk && !fullOk) {
                                            error("download failed: HTTP ${resp.code}")
                                        }
                                        val body = resp.body ?: error("download returned no body")
                                        body.byteStream().use { input ->
                                            val buf = ByteArray(128 * 1024)
                                            while (true) {
                                                val n = input.read(buf)
                                                if (n <= 0) break
                                                channel.write(ByteBuffer.wrap(buf, 0, n), pos)
                                                pos += n
                                                val d = downloadedBytes.addAndGet(n.toLong())
                                                onProgress?.invoke(d, size)
                                            }
                                        }
                                    }
                                    break
                                } catch (t: Throwable) {
                                    attempts++
                                    if (attempts >= 3) throw t
                                }
                            }
                            if (pos <= end) error("incomplete download segment")
                        }
                    }.awaitAll()
                }
            }
            if (created.length() != size) {
                error("incomplete download: ${created.length()} of $size bytes")
            }
            return DownloadedWorkspaceFile(
                path = path,
                name = name,
                mime = mime,
                size = created.length(),
                localPath = created.absolutePath,
                localUri = fileProviderUri(created).toString(),
            )
        } catch (t: Throwable) {
            dest?.delete()
            throw t
        }
    }

    private suspend fun downloadViaReadFile(
        path: String,
        sessionId: String?,
        workspaceId: String?,
        onProgress: ((Long, Long) -> Unit)?,
    ): DownloadedWorkspaceFile {
        var dest: File? = null
        try {
            var name = path.replace('\\', '/').substringAfterLast('/').ifBlank { "file.bin" }
            var mime = "application/octet-stream"
            val created = uniqueSharedCacheFile(name)
            dest = created
            var offset = 0L
            var total = 0L
            FileOutputStream(created).use { out ->
                while (true) {
                    val requestId = UUID.randomUUID().toString()
                    val rpc = gateway.request(
                        ClientMessage.WorkspaceReadFile(
                            requestId = requestId,
                            path = path,
                            sessionId = sessionId,
                            workspaceId = workspaceId,
                            mode = "download",
                            offset = offset,
                            length = DOWNLOAD_CHUNK_BYTES.toLong(),
                        ),
                        requestId,
                        timeoutMs = DOWNLOAD_CHUNK_TIMEOUT_MS,
                    )
                    val result = when (rpc) {
                        is AnyaResult.Failure -> error(rpc.error.toString())
                        is AnyaResult.Success -> rpc.data
                    }
                    if (!result.ok) {
                        error(result.error ?: "workspace.readFile download failed")
                    }
                    val payload = result.data as? JsonObject
                        ?: error("workspace.readFile returned no payload")
                    payload.string("name")?.takeIf { it.isNotBlank() }?.let { name = it }
                    payload.string("mime")?.takeIf { it.isNotBlank() }?.let { mime = it }
                    val reported = payload["size"]?.jsonPrimitive?.longOrNull ?: 0L
                    if (reported > 0L) total = reported
                    if (total > MAX_UPLOAD_BYTES) {
                        error("file too large: $total bytes (max $MAX_UPLOAD_BYTES)")
                    }
                    val chunkB64 = payload.string("dataBase64")
                        ?: payload.string("content").orEmpty()
                    val eof = payload["eof"]?.jsonPrimitive?.booleanOrNull ?: false
                    if (chunkB64.isNotEmpty()) {
                        val bytes = decodeBase64(chunkB64)
                        out.write(bytes)
                        offset += bytes.size
                        onProgress?.invoke(offset, total.takeIf { it > 0L } ?: offset)
                    }
                    if (eof) break
                    if (chunkB64.isEmpty()) {
                        error("workspace.readFile returned an empty slice")
                    }
                }
            }
            val renamed = renameCachedDownload(created, name)
            dest = renamed
            return DownloadedWorkspaceFile(
                path = path,
                name = name,
                mime = mime,
                size = renamed.length(),
                localPath = renamed.absolutePath,
                localUri = fileProviderUri(renamed).toString(),
            )
        } catch (t: Throwable) {
            dest?.delete()
            throw t
        }
    }

    private fun renameCachedDownload(file: File, name: String): File {
        val target = uniqueSharedCacheFile(name)
        if (target.absolutePath == file.absolutePath) return file
        return if (file.renameTo(target)) {
            target
        } else {
            file.copyTo(target, overwrite = true)
            file.delete()
            target
        }
    }

    private fun decodeBase64(value: String): ByteArray {
        val padded = value.replace("\\s".toRegex(), "")
        return runCatching { Base64.decode(padded, Base64.DEFAULT) }
            .recoverCatching { Base64.decode(padded, Base64.URL_SAFE) }
            .getOrElse { error("invalid base64 slice") }
    }

    private fun isRetryableDownloadError(message: String): Boolean {
        val m = message.lowercase()
        return "file not found" in m ||
            "no such file" in m ||
            "not found" in m ||
            "unknown type" in m ||
            "unknown method" in m ||
            "unsupported" in m ||
            "unrecognized" in m
    }

    override suspend fun exportCachedFileToDownloads(
        localPath: String,
        name: String,
        mime: String,
    ): AnyaResult<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(localPath)
            if (!source.isFile) error("缓存文件不存在")
            val uri = saveToDownloads(name, mime, source)
            uri.toString()
        }.fold(
            onSuccess = { AnyaResult.Success(it) },
            onFailure = { e ->
                Timber.w(e, "Failed to export cached file")
                AnyaResult.Failure(AnyaError.Unknown(e.message ?: "导出到下载失败"))
            },
        )
    }

    private fun uniqueSharedCacheFile(name: String): File {
        val dir = File(context.filesDir, "shared").apply { mkdirs() }
        val safeName = name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "shared.bin" }
        var target = File(dir, safeName)
        if (target.exists()) {
            val base = safeName.substringBeforeLast('.', safeName)
            val ext = safeName.substringAfterLast('.', "")
            var index = 1
            while (target.exists()) {
                val candidate = if (ext.isEmpty()) "$base-$index" else "$base-$index.$ext"
                target = File(dir, candidate)
                index++
            }
        }
        return target
    }

    private fun fileProviderUri(file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    private fun saveToDownloads(name: String, mime: String, source: File): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values)
                ?: error("无法写入系统下载目录")
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("无法写入系统下载目录")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        var target = File(dir, name)
        // Avoid clobbering an existing download with the same name.
        if (target.exists()) {
            val base = name.substringBeforeLast('.', name)
            val ext = name.substringAfterLast('.', "")
            var index = 1
            while (target.exists()) {
                val candidate = if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext"
                target = File(dir, candidate)
                index++
            }
        }
        source.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return Uri.fromFile(target)
    }

    override suspend fun refreshFiles(
        sessionId: String?,
        workspaceId: String?,
    ): AnyaResult<WorkspaceFilesCatalog> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(
                ClientMessage.WorkspaceFiles(
                    requestId = requestId,
                    sessionId = sessionId,
                    workspaceId = workspaceId,
                ),
                requestId,
                timeoutMs = 30_000,
            )
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "workspace.files failed"))
                }
                val payload = rpc.data
                val catalog = if (payload is JsonObject) {
                    runCatching { json.decodeFromJsonElement<WorkspaceFilesCatalog>(payload) }
                        .getOrElse {
                            WorkspaceFilesCatalog(
                                workspaceId = payload.string("workspaceId"),
                                name = payload.string("name"),
                                rootPath = payload.string("rootPath"),
                                error = payload.string("error"),
                            )
                        }
                } else {
                    WorkspaceFilesCatalog(error = "empty payload")
                }
                _filesCatalog.value = catalog
                AnyaResult.Success(catalog)
            }
        }
    }

    override suspend fun refreshSkills(): AnyaResult<List<SkillSummary>> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(ClientMessage.SkillsList(requestId), requestId)
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "skills.list failed"))
                }
                val payload = rpc.data
                val skills = if (payload is JsonObject) {
                    runCatching {
                        json.decodeFromJsonElement<List<SkillSummary>>(payload["skills"]!!)
                    }.getOrElse { emptyList() }
                } else {
                    emptyList()
                }
                _skills.value = skills
                AnyaResult.Success(skills)
            }
        }
    }

    override suspend fun refreshMcpServers(): AnyaResult<List<McpServerSummary>> {
        val requestId = UUID.randomUUID().toString()
        return when (
            val result = gateway.request(ClientMessage.McpList(requestId), requestId)
        ) {
            is AnyaResult.Failure -> result
            is AnyaResult.Success -> {
                val rpc = result.data
                if (!rpc.ok) {
                    return AnyaResult.Failure(AnyaError.Network(rpc.error ?: "mcp.list failed"))
                }
                val payload = rpc.data
                val servers = if (payload is JsonObject) {
                    runCatching {
                        json.decodeFromJsonElement<List<McpServerSummary>>(payload["mcpServers"]!!)
                    }.getOrElse { emptyList() }
                } else {
                    emptyList()
                }
                _mcpServers.value = servers
                AnyaResult.Success(servers)
            }
        }
    }

    override suspend fun loadCachedAttachCatalog(): Pair<List<SkillSummary>, List<McpServerSummary>> {
        val cached = attachCatalogStore.load()
        if (cached.skills.isNotEmpty()) _skills.value = cached.skills
        if (cached.mcpServers.isNotEmpty()) _mcpServers.value = cached.mcpServers
        return cached.skills to cached.mcpServers
    }

    override suspend fun uploadLocalFile(
        sessionId: String?,
        workspaceId: String?,
        fileName: String,
        size: Long,
        mime: String?,
        input: java.io.InputStream,
        onProgress: (written: Long, total: Long) -> Unit,
    ): AnyaResult<UploadedCompanionFile> = withContext(Dispatchers.IO) {
        val maxBytes = MAX_UPLOAD_BYTES
        if (size > maxBytes) {
            return@withContext AnyaResult.Failure(
                AnyaError.Protocol("file too large: $size bytes (max $maxBytes)"),
            )
        }
        val beginId = UUID.randomUUID().toString()
        val begun = gateway.request(
            ClientMessage.FileUploadBegin(
                requestId = beginId,
                sessionId = sessionId,
                workspaceId = workspaceId,
                fileName = fileName,
                size = size,
                mime = mime,
            ),
            beginId,
            timeoutMs = 30_000,
        )
        val beginRpc = when (begun) {
            is AnyaResult.Failure -> return@withContext begun
            is AnyaResult.Success -> begun.data
        }
        if (!beginRpc.ok) {
            return@withContext AnyaResult.Failure(
                AnyaError.Network(beginRpc.error ?: "file.upload.begin failed"),
            )
        }
        val beginPayload = beginRpc.data as? JsonObject
            ?: return@withContext AnyaResult.Failure(
                AnyaError.Protocol("file.upload.begin returned no payload"),
            )
        val uploadId = beginPayload.string("uploadId")
            ?: return@withContext AnyaResult.Failure(
                AnyaError.Protocol("file.upload.begin returned no uploadId"),
            )
        val assignedSession = beginPayload.string("sessionId").orEmpty()
        suspend fun abortQuietly() {
            val abortId = UUID.randomUUID().toString()
            gateway.request(
                ClientMessage.FileUploadAbort(requestId = abortId, uploadId = uploadId),
                abortId,
                timeoutMs = 10_000,
            )
        }
        try {
            val semaphore = Semaphore(UPLOAD_CONCURRENCY)
            val writtenBytes = AtomicLong(0L)
            val buf = ByteArray(UPLOAD_CHUNK_BYTES)
            input.use { stream ->
                coroutineScope {
                    val jobs = mutableListOf<Deferred<Unit>>()
                    var offset = 0L
                    while (offset < size) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        val data = buf.copyOf(n)
                        val chunkOffset = offset
                        offset += n
                        semaphore.acquire()
                        jobs += async {
                            try {
                                // Raw binary frame — no base64 (saves ~25% bytes).
                                val chunkId = UUID.randomUUID().toString()
                                val chunked = gateway.sendBinaryChunk(
                                    uploadId = uploadId,
                                    offset = chunkOffset,
                                    data = data,
                                    requestId = chunkId,
                                    timeoutMs = 60_000,
                                )
                                val chunkRpc = when (chunked) {
                                    is AnyaResult.Failure -> error(chunked.error.toString())
                                    is AnyaResult.Success -> chunked.data
                                }
                                if (!chunkRpc.ok) {
                                    error(chunkRpc.error ?: "file.upload.chunk failed")
                                }
                                val written = writtenBytes.addAndGet(n.toLong())
                                onProgress(written, size)
                            } finally {
                                semaphore.release()
                            }
                        }
                    }
                    jobs.awaitAll()
                }
            }
            val finishId = UUID.randomUUID().toString()
            val finished = gateway.request(
                ClientMessage.FileUploadFinish(requestId = finishId, uploadId = uploadId),
                finishId,
                timeoutMs = 60_000,
            )
            val finishRpc = when (finished) {
                is AnyaResult.Failure -> {
                    abortQuietly()
                    return@withContext finished
                }
                is AnyaResult.Success -> finished.data
            }
            if (!finishRpc.ok) {
                abortQuietly()
                return@withContext AnyaResult.Failure(
                    AnyaError.Network(finishRpc.error ?: "file.upload.finish failed"),
                )
            }
            val finishPayload = finishRpc.data as? JsonObject
                ?: return@withContext AnyaResult.Failure(
                    AnyaError.Protocol("file.upload.finish returned no payload"),
                )
            val path = finishPayload.string("path")
                ?: beginPayload.string("relPath")
                ?: return@withContext AnyaResult.Failure(
                    AnyaError.Protocol("file.upload.finish returned no path"),
                )
            AnyaResult.Success(
                UploadedCompanionFile(
                    sessionId = finishPayload.string("sessionId") ?: assignedSession,
                    path = path,
                    name = finishPayload.string("name") ?: fileName,
                    size = finishPayload["size"]?.jsonPrimitive?.longOrNull ?: size,
                    absolutePath = finishPayload.string("absolutePath"),
                ),
            )
        } catch (t: Throwable) {
            abortQuietly()
            AnyaResult.Failure(AnyaError.Unknown(t.message ?: "upload failed", t))
        }
    }

    override suspend fun persistAttachCatalog(
        skills: List<SkillSummary>,
        mcpServers: List<McpServerSummary>,
    ): Pair<List<SkillSummary>, List<McpServerSummary>> {
        attachCatalogStore.save(skills, mcpServers)
        val cached = attachCatalogStore.load()
        if (cached.skills.isNotEmpty()) _skills.value = cached.skills
        if (cached.mcpServers.isNotEmpty()) _mcpServers.value = cached.mcpServers
        return cached.skills to cached.mcpServers
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}

private fun mergeCompose(
    optimistic: SessionCompose,
    incoming: SessionCompose,
    requestedEffort: String?,
): SessionCompose {
    val effort = incoming.reasoningEffort.takeIf { it.isNotBlank() }
        ?: requestedEffort?.takeIf { it.isNotBlank() }
        ?: optimistic.reasoningEffort
    return incoming.copy(reasoningEffort = effort)
}

private fun mergeIncomingCompose(
    previous: SessionCompose?,
    incoming: SessionCompose,
): SessionCompose {
    if (incoming.reasoningEffort.isNotBlank() || previous == null) return incoming
    return incoming.copy(reasoningEffort = previous.reasoningEffort)
}

