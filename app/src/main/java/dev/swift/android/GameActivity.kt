package dev.swift.android

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * Starts the selected Minecraft version in the `:jvm` process, drawing into a SurfaceView through libpojavexec.
 * EXPERIMENTAL. Touch controls and a hardware keyboard drive the game through [GameControls]. The live log is shown
 * until the game starts drawing; tap it to dim or bring it back. Back closes the game.
 */
class GameActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var text: TextView
    private lateinit var log: File
    private var started = false
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var finished = false
    private var logPinned = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val root = FrameLayout(this)
        root.addView(SurfaceView(this).also { it.holder.addCallback(this) }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(GameControls(this), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        text = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); textSize = 11f; typeface = Typeface.MONOSPACE
            setPadding(24, 16, 24, 16); text = "Starting Minecraft…"
            setOnLongClickListener {
                val mg = File(filesDir, "mobileglues/latest.log").takeIf { it.isFile }?.let { runCatching { it.readText().takeLast(6000) }.getOrNull() }
                val full = runCatching { log.readText() }.getOrDefault("") + (if (mg != null) "\n--- MobileGlues latest.log ---\n$mg" else "")
                (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Swift game log", full))
                android.widget.Toast.makeText(this@GameActivity, "Full log copied", android.widget.Toast.LENGTH_SHORT).show()
                true
            }
            setOnClickListener { logPinned = alpha < 0.5f; alpha = if (alpha > 0.5f) 0.08f else 1f }
        }
        root.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.TOP))
        setContentView(root)
        log = File(filesDir, "logs/game.log")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (started) return
        started = true
        GameBridge.loadError?.let { text.text = "Game window library didn't load: $it"; return }
        val java = intent.getStringExtra(JAVA_HOME) ?: return
        val version = intent.getStringExtra(VERSION) ?: return
        val account = Prefs(this).selectedAccount()
        val components = File(filesDir, "components")
        val lwjglJars = File(components, "lwjgl-3.3.3/jars")
        val natives = File(components, "lwjgl-3.3.3/natives").path
        val nativeLibs = applicationInfo.nativeLibraryDir
        val instance = File(filesDir, "instances/$version").also { it.mkdirs() }
        val tmp = File(cacheDir, "jvm-tmp").also { it.mkdirs() }
        log.parentFile?.mkdirs(); log.delete()
        val crashFile = File(filesDir, "logs/game-crash.log").also { it.delete() }
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        log.writeText("[swift] Swift Android $ver, Minecraft $version\n")
        if (account == null) { fail("No account selected."); return }

        // Android LWJGL first. lwjglx is the LWJGL 2 compatibility layer and is only wanted by old versions.
        val jars = listOf("lwjgl.jar", "lwjgl-3.3.3-merged-modules.jar").map { File(lwjglJars, it).path } +
            (lwjglJars.listFiles()?.map { it.path }?.filter { it.endsWith(".jar") && !it.contains("lwjglx") && !it.contains("merged") && !it.endsWith("/lwjgl.jar") }?.sorted() ?: emptyList())
        val launch = try {
            NativeBridge.buildLaunch(JSONObject()
                .put("game_dir", File(filesDir, "game").path).put("version", version)
                .put("instance_dir", instance.path).put("natives_dir", natives)
                .put("lwjgl_jars", org.json.JSONArray(jars))
                .put("username", account.name).put("uuid", offlineUuid(account.name))
                .put("access_token", "0").put("user_type", "legacy")
                .put("width", width).put("height", height).put("launcher_version", ver))
        } catch (e: Exception) { fail("Can't build the launch command: ${e.message}"); return }

        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val totalMb = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / 1048576
        val heap = (totalMb * 2 / 5).coerceIn(768, 3072)
        val renderer = Renderer.choose(Prefs(this).renderer, version, components, Renderer.lowEnd(this, Prefs(this).profile))
        if (renderer == null) { fail("No graphics layer installed. Install one in Settings > Renderer."); return }
        val gl4es = renderer.file(components).path
        log.appendText("[swift] renderer: ${renderer.label}\n")
        GameBridge.setGl4es(gl4es)
        GameBridge.setSurface(holder.surface)
        val openal = File(components, "openal-soft").walkTopDown().firstOrNull { it.name == "libopenal.so" }
        val jvmArgs = listOf(
            "-Xmx${heap}M", "-Xss1M", "-XX:ErrorFile=${crashFile.path}",
            "-Djava.io.tmpdir=${tmp.path}", "-Duser.dir=${instance.path}", "-Djna.tmpdir=${tmp.path}", "-Djna.debug_load=true", "-Djna.debug_load.jna=true",
            "-Dorg.lwjgl.librarypath=$natives",
            // Renderer environment: the runner turns -Dswift.env.NAME=VALUE into an environment variable before Java starts.
        ) + renderer.env(filesDir).map { (k, v) -> "-Dswift.env.$k=$v" } + listOf(
            "-Dorg.lwjgl.glfw.libname=$nativeLibs/libpojavexec.so",
            "-Dorg.lwjgl.opengl.libname=$gl4es",
            "-Dorg.lwjgl.system.allocator=system",
            "-Dglfwstub.windowWidth=$width", "-Dglfwstub.windowHeight=$height", "-Dglfwstub.initEgl=false",
        ) + (if (openal != null) listOf("-Dorg.lwjgl.openal.libname=${openal.path}") else emptyList())
        // The version's own -Djava.library.path comes first in `launch`; ours adds the libraries LWJGL loads by name.
        val args = jvmArgs + launch.map { if (it.startsWith("-Djava.library.path=")) "$it:$nativeLibs" else it }
        // Never log the command: it carries the access token.
        log.appendText("[swift] java: $java\n[swift] heap: ${heap}M, window ${width}x$height, sound: ${if (openal != null) "OpenAL" else "off (install OpenAL in Settings > Renderer)"}\n[swift] starting…\n")
        Thread {
            val result = NativeBridge.runJava(java, args, log.path)
            finished = true
            ui.post { show("\n[runner] $result") }
        }.start()
        poll()
    }

    private fun fail(msg: String) { log.appendText("[swift] $msg\n"); finished = true; show() }

    private fun show(extra: String = "") {
        // Stack traces from the game bury the useful lines, so the overlay skips their "at ..." frames.
        // Long-press the log to copy the complete, unfiltered text.
        val all = runCatching { log.readText() }.getOrDefault("")
        val body = all.lineSequence().filterNot { it.trimStart().let { l -> l.startsWith("at ") || l.startsWith("... ") } }.joinToString("\n").takeLast(2500)
        text.text = "frames drawn: ${GameBridge.frames}\n$body$extra"
    }

    private fun poll() {
        if (isFinishing) return
        show()
        // Once the game is drawing, the log gets out of the way (tap its corner to bring it back).
        if (!finished && GameBridge.frames > 30 && !logPinned) text.alpha = 0f
        if (!finished) ui.postDelayed({ poll() }, 500)
    }

    // Hardware keyboard: the common keys, as real GLFW keys, plus typed characters for chat and signs.
    private fun glfwKey(code: Int): Int = when (code) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 65 + (code - KeyEvent.KEYCODE_A)
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 48 + (code - KeyEvent.KEYCODE_0)
        KeyEvent.KEYCODE_SPACE -> 32; KeyEvent.KEYCODE_ENTER -> 257; KeyEvent.KEYCODE_TAB -> 258; KeyEvent.KEYCODE_DEL -> 259
        KeyEvent.KEYCODE_ESCAPE -> 256; KeyEvent.KEYCODE_SHIFT_LEFT -> 340; KeyEvent.KEYCODE_CTRL_LEFT -> 341; KeyEvent.KEYCODE_ALT_LEFT -> 342
        KeyEvent.KEYCODE_DPAD_RIGHT -> 262; KeyEvent.KEYCODE_DPAD_LEFT -> 263; KeyEvent.KEYCODE_DPAD_DOWN -> 264; KeyEvent.KEYCODE_DPAD_UP -> 265
        KeyEvent.KEYCODE_SLASH -> 47; KeyEvent.KEYCODE_PERIOD -> 46; KeyEvent.KEYCODE_COMMA -> 44; KeyEvent.KEYCODE_MINUS -> 45
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 290 + (code - KeyEvent.KEYCODE_F1)
        else -> -1
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        val k = glfwKey(keyCode)
        if (k < 0) return super.onKeyDown(keyCode, event)
        GameBridge.key(k, true)
        val u = event.unicodeChar; if (u >= 32) GameBridge.char(u)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyUp(keyCode, event)
        val k = glfwKey(keyCode)
        if (k < 0) return super.onKeyUp(keyCode, event)
        GameBridge.key(k, false)
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        // A JVM can't be restarted inside a process, so this process always ends with the screen.
        Process.killProcess(Process.myPid())
    }

    companion object { const val JAVA_HOME = "java_home"; const val VERSION = "version" }
}
