package org.tarasec.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** A server that does not run TaraSec itself: AI, mail, log archive (taransvar docs/MANAGED_SERVER.md). */
data class ManagedServer(val url: String, val name: String, val pin: String)

/** What the owner typed: the server's address, and the code if a whole pairing address was pasted. */
data class ManagedServerTarget(val url: String, val code: String)

/** Pure logic, unit tested without Android. */
object ManagedServerRules {
    const val DEFAULT_PORT = 8450
    private val TOKEN = Regex("[A-Za-z0-9_-]{32,128}")

    /** Where a managed server would answer for this input, or null if it is not an address. */
    fun target(input: String): ManagedServerTarget? {
        val value = input.trim()
        val uri = try { URI(if (value.contains("://")) value else "https://$value") } catch (_: Exception) { return null }
        val host = uri.host
        if (host.isNullOrBlank() || uri.rawUserInfo != null || uri.scheme !in listOf("http", "https")) return null
        if (uri.path.orEmpty() !in listOf("", "/", "/pair")) return null
        val code = if (uri.path == "/pair") uri.rawQuery.orEmpty().split("&")
            .firstOrNull { it.startsWith("code=") }?.let { URLDecoder.decode(it.drop(5), "UTF-8") }.orEmpty() else ""
        // A port given with http belongs to a gateway's web server, not to this service.
        val port = if (uri.scheme == "https" && uri.port != -1) uri.port else DEFAULT_PORT
        return ManagedServerTarget("https://${host.lowercase()}:$port", code)
    }

    /** The 16 characters shown by "sudo tarasec-server pair", however they were typed; null if it is not a code. */
    fun code(typed: String): String? =
        typed.uppercase().filter { it in 'A'..'Z' || it in '2'..'7' }.takeIf { it.length == 16 }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    /**
     * Both sides know the one-time code and neither sends it. The proof covers the certificate
     * this phone saw, so a server in between, which has another certificate, is refused.
     */
    fun proof(code: String, role: String, vararg parts: String): String {
        val key = hex(MessageDigest.getInstance("SHA-256").digest(code.toByteArray(Charsets.UTF_8)))
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256")) }
        return hex(mac.doFinal((listOf("tarasec-pair-v1", role) + parts).joinToString("\n").toByteArray(Charsets.UTF_8)))
    }

    /** The device token in a pairing reply, once the server has proved that it knows the code too. */
    fun acceptReply(code: String, nonce: String, pin: String, reply: JSONObject): String {
        val token = reply.getString("token")
        val expected = proof(code, "server", nonce, pin, token, reply.getString("name"))
        check(TOKEN.matches(token) && MessageDigest.isEqual(expected.toByteArray(), reply.getString("proof").toByteArray())) {
            "The server could not prove its identity. It was not added."
        }
        return token
    }

    fun newNonce(): String = hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
}

object ManagedServers {
    private const val PREFS = "tarasec_managed_servers_v1"
    private const val MAX_REPLY = 512 * 1024

    private class Reply(val code: Int, val json: JSONObject, val pin: String)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    internal fun tokenKey(url: String) = "managed-server:$url"

    @Synchronized
    fun load(context: Context): List<ManagedServer> {
        val array = JSONArray(prefs(context).getString("servers", "[]"))
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            ManagedServer(o.getString("url"), o.getString("name"), o.getString("pin"))
        }
    }

    @Synchronized
    private fun save(context: Context, servers: List<ManagedServer>) {
        val array = JSONArray()
        servers.forEach { array.put(JSONObject().put("url", it.url).put("name", it.name).put("pin", it.pin)) }
        prefs(context).edit().putString("servers", array.toString()).apply()
    }

    @Synchronized
    fun rename(context: Context, url: String, name: String) =
        save(context, load(context).map { if (it.url == url) it.copy(name = name) else it })

    @Synchronized
    fun remove(context: Context, url: String) {
        save(context, load(context).filter { it.url != url })
        SecureCredentialStore.remove(context, tokenKey(url))
        ServerApprovalKey.remove(url)
        OwnerAlerts.forgetManaged(context, url)
    }

    /** The name of the managed server at this address, or null if there is none. Network I/O; sends nothing secret. */
    fun find(target: ManagedServerTarget): String? = try {
        val reply = call("${target.url}/server-info", null, connectTimeout = 5_000)
        if (reply.code == 200 && reply.json.optString("schema") == "tarasec.server_info.v1")
            reply.json.optString("name").take(40).ifBlank { URI(target.url).host } else null
    } catch (_: Exception) { null }

    /** Pairs with the one-time code and saves the server. Network I/O. */
    fun connect(context: Context, target: ManagedServerTarget, typedCode: String): ManagedServer {
        val code = requireNotNull(ManagedServerRules.code(typedCode)) { "The code has 16 characters, like ABCD-EFGH-2345-WXYZ." }
        return explained(context, target.url) {
            // The certificate is only believed if the proof below, made with the code, is accepted.
            val pin = call("${target.url}/server-info", null).pin
            val nonce = ManagedServerRules.newNonce()
            val body = "nonce=$nonce&proof=" + URLEncoder.encode(ManagedServerRules.proof(code, "app", nonce, pin), "UTF-8")
            val reply = call("${target.url}/pair-app", pin, body = body)
            when (reply.code) {
                200 -> Unit
                403 -> error("The code is wrong, used or too old. Make a new one on the server: sudo tarasec-server pair")
                429 -> error("Too many wrong codes. Wait ten minutes and try again.")
                404 -> error("This server needs an upgrade before the app can connect to it.")
                else -> error("The server answered with HTTP ${reply.code}. It was not added.")
            }
            val token = ManagedServerRules.acceptReply(code, nonce, pin, reply.json)
            val server = ManagedServer(target.url, reply.json.getString("name").take(40), pin)
            SecureCredentialStore.put(context, tokenKey(server.url), token)
            synchronized(this) { save(context, load(context).filter { it.url != server.url } + server) }
            OwnerAlerts.forgetManaged(context, server.url)      // also starts the background check
            server
        }
    }

    /** The latest result of the server's own checks. Network I/O. */
    fun status(context: Context, server: ManagedServer): ServerStatus = explained(context, server.url) {
        val reply = call("${server.url}/server-status", server.pin, token = token(context, server))
        when (reply.code) {
            200 -> ServerStatusRules.parse(reply.json) ?: error("The server sent a status this app does not understand. Upgrade the app.")
            401 -> error("This phone no longer has access. Add the server again with a new code.")
            503 -> error("The server has no status yet. Try again in a minute.")
            else -> error("The server answered with HTTP ${reply.code}. Its status is unknown.")
        }
    }

    private fun token(context: Context, server: ManagedServer) =
        SecureCredentialStore.get(context, tokenKey(server.url)) ?: error("Access is missing on this phone. Add the server again.")

    /** Cases and repairs waiting for an answer, or null if the server is too old to have them. Network I/O. */
    fun operations(context: Context, server: ManagedServer): ServerOperations? = explained(context, server.url) {
        val token = token(context, server)
        val reply = call("${server.url}/operations", server.pin, token = token)
        if (reply.code == 404) return@explained null
        check(reply.code == 200) { "The server answered with HTTP ${reply.code}. Its problems are unknown." }
        val result = ServerOperationsRules.parse(reply.json) ?: error("The server sent a list this app does not understand. Upgrade the app.")
        val key = ServerApprovalKey.public(server.url)
        if (result.mode in ServerOperationsRules.APPROVING && result.allowedKey != ServerOperationsRules.keyCode(key)) {
            // The key alone gives no rights: the owner must type its code on the server.
            val body = "key=" + URLEncoder.encode(java.util.Base64.getEncoder().encodeToString(key), "UTF-8")
            val sent = call("${server.url}/operations/key", server.pin, token = token, body = body)
            check(sent.code == 200) { "This phone's approval key could not be sent (HTTP ${sent.code})." }
        }
        result
    }

    /** Asks the server for a test alert, which comes back through the same feed as a real one. Network I/O. */
    fun testAlert(context: Context, server: ManagedServer) = explained(context, server.url) {
        when (val code = call("${server.url}/test-alert", server.pin, token = token(context, server), body = "test=1").code) {
            200 -> Unit
            404 -> error("This server needs an upgrade before it can send a test alert.")
            401 -> error("This phone no longer has access. Add the server again with a new code.")
            429 -> error("A test alert was sent less than a minute ago.")
            else -> error("The server answered with HTTP $code. No test alert was sent.")
        }
    }

    /** Sends a signed answer: run, no or never. Network I/O. */
    fun decide(context: Context, server: ManagedServer, ask: ServerAsk, choice: String) = explained(context, server.url) {
        val signature = ServerApprovalKey.sign(server.url, ServerOperationsRules.decisionText(server.pin, ask, choice))
        val body = "ask=${ask.id}&choice=$choice&signature=" + URLEncoder.encode(signature, "UTF-8")
        when (val code = call("${server.url}/operations/decision", server.pin, token = token(context, server), body = body).code) {
            200 -> Unit
            409 -> error("This question is no longer open.")
            401 -> error("This phone no longer has access. Add the server again with a new code.")
            else -> error("The server answered with HTTP $code. The answer was not saved.")
        }
    }

    private fun <T> explained(context: Context, url: String, work: () -> T): T = try { work() } catch (e: java.io.IOException) {
        throw IllegalStateException(ConnectionProblem.message(context, e, url, "The connection failed."), e)
    }

    /** One request. With [pin] null any certificate is accepted, so nothing secret may be sent or believed. */
    private fun call(url: String, pin: String?, token: String? = null, body: String? = null, connectTimeout: Int = 15_000): Reply {
        require(pin != null || (token == null && body == null)) { "Credentials need a known certificate" }
        var seen = ""
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                throw CertificateException("Client certificates are not used")
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                seen = if (chain.isEmpty()) "" else OwnerAlertRules.pinOf(chain[0].encoded)
                if (seen.isEmpty() || (pin != null && seen != pin)) throw CertificateException("The server's certificate has changed")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        // A new TLS context for each call: no resumed session can skip the certificate check.
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        // The certificate itself identifies the server; it is made for no particular address.
        connection.hostnameVerifier = HostnameVerifier { _, _ -> true }
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = connectTimeout
        connection.readTimeout = 15_000
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        try {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code != 200) return Reply(code, JSONObject(), seen)
            val text = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    check(out.size() <= MAX_REPLY) { "The server's reply is too large." }
                }
                out.toString("UTF-8")
            }
            val json = try { JSONObject(text) } catch (_: org.json.JSONException) { error("The server sent an unexpected reply.") }
            return Reply(code, json, seen)
        } finally {
            connection.disconnect()
        }
    }
}
