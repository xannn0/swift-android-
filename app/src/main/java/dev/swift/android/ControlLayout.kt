package dev.swift.android

import android.content.Context
import org.json.JSONObject

/**
 * The player's touch-control layout: where each button sits (as a fraction of the screen, so it survives other screen
 * sizes and rotation), its size, whether it is shown, and the global opacity, size and camera speed.
 * Stored in swift.xml, which the app backs up. Read by the game (other process) and written by the editor.
 */
class ControlLayout private constructor(private val ctx: Context) {
    class Item(var x: Float, var y: Float, var scale: Float = 1f, var visible: Boolean = true)

    val items = HashMap<String, Item>()
    var opacity = 1f        // 0.2 .. 1
    var scale = 1f          // 0.7 .. 1.5, all buttons
    var sensitivity = 1.4f  // game pixels per touch pixel

    private val sp get() = ctx.getSharedPreferences("swift", Context.MODE_PRIVATE)

    fun save() {
        val o = JSONObject()
        for ((k, v) in items) o.put(k, JSONObject().put("x", v.x.toDouble()).put("y", v.y.toDouble()).put("s", v.scale.toDouble()).put("v", v.visible))
        sp.edit().putString("controls_items", o.toString()).putFloat("controls_opacity", opacity).putFloat("controls_scale", scale)
            .putFloat("controls_sens", sensitivity).apply()
    }

    fun resetPositions() { items.clear(); save() }

    companion object {
        fun load(ctx: Context): ControlLayout {
            val l = ControlLayout(ctx.applicationContext)
            val sp = l.sp
            l.opacity = sp.getFloat("controls_opacity", 1f).coerceIn(0.2f, 1f)
            l.scale = sp.getFloat("controls_scale", 1f).coerceIn(0.7f, 1.5f)
            l.sensitivity = sp.getFloat("controls_sens", 1.4f).coerceIn(0.4f, 4f)
            try {
                val o = JSONObject(sp.getString("controls_items", "{}") ?: "{}")
                for (k in o.keys()) {
                    val v = o.getJSONObject(k)
                    l.items[k] = Item(v.getDouble("x").toFloat().coerceIn(0f, 1f), v.getDouble("y").toFloat().coerceIn(0f, 1f),
                        v.optDouble("s", 1.0).toFloat().coerceIn(0.5f, 2.5f), v.optBoolean("v", true))
                }
            } catch (e: Exception) { l.items.clear() }
            return l
        }
    }
}
