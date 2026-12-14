package com.volvasight.muvyn.desktop.bot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A role, person or channel on a server: its id, and the name it had when last seen (for showing it once it's gone). */
data class Named(val id: String, val name: String)

/** One server's rules: who is a DJ besides the owner, and where the bot answers (null = any channel). */
data class ServerRules(
    val djRoles: List<Named> = emptyList(),
    val djPeople: List<Named> = emptyList(),
    val onlyChannels: List<Named>? = null,
)

fun ServerRules.isDj(userId: String, roleIds: Set<String>, owners: Set<String>): Boolean =
    userId.isNotEmpty() && (userId in owners || djPeople.any { it.id == userId } || djRoles.any { it.id in roleIds })

/** "Only these" with none of its channels left on the server ([existing]) answers anywhere, so the bot never goes silent by accident. */
fun ServerRules.answersIn(channelId: String, existing: Set<String>): Boolean {
    val only = onlyChannels ?: return true
    if (only.none { it.id in existing }) return true
    return only.any { it.id == channelId }
}

/** The rules of every server, in their own small file next to the token. Not secret; never in backups. */
class BotRulesStore(private val file: File) {
    private val all: MutableMap<String, ServerRules> = load()
    private val _changes = MutableStateFlow(0)
    /** Goes up on every [set], so the page redraws. */
    val changes: StateFlow<Int> = _changes

    @Synchronized fun get(serverId: String): ServerRules = all[serverId] ?: ServerRules()

    @Synchronized fun set(serverId: String, rules: ServerRules) {
        if (rules == ServerRules()) all.remove(serverId) else all[serverId] = rules
        save()
        _changes.value++
    }

    private fun load(): MutableMap<String, ServerRules> = runCatching {
        val o = JSONObject(file.readText())
        o.keySet().associateWith { id ->
            val r = o.getJSONObject(id)
            ServerRules(names(r.optJSONArray("roles")), names(r.optJSONArray("people")), r.optJSONArray("channels")?.let(::names))
        }.toMutableMap()
    }.getOrElse { mutableMapOf() }

    private fun save() {
        val o = JSONObject()
        all.forEach { (id, r) ->
            o.put(id, JSONObject().put("roles", json(r.djRoles)).put("people", json(r.djPeople)).apply { r.onlyChannels?.let { put("channels", json(it)) } })
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file) || run { file.writeText(o.toString()); tmp.delete() }
    }

    private fun names(a: JSONArray?): List<Named> =
        if (a == null) emptyList() else (0 until a.length()).map { a.getJSONObject(it).let { n -> Named(n.getString("id"), n.optString("name")) } }

    private fun json(list: List<Named>) = JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name) })
}
