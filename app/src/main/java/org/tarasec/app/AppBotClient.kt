package org.tarasec.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID

data class AppBotReply(
    val taggingStatus: String,
    val requestCount: Int,
    val sourceIp: String,
    val commandId: String? = null,
    val commandAction: String? = null,
    val targetIp: String? = null,
    val targetPort: Int = 0,
    val gatewayAddress: String = "",
    val gatewayClientIp: String = ""
)

object AppBotClient {
    private class GatewayUnavailableException : Exception()
    private class GatewayRejectedException : Exception()
    private const val PREFS = "tarasec_app_bot_v1"
    private const val KEY_CCC = "ccc_address"
    private const val KEY_ID = "bot_id"
    private const val KEY_ACTIVE = "active"
    private const val KEY_NICKNAME = "nickname"
    private const val CREDENTIAL_KEY = "app-bot-token-v1"

    fun address(context: Context): String = prefs(context).getString(KEY_CCC, "").orEmpty()
    fun saveAddress(context: Context, value: String) { prefs(context).edit().putString(KEY_CCC, value.trim()).apply() }
    fun nickname(context: Context): String = prefs(context).getString(KEY_NICKNAME, "").orEmpty()
    fun saveNickname(context: Context, value: String) { prefs(context).edit().putString(KEY_NICKNAME, value.take(40)).apply() }
    fun isActive(context: Context): Boolean = prefs(context).getBoolean(KEY_ACTIVE, false)
    fun setActive(context: Context, active: Boolean) { prefs(context).edit().putBoolean(KEY_ACTIVE, active).apply() }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun identity(context: Context): Pair<String, String> {
        val p = prefs(context)
        val id = p.getString(KEY_ID, null) ?: UUID.randomUUID().toString().also {
            p.edit().putString(KEY_ID, it).apply()
        }
        val token = SecureCredentialStore.get(context, CREDENTIAL_KEY) ?: UUID.randomUUID().toString().replace("-", "")
            .plus(UUID.randomUUID().toString().replace("-", "")).also {
                SecureCredentialStore.put(context, CREDENTIAL_KEY, it)
            }
        return id to token
    }

    fun activate(context: Context, address: String): AppBotReply = send(context, address, "activate")
    fun poll(context: Context, address: String): AppBotReply = send(context, address, "poll")
    fun deactivate(context: Context, address: String): AppBotReply = send(context, address, "deactivate")

    private fun send(
        context: Context,
        address: String,
        action: String,
        commandId: String? = null,
        commandResult: String? = null
    ): AppBotReply {
        val endpoint = endpoint(address)
        val (id, token) = identity(context)
        val requestId = UUID.randomUUID().toString()
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Request-ID", requestId)
        }
        try {
            val body = JSONObject().apply {
                put("schema_version", 1)
                put("bot_id", id)
                put("token", token)
                put("request_id", requestId)
                put("action", action)
                put("nickname", nickname(context).trim())
                if (action == "poll") put("gateway", gatewayReport(context))
                if (commandId != null) put("command_id", commandId)
                if (commandResult != null) put("command_result", commandResult)
            }.toString().toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(response).optString("error") }.getOrNull()
                val detail = if (code == HttpURLConnection.HTTP_NOT_FOUND)
                    "This IP doesn't seem to be a valid TaraSec CCC, or its app bot API isn't installed yet."
                else message?.takeIf { it.isNotBlank() } ?: "CCC returned HTTP $code"
                throw IllegalStateException(detail)
            }
            val json = JSONObject(response)
            if (!json.optBoolean("ok")) throw IllegalStateException(json.optString("error", "CCC request failed"))
            return AppBotReply(
                taggingStatus = json.optString("tagging_status", "unknown"),
                requestCount = json.optInt("request_count", 0),
                sourceIp = json.optString("source_ip", ""),
                commandId = json.optJSONObject("command")?.optString("id")?.takeIf { it.isNotBlank() },
                commandAction = json.optJSONObject("command")?.optString("action")?.takeIf { it.isNotBlank() },
                targetIp = json.optJSONObject("command")?.optString("target_ip")?.takeIf { it.isNotBlank() },
                targetPort = json.optJSONObject("command")?.optInt("target_port", 0) ?: 0,
                gatewayAddress = json.optJSONObject("gateway")?.optString("gateway_address", "").orEmpty(),
                gatewayClientIp = json.optJSONObject("gateway")?.optString("client_ip", "").orEmpty()
            )
        } finally {
            connection.disconnect()
        }
    }

    /** Executes only the app's own demo/test-tag cleanup on the active Wi-Fi gateway. */
    fun processPendingCommand(context: Context, address: String, reply: AppBotReply): String? {
        val commandId = reply.commandId ?: return null
        val result = when (reply.commandAction) {
            "clear_demo_tag" -> try {
                clearOwnDemoTag(context)
                "applied"
            } catch (_: GatewayUnavailableException) {
                "gateway_unavailable"
            } catch (_: Exception) {
                "gateway_rejected"
            }
            "tcp_probe" -> runBoundedProbe(context, reply.targetIp.orEmpty(), reply.targetPort)
            else -> "gateway_rejected"
        }
        // The CCC request is authenticated by this bot's enrollment token.
        // A lost acknowledgement is safe: clear-own-demo-tag is idempotent.
        send(context, address, "ack", commandId, result)
        return when (result) {
            "applied" -> "CCC request applied: this phone's demo/test tag was cleared on its connected Wi-Fi gateway."
            "probe_connected", "probe_refused", "probe_timeout" -> "One-shot pentest TCP check completed: $result. No login or payload was sent."
            else -> "CCC task stopped safely: $result. No pentest connection was made."
        }
    }

    private fun gatewayReport(context: Context): JSONObject {
        val base = LocalGateway.baseUrl(context) ?: return JSONObject().put("tagging_status", "unknown")
        return try {
            val state = gatewayRequest(context, "$base/script/appLocalInfection.php", "GET")
            val status = when {
                !state.optBoolean("ok", false) -> "unknown"
                state.optBoolean("infected", false) -> "tagged"
                state.optBoolean("eligible_for_demo", false) -> "untagged"
                else -> "unknown"
            }
            JSONObject()
                .put("report_source", "phone")
                .put("tagging_status", status)
                .put("gateway_address", URL(base).host)
                .put("client_ip", state.optString("client_ip", ""))
        } catch (_: Exception) {
            JSONObject().put("tagging_status", "unknown")
        }
    }

    /** One TCP handshake, no application bytes, authentication or retries. */
    private fun runBoundedProbe(context: Context, targetIp: String, targetPort: Int): String {
        val gateway = gatewayReport(context).optString("tagging_status", "unknown")
        if (gateway == "tagged") return "probe_skipped_tagged"
        if (gateway == "unknown") return "probe_skipped_unknown"
        if (!isNetbirdIpv4(targetIp) || targetPort !in 1..65535) return "probe_failed"
        val network = LocalGateway.wifiNetwork(context) ?: return "probe_skipped_gateway_unavailable"
        return try {
            network.socketFactory.createSocket().use { socket ->
                socket.connect(InetSocketAddress(targetIp, targetPort), 2500)
            }
            "probe_connected"
        } catch (_: SocketTimeoutException) {
            "probe_timeout"
        } catch (_: ConnectException) {
            "probe_refused"
        } catch (_: IOException) {
            "probe_failed"
        }
    }

    private fun isNetbirdIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull()?.let { value -> value in 0..255 } == true } &&
            parts[0].toInt() == 100 && parts[1].toInt() in 64..127
    }

    private fun clearOwnDemoTag(context: Context) {
        val base = LocalGateway.baseUrl(context)
            ?: throw GatewayUnavailableException()
        val body = "infected=0&demo=1&severity=0"
        val clear = gatewayRequest(context, "$base/script/appInfectionControl.php", "POST", body)
        if (!clear.optBoolean("ok", false) || !clear.optBoolean("demo", false)) {
            throw GatewayRejectedException()
        }
        val state = gatewayRequest(context, "$base/script/appLocalInfection.php", "GET")
        if (!state.optBoolean("ok", false) || state.optBoolean("infected", true)) {
            throw GatewayRejectedException()
        }
    }

    private fun gatewayRequest(context: Context, endpoint: String, method: String, body: String? = null): JSONObject {
        val network = LocalGateway.wifiNetwork(context) ?: throw GatewayUnavailableException()
        val connection = (network.openConnection(URL(endpoint)) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 6_000
            readTimeout = 6_000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(response) }.getOrNull()
                ?: throw GatewayRejectedException()
            if (code !in 200..299) throw GatewayRejectedException()
            return json
        } catch (e: IOException) {
            throw GatewayUnavailableException()
        } finally {
            connection.disconnect()
        }
    }

    private fun endpoint(raw: String): String {
        val value = raw.trim().trimEnd('/')
        require(value.isNotBlank()) { "Enter the CCC IP address first." }
        val suppliedHost = value.substringAfter("://", value).substringBefore('/').substringBefore(':')
        val suppliedParts = suppliedHost.split('.')
        val suppliedNetbird = suppliedParts.size == 4 && suppliedParts.all { part ->
            part.toIntOrNull()?.let { it in 0..255 } == true
        } && suppliedParts[0].toInt() == 100 && suppliedParts[1].toInt() in 64..127
        val withScheme = if (value.startsWith("http://", true) || value.startsWith("https://", true)) value
            else (if (suppliedNetbird) "http://" else "https://") + value
        val url = URL(withScheme)
        require(url.host.isNotBlank() && url.userInfo == null && url.query == null && url.ref == null) {
            "Enter a CCC IP address or base URL."
        }
        val isNetbirdV4 = url.host.split('.').let { parts ->
            parts.size == 4 && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true } &&
                parts[0].toInt() == 100 && parts[1].toInt() in 64..127
        }
        require(url.protocol == "https" || (url.protocol == "http" && isNetbirdV4)) {
            "Use HTTPS, or HTTP only for a NetBird 100.64.0.0/10 address."
        }
        return "${url.protocol}://${url.authority}${url.path.trimEnd('/')}/script/appBot.php"
    }
}
