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
        var id: String, var label: String, var key: Int = -1, var mouse: Int = -1, var mode: Int = HOLD, var shape: Int = ROUND,
        var x: Float = 0.5f, var y: Float = 0.5f, var scale: Float = 1f, var visible: Boolean = true,
        var opacity: Float = 1f, var inGame: Boolean = true, var inMenu: Boolean = false, var aspect: Float = 1f,
    ) {
        fun copySpec(newId: String) = Spec(newId, label, key, mouse, mode, shape, (x + 0.05f).coerceAtMost(0.98f), (y + 0.06f).coerceAtMost(0.97f), scale, visible, opacity, inGame, inMenu, aspect)
    }

    /** null until the player first edits: the game then builds the default buttons. */
    var buttons: MutableList<Spec>? = null
    /** Positions saved by older versions (v0.5.3 to v0.5.11), used once to place the default buttons where the player had put them. */
    val legacy = HashMap<String, FloatArray>()  // name -> x, y, scale, visible(1/0)
    var opacity = 1f        // 0.2 .. 1
    var scale = 1f          // 0.7 .. 1.5, all buttons
    var sensitivity = 1.4f  // game pixels per touch pixel
    var longPressMs = 380   // how long to hold before attack is held (break blocks)
    var joystick = true     // floating move stick on the left; off = D-pad buttons like Pojav
    var hotbarNative = true // tap Minecraft's own hotbar (like Zalith/Pojav); off = number buttons
    var mouseSlide = true   // menus: drag moves a pointer and a tap clicks it (touchpad, like Zalith/Pojav); off = the finger is the cursor
    var pointerSpeed = 1.0f // how far the pointer moves per finger movement in slide mode (0.25 .. 3)
    var gestures = true     // tap to attack, hold to break; off = only the buttons act

    private val sp get() = ctx.getSharedPreferences("swift", Context.MODE_PRIVATE)

    private fun buttonsJson(list: List<Spec>): JSONArray {
        val a = JSONArray()
        for (b in list) a.put(JSONObject().put("id", b.id).put("l", b.label).put("k", b.key).put("m", b.mouse).put("md", b.mode)
            .put("sh", b.shape).put("x", b.x.toDouble()).put("y", b.y.toDouble()).put("s", b.scale.toDouble()).put("v", b.visible)
            .put("op", b.opacity.toDouble()).put("ig", b.inGame).put("im", b.inMenu).put("as", b.aspect.toDouble()))
        return a
    }

    fun save() {
        val e = sp.edit()
        val list = buttons
        if (list == null) e.remove("controls_buttons") else e.putString("controls_buttons", buttonsJson(list).toString())
        e.putFloat("controls_opacity", opacity).putFloat("controls_scale", scale).putFloat("controls_sens", sensitivity)
            .putInt("controls_longpress", longPressMs).putBoolean("controls_joystick", joystick).putBoolean("controls_hotbar", hotbarNative).putBoolean("controls_slide", mouseSlide).putFloat("controls_pspeed", pointerSpeed).putBoolean("controls_gestures", gestures).apply()
    }

    /** The layout as text the player can copy and share. */
    fun export(): String = JSONObject().put("swift_controls", 1).put("buttons", buttonsJson(buttons ?: emptyList())).toString()

    /** Replaces the buttons with a layout made by [export]. Returns the number of buttons, or -1 if the text isn't a layout. */
    fun import(text: String): Int = try {
        val o = JSONObject(text.trim())
        if (!o.has("swift_controls")) -1 else { val l = parseButtons(o.getJSONArray("buttons")); buttons = l; legacy.clear(); l.size }
    } catch (e: Exception) { -1 }

    fun resetPositions() { buttons = null; legacy.clear(); sp.edit().remove("controls_items").apply(); save() }

    companion object {
        const val HOLD = 0   // down while touched
        const val TAP = 1    // a quick press and release
        const val TOGGLE = 2 // tap to hold it down, tap again to let go
        const val HIDE_GUI = -2   // not a key: hides every other on-screen button
        const val TOGGLE_MOUSE = -3   // not a key: turns the touchpad mouse pointer on or off
        const val ROUND = 0; const val SQUARE = 1; const val TEXT = 2; const val RECT = 3
        val SHAPES = listOf("Round", "Rounded square", "Text only", "Rectangle")
        val MODES = listOf("Hold" to HOLD, "Tap" to TAP, "Toggle" to TOGGLE)

        /** Every key a button can send, by the name the player sees. */
        val KEYS: List<Pair<String, Int>> = buildList {
            add("Hide/show buttons" to HIDE_GUI); add("Toggle mouse pointer" to TOGGLE_MOUSE); add("Space" to 32); add("Left Shift" to 340); add("Left Ctrl" to 341); add("Left Alt" to 342); add("Tab" to 258)
            add("Enter" to 257); add("Escape" to 256); add("Backspace" to 259)
            for (c in 'A'..'Z') add("$c" to c.code)
            for (c in '0'..'9') add("$c" to c.code)
            for (i in 1..12) add("F$i" to 289 + i)
            add("Up" to 265); add("Down" to 264); add("Left" to 263); add("Right" to 262); add("/" to 47); add("," to 44); add("." to 46)
        }
        val MOUSE: List<Pair<String, Int>> = listOf("Mouse left" to 0, "Mouse right" to 1, "Mouse middle" to 2)

        fun parseButtons(a: JSONArray): MutableList<Spec> {
            val list = ArrayList<Spec>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val shape = if (o.has("sh")) o.optInt("sh", ROUND) else if (o.optBoolean("sq", false)) SQUARE else ROUND
                // Buttons saved before v0.6.0 had no menu setting: keep them in the game, and the Esc button in menus too.
                val old = !o.has("ig")
                list.add(Spec(o.getString("id"), o.optString("l", "?"), o.optInt("k", -1), o.optInt("m", -1), o.optInt("md", HOLD), shape,
                    o.getDouble("x").toFloat().coerceIn(0f, 1f), o.getDouble("y").toFloat().coerceIn(0f, 1f), o.optDouble("s", 1.0).toFloat().coerceIn(0.4f, 3f),
                    o.optBoolean("v", true), o.optDouble("op", 1.0).toFloat().coerceIn(0.1f, 1f), o.optBoolean("ig", true), o.optBoolean("im", old && o.optString("id") == "II"), o.optDouble("as", 1.0).toFloat().coerceIn(0.3f, 6f)))
            }
            return list
        }

        fun load(ctx: Context): ControlLayout {
            val l = ControlLayout(ctx.applicationContext)
            val sp = l.sp
            l.opacity = sp.getFloat("controls_opacity", 1f).coerceIn(0.2f, 1f)
            l.scale = sp.getFloat("controls_scale", 1f).coerceIn(0.7f, 1.5f)
            l.sensitivity = sp.getFloat("controls_sens", 1.4f).coerceIn(0.4f, 4f)
            l.longPressMs = sp.getInt("controls_longpress", 380).coerceIn(150, 900)
            l.gestures = sp.getBoolean("controls_gestures", true)
            l.joystick = sp.getBoolean("controls_joystick", true)
            l.hotbarNative = sp.getBoolean("controls_hotbar", true)
            l.mouseSlide = sp.getBoolean("controls_slide", true)
            l.pointerSpeed = sp.getFloat("controls_pspeed", 1f).coerceIn(0.25f, 3f)
            // v0.6.5 replaced the default layout with Zalith's. Layouts saved before that are dropped once, as the player asked.
            if (sp.getInt("controls_ver", 0) < 4) sp.edit().remove("controls_buttons").remove("controls_items").putBoolean("controls_joystick", true).putInt("controls_ver", 4).apply()
            l.joystick = sp.getBoolean("controls_joystick", true)
            try {
                val s = sp.getString("controls_buttons", null)
                if (s != null) {
                    l.buttons = parseButtons(JSONArray(s))
                } else {
                    val o = JSONObject(sp.getString("controls_items", "{}") ?: "{}")
                    for (k in o.keys()) {
                        val v = o.getJSONObject(k)
                        l.legacy[k] = floatArrayOf(v.getDouble("x").toFloat(), v.getDouble("y").toFloat(), v.optDouble("s", 1.0).toFloat(), if (v.optBoolean("v", true)) 1f else 0f)
                    }
                }
            } catch (e: Exception) { l.buttons = null; l.legacy.clear() }
            // v0.6.7 added a Mouse toggle button at the top right. Layouts saved earlier get it once, without touching the rest.
            if (sp.getInt("mouse_btn_added", 0) < 1) {
                l.buttons?.let { b -> if (b.none { it.key == TOGGLE_MOUSE }) b.add(Spec("MOUSE", "Mouse", TOGGLE_MOUSE, -1, TAP, RECT, 0.93f, 0.2f, 1.7f, true, 1f, true, true, 2.1f)) }
                sp.edit().putInt("mouse_btn_added", 1).apply(); if (l.buttons != null) l.save()
            }
            return l
        }
    }
}
