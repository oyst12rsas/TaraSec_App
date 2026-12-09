package org.tarasec.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Owner alerts: a server (first flowise, the TaraSec AI server; later gateways)
 * keeps a feed of things the owner should know or do. The app polls it every
 * 15 minutes and raises a notification with sound for each new message.
 *
 * Pairing comes from a tarasec://notifications/pair link created on the server's
 * signed-in dashboard. It carries the feed URL, a device token and the SHA-256
 * pin of the server certificate, so a self-signed NetBird ingress is trusted
 * for this feed only.
 *
 * The owner can answer an alert, or write a new message, from the list:
 * POST <feed>/reply with {"id": alert id or 0, "text": "..."}, same token and pin.
 */
data class AlertSource(val name: String, val url: String, val pin: String, val lastId: Long = 0)

data class OwnerAlert(val id: Long, val time: String, val level: String, val title: String, val text: String,
                      val source: String = "", val sourceUrl: String = "")

data class AlertPairing(val source: AlertSource, val token: String)

/** Pure logic, unit tested without Android. */
object OwnerAlertRules {
    private val PIN = Regex("sha256/[A-Za-z0-9+/]{43}=")
    private val TOKEN = Regex("[A-Za-z0-9_-]{32,128}")
    private val NAME = Regex("[A-Za-z0-9 ._-]{1,40}")

    /** Returns the pairing in a tarasec://notifications/pair link, or null if it is not valid. */
    fun parsePairLink(link: String): AlertPairing? {
        val uri = try { URI(link) } catch (_: Exception) { return null }
        if (uri.scheme != "tarasec" || uri.host != "notifications" || uri.path != "/pair") return null
        val params = (uri.rawQuery ?: return null).split("&").mapNotNull { part ->
            val pieces = part.split("=", limit = 2)
            if (pieces.size != 2) null
            else URLDecoder.decode(pieces[0], "UTF-8") to URLDecoder.decode(pieces[1], "UTF-8")
        }.toMap()
        val url = params["url"] ?: return null
        val feed = try { URI(url) } catch (_: Exception) { return null }
        if (feed.scheme != "https" || feed.host.isNullOrEmpty() || feed.userInfo != null
            || feed.path != "/notifications" || feed.query != null || feed.fragment != null) return null
        val token = params["token"]?.takeIf { TOKEN.matches(it) } ?: return null
        val pin = params["pin"]?.takeIf { PIN.matches(it) } ?: return null
        val name = params["name"]?.takeIf { NAME.matches(it) } ?: feed.host
        return AlertPairing(AlertSource(name, url, pin), token)
    }

    const val MAX_REPLY_CHARS = 2000

    fun replyUrl(feedUrl: String) = "$feedUrl/reply"

    /** The reply request body, or null if the text cannot be sent. */
    fun replyBody(alertId: Long, text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_REPLY_CHARS || alertId < 0) return null
        return "{\"id\":$alertId,\"text\":${jsonString(trimmed)}}"
    }

    /** JSON string literal; plain Kotlin so it runs in JVM unit tests (android org.json is a stub there). */
    fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    fun pinOf(certificateDer: ByteArray): String =
        "sha256/" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(certificateDer))

    /** New alerts in feed order. The first check after pairing only records the position, without alerting. */
    fun newAlerts(source: AlertSource, items: List<OwnerAlert>, latest: Long): Pair<List<OwnerAlert>, Long> {
        val fresh = items.filter { it.id > source.lastId }.sortedBy { it.id }
        val position = maxOf(source.lastId, latest, fresh.maxOfOrNull { it.id } ?: 0)
        return Pair(fresh, position)
    }
}

object OwnerAlerts {
    const val CHANNEL = "owner_alerts"
    private const val PREFS = "tarasec_owner_alerts_v1"
    private const val JOB_ID = 4711
    private const val HISTORY = 50

    // ---- storage -------------------------------------------------------------------------------
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun tokenKey(source: AlertSource) = "owner-alerts:" + source.url

    fun sources(context: Context): List<AlertSource> {
        val array = JSONArray(prefs(context).getString("sources", "[]"))
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            AlertSource(o.getString("name"), o.getString("url"), o.getString("pin"), o.optLong("lastId", 0))
        }
    }

    private fun saveSources(context: Context, sources: List<AlertSource>) {
        val array = JSONArray()
        sources.forEach {
            array.put(JSONObject().put("name", it.name).put("url", it.url).put("pin", it.pin).put("lastId", it.lastId))
        }
        prefs(context).edit().putString("sources", array.toString()).apply()
    }

    fun add(context: Context, pairing: AlertPairing) {
        // lastId -1 marks a new source: its first check records the position without alerting on old messages.
        val source = pairing.source.copy(lastId = -1)
        SecureCredentialStore.put(context, tokenKey(source), pairing.token)
        saveSources(context, sources(context).filter { it.url != source.url } + source)
        schedule(context)
    }

    /** True if this exact link (same server and token) is already set up. */
    fun isPaired(context: Context, pairing: AlertPairing): Boolean =
        sources(context).any { it.url == pairing.source.url } &&
            SecureCredentialStore.get(context, tokenKey(pairing.source)) == pairing.token

    fun remove(context: Context, source: AlertSource) {
        saveSources(context, sources(context).filter { it.url != source.url })
        if (sources(context).isEmpty()) {
            (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)
        }
    }

    fun history(context: Context): List<OwnerAlert> {
        val array = JSONArray(prefs(context).getString("history", "[]"))
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            OwnerAlert(o.getLong("id"), o.getString("time"), o.getString("level"), o.getString("title"),
                o.getString("text"), o.optString("source"), o.optString("sourceUrl"))
        }
    }

    private fun remember(context: Context, alerts: List<OwnerAlert>) = saveHistory(context, alerts.reversed() + history(context))

    /** Removes one alert from the list on this phone. */
    fun dismiss(context: Context, alert: OwnerAlert) =
        saveHistory(context, history(context).filterNot { it.id == alert.id && it.source == alert.source })

    fun clearHistory(context: Context) = saveHistory(context, emptyList())

    /** The paired source an alert came from (older entries only have its name). */
    fun sourceOf(context: Context, alert: OwnerAlert): AlertSource? = sources(context).let { all ->
        all.firstOrNull { alert.sourceUrl.isNotEmpty() && it.url == alert.sourceUrl } ?: all.firstOrNull { it.name == alert.source }
    }

    private fun saveHistory(context: Context, alerts: List<OwnerAlert>) {
        val all = alerts.take(HISTORY)
        val array = JSONArray()
        all.forEach {
            array.put(JSONObject().put("id", it.id).put("time", it.time).put("level", it.level)
                .put("title", it.title).put("text", it.text).put("source", it.source).put("sourceUrl", it.sourceUrl))
        }
        prefs(context).edit().putString("history", array.toString()).apply()
    }

    // ---- scheduling ----------------------------------------------------------------------------
    fun schedule(context: Context) {
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, OwnerAlertsJobService::class.java))
            .setPeriodic(15 * 60 * 1000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(job)
    }

    // ---- checking ------------------------------------------------------------------------------
    /** Checks every source once. Returns a short status line per source. Runs network I/O: call off the main thread. */
    fun checkAll(context: Context): List<String> {
        val results = mutableListOf<String>()
        val updated = sources(context).map { source ->
            try {
                val token = SecureCredentialStore.get(context, tokenKey(source))
                    ?: return@map source.also { results += "${source.name}: token missing, pair again" }
                val after = maxOf(source.lastId, 0)
                val body = fetch(source, token, after)
                val items = body.optJSONArray("items") ?: JSONArray()
                val alerts = (0 until items.length()).map { i ->
                    val o = items.getJSONObject(i)
                    OwnerAlert(o.getLong("id"), o.optString("time"), o.optString("level", "info"),
                        o.optString("title"), o.optString("text"), source.name, source.url)
                }
                val latest = body.optLong("latest", 0)
                if (source.lastId < 0) {
                    results += "${source.name}: connected"
                    source.copy(lastId = latest)
                } else {
                    val (fresh, position) = OwnerAlertRules.newAlerts(source, alerts, latest)
                    if (fresh.isNotEmpty()) {
                        remember(context, fresh)
                        fresh.forEach { notify(context, it) }
                    }
                    results += "${source.name}: ${fresh.size} new"
                    source.copy(lastId = position)
                }
            } catch (e: Exception) {
                results += "${source.name}: ${e.message ?: e.javaClass.simpleName}"
                source
            }
        }
        // Keep sources added or removed while this check ran; only the positions change.
        saveSources(context, sources(context).map { current ->
            updated.firstOrNull { it.url == current.url }?.let { current.copy(lastId = it.lastId) } ?: current
        })
        return results
    }

    /** Sends an owner message to a source. alertId 0 = not a reply to an alert. Returns null on success,
     *  else a short error. Runs network I/O: call off the main thread. */
    fun reply(context: Context, source: AlertSource, alertId: Long, text: String): String? {
        val body = OwnerAlertRules.replyBody(alertId, text) ?: return "Message is empty or too long"
        val token = SecureCredentialStore.get(context, tokenKey(source)) ?: return "Token missing, pair again"
        return try {
            val connection = open(source, OwnerAlertRules.replyUrl(source.url), token)
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                when (val code = connection.responseCode) {
                    200 -> null
                    401 -> "Not authorized, pair again"
                    429 -> "Too many messages, try again later"
                    else -> "HTTP $code"
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private fun fetch(source: AlertSource, token: String, after: Long): JSONObject {
        val connection = open(source, source.url + "?after=" + after, token)
        try {
            val code = connection.responseCode
            if (code == 401) throw IllegalStateException("not authorized, pair again")
            if (code != 200) throw IllegalStateException("HTTP $code")
            val text = connection.inputStream.use { it.readBytes() }
            if (text.size > 512 * 1024) throw IllegalStateException("reply too large")
            return JSONObject(String(text, Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    /** A connection that trusts only the source's pinned certificate. */
    private fun open(source: AlertSource, url: String, token: String): HttpsURLConnection {
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                throw java.security.cert.CertificateException("Client certificates are not used")
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.isEmpty() || OwnerAlertRules.pinOf(chain[0].encoded) != source.pin) {
                    throw java.security.cert.CertificateException("Server certificate does not match the paired pin")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val connection = java.net.URL(url).openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        // The pinned certificate identifies the server; the trust manager has already enforced it.
        connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("Authorization", "Bearer $token")
        return connection
    }

    // ---- notifications -------------------------------------------------------------------------
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Action needed", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Messages from your TaraSec servers when you need to do something"
            }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun notify(context: Context, alert: OwnerAlert) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(context, 0, Intent(context, OwnerAlertsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val prefix = when (alert.level) { "action" -> "Action: "; "upgrade" -> "Upgrade: "; else -> "" }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(prefix + alert.title)
            .setContentText(alert.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
            .setSubText(alert.source)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify((alert.source + alert.id).hashCode(), notification)
    }
}
