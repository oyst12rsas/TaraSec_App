package org.tarasec.app
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
@Composable fun DemoBulkRoutingPanel(baseUrl:String){
 val activity=LocalContext.current as ComponentActivity
 var status by remember(baseUrl){mutableStateOf<Demo4BulkStatus?>(null)}
 fun refresh(){Thread{val result=DemoBulkRoutingClient.status(baseUrl);activity.runOnUiThread{status=result}}.start()}
 LaunchedEffect(baseUrl){refresh()}
 Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text("Bulk and assessed routing",style=MaterialTheme.typography.titleMedium)
  Text("Reviewed high-volume destinations use the customer's bulk route. Other traffic is intended for the customer–ISP/SOC VPN. NetBird carries assessment and control metadata only.")
  Text("Bulk does not mean safe. Candidates come from the managed server's existing TaraSec traffic table and are ranked by observation count and recency. Each server needs local approval.")
  val current=status
  when{current==null->Text("Checking every server…");!current.reachable->Text("🔴 Assessment service unavailable: "+current.message,color=MaterialTheme.colorScheme.error);current.servers.isEmpty()->Text("🔴 No servers have submitted an assessment.",color=MaterialTheme.colorScheme.error);else->current.servers.forEach{server->
   val icon=if(server.ready)"🟢" else "🟠";TaraStatusRow(server.name,icon+" v"+server.version+" · "+server.policyState+" · "+server.flowCount+" observations")
   Text("Observed "+server.observedStart+" – "+server.observedEnd,style=MaterialTheme.typography.bodySmall)
   if(server.missing.isNotEmpty())Text("Still required: "+server.missing.joinToString(),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
  }}
  Button(modifier=Modifier.fillMaxWidth(),onClick={refresh()}){Text("Refresh server assessments")}
  Button(modifier=Modifier.fillMaxWidth(),enabled=current?.ready==true,onClick={}){Text(if(current?.ready==true)"Ready for configured ISP/VPN demo" else "Demo blocked until all servers are ready")}
  Text("This preparation screen does not install a VPN, change a default route, or enable a kill switch.",style=MaterialTheme.typography.bodySmall)
  Text("Legacy Demo 4 remains available for the earlier selective tagged NetBird route.",style=MaterialTheme.typography.bodySmall)
 }
}
