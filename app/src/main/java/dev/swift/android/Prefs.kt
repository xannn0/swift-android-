package dev.swift.android

import android.content.Context

/** Small persisted launcher preferences. (The Rust `Settings` file takes over once its JNI API exists.) */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("swift", Context.MODE_PRIVATE)

    /** "auto", "gl4es", "krypton" or "mobileglues" */
    var renderer: String
        get() = sp.getString("renderer", "auto") ?: "auto"
        set(v) = sp.edit().putString("renderer", v).apply()

    /** "auto", "low_end", "balanced" or "high_performance" */
    var profile: String
        get() = sp.getString("profile", "auto") ?: "auto"
        set(v) = sp.edit().putString("profile", v).apply()

    /** 0 = let Swift recommend the heap */
    var maxHeapMb: Int
        get() = sp.getInt("max_heap_mb", 0)
        set(v) = sp.edit().putInt("max_heap_mb", v).apply()

    /** Update check cache: when it last ran and the GitHub releases JSON it got, so opening the app often doesn't re-ask. */
    var lastUpdateCheck: Long
        get() = sp.getLong("update_checked_at", 0L)
        set(v) = sp.edit().putLong("update_checked_at", v).apply()

    var cachedReleases: String
        get() = sp.getString("update_releases", "") ?: ""
        set(v) = sp.edit().putString("update_releases", v).apply()

    /** Mod loader chosen in Download > Mod ("fabric", "quilt", "forge", "neoforge"). */
    var contentLoader: String
        get() = sp.getString("content_loader", "fabric") ?: "fabric"
        set(v) = sp.edit().putString("content_loader", v).apply()

    fun accounts(): List<Account> = try {
        val arr = org.json.JSONArray(sp.getString("accounts", "[]"))
        (0 until arr.length()).map { val o = arr.getJSONObject(it); Account(o.getString("id"), o.getString("name"), o.getString("kind")) }
    } catch (e: Exception) { emptyList() }

    private fun saveAccounts(list: List<Account>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(org.json.JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind)) }
        sp.edit().putString("accounts", arr.toString()).apply()
    }

    var selectedAccountId: String?
        get() = sp.getString("selected_account", null)
        set(v) = sp.edit().putString("selected_account", v).apply()

    /** The selected account, or the first one if the selection is missing. */
    fun selectedAccount(): Account? = accounts().let { l -> l.firstOrNull { it.id == selectedAccountId } ?: l.firstOrNull() }

    /** Adds an offline account. Returns an error message, or null on success. */
    fun addOfflineAccount(name: String): String? {
        validateUsername(name)?.let { return it }
        val list = accounts()
        val id = offlineUuid(name)
        if (list.any { it.id == id }) return "That account already exists."
        saveAccounts(list + Account(id, name, "offline"))
        selectedAccountId = id
        return null
    }

    fun removeAccount(id: String) {
        val list = accounts().filterNot { it.id == id }
        saveAccounts(list)
        if (selectedAccountId == id) selectedAccountId = list.firstOrNull()?.id
    }
}

/** A locally stored account. Offline accounts hold no secrets: just a name and the UUID Minecraft derives from it. */
data class Account(val id: String, val name: String, val kind: String)

private val NAME_RE = Regex("^[A-Za-z0-9_]{3,16}$")

/** Validates a Minecraft username. Returns an error message, or null if it is valid. */
fun validateUsername(name: String): String? = when {
    name.length < 3 -> "At least 3 characters."
    name.length > 16 -> "At most 16 characters."
    !NAME_RE.matches(name) -> "Letters, digits and underscore only."
    else -> null
}

/** Same derivation vanilla uses for offline players: UUID v3 of "OfflinePlayer:<name>". */
fun offlineUuid(name: String): String =
    java.util.UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8)).toString()
