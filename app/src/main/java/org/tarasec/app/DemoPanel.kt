package org.tarasec.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
fun DemoPanel(
    gatewayName: String?,
    gatewayBaseUrl: String?,
    managerAuthenticated: Boolean = false,
    onRemediationSignIn: () -> Unit = {},
    showDebugInfo: Boolean = false
) {
    val activity = LocalContext.current as ComponentActivity
    val lifecycle = activity.lifecycle
    // Collapsing a demo removes its content from composition. Keep its saved
    // session ID/token so reopening resumes the DB session and can close it.
    val demoSessionState = rememberSaveableStateHolder()
    var networkPath by remember { mutableStateOf(DemoNetworkPath.capture(activity)) }
    val pathAtComposition = networkPath
    val localGatewayBase = pathAtComposition.localGatewayBase
    var appInForeground by remember {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> appInForeground = true
                Lifecycle.Event.ON_STOP -> appInForeground = false
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val selectedInstallation = remember(gatewayName, gatewayBaseUrl) {
        val items = InstallationStore.load(activity)
        val selectedId = InstallationStore.selectedId(activity)
        items.firstOrNull { it.id == selectedId } ?: items.firstOrNull()
    }
    val demoGateways = listOf(
        "Squash" to "100.68.25.154",
        "Audi" to "100.68.153.251",
        "Standard gateway" to "100.68.165.190"
    )
    val initialGatewayName = selectedInstallation?.name
        ?: gatewayName?.takeIf { it.isNotBlank() }
        ?: "Squash"
    val automaticGatewayIp = selectedInstallation?.serviceIp
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: gatewayBaseUrl
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { InstallationStore.endpointHost(it) }
            ?.takeIf { it.isNotBlank() }
        ?: demoGateways.firstOrNull { it.first.equals(initialGatewayName, ignoreCase = true) }?.second
        ?: "100.68.25.154"
    var selectedGatewayName by remember(selectedInstallation?.id, gatewayName) {
        mutableStateOf(initialGatewayName)
    }
    var configuredServiceIp by remember(selectedInstallation?.id, gatewayBaseUrl) {
        mutableStateOf(automaticGatewayIp)
    }
    val selectedServiceBase = configuredServiceIp.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it"
    }

    var hotspotIdentity by remember { mutableStateOf<DemoProbeResult?>(null) }
    var hotspotGatewayConfig by remember { mutableStateOf<DemoGatewayConfiguration?>(null) }
    var selectedGatewayConfig by remember { mutableStateOf<DemoGatewayConfiguration?>(null) }
    var selectedGatewayFailureCount by remember { mutableStateOf(0) }
    val directHotspotDetected =
        hotspotIdentity?.reachable == true || hotspotGatewayConfig?.reachable == true
    val activeGatewayConfig = when {
        directHotspotDetected && hotspotGatewayConfig?.reachable == true -> hotspotGatewayConfig
        !directHotspotDetected && selectedGatewayConfig?.reachable == true -> selectedGatewayConfig
        else -> null
    }
    val gatewayTargets = if (directHotspotDetected) {
        activeGatewayConfig?.nodes.orEmpty()
    } else {
        DemoClient.presets
    }
    var endpointIpDraft by remember { mutableStateOf(Demo1Preferences.customIp(activity)) }
    var customEndpointIp by remember { mutableStateOf(Demo1Preferences.customIp(activity)) }
    var removedEndpointIps by remember { mutableStateOf(Demo1Preferences.removedIps(activity)) }
    var endpointNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val configuredTargets = (gatewayTargets + listOfNotNull(
        customEndpointIp.takeIf { !directHotspotDetected && it.isNotBlank() }
            ?.let { DemoTarget("Custom endpoint", it) }
    )).filter { directHotspotDetected || it.ip !in removedEndpointIps }
        .asReversed().distinctBy { it.ip }.map { endpoint ->
        endpointNames[endpoint.ip]?.let { endpoint.copy(name = it) } ?: endpoint
    }
    var basicTargetIp by remember { mutableStateOf(Demo1Preferences.selectedIp(activity)) }
    val basicTarget = configuredTargets.firstOrNull { it.ip == basicTargetIp }
        ?: configuredTargets.firstOrNull()
    var verifiedDemo1GatewayIp by remember { mutableStateOf("") }
    var demo1RouteMessage by remember { mutableStateOf("Discovering the selected endpoint and its gateway…") }
    var basicReceiverState by remember { mutableStateOf<DemoThreatStatus?>(null) }
    var basicReceiverProbe by remember { mutableStateOf<DemoProbeResult?>(null) }
    var basicReceiverFailureCount by remember { mutableStateOf(0) }
    var nodeStatuses by remember { mutableStateOf<Map<String, DemoThreatStatus>>(emptyMap()) }
    var nodeIssues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var gatewayExplanationExpanded by remember { mutableStateOf(false) }
    var lastNodeCheckAt by remember { mutableStateOf(0L) }

    var target by remember { mutableStateOf(DemoClient.presets.first()) }
    var targetIp by remember { mutableStateOf(target.ip) }
    var discoveredName by remember { mutableStateOf(target.name) }

    var localPhoneState by remember { mutableStateOf<DemoThreatStatus?>(null) }
    var vpnGatewayState by remember { mutableStateOf<DemoThreatStatus?>(null) }
    var vpnPhoneState by remember { mutableStateOf<DemoThreatStatus?>(null) }
    var receiverState by remember { mutableStateOf<DemoThreatStatus?>(null) }
    var receiverProbe by remember { mutableStateOf<DemoProbeResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    val actionInProgress = remember { AtomicBoolean(false) }
    val pollGeneration = remember { AtomicInteger(0) }
    var secondsUntilRefresh by remember { mutableStateOf(0) }
    var automaticChecksEnabled by remember { mutableStateOf(true) }
    var refreshRequest by remember { mutableStateOf(0L) }
    var completedRefreshRequest by remember { mutableStateOf(0L) }
    var refreshMessage by remember { mutableStateOf("Status updated") }
    var intendedPhoneState by remember { mutableStateOf<Boolean?>(null) }
    var completedPhoneState by remember { mutableStateOf<Boolean?>(null) }
    var auditApproved by remember { mutableStateOf(false) }
    // Once per gateway for this visit. Never clear a demo infection again on
    // refresh or when selecting another receiver behind the same gateway.
    var demo1StartedGateways by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDemo1 by remember { mutableStateOf(true) }
    var showDemo2 by remember { mutableStateOf(false) }
    var showDemo3 by remember { mutableStateOf(false) }
    var showDemo4 by remember { mutableStateOf(false) }
    var showLegacyDemo4 by remember { mutableStateOf(false) }
    var showDemo5 by remember { mutableStateOf(false) }
    var partnerNetworkDebug by remember { mutableStateOf("status=not_checked") }
    var message by remember { mutableStateOf("Demo 1 is ready. Expand Demo 2 when you want to run the SSH self-healing scenario.") }

    LaunchedEffect(configuredTargets.map { it.ip }) {
        val available = configuredTargets.map { it.ip }
        if (basicTargetIp !in available) {
            // Fall back for this available list without overwriting a saved choice
            // that may reappear when switching between hotspot and VPN paths.
            verifiedDemo1GatewayIp = ""
            basicReceiverProbe = null
            basicReceiverState = null
        }
        if (targetIp !in available && configuredTargets.isNotEmpty()) {
            val first = configuredTargets.first()
            target = first
            targetIp = first.ip
            discoveredName = first.name
        }
    }

    fun validIpv4(value: String): Boolean = try {
        val a = InetAddress.getByName(value.trim())
        a is Inet4Address && a.hostAddress == value.trim()
    } catch (_: Exception) {
        false
    }

    fun expectedGatewayFor(endpointIp: String): String? = when (endpointIp) {
        "100.68.22.33" -> "100.68.25.154" // Tomato -> Squash
        "100.68.187.10" -> "100.68.153.251" // Porsche -> Audi
        "100.68.176.110", "100.68.149.164", "100.68.51.247" -> "100.68.165.190"
        else -> null // Custom endpoints report their own routed source address.
    }

    fun currentTarget() = DemoTarget(
        DemoClient.presets.firstOrNull { it.ip == targetIp.trim() }?.name ?: "Custom node",
        targetIp.trim()
    )

    fun directHotspotActive(): Boolean = directHotspotDetected

    fun selectedVpnActive(): Boolean =
        selectedGatewayConfig?.reachable == true || vpnGatewayState?.reachable == true

    fun activePhoneState(): DemoThreatStatus? = when {
        directHotspotActive() -> localPhoneState
        verifiedDemo1GatewayIp == configuredServiceIp && selectedServiceBase != null -> vpnPhoneState
        else -> null
    }

    // Endpoint colours describe the receiver's own observed traffic evidence.
    // A gateway update alone does not confirm that a receiver saw the tag.
    fun endpointInfected(status: DemoThreatStatus?): Boolean? =
        status?.takeIf { it.reachable }?.infected

    fun activeControlBase(): String? = when {
        directHotspotActive() -> localGatewayBase
        selectedServiceBase != null && selectedVpnActive() -> selectedServiceBase
        else -> null
    }

    fun demo1ControlBase(): String? = when {
        directHotspotActive() -> localGatewayBase
        basicTarget != null && verifiedDemo1GatewayIp == configuredServiceIp -> activeControlBase()
        else -> null
    }

    // Demo 3 must be able to clear a stale demo-only infection before it can
    // reach the DB server again.  A failed reachability poll must therefore
    // not discard an explicitly selected, built-in TaraSec gateway: doing so
    // creates a deadlock where DB-based gateway discovery is itself blocked.
    // Keep arbitrary addresses behind the normal verified/reachable gate.
    fun demo3ControlBase(): String? = when {
        directHotspotActive() -> localGatewayBase
        selectedServiceBase != null && demoGateways.any { (_, ip) ->
            selectedServiceBase.equals("http://$ip", ignoreCase = true) ||
                selectedServiceBase.equals("https://$ip", ignoreCase = true)
        } -> selectedServiceBase
        else -> activeControlBase()
    }

    fun activeGatewayLabel(): String = when {
        directHotspotActive() ->
            hotspotIdentity?.nodeName?.takeIf { hotspotIdentity?.reachable == true && it.isNotBlank() }
                ?: hotspotGatewayConfig?.gatewayName?.takeIf { it.isNotBlank() }
                ?: "TaraSec hotspot"
        selectedServiceBase != null && verifiedDemo1GatewayIp.isNotBlank() -> selectedGatewayName
        !directHotspotActive() -> "Gateway not determined"
        else -> "No active gateway"
    }

    suspend fun pollAll(after: String? = null): Boolean {
        // Capture one coherent set of route inputs on the UI thread. A change
        // cancels this effect; the generation also rejects results from an
        // older network or from before a state-changing demo action.
        if (pathAtComposition != networkPath || actionInProgress.get()) return false
        val generation = pollGeneration.get()
        val t = currentTarget()
        if (!validIpv4(t.ip)) {
            message = "Enter a valid IPv4 address for the Demo 2 receiving node."
            return true
        }
        val localBaseAtStart = localGatewayBase
        val selectedBaseAtStart = selectedServiceBase
        val basicTargetAtStart = basicTarget
        val targetsAtStart = configuredTargets.distinctBy { it.ip }

        return withContext(Dispatchers.IO) {
            val localIdentity = localBaseAtStart?.let { DemoClient.probeBase(it, "TaraSec hotspot") }
            ensureActive()
            val localConfig = localBaseAtStart?.let { DemoClient.gatewayConfigurationBase(it) }
            val localHotspot = localIdentity?.reachable == true || localConfig?.reachable == true
            ensureActive()
            // Read the gateway's phone status before making receiver connections.
            val local = localBaseAtStart?.takeIf { localHotspot }?.let { DemoClient.localThreatStatusBase(it) }
            ensureActive()
            val polledVpnGateway = selectedBaseAtStart?.let { DemoClient.threatStatusBase(it) }
            ensureActive()
            val polledVpnPhone = selectedBaseAtStart?.let { DemoClient.localThreatStatusBase(it) }
            ensureActive()
            val checkNodes = targetsAtStart.isNotEmpty()
            val nodeResults = targetsAtStart.sortedBy { it.ip != basicTargetAtStart?.ip }.map { endpoint ->
                ensureActive()
                endpoint.ip to DemoClient.threatStatus(endpoint)
            }
            ensureActive()
            val basicIdentity = basicTargetAtStart?.let { DemoClient.probe(it) }
            // Reuse the selected endpoint's response in Live status and the list.
            val basicReceiver = basicTargetAtStart?.let { selected ->
                nodeResults.firstOrNull { it.first == selected.ip }?.second
            }
            val basicEndpointName = basicIdentity?.takeIf { it.reachable }?.nodeName
                ?.takeIf { it.isNotBlank() }
                ?: basicTargetAtStart?.name.orEmpty()
            val observedIp = basicReceiver?.takeIf { it.reachable }?.publicIp.orEmpty()
            val expectedIp = basicTargetAtStart?.let { expectedGatewayFor(it.ip) }
            val routeIp = observedIp.takeIf { validIpv4(it) && (expectedIp == null || expectedIp == it) }
            val routeBase = routeIp?.takeUnless { localHotspot }?.let { ip ->
                selectedBaseAtStart?.takeIf { base -> runCatching { java.net.URL(base).host }.getOrNull() == ip }
                    ?: "http://$ip"
            }
            ensureActive()
            val selectedConfig = selectedBaseAtStart?.takeIf { routeBase == null || routeBase == it }
                ?.let { DemoClient.gatewayConfigurationBase(it) }
            ensureActive()
            val routeConfig = when {
                routeBase == null -> null
                routeBase == selectedBaseAtStart -> selectedConfig
                else -> DemoClient.gatewayConfigurationBase(routeBase)
            }
            ensureActive()
            val identity = if (basicTargetAtStart != null && t.ip == basicTargetAtStart.ip) {
                basicIdentity ?: DemoClient.probe(t)
            } else {
                DemoClient.probe(t)
            }
            ensureActive()
            val receiver = if (basicTargetAtStart != null && t.ip == basicTargetAtStart.ip) {
                basicReceiver ?: DemoClient.threatStatus(t)
            } else {
                DemoClient.threatStatus(t)
            }
            // Only initial route discovery can require a different gateway read.
            val newlyDiscoveredBase = routeBase?.takeIf { it != selectedBaseAtStart }
            ensureActive()
            val vpnGateway = newlyDiscoveredBase?.let { DemoClient.threatStatusBase(it) } ?: polledVpnGateway
            ensureActive()
            val vpnPhone = newlyDiscoveredBase?.let { DemoClient.localThreatStatusBase(it) } ?: polledVpnPhone

            withContext(Dispatchers.Main) publish@{
                if (generation != pollGeneration.get() || pathAtComposition != networkPath || actionInProgress.get()) {
                    return@publish false
                }
                // Keep names by address so another endpoint or a later failed probe
                // cannot overwrite a previously discovered node name.
                listOfNotNull(basicIdentity, identity).filter { it.reachable && it.nodeName.isNotBlank() }
                    .forEach { endpointNames = endpointNames + (it.target.ip to it.nodeName) }
                val previousRouteMessage = demo1RouteMessage
                // Interpret the receiver using this poll's hotspot evidence, not
                // the previous composition's hotspot flag.
                val adoptingRoute = !localHotspot && basicReceiver?.reachable == true && routeIp != null
                if (!localHotspot && basicTargetAtStart != null && basicReceiver?.reachable == true) {
                    if (routeIp != null) {
                        configuredServiceIp = routeIp
                        selectedGatewayConfig = routeConfig
                        selectedGatewayFailureCount = if (routeConfig?.reachable == true) 0 else 1
                        if (routeConfig?.reachable == true) {
                            verifiedDemo1GatewayIp = routeIp
                            selectedGatewayName = demoGateways.firstOrNull { it.second == routeIp }?.first
                                ?: routeConfig.gatewayName.ifBlank { "Gateway $routeIp" }
                            demo1RouteMessage = "${basicEndpointName} sees $routeIp as its gateway."
                        } else {
                            verifiedDemo1GatewayIp = ""
                            demo1RouteMessage = "${basicEndpointName} sees $routeIp, but its gateway is unavailable: ${routeConfig?.message.orEmpty()}"
                        }
                    } else {
                        verifiedDemo1GatewayIp = ""
                        demo1RouteMessage = if (expectedIp != null) {
                            "${basicEndpointName} sees $observedIp; expected $expectedIp. Check routing/NAT."
                        } else "Endpoint did not report a valid gateway IP."
                    }
                } else if (!localHotspot && basicTargetAtStart != null) {
                    verifiedDemo1GatewayIp = ""
                    demo1RouteMessage = "Endpoint ${basicTargetAtStart.ip}: " +
                        DemoClient.endpointProblem(basicIdentity, basicReceiver)
                } else if (localHotspot) {
                    verifiedDemo1GatewayIp = ""
                    demo1RouteMessage = "Direct TaraSec hotspot verified."
                }
                if (checkNodes) {
                    lastNodeCheckAt = System.currentTimeMillis()
                    nodeStatuses = nodeResults.filter { it.second.reachable }.toMap()
                    nodeIssues = nodeResults.filterNot { it.second.reachable }
                        .associate { it.first to it.second.message.ifBlank { "Status unavailable" } }
                }
                hotspotIdentity = localIdentity
                hotspotGatewayConfig = localConfig
                if (!adoptingRoute && selectedConfig?.reachable == true) {
                    selectedGatewayConfig = selectedConfig
                    selectedGatewayFailureCount = 0
                } else if (!adoptingRoute) {
                    selectedGatewayFailureCount += 1
                    // A failed check is not a new gateway state. Preserve the last
                    // confirmed configuration and report the failure separately.
                    if (selectedGatewayConfig?.reachable != true) {
                        selectedGatewayConfig = selectedConfig
                    }
                }
                // Publish the latest outcome, including failures. A previous red or
                // green response must not masquerade as a successful current check.
                basicReceiverProbe = basicIdentity
                basicReceiverState = basicReceiver
                basicReceiverFailureCount = if (basicReceiver?.reachable == true &&
                    basicIdentity?.reachable == true) 0 else basicReceiverFailureCount + 1
                receiverProbe = identity
                discoveredName = identity.nodeName
                localPhoneState = local
                vpnGatewayState = vpnGateway
                vpnPhoneState = vpnPhone
                receiverState = receiver
                if (after != null || message == previousRouteMessage || message.startsWith("Endpoint ")) {
                    message = when {
                        basicTargetAtStart != null &&
                            DemoClient.endpointProblem(basicIdentity, basicReceiver).isNotBlank() ->
                            "Endpoint ${basicTargetAtStart.ip}: " +
                                DemoClient.endpointProblem(basicIdentity, basicReceiver)
                        basicTargetAtStart != null && !localHotspot && (routeIp == null || routeConfig?.reachable != true) ->
                            demo1RouteMessage
                        identity.reachable -> after ?: "Status updated"
                        else -> "Receiving node unavailable: ${identity.message}"
                    }
                }
                true
            }
        }
    }

    fun resetForNetworkChange(next: DemoNetworkPath) {
        if (next == networkPath) return
        // Do not carry a verified gateway or demo result across an Android
        // network transition, even if both Wi-Fi networks use the same LAN IP.
        pollGeneration.incrementAndGet()
        networkPath = next
        hotspotIdentity = null
        hotspotGatewayConfig = null
        selectedGatewayConfig = null
        selectedGatewayFailureCount = 0
        configuredServiceIp = expectedGatewayFor(basicTargetIp) ?: automaticGatewayIp
        selectedGatewayName = demoGateways.firstOrNull { it.second == configuredServiceIp }?.first
            ?: initialGatewayName
        verifiedDemo1GatewayIp = ""
        localPhoneState = null
        vpnGatewayState = null
        vpnPhoneState = null
        receiverState = null
        receiverProbe = null
        basicReceiverState = null
        basicReceiverProbe = null
        basicReceiverFailureCount = 0
        nodeStatuses = emptyMap()
        nodeIssues = emptyMap()
        lastNodeCheckAt = 0L
        intendedPhoneState = null
        completedPhoneState = null
        auditApproved = false
        secondsUntilRefresh = 0
        partnerNetworkDebug = "status=network_changed"
        demo1RouteMessage = "Network changed. Discovering the selected endpoint and gateway…"
        if (automaticChecksEnabled) {
            refreshMessage = "Network changed. Status refreshed."
            refreshRequest += 1
            message = "Network changed. Refreshing the demo path…"
        } else {
            message = "Network changed. Automatic checks are paused; use Refresh now."
        }
    }

    // The same refresh request drives manual and automatic checks. A manual
    // refresh cancels the previous poll rather than launching a competing one.
    fun refresh(after: String = "Status updated") {
        resetForNetworkChange(DemoNetworkPath.capture(activity))
        pollGeneration.incrementAndGet()
        refreshMessage = after
        refreshRequest += 1
        secondsUntilRefresh = 0
    }

    val onNetworkChanged by rememberUpdatedState<(DemoNetworkPath) -> Unit> { resetForNetworkChange(it) }
    DisposableEffect(activity, appInForeground) {
        if (!appInForeground) {
            onDispose { }
        } else {
            val manager = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val listening = AtomicBoolean(true)
            fun sample() {
                // Connectivity callbacks run on a system thread. Sample fresh
                // link properties and update Compose state on the UI thread.
                activity.runOnUiThread {
                    if (listening.get()) onNetworkChanged(DemoNetworkPath.capture(activity))
                }
            }
            fun callback() = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = sample()
                override fun onLost(network: Network) = sample()
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = sample()
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = sample()
            }
            val defaultCallback = callback()
            val transportCallback = callback()
            val transportRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            manager.registerDefaultNetworkCallback(defaultCallback)
            manager.registerNetworkCallback(transportRequest, transportCallback)
            sample() // Also detect changes that happened while the app was backgrounded.
            onDispose {
                listening.set(false)
                manager.unregisterNetworkCallback(defaultCallback)
                manager.unregisterNetworkCallback(transportCallback)
            }
        }
    }

    // Follow the available endpoint list, without turning a paused automatic
    // check back on when the network changes underneath it. Explicit endpoint
    // selection below still requests a one-shot refresh while paused.
    LaunchedEffect(basicTarget?.ip) {
        if (basicTarget != null) {
            target = basicTarget
            targetIp = basicTarget.ip
            discoveredName = basicTarget.name
            if (automaticChecksEnabled) refresh("${basicTarget.name} route checked")
        }
    }

    fun setPhoneState(infected: Boolean) {
        if (busy) return
        val currentPath = DemoNetworkPath.capture(activity)
        if (currentPath != pathAtComposition) {
            resetForNetworkChange(currentPath)
            return
        }
        val base = demo1ControlBase() ?: run {
            message = "No TaraSec gateway is currently available for this phone."
            return
        }
        demo1StartedGateways = demo1StartedGateways + base
        val gatewayLabel = activeGatewayLabel()
        intendedPhoneState = infected
        completedPhoneState = null
        automaticChecksEnabled = true
        busy = true
        actionInProgress.set(true)
        val actionGeneration = pollGeneration.incrementAndGet()
        message = if (infected) {
            "Demo 1: marking this phone infected through $gatewayLabel…"
        } else {
            "Demo 1: marking this phone clean through $gatewayLabel…"
        }

        val usingDirectHotspot = directHotspotActive()
        val receiverTarget = basicTarget
        val endpointsAtStart = configuredTargets.distinctBy { it.ip }
        Thread {
            val result = DemoClient.setGatewayInfected(base, infected)

            // The receiver status request is itself the real tagged
            // connection. Its endpoint waits, for at most 1.5 seconds, until
            // tarakernel reports that exact TCP session to taralink.
            val updatedGateway = DemoClient.threatStatusBase(base)
            val updatedGatewayPhone = DemoClient.localThreatStatusBase(base)
            activity.runOnUiThread {
                if (actionGeneration != pollGeneration.get()) return@runOnUiThread
                if (usingDirectHotspot) {
                    localPhoneState = updatedGatewayPhone
                } else {
                    vpnGatewayState = updatedGateway
                    vpnPhoneState = updatedGatewayPhone
                }
            }
            // Poll every endpoint after the phone; publish both endpoint views together.
            val updatedNodes = endpointsAtStart.map { it.ip to DemoClient.threatStatus(it) }
            val updatedReceiver = receiverTarget?.let { selected ->
                updatedNodes.firstOrNull { it.first == selected.ip }?.second
            }
            val updatedReceiverProbe = receiverTarget?.let {
                DemoProbeResult(
                    target = it,
                    reachable = updatedReceiver?.reachable == true,
                    nodeName = it.name,
                    message = updatedReceiver?.message.orEmpty()
                )
            }

            activity.runOnUiThread {
                if (actionGeneration != pollGeneration.get()) {
                    // The request already sent to the old gateway cannot be
                    // undone here. Never publish it as the new path's state.
                    busy = false
                    actionInProgress.set(false)
                    return@runOnUiThread
                }
                lastNodeCheckAt = System.currentTimeMillis()
                nodeStatuses = updatedNodes.filter { it.second.reachable }.toMap()
                nodeIssues = updatedNodes.filterNot { it.second.reachable }
                    .associate { it.first to it.second.message.ifBlank { "Status unavailable" } }
                if (receiverTarget != null) {
                    basicReceiverProbe = updatedReceiverProbe
                    basicReceiverState = updatedReceiver
                    basicReceiverFailureCount = if (updatedReceiver?.reachable == true) 0 else basicReceiverFailureCount + 1
                }
                if (!infected) auditApproved = false
                message = result
                busy = false
                actionInProgress.set(false)
            }
        }.start()
    }

    val demo1StartupBase = demo1ControlBase()
    LaunchedEffect(demo1StartupBase, showDemo1, showDemo2, showDemo3, showDemo4, showLegacyDemo4, showDemo5,
        appInForeground, automaticChecksEnabled, busy) {
        if (showDemo1 && !showDemo2 && !showDemo3 && !showDemo4 && !showLegacyDemo4 && !showDemo5 &&
            appInForeground && automaticChecksEnabled && !busy && demo1StartupBase != null &&
            demo1StartupBase !in demo1StartedGateways) {
            // The existing request explicitly sends demo=1. The gateway clears
            // DEMO rows only; it must leave genuine infection records intact.
            setPhoneState(false)
        }
    }

    LaunchedEffect(
        networkPath,
        selectedServiceBase,
        directHotspotDetected,
        configuredTargets.map { it.ip },
        targetIp,
        basicTarget?.ip,
        automaticChecksEnabled,
        appInForeground,
        busy,
        refreshRequest
    ) {
        secondsUntilRefresh = 0
        if (!appInForeground || busy) return@LaunchedEffect
        val requested = refreshRequest
        val manualRefresh = requested != completedRefreshRequest
        if (!automaticChecksEnabled && !manualRefresh) return@LaunchedEffect

        // Wi-Fi and VPN link callbacks can arrive in a burst. Let the route
        // settle before probing, while cancelled polls cannot publish.
        delay(350)
        var after = refreshMessage.takeIf { manualRefresh }
        do {
            if (pollAll(after)) {
                if (requested == refreshRequest) completedRefreshRequest = requested
                after = null
            }
            if (!automaticChecksEnabled) break
            secondsUntilRefresh = 1
            delay(1000)
            secondsUntilRefresh = 0
        } while (true)
    }

    val phoneState = activePhoneState()
    val gatewayLabel = activeGatewayLabel()
    val gatewayState = if (directHotspotActive()) localPhoneState else vpnGatewayState
    val gatewayReachable = when {
        directHotspotActive() -> hotspotIdentity?.reachable == true ||
            hotspotGatewayConfig?.reachable == true
        else -> verifiedDemo1GatewayIp.isNotBlank() && selectedGatewayConfig?.reachable == true
    }
    val phase = when {
        busy -> "UPDATING"
        phoneState == null -> "CHECKING"
        !phoneState.reachable -> "UNAVAILABLE"
        phoneState.infected && auditApproved -> "REASSESSING"
        phoneState.infected -> "INFECTED"
        auditApproved -> "REHABILITATED"
        else -> "CLEAN"
    }

    LaunchedEffect(
        intendedPhoneState,
        phoneState,
        gatewayReachable,
        basicTarget?.ip,
        basicReceiverState,
        busy
    ) {
        if (busy) return@LaunchedEffect
        val intended = intendedPhoneState ?: return@LaunchedEffect
        val phoneReached = phoneState?.reachable == true && phoneState.infected == intended
        val receiverReached = basicTarget == null ||
            (basicReceiverState?.reachable == true && basicReceiverState?.infected == intended)

        if (phoneReached && gatewayReachable && receiverReached) {
            intendedPhoneState = null
            completedPhoneState = intended
            message = "Requested " + (if (intended) "INFECTED" else "CLEAN") +
                " state confirmed across the active demo path. Monitoring continues."
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("TaraSec Security Demos", style = MaterialTheme.typography.titleLarge)

        if (!directHotspotDetected && !selectedVpnActive()) {
            WireGuardQrHelp()
        }
        Text(
            "The demos can be difficult to interpret while they are running. At any time, use the demo's Copy info/debug report for AI button, paste it into an AI assistant such as ChatGPT, and ask what happened or what to do next.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "The copied information includes a TaraSec background link so an AI session that has never seen TaraSec or this app can understand the demo before interpreting the live result.",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showDemo1 = !showDemo1 }
        ) {
            Text((if (showDemo1) "▼ " else "▶ ") + "Demo 1 · Basic Phone → Gateway → Endpoint")
        }

        if (showDemo1) {
            TaraSectionCard(
                title = "Demo 1 · Basic infection demo",
                subtitle = "See a phone's security status follow it through TaraSec"
            ) {
                if (basicTarget == null && configuredTargets.isNotEmpty()) {
                    Text(
                        "Start here: tap an endpoint button below to begin Demo 1.",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    "The app checks the selected endpoint, finds its gateway and automatically requests a clean demo starting state. Once CLEAN is confirmed, tap Set INFECTED and then Set CLEAN to see the change. Genuine infection findings are not cleared by the demo reset.",
                    style = MaterialTheme.typography.bodyMedium
                )
                TaraSectionCard(
                    title = "What this demonstrates",
                    subtitle = "One security status, shared across the protected path"
                ) {
                    Text(
                        "Choose an endpoint. Its observed source IP identifies the gateway. Mark this phone as infected and the receiving node sees the warning across the protected path.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Mark the phone clean again and the warning is withdrawn across the path. This is a safe status demonstration: it does not install malware, infect the phone, or scan personal files.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                TaraSectionCard(
                    title = if (basicTarget == null) "Choose an endpoint to start" else "Demo endpoint",
                    subtitle = if (basicTarget == null) "Tap an endpoint button below; the app will find its gateway" else "Tap another endpoint to switch destination"
                ) {
                    if (directHotspotDetected) {
                        Text(
                            "Connected directly to a TaraSec hotspot. This hotspot is automatically the demo gateway.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (directHotspotDetected && activeGatewayConfig != null && configuredTargets.isEmpty()) {
                        Text(
                            "This TaraSec hotspot has no demo endpoints configured.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                activity.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://tarasec.org/app/demo.html#configure-endpoints")
                                    )
                                )
                            }
                        ) {
                            Text("How to configure demo endpoints")
                        }
                    }
                    if (configuredTargets.isNotEmpty()) {
                        if (basicTarget == null) {
                            Text(
                                "Tap an endpoint below",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        configuredTargets.forEach { endpoint ->
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy,
                                onClick = {
                                    pollGeneration.incrementAndGet()
                                    basicTargetIp = endpoint.ip
                                    Demo1Preferences.select(activity, endpoint.ip)
                                    verifiedDemo1GatewayIp = ""
                                    intendedPhoneState = null
                                    completedPhoneState = null
                                    demo1RouteMessage = "Checking ${endpoint.name} for its observed gateway IP…"
                                    target = endpoint
                                    targetIp = endpoint.ip
                                    discoveredName = endpoint.name
                                    basicReceiverProbe = null
                                    basicReceiverState = null
                                    if (!automaticChecksEnabled) refresh("${endpoint.name} route checked")
                                }
                            ) {
                                val status = if (endpoint.ip == basicTarget?.ip) basicReceiverState else nodeStatuses[endpoint.ip]
                                val dot = when {
                                    nodeIssues.containsKey(endpoint.ip) -> "🟡"
                                    endpointInfected(status) == true -> "🔴"
                                    status?.reachable == true -> "🟢"
                                    else -> "🟡"
                                }
                                Text("$dot " + (if (endpoint.ip == basicTarget?.ip) "✓ " else "") +
                                    "${endpoint.name} · ${endpoint.ip}")
                            }
                            if (!directHotspotDetected && customEndpointIp == endpoint.ip) {
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        pollGeneration.incrementAndGet()
                                        val removingSelected = basicTarget?.ip == endpoint.ip
                                        Demo1Preferences.remove(activity, endpoint.ip)
                                        removedEndpointIps = Demo1Preferences.removedIps(activity)
                                        if (customEndpointIp == endpoint.ip) customEndpointIp = ""
                                        if (endpointIpDraft.trim() == endpoint.ip) endpointIpDraft = ""
                                        nodeStatuses = nodeStatuses - endpoint.ip
                                        nodeIssues = nodeIssues - endpoint.ip
                                        if (removingSelected) {
                                            basicTargetIp = ""
                                            verifiedDemo1GatewayIp = ""
                                            basicReceiverProbe = null
                                            basicReceiverState = null
                                            basicReceiverFailureCount = 0
                                            intendedPhoneState = null
                                            completedPhoneState = null
                                            demo1RouteMessage = "Discovering the next endpoint and its gateway…"
                                            if (!automaticChecksEnabled) refresh("Endpoint selection updated")
                                        }
                                        secondsUntilRefresh = 0
                                        message = "Removed ${endpoint.name} from Demo 1. Saved server connections are unchanged."
                                    }
                                ) { Text("Remove ${endpoint.name} from Demo 1") }
                            }
                        }
                        Text("Green = clean · Red = infected · Yellow = checking or status issue",
                            style = MaterialTheme.typography.bodySmall)
                        val sharedGateway = basicTarget?.let { selected ->
                            nodeStatuses[selected.ip]?.publicIp?.takeIf { validIpv4(it) }
                        }
                        val sameGatewayNodes = configuredTargets.filter { endpoint ->
                            sharedGateway != null && nodeStatuses[endpoint.ip]?.publicIp == sharedGateway
                        }
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { gatewayExplanationExpanded = !gatewayExplanationExpanded }
                        ) {
                            Text((if (gatewayExplanationExpanded) "▼ " else "▶ ") +
                                "Why nodes on the same gateway share status")
                        }
                        if (gatewayExplanationExpanded) {
                            Text(
                                if (sharedGateway == null) "Select a node and refresh to identify its gateway. Nodes with unavailable status cannot yet be grouped." else
                                    "Nodes reporting gateway $sharedGateway: " +
                                        sameGatewayNodes.joinToString { it.name } +
                                        ". The gateway simulates an ISP and is authoritative for this phone’s infection status. Changing the status through one end node changes what every node connected through that gateway sees. Nodes on other gateways can show a different status.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (directHotspotDetected && configuredTargets.size == 1) {
                            Text(
                                "This gateway handles one demo endpoint, so it was selected automatically.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (!directHotspotDetected) {
                        Text(
                            "You can also run the demo against your own TaraSec server or hotspot by entering its endpoint IP.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = endpointIpDraft,
                            onValueChange = {
                                endpointIpDraft = it.filter { c -> c.isDigit() || c == '.' }
                            },
                            label = { Text("Endpoint IP") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            enabled = !busy && validIpv4(endpointIpDraft),
                            onClick = {
                                val requestedIp = endpointIpDraft.trim()
                                // Select first, then discover capabilities. Older TaraSec nodes
                                // may not expose the demo APIs yet; keep them visible with
                                // their actual probe results instead of rejecting selection.
                                pollGeneration.incrementAndGet()
                                customEndpointIp = requestedIp
                                basicTargetIp = requestedIp
                                Demo1Preferences.select(activity, requestedIp, custom = true)
                                removedEndpointIps = Demo1Preferences.removedIps(activity)
                                verifiedDemo1GatewayIp = ""
                                intendedPhoneState = null
                                completedPhoneState = null
                                basicReceiverProbe = null
                                basicReceiverState = null
                                basicReceiverFailureCount = 0
                                target = DemoTarget("Custom endpoint", requestedIp)
                                targetIp = requestedIp
                                discoveredName = target.name
                                secondsUntilRefresh = 0
                                demo1RouteMessage = "Discovering endpoint $requestedIp and its gateway…"
                                message = "Checking endpoint $requestedIp for TaraSec demo APIs…"
                                if (!automaticChecksEnabled) refresh("Endpoint route checked")
                            }
                        ) {
                            Text("Use this endpoint")
                        }
                    }
                    TaraStatusRow("Available endpoints", configuredTargets.size.toString())
                    TaraStatusRow(
                        "Selected gateway",
                        if (directHotspotDetected) activeGatewayLabel() else
                            if (verifiedDemo1GatewayIp.isNotBlank()) "$selectedGatewayName · $verifiedDemo1GatewayIp" else "Waiting for endpoint"
                    )
                    TaraStatusRow(
                        "Active demo path",
                        when {
                            directHotspotActive() -> "Direct TaraSec hotspot"
                            verifiedDemo1GatewayIp.isNotBlank() -> "$selectedGatewayName · connected through VPN"
                            else -> demo1RouteMessage
                        }
                    )
                    if (
                        !directHotspotDetected && basicTarget != null &&
                        selectedGatewayConfig != null &&
                        selectedGatewayConfig?.reachable != true
                    ) {
                        Text(
                            "The endpoint's gateway cannot be reached. Connect the TaraSec VPN or a TaraSec hotspot, then refresh.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (directHotspotDetected && activeGatewayConfig == null) {
                        val detail = selectedGatewayConfig?.message
                            ?.takeIf { it.isNotBlank() }
                            ?: hotspotGatewayConfig?.message?.takeIf { it.isNotBlank() }
                            ?: "No TaraSec gateway configuration endpoint responded."
                        Text("Gateway detection: $detail", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Text("Live status", style = MaterialTheme.typography.titleMedium)
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = {
                        secondsUntilRefresh = 0
                        refresh("Status refreshed")
                    }
                ) {
                    Text("Refresh now")
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = {
                        automaticChecksEnabled = !automaticChecksEnabled
                        if (!automaticChecksEnabled) {
                            pollGeneration.incrementAndGet()
                            completedRefreshRequest = refreshRequest
                        }
                        intendedPhoneState = null
                        secondsUntilRefresh = 0
                        message = if (automaticChecksEnabled) {
                            "Automatic checks resumed."
                        } else {
                            "Automatic checks paused. Use Refresh now for a single check."
                        }
                    }
                ) {
                    Text(
                        if (automaticChecksEnabled) {
                            "Pause automatic checks"
                        } else {
                            "Resume automatic checks"
                        }
                    )
                }
                Text(
                    when {
                        !appInForeground ->
                            "Automatic checks paused while the app is in the background"
                        !automaticChecksEnabled -> "Automatic checks paused"
                        secondsUntilRefresh > 0 ->
                            "Next automatic check in $secondsUntilRefresh second" +
                                if (secondsUntilRefresh == 1) "" else "s"
                        else -> "Checking now…"
                    },
                    style = MaterialTheme.typography.bodySmall
                )

                TaraStatusRow(
                    "Phone / unit",
                    when {
                        phoneState == null -> "Checking…"
                        !phoneState.reachable -> "🟡 Status unavailable: ${phoneState.message}"
                        phoneState.infected -> "🔴 INFECTED"
                        else -> "🟢 CLEAN"
                    }
                )
                TaraStatusRow(
                    "Gateway",
                    when {
                        !gatewayReachable -> "$gatewayLabel · unavailable/checking"
                        phoneState?.reachable != true -> "🟡 $gatewayLabel · reachable; phone status unavailable"
                        phoneState.infected -> "🔴 $gatewayLabel · phone marked infected"
                        else -> "🟢 $gatewayLabel · phone clean"
                    }
                )
                if (
                    !directHotspotActive() &&
                    selectedGatewayFailureCount > 0 &&
                    selectedGatewayConfig?.reachable == true
                ) {
                    Text(
                        "The latest gateway check did not complete; showing the last confirmed state.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (basicTarget == null) {
                    TaraStatusRow("Receiver", if (directHotspotActive()) "No demo receivers configured" else "Select an endpoint")
                    Text(
                        if (directHotspotActive()) "This TaraSec hotspot is valid, but its gateway has not configured any nodes for Demo 1." else "To start Demo 1, tap an endpoint button above, or enter an endpoint IP and tap Use this endpoint.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    TaraStatusRow(
                        "${basicTarget.name} node",
                        when {
                            basicReceiverProbe == null -> "${basicTarget.ip} · checking"
                            basicReceiverProbe?.reachable == false ->
                                "${basicTarget.ip} · configured but unavailable: ${basicReceiverProbe?.message.orEmpty()}"
                            basicReceiverState?.reachable == false ->
                                "${basicTarget.ip} · status unavailable: ${basicReceiverState?.message.orEmpty()}"
                            basicReceiverState?.reachable == true && basicReceiverState?.infected == true -> "🔴 ${basicTarget.ip} · INFECTED"
                            basicReceiverState?.reachable == true -> "🟢 ${basicTarget.ip} · CLEAN"
                            else -> "${basicTarget.ip} · checking"
                        }
                    )
                    if (
                        basicReceiverFailureCount > 0 &&
                        basicReceiverProbe?.reachable == true &&
                        basicReceiverState?.reachable == true
                    ) {
                        Text(
                            "The latest ${basicTarget.name} check did not complete; showing the last confirmed status.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "📱 Phone  →  🛡 $gatewayLabel  →  🖥 ${basicTarget.name}",
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (completedPhoneState != false) {
                        Button(
                            modifier = Modifier.weight(1f),
                            enabled = demo1ControlBase() != null && !busy,
                            onClick = { setPhoneState(false) }
                        ) {
                            Text("Set CLEAN")
                        }
                    }
                    if (completedPhoneState != true) {
                        Button(
                            modifier = Modifier.weight(1f),
                            enabled = demo1ControlBase() != null && !busy,
                            onClick = { setPhoneState(true) }
                        ) {
                            Text("Set INFECTED")
                        }
                    }
                }

                if (completedPhoneState != null) {
                    TaraSectionCard(
                        title = "Why this matters",
                        subtitle = "The receiver acted on shared security evidence"
                    ) {
                        Text(
                            if (completedPhoneState == true) {
                                "A receiving network learned that this unit was marked infected without inspecting the phone itself. In a real deployment, that warning lets receivers reject or limit suspicious traffic earlier, reducing the value of compromised devices to attackers."
                            } else {
                                "The clean update reached the same path, showing that TaraSec warnings can be withdrawn when the evidence changes. This avoids turning a temporary security decision into permanent collateral blocking."
                            }
                        )
                    }
                }

                TaraStatusRow("Gateway control", demo1ControlBase() ?: "Waiting for endpoint route verification")
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val report = buildString {
                            fun status(label: String, value: DemoThreatStatus?) {
                                appendLine("[$label]")
                                appendLine("endpoint=" + (value?.endpoint ?: "not checked"))
                                appendLine("checked_at=" + (value?.polledAt ?: "never"))
                                appendLine("reachable=" + (value?.reachable?.toString() ?: "unknown"))
                                appendLine("http_code=" + (value?.httpCode ?: 0))
                                appendLine("infected=" + (value?.infected?.toString() ?: "unknown"))
                                appendLine("severity=" + (value?.severity?.toString() ?: "unknown"))
                                appendLine("source=" + (value?.source ?: "unknown"))
                                appendLine("observed_ip=" + (value?.publicIp?.ifBlank { "unknown" } ?: "unknown"))
                                appendLine("observed_port=" + (value?.publicPort ?: 0))
                                appendLine("error=" + (value?.message?.ifBlank { "none" } ?: "not checked"))
                                appendLine()
                            }

                            appendLine("TaraSec Demo 1 debug report")
                            appendLine("ai_background=https://tarasec.org/ai/demo-guide/")
                            appendLine("For an AI session unfamiliar with TaraSec: read the ai_background page before interpreting this report.")
                            appendLine("generated_at_epoch_ms=" + System.currentTimeMillis())
                            appendLine("app_version=" + BuildConfig.VERSION_NAME)
                            appendLine("android=" + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT)
                            appendLine("secrets=omitted (no credentials or tokens included)")
                            appendLine()
                            appendLine("[partner_network_status]")
                            appendLine(partnerNetworkDebug)
                            appendLine()
                            appendLine("[demo_path]")
                            appendLine("mode=" + if (directHotspotActive()) "hotspot" else "vpn")
                            appendLine("derived_gateway=" + (if (verifiedDemo1GatewayIp.isNotBlank()) selectedGatewayName else "unverified"))
                            appendLine("gateway_address=" + configuredServiceIp)
                            appendLine("verified_gateway_address=" + verifiedDemo1GatewayIp.ifBlank { "unverified" })
                            appendLine("gateway_control=" + (demo1ControlBase() ?: "unavailable"))
                            appendLine("gateway_reachable=" + gatewayReachable)
                            appendLine("gateway_configuration=" + (activeGatewayConfig?.message?.ifBlank { "ok" } ?: selectedGatewayConfig?.message?.ifBlank { "unavailable" } ?: "not checked"))
                            appendLine("gateway_check_failures=" + selectedGatewayFailureCount)
                            appendLine("receiver=" + (basicTarget?.name ?: "none"))
                            appendLine("receiver_address=" + (basicTarget?.ip ?: "none"))
                            appendLine("entered_endpoint_ip=" + endpointIpDraft.ifBlank { "none" })
                            appendLine("receiver_identity=" + (basicReceiverProbe?.message ?: "not checked"))
                            appendLine("receiver_probe=" + (basicReceiverProbe?.message ?: "not checked"))
                            appendLine("receiver_check_failures=" + basicReceiverFailureCount)
                            appendLine("route_message=" + demo1RouteMessage)
                            appendLine()
                            appendLine("[gateway_sharing]")
                            appendLine("basis=Each node's last appInfection.php reply for this phone; observed client IP identifies the gateway.")
                            val selectedObservedGateway = basicTarget?.let { nodeStatuses[it.ip]?.publicIp }
                                ?.takeIf { validIpv4(it) }
                            appendLine("selected_node_gateway=" + (selectedObservedGateway ?: "unknown"))
                            appendLine("node_checks_started_at_epoch_ms=" + lastNodeCheckAt)
                            configuredTargets.distinctBy { it.ip }.forEachIndexed { index, endpoint ->
                                val nodeStatus = nodeStatuses[endpoint.ip]
                                val issue = nodeIssues[endpoint.ip]
                                appendLine("node_${index + 1}=" + endpoint.name + " · " + endpoint.ip +
                                    "; state=" + when {
                                        issue != null -> "ISSUE"
                                        endpointInfected(nodeStatus) == true -> "INFECTED"
                                        nodeStatus?.reachable == true -> "CLEAN"
                                        else -> "UNKNOWN"
                                    } +
                                    "; state_source=node_reply" +
                                    "; observed_gateway=" + (nodeStatus?.publicIp?.takeIf { validIpv4(it) } ?: "unknown") +
                                    "; checked_at=" + (nodeStatus?.polledAt ?: "unknown") +
                                    "; issue=" + (issue ?: "none"))
                            }
                            val sharingNodes = configuredTargets.filter {
                                selectedObservedGateway != null &&
                                    nodeStatuses[it.ip]?.publicIp == selectedObservedGateway
                            }
                            appendLine("nodes_sharing_selected_gateway=" +
                                if (selectedObservedGateway == null) "unknown" else
                                    sharingNodes.joinToString { it.name + " (" + it.ip + ")" })
                            appendLine("significance=The gateway simulates the ISP and is authoritative for this phone's infection status. Changing that status through one endpoint changes what all nodes reached through the same gateway see. A different gateway can show a different status.")
                            appendLine("interpretation=Group only nodes with a matching observed gateway IP. An unknown or failed check does not prove a node shares the gateway; report inconsistent node replies or stale checks as issues.")
                            appendLine()
                            appendLine("[progress]")
                            appendLine("phase=" + phase)
                            appendLine("requested_state=" + (intendedPhoneState?.let { if (it) "INFECTED" else "CLEAN" } ?: "none"))
                            appendLine("confirmed_state=" + (completedPhoneState?.let { if (it) "INFECTED" else "CLEAN" } ?: "none"))
                            appendLine("automatic_checks=" + if (automaticChecksEnabled) "enabled" else "paused")
                            appendLine("app_in_foreground=" + appInForeground)
                            appendLine("action_in_progress=" + busy)
                            appendLine("client_message=" + message)
                            appendLine()
                            status("phone", phoneState)
                            status("gateway", gatewayState)
                            status("receiver", basicReceiverState)
                        }
                        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("TaraSec Demo 1 debug report", report))
                        message = "Demo 1 debug report copied."
                    }
                ) { Text("Copy debug report for AI") }
                Text(
                    "Paste the report into an AI assistant such as ChatGPT. It includes the latest checks and omits credentials and tokens.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Gatekeeper/internalInfections can be open at the same time to show the gateway database state changing independently of the app.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showDemo2 = !showDemo2 }
        ) {
            Text((if (showDemo2) "▼ " else "▶ ") + "Demo 2 · SSH self-healing")
        }

        if (showDemo2) {
            demoSessionState.SaveableStateProvider("demo2") {
                TaraSectionCard(
                    title = "Demo 2 · SSH attribution and self-correction",
                    subtitle = "DB-authoritative, session-bound demonstration"
                ) {
                    DemoSshPanel(
                        // Demo 2 intentionally reaches dbserver1 directly. The
                        // server reports the source address it observes; that
                        // address, once recognized as a TaraSec gateway, is used
                        // for display, eligibility gating and demo cleanup.
                        baseUrl = "http://100.68.126.0",
                        managerAuthenticated = managerAuthenticated,
                        subscriberSignedIn = SubscriberAccountClient.storedToken(activity) != null,
                        onSignIn = onRemediationSignIn
                    )
                }
            }
    
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showDemo3 = !showDemo3 }
        ) {
            Text(
                (if (showDemo3) "▼ " else "▶ ") +
                    "Demo 3 · Request for Assistance"
            )
        }

        if (showDemo3) {
            TaraSectionCard(
                title = "Demo 3 · Community containment",
                subtitle = "Real Assistance Request with automatic recovery"
            ) {
                DemoAssistancePanel(
                    baseUrl = "http://100.68.126.0",
                    initialGatewayControlBase = demo3ControlBase()
                )
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showDemo4 = !showDemo4 }
        ) {
            Text(
                (if (showDemo4) "▼ " else "▶ ") +
                    "Demo 4 · Bulk and assessed routing"
            )
        }

        if (showDemo4) {
            TaraSectionCard(
                title = "Demo 4 · Bulk and assessed routing",
                subtitle = "Uses approved profiles from Server management → Routing"
            ) {
                Text("Prepare and approve each managed server under Server management → Routing. Candidates are derived from that server's existing TaraSec traffic table; the standard gateway is only the control point.")
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showLegacyDemo4 = !showLegacyDemo4 }
        ) {
            Text((if (showLegacyDemo4) "▼ " else "▶ ") +
                "Legacy Demo 4 · selective tagged NetBird route")
        }

        if (showLegacyDemo4) {
            TaraSectionCard(
                title = "Legacy Demo 4 · Tagged route to VPS partner",
                subtitle = "Preserved selective NetBird routing demonstration"
            ) {
                DemoRoutingPanel(baseUrl = "http://100.68.126.0", gatewayControlBase = activeControlBase())
            }
        }

        val partnerPath = networkPath
        val partnerGatewayBase = demo1ControlBase()
        key(partnerPath, partnerGatewayBase) {
            PartnerNetworkStatus(baseUrl = "http://100.68.126.0", gatewayControlBase = partnerGatewayBase,
                onStatus = { if (partnerPath == networkPath) partnerNetworkDebug = it })
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { showDemo5 = !showDemo5 }) {
            Text((if (showDemo5) "▼ " else "▶ ") + "Demo 5 · Partner loses tagging")
        }
        if (showDemo5) {
            demoSessionState.SaveableStateProvider("demo5") {
                TaraSectionCard(title = "Demo 5 · Partner containment", subtitle = "Receiver reports, DB distribution and verified enforcement") {
                    DemoPartnerPanel(baseUrl = "http://100.68.126.0")
                }
            }
        }

        if (showDebugInfo) {
            localPhoneState?.let { Text("Local status: ${it.rawJson}", style = MaterialTheme.typography.bodySmall) }
            vpnPhoneState?.let { Text("VPN phone status: ${it.rawJson}", style = MaterialTheme.typography.bodySmall) }
            basicReceiverState?.let { Text("Demo 1 Tomato status: ${it.rawJson}", style = MaterialTheme.typography.bodySmall) }
            receiverState?.let { Text("Demo 2 receiver status: ${it.rawJson}", style = MaterialTheme.typography.bodySmall) }
        }

        Button(enabled = !busy, onClick = { refresh() }, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Working…" else "Refresh status")
        }
        Text(message, style = MaterialTheme.typography.bodySmall)
    }
}
