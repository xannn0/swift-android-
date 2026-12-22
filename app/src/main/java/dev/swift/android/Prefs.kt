package dev.swift.android

import android.content.Context

/** Small persisted launcher preferences. (The Rust `Settings` file takes over once its JNI API exists.) */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("swift", Context.MODE_PRIVATE)

    /** "auto", "low_end", "balanced" or "high_performance" */
    var profile: String
        get() = sp.getString("profile", "auto") ?: "auto"
        set(v) = sp.edit().putString("profile", v).apply()

    /** 0 = let Swift recommend the heap */
    var maxHeapMb: Int
        get() = sp.getInt("max_heap_mb", 0)
        set(v) = sp.edit().putInt("max_heap_mb", v).apply()
}
