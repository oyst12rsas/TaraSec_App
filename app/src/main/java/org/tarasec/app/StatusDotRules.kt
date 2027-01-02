package org.tarasec.app

import org.json.JSONObject

internal enum class DotState { GREEN, YELLOW, RED }

/** One row of the classic Gatekeeper status: the dot and the text shown next to it. */
internal data class StatusRow(val state: DotState, val text: String)

/**
 * Reads the classic Gatekeeper status fields the way Gatekeeper itself does
 * (taransvar html/gatekeeper/ajax/units_partners.php), so the app never shows a
 * red dot for a value Gatekeeper reads as healthy.
 */
internal object StatusDotRules {
    /** A finite number, or null when the field is absent, JSON null or not a number. */
    fun number(status: JSONObject, field: String): Double? {
        if (!status.has(field) || status.isNull(field)) return null
        val value = status.optDouble(field)
        return if (value.isFinite()) value else null
    }

    fun intervalDot(value: Double?, ok: Double, error: Double): DotState = when {
        value == null -> DotState.YELLOW
        value <= ok -> DotState.GREEN
        value < error -> DotState.YELLOW
        else -> DotState.RED
    }

    /**
     * dmesgOk says whether kernel log collection runs. dmesg is only the age of
     * the last kernel event: a quiet kernel has an old one, or none (null).
     */
    fun kernelLog(status: JSONObject): StatusRow {
        val age = number(status, "dmesg")?.toLong()
        val event = if (age == null) "no kernel event recorded" else "last kernel event $age seconds ago"
        return when (number(status, "dmesgOk")?.toInt()) {
            1 -> StatusRow(DotState.GREEN, "collection running; $event")
            null -> StatusRow(DotState.YELLOW, "collection not reported; $event")
            else -> StatusRow(DotState.RED, "collection worker not running")
        }
    }

    /**
     * rsyslog is "log:<1|0|n/a>,...,rsyslog:<state>,setup:<destinations joined by ^>".
     * log:n/a is sent by ordinary nodes (no gateway LOG rule), and the global DB
     * server sends rsyslog:n/a because it receives logs rather than forwarding them.
     */
    fun systemLogging(status: JSONObject, mainDbServer: String = MAIN_DB_SERVER): StatusRow {
        if (!status.has("rsyslog") || status.isNull("rsyslog")) return StatusRow(DotState.YELLOW, "Unknown")
        val data = status.optString("rsyslog").split(',').mapNotNull { item ->
            val parts = item.split(':', limit = 2)
            if (parts.size == 2) parts[0].trim() to parts[1].trim() else null
        }.toMap()
        val service = data["rsyslog"].orEmpty()
        val log = data["log"].orEmpty()
        val destinations = data["setup"].orEmpty().trimStart('@').split('^', '@')
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (service == "n/a") return StatusRow(DotState.GREEN, "not required here (receives logs)")
        val logApplicable = log != "n/a"
        val forwarding = service == "active" && destinations.isNotEmpty()
        val logOk = !logApplicable || log == "1"
        return when {
            destinations.isNotEmpty() && mainDbServer !in destinations ->
                StatusRow(DotState.YELLOW, "forwarding to ${destinations.joinToString()}, not to $mainDbServer")
            forwarding && logOk ->
                StatusRow(DotState.GREEN, "forwarding to ${destinations.joinToString()}" +
                    if (logApplicable) "; firewall logging on" else "")
            !forwarding -> StatusRow(DotState.YELLOW,
                if (service == "active") "rsyslog active, forwarding not set up" else "rsyslog ${service.ifEmpty { "state unknown" }}")
            else -> StatusRow(DotState.YELLOW, "forwarding set up; firewall LOG rule missing")
        }
    }

    const val MAIN_DB_SERVER = "100.68.126.0"
}
