package dev.swift.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The player's touch-control layout: every on-screen button (where it sits as a fraction of the screen, its size, the key
 * or mouse button it sends, how it behaves), plus the global opacity, size and camera speed.
 * Stored in swift.xml, which the app backs up. Read by the game (other process) and written by the editor.
 */
class ControlLayout private constructor(private val ctx: Context) {
    /** One button. [key] is a GLFW key code, or -1 when it sends a mouse button ([mouse] 0 left, 1 right, 2 middle). */
    class Spec(
        var id: String, var label: String, var key: Int = -1, var mouse: Int = -1, var mode: Int = HOLD, var square: Boolean = false,
        var x: Float = 0.5f, var y: Float = 0.5f, var scale: Float = 1f, var visible: Boolean = true,
    )

    /** null until the player first edits: the game then builds the default buttons. */
    var buttons: MutableList<Spec>? = null
    /** Positions saved by older versions (v0.5.3 to v0.5.11), used once to place the default buttons where the player had put them. */
    val legacy = HashMap<String, FloatArray>()  // name -> x, y, scale, visible(1/0)
    var opacity = 1f        // 0.2 .. 1
    var scale = 1f          // 0.7 .. 1.5, all buttons
    var sensitivity = 1.4f  // game pixels per touch pixel

    private val sp get() = ctx.getSharedPreferences("swift", Context.MODE_PRIVATE)

    fun save() {
        val e = sp.edit()
        val list = buttons
        if (list == null) e.remove("controls_buttons") else {
            val a = JSONArray()
            for (b in list) a.put(JSONObject().put("id", b.id).put("l", b.label).put("k", b.key).put("m", b.mouse).put("md", b.mode)
                .put("sq", b.square).put("x", b.x.toDouble()).put("y", b.y.toDouble()).put("s", b.scale.toDouble()).put("v", b.visible))
            e.putString("controls_buttons", a.toString())
        }
        e.putFloat("controls_opacity", opacity).putFloat("controls_scale", scale).putFloat("controls_sens", sensitivity).apply()
    }

    fun resetPositions() { buttons = null; legacy.clear(); sp.edit().remove("controls_items").apply(); save() }

    companion object {
        const val HOLD = 0   // down while touched
        const val TAP = 1    // a quick press and release
        const val TOGGLE = 2 // tap to hold it down, tap again to let go
        val MODES = listOf("Hold" to HOLD, "Tap" to TAP, "Toggle" to TOGGLE)

        /** Every key a button can send, by the name the player sees. */
        val KEYS: List<Pair<String, Int>> = buildList {
            add("Space" to 32); add("Left Shift" to 340); add("Left Ctrl" to 341); add("Left Alt" to 342); add("Tab" to 258)
            add("Enter" to 257); add("Escape" to 256); add("Backspace" to 259)
            for (c in 'A'..'Z') add("$c" to c.code)
            for (c in '0'..'9') add("$c" to c.code)
            for (i in 1..12) add("F$i" to 289 + i)
            add("Up" to 265); add("Down" to 264); add("Left" to 263); add("Right" to 262); add("/" to 47); add("," to 44); add("." to 46)
        }
        val MOUSE: List<Pair<String, Int>> = listOf("Mouse left" to 0, "Mouse right" to 1, "Mouse middle" to 2)

        fun load(ctx: Context): ControlLayout {
            val l = ControlLayout(ctx.applicationContext)
            val sp = l.sp
            l.opacity = sp.getFloat("controls_opacity", 1f).coerceIn(0.2f, 1f)
            l.scale = sp.getFloat("controls_scale", 1f).coerceIn(0.7f, 1.5f)
            l.sensitivity = sp.getFloat("controls_sens", 1.4f).coerceIn(0.4f, 4f)
            try {
                val s = sp.getString("controls_buttons", null)
                if (s != null) {
                    val a = JSONArray(s); val list = ArrayList<Spec>()
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        list.add(Spec(o.getString("id"), o.optString("l", "?"), o.optInt("k", -1), o.optInt("m", -1), o.optInt("md", HOLD), o.optBoolean("sq", false),
                            o.getDouble("x").toFloat().coerceIn(0f, 1f), o.getDouble("y").toFloat().coerceIn(0f, 1f), o.optDouble("s", 1.0).toFloat().coerceIn(0.4f, 3f), o.optBoolean("v", true)))
                    }
                    l.buttons = list
                } else {
                    val o = JSONObject(sp.getString("controls_items", "{}") ?: "{}")
                    for (k in o.keys()) {
                        val v = o.getJSONObject(k)
                        l.legacy[k] = floatArrayOf(v.getDouble("x").toFloat(), v.getDouble("y").toFloat(), v.optDouble("s", 1.0).toFloat(), if (v.optBoolean("v", true)) 1f else 0f)
                    }
                }
            } catch (e: Exception) { l.buttons = null; l.legacy.clear() }
            return l
        }
    }
}
