package dev.swift.android

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Minecraft version list from Mojang's official manifest, cached on disk. */
object ManifestRepo {
    const val URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val FRESH_MS = 60L * 60 * 1000

    enum class Kind(val label: String) { Release("Release"), Snapshot("Snapshot"), AprilFools("April Fools"), Old("Old version") }

    data class GameVersion(val id: String, val kind: Kind, val date: String, val url: String, val sha1: String)

    /** [stale] is true when the network failed and the cached copy is shown instead. */
    data class Loaded(val versions: List<GameVersion>, val stale: Boolean, val error: String?)

    // Mojang files April Fools versions as plain "snapshot"s, so they are recognised by id.
    // This list is what is known today and will miss future ones.
    private val aprilFools = setOf(
        "15w14a", "1.RV-Pre1", "3D Shareware v1.34", "20w14infinite", "22w13oneblockatatime",
        "23w13a_or_b", "24w14potato", "25w14craftmine",
    )

    fun parse(json: String): List<GameVersion> {
        val arr = JSONObject(json).getJSONArray("versions")
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val id = o.getString("id")
            val kind = when (o.getString("type")) {
                "release" -> Kind.Release
                "snapshot" -> if (id in aprilFools) Kind.AprilFools else Kind.Snapshot
                else -> Kind.Old
            }
            GameVersion(id, kind, o.optString("releaseTime").take(10), o.optString("url"), o.optString("sha1"))
        }
    }

    /** Blocking. Call from a background thread. */
    fun load(cache: File, forceRefresh: Boolean): Loaded {
        val cached = runCatching { if (cache.isFile) cache.readText() else null }.getOrNull()
        val fresh = cached != null && System.currentTimeMillis() - cache.lastModified() < FRESH_MS
        if (cached != null && fresh && !forceRefresh) {
            runCatching { return Loaded(parse(cached), stale = false, error = null) }
        }
        return try {
            val text = download()
            val versions = parse(text) // validate before it replaces the cache
            cache.parentFile?.mkdirs()
            val tmp = File(cache.path + ".part")
            tmp.writeText(text)
            if (!tmp.renameTo(cache)) { cache.delete(); tmp.renameTo(cache) }
            Loaded(versions, stale = false, error = null)
        } catch (e: Exception) {
            val fallback = cached?.let { runCatching { parse(it) }.getOrNull() }
            if (fallback != null) Loaded(fallback, stale = true, error = e.message ?: "network error")
            else Loaded(emptyList(), stale = false, error = e.message ?: "network error")
        }
    }

    private fun download(): String {
        val c = (URL(URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("User-Agent", "SwiftAndroid")
        }
        try {
            if (c.responseCode != 200) throw java.io.IOException("Mojang returned HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
