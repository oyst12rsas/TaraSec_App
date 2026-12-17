package org.tarasec.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

const val UNIT_IDENTITY_CODE_EXTRA = "org.tarasec.app.UNIT_IDENTITY_CODE"

@Composable
fun UnitAccountPanel(
    context: Context,
    version: Int,
    gateway: String,
    gatewayExample: String,
    gatewayHint: String,
    onGatewayChanged: (String) -> Unit,
    identityCode: String?,
    identityCodeConsumed: () -> Unit,
    onAccountChanged: () -> Unit,
    externalBusy: Boolean,
    onWorkingChanged: (Boolean) -> Unit,
    onAddLinkedNodes: () -> Unit,
    onServerAdded: (ManagedServer) -> Unit,
    onTaraSecServer: (String) -> Unit,
    onPendingChanged: () -> Unit = {}
) {
    var services by remember(version) { mutableStateOf(ServiceDiscovery.selected(context)) }
    var working by remember { mutableStateOf(false) }
    var checkedGateway by rememberSaveable { mutableStateOf("") }
    var checkedProvider by rememberSaveable { mutableStateOf("") }
    var nodeName by rememberSaveable { mutableStateOf("") }
    var approvalUrl by rememberSaveable(MyUnitsClient.accountId(context),services.identity,gateway) { mutableStateOf("") }
    var confirmationCode by rememberSaveable(MyUnitsClient.accountId(context),services.identity,gateway) { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    // Set when the address belongs to a special server: one that does not run TaraSec (AI, mail, log archive).
    var server by remember(gateway) { mutableStateOf<ManagedServerTarget?>(null) }
    var serverName by remember(gateway) { mutableStateOf("") }
    var serverCode by remember(gateway) { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val signedIn = remember(version) { SubscriberAccountClient.storedToken(context) != null && MyUnitsClient.accountId(context) != null }

    fun accountTask(onSuccess: () -> Unit = {}, work: () -> String) {
        if (working || externalBusy) return
        val address = gateway
        // Each step's outcome stays on the address's card in My units, for debugging.
        fun note(step: String) {
            if (address.isNotBlank() && step.isNotBlank()) { PendingLinkStore.note(context, address, step); onPendingChanged() }
        }
        scope.launch {
            working = true
            onWorkingChanged(true)
            try {
                message = withContext(Dispatchers.IO) { work() }
                services = ServiceDiscovery.selected(context)
                note(message)
                onSuccess()
                onAccountChanged()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.message ?: "Account service request failed."
                note(message)
            } finally { working = false; onWorkingChanged(false) }
        }
    }

    LaunchedEffect(identityCode, working, externalBusy) {
        if (working || externalBusy) return@LaunchedEffect
        val code = identityCode?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        identityCodeConsumed()
        accountTask {
            SubscriberAccountClient.exchangeIdentityCode(context, code)
            "Signed in for linked-unit access."
        }
    }

    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Add a unit or server", style=MaterialTheme.typography.titleMedium)
        OutlinedTextField(value=gateway, onValueChange=onGatewayChanged,
            label={Text("IP address")},
            placeholder={if(gatewayExample.isNotBlank()) Text(gatewayExample)},
            supportingText={Text(if(gatewayExample.isNotBlank()) "You are connected through $gatewayExample" else gatewayHint)},
            enabled=!working && !externalBusy, singleLine=true, modifier=Modifier.fillMaxWidth())
        val special=server
        when {
            special != null -> {
                Text("$serverName does not run TaraSec itself, but can be connected. Run this on the server and enter the code it shows: sudo tarasec-server pair")
                OutlinedTextField(value=serverCode,onValueChange={serverCode=it.take(40)},label={Text("Code")},
                    placeholder={Text("ABCD-EFGH-2345-WXYZ")},enabled=!working && !externalBusy,singleLine=true,modifier=Modifier.fillMaxWidth())
                Button(enabled=!working && !externalBusy && serverCode.isNotBlank(),onClick={
                    val code=serverCode
                    var added: ManagedServer?=null
                    accountTask(onSuccess={added?.let(onServerAdded)}) {
                        added=ManagedServers.connect(context,special,code)
                        ""
                    }
                }) { Text(if(working) "Connecting…" else "Connect") }
            }
            checkedGateway != gateway || checkedProvider != services.identity || gateway.isBlank() -> {
                Button(enabled=!working && !externalBusy && gateway.isNotBlank(), onClick={
                    val input=gateway
                    // Kept in My units until removed or linked, whatever happens next.
                    PendingLinkStore.add(context,input)
                    onPendingChanged()
                    var found: Pair<ManagedServerTarget,String>?=null
                    var fullServer: String?=null
                    accountTask(onSuccess={
                        val match=found
                        val direct=fullServer
                        if(direct!=null) onTaraSecServer(direct)
                        else if(match==null) checkedGateway=input
                        else { server=match.first; serverName=match.second; serverCode=match.first.code }
                    }) {
                        val target=ManagedServerRules.target(input)
                        // A pasted pairing address can only be a special server.
                        if(target!=null && target.code.isNotEmpty()) {
                            found=target to (ManagedServers.find(target) ?: URI(target.url).host)
                            return@accountTask ""
                        }
                        val meta=try { MyUnitsClient.gatewayMetadata(context,input) } catch(e: Exception) {
                            if(e is NetworkSignInRequired) throw e
                            // App linking is optional on a TaraSec server. Management is not: every full server has it.
                            val base=try { MyUnitsClient.gatewayOrigin(input) } catch(_: Exception) { null }
                            if(base!=null && InstallationClient.isTaraSecServer(base)) {
                                fullServer=base
                                return@accountTask ""
                            }
                            val name=target?.let { ManagedServers.find(it) } ?: throw IllegalStateException(
                                "${e.message ?: "The server did not answer."} The status service for servers without TaraSec did not answer there either.",e)
                            found=target to name
                            return@accountTask ""
                        }
                        val accountServices=ServiceDiscovery.parse(meta.getJSONObject("account_services"))
                        nodeName=meta.getString("name")
                        PendingLinkStore.add(context,input,nodeName)
                        checkedProvider=accountServices.identity
                        ServiceDiscovery.select(context,accountServices)
                        "Found $nodeName."
                    }
                }) { Text(if(working) "Checking address…" else "Continue") }
            }
            !signedIn -> {
                Text("Sign in with the Google account you want to link to this node. Service: ${java.net.URI(services.identity).host}.")
                Button(enabled=!working && !externalBusy, onClick={
                    val url=SubscriberAccountClient.identityLoginUrl(context,"google",TaraMenuDestination.MY_UNITS.name)
                    context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))
                }) { Text(if(working) "Signing in…" else "Continue with Google") }
            }
            else -> {
                Text("Link this phone app to $nodeName.")
                if(approvalUrl.isBlank()) {
                    Button(enabled=!working && !externalBusy,onClick={
                        val input=gateway
                        val account=MyUnitsClient.accountId(context) ?: return@Button
                        accountTask {
                            val request=MyUnitsClient.requestGateway(context,account,input)
                            approvalUrl=request.getString("approval_url")
                            confirmationCode=request.getString("confirmation_code")
                            "Request created, code $confirmationCode. Approve it using the account service administrator approval."
                        }
                    }) { Text(if(working) "Requesting…" else "Request app link") }
                } else {
                    Text("Confirmation code: $confirmationCode",style=MaterialTheme.typography.titleMedium)
                    Text("Open the approval page on this phone or any computer with a browser. Sign in with the Google account of a node administrator and approve only if the code matches. The request waits one week for approval; the link finishes on its own once it is approved.")
                    Button(enabled=!working && !externalBusy,onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(approvalUrl)))}) { Text("Open approval page") }
                    OutlinedButton(enabled=!working && !externalBusy,onClick={
                        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("TaraSec app approval URL",approvalUrl))
                        message="Approval link copied."
                    }) { Text("Copy approval link") }
                    // My units checks every 15 seconds and finishes the link once it is approved.
                    Text("Waiting for approval. The link finishes on its own once it is approved.")
                    TextButton(enabled=!working && !externalBusy,onClick={approvalUrl="";confirmationCode="";message=""}) { Text("Start a new request") }
                }

            }
        }
        if(signedIn) {
            TextButton(enabled=!working && !externalBusy,onClick={advanced=!advanced}) { Text(if(advanced) "Hide account options" else "Account options") }
            if(advanced) TextButton(enabled=!working && !externalBusy, onClick={
                SubscriberAccountClient.clearToken(context)
                message="Signed out."
                onAccountChanged()
            }) { Text("Sign out") }
        }
        if(message.isNotBlank()) Text(message)
    }
}
