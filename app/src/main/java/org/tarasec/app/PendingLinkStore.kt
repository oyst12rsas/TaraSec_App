package org.tarasec.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** An address entered under "Add a unit or server" that is not linked yet. */
data class PendingLink(val address: String, val name: String = "")

/**
 * Addresses stay listed in My units from the moment they are entered until the owner
 * removes them or linking completes, so an unfinished link (sign-in, approval, a node
 * that is offline) is never lost. Pure list rules, kept apart from storage for tests.
 */
object PendingLinkRules {
    const val MAX = 50

    fun key(address: String): String = address.trim().trimEnd('/').lowercase()

    fun add(list: List<PendingLink>, address: String, name: String = ""): List<PendingLink> {
        val trimmed = address.trim().trimEnd('/')
        if (trimmed.isEmpty()) return list
        val existing = list.firstOrNull { key(it.address) == key(trimmed) }
        val entry = PendingLink(existing?.address ?: trimmed, name.trim().ifEmpty { existing?.name.orEmpty() })
        return (list.filter { key(it.address) != key(trimmed) } + entry).takeLast(MAX)
    }

    fun remove(list: List<PendingLink>, address: String): List<PendingLink> =
        list.filter { key(it.address) != key(address) }

    /** Entries whose address is not already one of the linked or managed origins. */
    fun visible(list: List<PendingLink>, linked: Collection<String>, origin: (String) -> String?): List<PendingLink> {
        val done = linked.map(::key).toSet()
        return list.filter { key(origin(it.address) ?: it.address) !in done && key(it.address) !in done }
    }
}

object PendingLinkStore {
    private const val PREFS = "tarasec_pending_links"
    private const val KEY = "pending_links_v1"

    fun load(context: Context): List<PendingLink> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                o.optString("address").takeIf { it.isNotBlank() }?.let { PendingLink(it, o.optString("name")) }
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(context: Context, list: List<PendingLink>) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("address", it.address).put("name", it.name)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun add(context: Context, address: String, name: String = "") = save(context, PendingLinkRules.add(load(context), address, name))

    fun remove(context: Context, address: String) = save(context, PendingLinkRules.remove(load(context), address))
}
