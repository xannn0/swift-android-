package dev.swift.android

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Small GET helper for Modrinth's API. Only that host, only https. */
object Http {
    private const val ALLOWED = "https://api.modrinth.com/"

    /** Blocking. Modrinth asks every app to identify itself. */
    fun getModrinth(url: String, appVersion: String): String {
        if (!url.startsWith(ALLOWED)) throw IOException("Refusing to contact $url")
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 25_000
            setRequestProperty("User-Agent", "xannn0/swift-android-/$appVersion (Swift Android launcher)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (c.responseCode != 200) throw IOException("Modrinth returned HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
