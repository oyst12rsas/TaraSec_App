package org.tarasec.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class AppBotReply(val taggingStatus: String, val requestCount: Int, val sourceIp: String)

object AppBotClient {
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

    private fun send(context: Context, address: String, action: String): AppBotReply {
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
                sourceIp = json.optString("source_ip", "")
            )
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
