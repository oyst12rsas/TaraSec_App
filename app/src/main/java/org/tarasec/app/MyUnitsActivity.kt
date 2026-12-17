package org.tarasec.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MyUnitsActivity : ComponentActivity() {
    private var identityCode by mutableStateOf<String?>(null)
    private var resumeVersion by mutableStateOf(0)
    override fun onResume() { super.onResume(); resumeVersion++ }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        identityCode = intent.getStringExtra(UNIT_IDENTITY_CODE_EXTRA)
        intent.removeExtra(UNIT_IDENTITY_CODE_EXTRA)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { MyUnitsScreen(resumeVersion) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        identityCode = intent.getStringExtra(UNIT_IDENTITY_CODE_EXTRA)
        intent.removeExtra(UNIT_IDENTITY_CODE_EXTRA)
    }

    private fun openManagement(base: String) =
        startActivity(Intent(this,MainActivity::class.java)
            .putExtra(CONSOLE_DESTINATION_EXTRA,
                (if(InstallationStore.load(this).any { it.managementBaseUrl.equals(base,ignoreCase=true) }) TaraMenuDestination.STATUS_UNITS
                else TaraMenuDestination.SETUP_HOTSPOTS).name)
            .putExtra(MANAGEMENT_ADDRESS_EXTRA,base))

    private fun openServer(server: ManagedServer) =
        startActivity(Intent(this,ManagedServerActivity::class.java).putExtra(MANAGED_SERVER_URL_EXTRA,server.url))

    @Composable
    private fun MyUnitsScreen(version: Int) {
        val installations = remember(version) { InstallationStore.load(this) }
        val waiting = remember(version) { InstallationStore.pendingAddresses(this) }
        var servers by remember(version) { mutableStateOf(ManagedServers.load(this)) }
        val provider = remember(version) { ServiceDiscovery.selected(this) }
        val accountId = remember(version) { MyUnitsClient.accountId(this) }
        val signedIn = remember(version) { SubscriberAccountClient.storedToken(this) != null }
        var units by remember(accountId, provider) { mutableStateOf(accountId?.let { MyUnitsClient.load(this,it) } ?: emptyList()) }
        var gateway by rememberSaveable { mutableStateOf("") }
        var gatewayExample by remember { mutableStateOf("") }
        var gatewayDiscoveryMessage by remember { mutableStateOf("Checking your IP with the DB server…") }
        var showAdd by rememberSaveable { mutableStateOf(false) }
        var pendingLinks by remember(version) { mutableStateOf(PendingLinkStore.load(this)) }
        fun forgetPending(address: String) {
            PendingLinkStore.remove(this, address); pendingLinks = PendingLinkStore.load(this)
        }
        // Live status of each entered address: checked when My units opens and on Check again.
        var pendingStatus by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
        var pendingCheck by remember { mutableStateOf(0) }
        var pairing by remember { mutableStateOf("") }
        var manual by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var accountBusy by remember { mutableStateOf(false) }
        var statuses by remember(accountId, provider) { mutableStateOf<Map<String,JSONObject>>(emptyMap()) }
        var errors by remember(accountId, provider) { mutableStateOf<Map<String,String>>(emptyMap()) }
        var revoke by remember { mutableStateOf<LinkedUnit?>(null) }
        var rename by remember { mutableStateOf<LinkedUnit?>(null) }
        var newName by remember { mutableStateOf("") }

        // A linked node with a management mapping already has its own card.
        val standaloneInstallations = installations.filterNot { installation ->
            units.any { unit ->
                SecureCredentialStore.get(this, provider.key("manager-installation:$accountId:${unit.key}")) == installation.id
            }
        }

        LaunchedEffect(identityCode) {
            if (!identityCode.isNullOrBlank()) { showAdd=true }
        }

        LaunchedEffect(version, signedIn) {
            gatewayExample = ""
            gatewayDiscoveryMessage = "Checking your IP with the DB server…"
            val observed = withContext(Dispatchers.IO) {
                DemoSshClient.observedGateway(HotspotDirectoryClient.DEFAULT_BASE_URL)
            }
            if (observed.recognized && android.util.Patterns.IP_ADDRESS.matcher(observed.address).matches()) {
                gatewayExample = observed.address
                gatewayDiscoveryMessage = "DB server sees your connection through ${observed.address}"
            } else {
                gatewayDiscoveryMessage = if (observed.address.isNotBlank()) {
                    "DB server sees ${observed.address}, but it is not a known TaraSec server. Enter the address of the server you want to add."
                } else {
                    "Could not check your IP with the DB server. Enter the address of the server you want to add."
                }
            }
        }

        fun runTask(work: () -> Unit) {
            if (busy || accountBusy) return
            busy = true; message = "Working…"
            Thread {
                try { work(); runOnUiThread { message = "Updated"; busy = false } }
                catch (e: Exception) { runOnUiThread { message = e.message ?: "Request failed. Status is unknown."; busy = false } }
            }.start()
        }
        fun refresh(unit: LinkedUnit) {
            statuses = statuses - unit.key; errors = errors - unit.key
            runTask {
                try { val s = MyUnitsClient.status(this,unit); runOnUiThread { statuses = statuses + (unit.key to s) } }
                catch (e: Exception) { runOnUiThread { errors = errors + (unit.key to (e.message ?: "Status unknown")) } }
            }
        }

        val addPanel: @Composable () -> Unit = {
                            UnitAccountPanel(
                                context=this@MyUnitsActivity,
                                version=version,
                                gateway=gateway,
                                gatewayExample=gatewayExample,
                                gatewayHint=gatewayDiscoveryMessage,
                                onGatewayChanged={gateway=it},
                                identityCode=identityCode,
                                identityCodeConsumed={identityCode=null},
                                onAccountChanged={resumeVersion++},
                                externalBusy=busy,
                                onWorkingChanged={accountBusy=it},
                                onAddLinkedNodes={
                                    val currentAccount=MyUnitsClient.accountId(this@MyUnitsActivity)
                                    val input=gateway
                                    if(currentAccount!=null) runTask {
                                        val result=MyUnitsClient.sync(this@MyUnitsActivity,currentAccount,input)
                                        runOnUiThread { units=result; statuses=emptyMap(); errors=emptyMap(); showAdd=false; forgetPending(input) }
                                    }
                                },
                                onServerAdded={ added ->
                                    forgetPending(gateway)
                                    servers=ManagedServers.load(this@MyUnitsActivity); gateway=""; showAdd=false; message="Connected to ${added.name}."
                                    openServer(added)
                                },
                                onTaraSecServer={ base -> forgetPending(gateway); gateway=""; showAdd=false; message=""; openManagement(base) },
                                onPendingChanged={ pendingLinks=PendingLinkStore.load(this@MyUnitsActivity) }
                            )
                            if(signedIn && accountId!=null) {
                                TextButton(enabled=!busy && !accountBusy,onClick={manual=!manual}) { Text(if(manual) "Hide advanced" else "Advanced") }
                                if(manual) {
                                    Text("Manual pairing: paste the pairing JSON from the node. It contains a secret; do not share it in debug reports.")
                                    OutlinedTextField(value=pairing,onValueChange={pairing=it},label={Text("Pairing JSON")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                                    Button(enabled=!busy && !accountBusy && pairing.isNotBlank() && gateway.isNotBlank(),onClick={
                                        val input=pairing; val base=gateway
                                        runTask {
                                            val result=MyUnitsClient.importPairing(this@MyUnitsActivity,accountId,input,base)
                                            runOnUiThread { units=result;pairing="";manual=false;showAdd=false }
                                        }
                                    }) { Text("Add paired node") }
                                }
                            }
                        TextButton(enabled=!busy && !accountBusy,onClick={showAdd=false;manual=false}) { Text("Cancel") }
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text("My units",style=MaterialTheme.typography.headlineMedium)
                TextButton(onClick={ finish() }) { Text("Back") }
            }
            Text("Your nodes and installations, with the access granted to your account.")
            Button(enabled=!busy && !accountBusy,onClick={showAdd=true}) { Text("Add a unit or server") }
            // One fixed place for the linking steps, titled with the node they are for, so they
            // are never mistaken for another node's. The node's own card is hidden while open.
            if(showAdd) {
                val linking = pendingLinks.firstOrNull { PendingLinkRules.key(it.address)==PendingLinkRules.key(gateway) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(linking!=null) {
                            Text("Linking ${linking.name.ifBlank { linking.address }}",style=MaterialTheme.typography.titleMedium)
                            Text("Status: " + (pendingStatus[linking.address] ?: "Not checked yet"))
                            if(linking.lastStep.isNotBlank()) Text("Last step: ${linking.lastStep}",style=MaterialTheme.typography.bodySmall)
                        }
                        addPanel()
                    }
                }
            }
            if(waiting.isNotEmpty()) Text("Waiting for approval",style=MaterialTheme.typography.titleMedium)
            waiting.forEach { base ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(base,style=MaterialTheme.typography.titleMedium)
                        Button(enabled=!busy && !accountBusy,onClick={openManagement(base)}) { Text("Check approval") }
                    }
                }
            }
            // Entered addresses stay here until removed or linked, even if linking could not finish yet.
            val notLinked = PendingLinkRules.visible(pendingLinks,
                units.map { it.gateway } + installations.map { it.managementBaseUrl } + servers.map { it.url } + waiting) { address ->
                try { MyUnitsClient.gatewayOrigin(address) } catch (_: Exception) { null }
            }
            LaunchedEffect(notLinked.map { it.address + "\n" + it.lastStep }, accountId, version, pendingCheck) {
                notLinked.forEach { pending ->
                    pendingStatus = pendingStatus + (pending.address to "Checking…")
                    val check = withContext(Dispatchers.IO) {
                        try { MyUnitsClient.checkPending(this@MyUnitsActivity, accountId, pending.address) }
                        catch (e: Exception) { PendingCheck("", e.message ?: "The node did not answer. Status is unknown.") }
                    }
                    if (check.name.isNotBlank() && check.name != pending.name) {
                        PendingLinkStore.add(this@MyUnitsActivity, pending.address, check.name)
                        pendingLinks = PendingLinkStore.load(this@MyUnitsActivity)
                    }
                    pendingStatus = pendingStatus + (pending.address to check.status)
                    // An approval given elsewhere completes the link without another tap.
                    if (check.approved && accountId != null) {
                        val linked = withContext(Dispatchers.IO) {
                            try { Result.success(MyUnitsClient.sync(this@MyUnitsActivity, accountId, pending.address)) }
                            catch (e: Exception) { Result.failure(e) }
                        }
                        linked.onSuccess {
                            units = it; forgetPending(pending.address); message = "Linked ${check.name.ifBlank { pending.address }}."
                            if (PendingLinkRules.key(gateway)==PendingLinkRules.key(pending.address)) { showAdd=false; gateway="" }
                        }
                        linked.onFailure { e ->
                            PendingLinkStore.note(this@MyUnitsActivity, pending.address, e.message ?: "Finishing the link failed.")
                            pendingLinks = PendingLinkStore.load(this@MyUnitsActivity)
                            pendingStatus = pendingStatus + (pending.address to "Approved, but finishing the link failed.")
                        }
                    }
                }
                // While a created request waits for approval, keep checking: the link finishes
                // on its own as soon as it is approved, wherever the approval was given.
                val stored = PendingLinkStore.load(this@MyUnitsActivity)
                val awaiting = stored.any { p -> p.lastStep.startsWith("Request created") &&
                    notLinked.any { PendingLinkRules.key(it.address)==PendingLinkRules.key(p.address) } }
                if (awaiting) { kotlinx.coroutines.delay(15_000); pendingCheck++ }
            }
            val notLinkedCards = notLinked.filterNot { showAdd && PendingLinkRules.key(it.address)==PendingLinkRules.key(gateway) }
            if(notLinkedCards.isNotEmpty()) Text("Not linked yet",style=MaterialTheme.typography.titleMedium)
            notLinkedCards.forEach { pending ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(pending.name.ifBlank { pending.address },style=MaterialTheme.typography.titleMedium)
                        if(pending.name.isNotBlank()) Text(pending.address,style=MaterialTheme.typography.bodySmall)
                        Text("Status: " + (pendingStatus[pending.address] ?: "Not checked yet"))
                        if(pending.lastStep.isNotBlank()) Text("Last step: ${pending.lastStep}",style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(enabled=!busy && !accountBusy,onClick={ gateway=pending.address; showAdd=true }) { Text("Continue linking") }
                            OutlinedButton(enabled=!busy && !accountBusy,onClick={ forgetPending(pending.address) }) { Text("Remove") }
                        }
                        TextButton(enabled=!busy && !accountBusy,onClick={ pendingCheck++ }) { Text("Check again") }
                    }
                }
            }
            if(servers.isNotEmpty()) Text("Servers",style=MaterialTheme.typography.titleMedium)
            servers.forEach { server ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(server.name,style=MaterialTheme.typography.titleMedium)
                        Text(server.url,style=MaterialTheme.typography.bodySmall)
                        Button(enabled=!busy && !accountBusy,onClick={openServer(server)}) { Text("Manage") }
                    }
                }
            }
            if(standaloneInstallations.isNotEmpty()) Text("Managed installations",style=MaterialTheme.typography.titleMedium)
            standaloneInstallations.forEach { installation ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(installation.name,style=MaterialTheme.typography.titleMedium)
                        Text(installation.managementBaseUrl,style=MaterialTheme.typography.bodySmall)
                        Text("Manager permission is checked when you open the installation.",style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(enabled=!busy && !accountBusy,onClick={
                                InstallationStore.setSelected(this@MyUnitsActivity,installation.id)
                                startActivity(Intent(this@MyUnitsActivity,MainActivity::class.java)
                                    .putExtra(CONSOLE_DESTINATION_EXTRA,TaraMenuDestination.STATUS_UNITS.name))
                            }) { Text("Manage") }
                        }
                    }
                }
            }
            Text(message)
            if(units.isNotEmpty()) Text("Linked nodes",style=MaterialTheme.typography.titleMedium)
            if(units.isEmpty() && installations.isEmpty() && servers.isEmpty() && waiting.isEmpty() && !showAdd) Text("No units added yet. Tap Add a unit or server to get started.")
            units.forEach { unit ->
                val managed = SecureCredentialStore.get(this@MyUnitsActivity,
                    provider.key("manager-installation:$accountId:${unit.key}"))
                val pending = SecureCredentialStore.get(this@MyUnitsActivity,"pending-manager-registration:${unit.key}")
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(unit.name,style=MaterialTheme.typography.titleMedium)
                    Text(if(unit.scope in listOf("gateway_read_only","gateway_hosted_read_only")) "${unit.gateway} · Linked phone app" else "${unit.gateway} · Unit ${unit.unitId}",style=MaterialTheme.typography.bodySmall)
                    val status=statuses[unit.key]; val threat=status?.optJSONObject("threat")
                    if(unit.scope in listOf("gateway_read_only","gateway_hosted_read_only")) {
                        Text(errors[unit.key] ?: if(status!=null) "Server reachable · Checked: ${status.optString("server_time")}" else "Status not checked")
                        Text(if (managed != null) "Management access saved; permission is checked when opened."
                            else "Read-only access. Management requires separate approval.",style=MaterialTheme.typography.bodySmall)
                    } else if(threat==null) Text(errors[unit.key] ?: "Status not checked") else {
                        Text(when { threat.optBoolean("confirmedLocalInfection") -> "Gateway reports a confirmed local infection"; threat.optBoolean("warning") -> "Threat warning — investigate"; else -> "No current warning reported" })
                        Text("Severity: ${threat.optInt("severity")} · Recent threat records (24h): ${threat.optInt("recentThreatRecords24h")}")
                        Text("Source: ${threat.optString("assessmentSource", "gateway_unit_status")} · Checked: ${status?.optString("server_time")}",style=MaterialTheme.typography.bodySmall)
                        threat.optString("why").takeIf { it.isNotBlank() && it!="null" }?.let { Text(it) }
                        threat.optString("aiSummary").takeIf { it.isNotBlank() }?.let { Text("AI: $it") }
                        if(threat.has("aiConfidence") && !threat.isNull("aiConfidence")) Text("AI confidence: ${threat.opt("aiConfidence")}")
                        Text("An assessment is evidence, not proof of wrongdoing. For a warning, check the evidence and seek help from your operator.",style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://tarasec.org/ai/")))}) { Text("AI and recovery guidance") }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(enabled=!busy && !accountBusy,onClick={refresh(unit)}) { Text("Check status") }
                        TextButton(enabled=!busy && !accountBusy,onClick={rename=unit;newName=unit.name}) { Text("Name") }
                    }
                    OutlinedButton(enabled=!busy && !accountBusy,onClick={
                        startActivity(Intent(this@MyUnitsActivity,MainActivity::class.java)
                            .putExtra(CONSOLE_DESTINATION_EXTRA,if (managed != null) TaraMenuDestination.STATUS_UNITS.name else TaraMenuDestination.SETUP_HOTSPOTS.name)
                            .putExtra(UNIT_MANAGEMENT_REQUEST_EXTRA,true)
                            .putExtra(UNIT_MANAGEMENT_KEY_EXTRA,unit.key)
                            .putExtra(UNIT_MANAGEMENT_NAME_EXTRA,unit.name))
                    }) {
                        Text(when {
                            managed != null -> "Manage"
                            pending != null -> "Check management approval"
                            else -> "Request management access"
                        })
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled=!busy && !accountBusy,onClick={if(accountId!=null){units=units.filter { it.key!=unit.key };MyUnitsClient.save(this@MyUnitsActivity,accountId,units);statuses=statuses-unit.key;errors=errors-unit.key}}) { Text("Remove from phone") }
                        if(unit.gatewayId.isNotBlank()) TextButton(enabled=!busy && !accountBusy,onClick={revoke=unit}) { Text("Unlink account") }
                    }
                } }
            }
            if(units.isNotEmpty()) Text("Saved units remain here when offline. Removing one from the phone does not revoke its access on the server. Unlink account revokes this account's Google-linked app grants for that unit; other accounts and manual tokens are separate.",style=MaterialTheme.typography.bodySmall)
        }
        rename?.let { unit -> AlertDialog(onDismissRequest={rename=null},title={Text("Name this unit")},text={OutlinedTextField(value=newName,onValueChange={newName=it.take(100)})},confirmButton={TextButton(onClick={if(accountId!=null){ units=units.map { if(it.key==unit.key) it.copy(name=newName.trim().ifBlank {unit.name}) else it };MyUnitsClient.save(this@MyUnitsActivity,accountId,units)};rename=null}){Text("Save")}},dismissButton={TextButton(onClick={rename=null}){Text("Cancel")}}) }
        revoke?.let { unit -> AlertDialog(onDismissRequest={revoke=null},title={Text("Unlink ${unit.name}?")},text={Text("Revoke this account's linked app access on all phones for this unit. You will need to sign in again on the unit to link it again.")},confirmButton={TextButton(onClick={revoke=null;if(accountId!=null)runTask{MyUnitsClient.unlink(this@MyUnitsActivity,accountId,unit);val result=MyUnitsClient.load(this@MyUnitsActivity,accountId);runOnUiThread{units=result;statuses=statuses-unit.key}}}){Text("Unlink")}},dismissButton={TextButton(onClick={revoke=null}){Text("Cancel")}}) }
    }
}
