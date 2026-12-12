package org.tarasec.app

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/*
 * AI server status: an AI node (flowise) adds `local.ai` to managerOverview.php,
 * the same management connection as the rest of the Status pane. Ordinary
 * nodes send no `ai` key and show no card. Format: taransvar docs/AI_SERVER_STATUS.md.
 * Unknown values arrive as null and are shown as "—", never as 0.
 */

data class AiModelStatus(val id: String, val state: String, val loaded: Boolean?, val contextTokens: Long?)

data class AiLaneStatus(
    val name: String, val state: String, val model: String?, val contextTokens: Long?,
    val calls24h: Long?, val failed24h: Long?, val cutPrompts24h: Long?, val escalated24h: Long?,
    val medianSeconds: Double?, val p95Seconds: Double?
)

data class AiGpuStatus(
    val name: String?, val utilPercent: Double?, val vramUsedMb: Long?, val vramTotalMb: Long?,
    val powerW: Double?, val tempC: Double?
)

data class AiServerStatus(
    val ok: Boolean,
    val error: String? = null,
    val ageSeconds: Long? = null,
    val stale: Boolean = false,
    val dispatcherState: String = "unknown",
    val dispatcherVersion: String? = null,
    val queueDepth: Long? = null,
    val queueRunning: Long? = null,
    val oldestWaitSeconds: Double? = null,
    val models: List<AiModelStatus> = emptyList(),
    val lanes: List<AiLaneStatus> = emptyList(),
    val cpuPercent: Double? = null,
    val load: List<Double?> = emptyList(),
    val memUsedMb: Long? = null,
    val memTotalMb: Long? = null,
    val gpus: List<AiGpuStatus> = emptyList()
)

enum class AiHealth { GREEN, YELLOW, RED }

object AiServerStatusRules {
    private fun JSONObject.num(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf { it.isFinite() }

    private fun JSONObject.long(key: String): Long? = num(key)?.roundToLong()

    private fun JSONObject.text(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private fun JSONObject.bool(key: String): Boolean? =
        if (!has(key) || isNull(key)) null else opt(key) as? Boolean

    private fun objects(array: JSONArray?, max: Int): List<JSONObject> =
        if (array == null) emptyList() else (0 until minOf(array.length(), max)).mapNotNull { array.optJSONObject(it) }

    /** The `ai` object of managerOverview's `local`, or null when the node is not an AI server. */
    fun parse(local: JSONObject?): AiServerStatus? {
        val ai = local?.optJSONObject("ai") ?: return null
        if (!ai.optBoolean("ok", false)) {
            return AiServerStatus(ok = false, error = ai.text("error") ?: "ai_status_invalid")
        }
        val dispatcher = ai.optJSONObject("dispatcher") ?: JSONObject()
        val queue = ai.optJSONObject("queue") ?: JSONObject()
        val host = ai.optJSONObject("host") ?: JSONObject()
        val load = host.optJSONArray("load")
        return AiServerStatus(
            ok = true,
            ageSeconds = ai.long("ageSeconds"),
            stale = ai.optBoolean("stale", false),
            dispatcherState = dispatcher.text("state") ?: "unknown",
            dispatcherVersion = dispatcher.text("version"),
            queueDepth = queue.long("depth"),
            queueRunning = queue.long("running"),
            oldestWaitSeconds = queue.num("oldestWaitSeconds"),
            models = objects(ai.optJSONArray("models"), 20).mapNotNull { m ->
                val id = m.text("id") ?: return@mapNotNull null
                AiModelStatus(id, m.text("state") ?: "unknown", m.bool("loaded"), m.long("contextTokens"))
            },
            lanes = objects(ai.optJSONArray("lanes"), 20).mapNotNull { l ->
                val name = l.text("name") ?: return@mapNotNull null
                AiLaneStatus(
                    name, l.text("state") ?: "unknown", l.text("model"), l.long("contextTokens"),
                    l.long("calls24h"), l.long("failed24h"), l.long("cutPrompts24h"), l.long("escalated24h"),
                    l.num("medianSeconds"), l.num("p95Seconds")
                )
            },
            cpuPercent = host.num("cpuPercent"),
            load = if (load == null) emptyList() else (0 until minOf(load.length(), 3)).map {
                if (load.isNull(it)) null else load.optDouble(it).takeIf { v -> v.isFinite() }
            },
            memUsedMb = host.long("memUsedMb"),
            memTotalMb = host.long("memTotalMb"),
            gpus = objects(ai.optJSONArray("gpus"), 8).map { g ->
                AiGpuStatus(
                    g.text("name"), g.num("utilPercent"), g.long("vramUsedMb"), g.long("vramTotalMb"),
                    g.num("powerW"), g.num("tempC")
                )
            }
        )
    }

    /** One overall colour for the card: red needs attention, yellow is a warning or missing data. */
    fun health(status: AiServerStatus): AiHealth {
        if (!status.ok || status.dispatcherState == "down") return AiHealth.RED
        if (status.lanes.any { it.state == "failing" }) return AiHealth.RED
        if (status.stale || status.dispatcherState != "ok") return AiHealth.YELLOW
        if (status.models.isEmpty() || status.models.none { it.state == "online" || it.state == "busy" }) return AiHealth.YELLOW
        if (status.lanes.any { (it.cutPrompts24h ?: 0) > 0 }) return AiHealth.YELLOW
        if (status.gpus.any { (it.tempC ?: 0.0) >= 85.0 }) return AiHealth.YELLOW
        return AiHealth.GREEN
    }

    fun show(value: Number?, unit: String = ""): String = when (value) {
        null -> "—"
        is Double, is Float -> {
            val d = value.toDouble()
            (if (d == Math.floor(d)) d.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", d)) + unit
        }
        else -> "$value$unit"
    }

    fun errorText(error: String?): String = when (error) {
        "ai_status_too_large" -> "the AI status file is too large"
        "ai_status_unreadable" -> "the AI status file can't be read"
        else -> "the AI status file is invalid"
    }
}

private fun show(value: Number?, unit: String = ""): String = AiServerStatusRules.show(value, unit)

@Composable
fun AiServerStatusCard(status: AiServerStatus) {
    val health = AiServerStatusRules.health(status)
    val healthColor = when (health) {
        AiHealth.GREEN -> Color(0xFF59E02D)
        AiHealth.YELLOW -> Color(0xFFFFD22E)
        AiHealth.RED -> Color(0xFFFF4B24)
    }
    Column(
        modifier = Modifier.fillMaxWidth().border(2.dp, healthColor).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("AI server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (!status.ok) {
            Text("AI status unavailable: ${AiServerStatusRules.errorText(status.error)}.")
            return@Column
        }
        val age = status.ageSeconds?.let { "updated ${it}s ago" } ?: "age unknown"
        Text(
            "Dispatcher: ${status.dispatcherState}" + (status.dispatcherVersion?.let { " ($it)" } ?: "") + " · $age" +
                if (status.stale) " · STALE" else ""
        )
        Text("Queue: ${show(status.queueDepth, "")} waiting · ${show(status.queueRunning, "")} running · oldest ${show(status.oldestWaitSeconds, " s")}")

        if (status.models.isNotEmpty()) {
            Text("Models", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            status.models.forEach { m ->
                val loaded = when (m.loaded) { true -> " · loaded"; false -> " · not loaded"; null -> "" }
                Text("${m.id}: ${m.state}$loaded · context ${show(m.contextTokens)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (status.lanes.isNotEmpty()) {
            Text("Lanes (last 24 h)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            status.lanes.forEach { l ->
                Text(
                    "${l.name}: ${l.state}" + (l.model?.let { " · $it" } ?: "") +
                        " · ${show(l.calls24h)} calls, ${show(l.failed24h)} failed, ${show(l.cutPrompts24h)} cut, " +
                        "${show(l.escalated24h)} escalated · median ${show(l.medianSeconds, " s")}, p95 ${show(l.p95Seconds, " s")}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Text("Host", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(
            "CPU ${show(status.cpuPercent, "%")} · load ${if (status.load.isEmpty()) "—" else status.load.joinToString(" ") { show(it) }} · " +
                "RAM ${show(status.memUsedMb)}/${show(status.memTotalMb, " MB")}",
            style = MaterialTheme.typography.bodySmall
        )
        status.gpus.forEach { g ->
            Text(
                "${g.name ?: "GPU"}: ${show(g.utilPercent, "%")} · VRAM ${show(g.vramUsedMb)}/${show(g.vramTotalMb, " MB")} · " +
                    "${show(g.powerW, " W")} · ${show(g.tempC, " °C")}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
