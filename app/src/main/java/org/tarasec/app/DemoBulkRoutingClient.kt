package org.tarasec.app
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
data class Demo4ServerAssessment(val name:String,val sourceIp:String,val version:Int,val policyState:String,val observedStart:String,val observedEnd:String,val totalBytes:Long,val flowCount:Long,val ready:Boolean,val missing:List<String>)
data class Demo4BulkStatus(val reachable:Boolean,val ready:Boolean,val sourceIp:String,val servers:List<Demo4ServerAssessment>,val message:String)
object DemoBulkRoutingClient {
 fun status(baseUrl:String):Demo4BulkStatus=try {
  val connection=(URL(baseUrl.trimEnd('/')+"/script/appDemo4Bulk.php").openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=5000;readTimeout=7000;setRequestProperty("Accept","application/json")}
  val body=(if(connection.responseCode in 200..299)connection.inputStream else connection.errorStream).bufferedReader().use{it.readText()}
  if(connection.responseCode !in 200..299) error(JSONObject(body).optString("error","HTTP "+connection.responseCode))
  val json=JSONObject(body);val rows=json.optJSONArray("servers")
  val servers=buildList{if(rows!=null)for(i in 0 until rows.length()){val row=rows.getJSONObject(i);val missing=row.optJSONArray("missing");add(Demo4ServerAssessment(row.optString("serverName"),row.optString("sourceIp"),row.optInt("assessmentVersion"),row.optString("policyState"),row.optString("observedStart"),row.optString("observedEnd"),row.optLong("totalBytes"),row.optLong("flowCount"),row.optBoolean("ready"),buildList{if(missing!=null)for(j in 0 until missing.length())add(missing.getString(j))}))}}
  Demo4BulkStatus(true,json.optBoolean("ready"),json.optString("sourceIp"),servers,if(json.optBoolean("ready"))"Every server passed preflight" else "Preflight is incomplete")
 }catch(e:Exception){Demo4BulkStatus(false,false,"",emptyList(),e.message?:"Unavailable")}
}
