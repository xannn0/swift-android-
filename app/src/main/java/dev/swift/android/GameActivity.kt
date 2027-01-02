package dev.swift.android

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Process
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * Starts the selected Minecraft version in the `:jvm` process, drawing into a SurfaceView through libpojavexec.
 * EXPERIMENTAL. Touch controls and a hardware keyboard drive the game through [GameControls]. The live log is shown
 * until the game starts drawing, then it hides; the menu button (top centre) can bring it back or copy it. Back closes the game.
 */
class GameActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var text: TextView
    private lateinit var log: File
    private var started = false
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var finished = false
    private val classFile get() = File(filesDir, "logs/classload.log")
    private var lastLogLen = -1L
    private var lastGrowth = 0L
    private var stallReported = false
    private var instanceDir: File? = null
    private lateinit var controls: GameControls

    /** Newer Minecraft versions write their log only to the instance's logs/latest.log, not to the console. */
    private fun gameLogTail(chars: Int): String? =
        instanceDir?.let { File(it, "logs/latest.log") }?.takeIf { it.isFile }?.let { runCatching { it.readText().takeLast(chars) }.getOrNull() }
    private fun classTail(n: Int): String? = runCatching { classFile.readLines().let { "${it.size} classes loaded; last: " + it.takeLast(n).joinToString(" | ") } }.getOrNull()
    private var logPinned = false
    private lateinit var fps: TextView
    private lateinit var menu: LinearLayout
    private var lastFrames = 0L
    private var lastFrameTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val root = FrameLayout(this)
        root.addView(SurfaceView(this).also { it.holder.addCallback(this) }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        controls = GameControls(this)
        root.addView(controls, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // The log is display-only: it must never take touches away from the game controls underneath it.
        text = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); textSize = 11f; typeface = Typeface.MONOSPACE
            setPadding(24, 16, 24, 16); text = "Starting Minecraft…"
            isClickable = false; isFocusable = false; isLongClickable = false
        }
        root.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.TOP))
        val dp = resources.displayMetrics.density
        fps = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; typeface = Typeface.DEFAULT_BOLD; text = "☰  FPS: 0"
            setBackgroundColor(0x66000000); setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { toggleMenu() }
        }
        root.addView(fps, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = (6 * dp).toInt() })
        menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(0xEE101826.toInt()); setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            fun row(label: String, on: () -> Unit) = addView(TextView(context).apply {
                this.text = label; setTextColor(Color.WHITE); textSize = 14f
                setBackgroundColor(0xFF1E2A40.toInt()); setPadding((16 * dp).toInt(), (11 * dp).toInt(), (16 * dp).toInt(), (11 * dp).toInt())
                setOnClickListener { on() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * dp).toInt() })
            addView(TextView(context).apply { this.text = "Game menu"; setTextColor(0xFF7FB2FF.toInt()); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(0, 0, 0, (8 * dp).toInt()) })
            row("Show / hide log") { logPinned = true; text.alpha = if (text.alpha > 0.5f) 0f else 1f; text.visibility = View.VISIBLE; menu.visibility = View.GONE }
            row("Copy full log") { copyLog(); menu.visibility = View.GONE }
            row("Resume") { menu.visibility = View.GONE }
            row("Close game") { finish() }
        }
        root.addView(menu, FrameLayout.LayoutParams((240 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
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
        val lwjgl = LwjglPick.forVersion(File(filesDir, "game"), version)
        val lwjglJars = File(components, "$lwjgl/jars")
        val natives = File(components, "$lwjgl/natives").path
        if (!File(components, "$lwjgl/.complete").isFile) { fail("This version needs ${LwjglPick.number(lwjgl).let { "LWJGL $it" }}. Install it in Settings > Renderer, then try again."); return }
        val nativeLibs = applicationInfo.nativeLibraryDir
        val instance = File(filesDir, "instances/$version").also { it.mkdirs() }
        instanceDir = instance
        controls.optionsFile = File(instance, "options.txt")
        val tmp = File(cacheDir, "jvm-tmp").also { it.mkdirs() }
        log.parentFile?.mkdirs(); log.delete()
        val crashFile = File(filesDir, "logs/game-crash.log").also { it.delete() }
        classFile.delete()
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        log.writeText("[swift] Swift Android $ver, Minecraft $version\n")
        if (account == null) { fail("No account selected."); return }

        // Android LWJGL first. lwjglx is the LWJGL 2 compatibility layer and is only wanted by old versions.
        val jars = listOf("lwjgl.jar", "lwjgl-${LwjglPick.number(lwjgl)}-merged-modules.jar").map { File(lwjglJars, it).path } +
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
        log.appendText("[swift] renderer: ${renderer.label}, LWJGL ${LwjglPick.number(lwjgl)}\n")
        GameBridge.setGl4es(gl4es)
        GameBridge.setSurface(holder.surface)
        val openal = File(components, "openal-soft").walkTopDown().firstOrNull { it.name == "libopenal.so" }
        val jvmArgs = listOf(
            "-Xmx${heap}M", "-Xss1M", "-XX:ErrorFile=${crashFile.path}",
            // Records every class the JVM loads, so a silent stall can be traced to the exact point it stopped.
            "-Xlog:class+load=info:file=${classFile.path}:none",
            "-Djava.io.tmpdir=${tmp.path}", "-Duser.dir=${instance.path}", "-Djna.tmpdir=${tmp.path}",
            "-Dorg.lwjgl.librarypath=$natives",
            // Renderer environment: the runner turns -Dswift.env.NAME=VALUE into an environment variable before Java starts.
        ) + renderer.env(filesDir).map { (k, v) -> "-Dswift.env.$k=$v" } + listOf(
            "-Dorg.lwjgl.glfw.libname=$nativeLibs/libpojavexec.so",
            "-Dorg.lwjgl.opengl.libname=$gl4es",
            "-Dorg.lwjgl.system.allocator=system",
            "-XX:ActiveProcessorCount=${Runtime.getRuntime().availableProcessors()}",
            "-Dglfwstub.windowWidth=$width", "-Dglfwstub.windowHeight=$height", "-Dglfwstub.initEgl=false",
        ) + (if (openal != null) listOf("-Dorg.lwjgl.openal.libname=${openal.path}") else emptyList()) +
            File(natives, "libfreetype.so").takeIf { it.isFile }?.let { listOf("-Dorg.lwjgl.freetype.libname=${it.path}") }.orEmpty()
        // The version's own -Djava.library.path comes first in `launch`; ours adds the libraries LWJGL loads by name.
        val args = jvmArgs + launch.map { if (it.startsWith("-Djava.library.path=")) "$it:$nativeLibs" else it }
        // Never log the command: it carries the access token.
        log.appendText("[swift] java: $java\n[swift] heap: ${heap}M, window ${width}x$height, sound: ${if (openal != null) "OpenAL" else "off (install OpenAL in Settings > Renderer)"}\n[swift] starting…\n")
        Thread {
            val result = NativeBridge.runJava(java, args, log.path)
            // In the file, not only on screen: the screen redraws, the log is what gets copied.
            runCatching { log.appendText("\n[runner] $result\n") }
            finished = true
            ui.post { show() }
        }.start()
        poll()
    }

    private fun toggleMenu() { menu.visibility = if (menu.visibility == View.VISIBLE) View.GONE else View.VISIBLE }

    private fun copyLog() {
        val mg = File(filesDir, "mobileglues/latest.log").takeIf { it.isFile }?.let { runCatching { it.readText().takeLast(6000) }.getOrNull() }
        val gl = gameLogTail(8000)
        val full = runCatching { log.readText() }.getOrDefault("") + (classTail(5)?.let { "\n--- JVM: $it" } ?: "") +
            (if (gl != null) "\n--- Minecraft logs/latest.log (end) ---\n$gl" else "\n--- no Minecraft logs/latest.log ---") + (if (mg != null) "\n--- MobileGlues latest.log ---\n$mg" else "")
        (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Swift game log", full))
        android.widget.Toast.makeText(this, "Full log copied", android.widget.Toast.LENGTH_SHORT).show()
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
        val now = SystemClock.uptimeMillis(); val fr = GameBridge.frames.toLong()
        if (lastFrameTime != 0L && now > lastFrameTime) fps.text = "☰  FPS: ${((fr - lastFrames) * 1000 / (now - lastFrameTime))}"
        lastFrames = fr; lastFrameTime = now
        if (!finished && fr > 30 && !logPinned) text.alpha = 0f
        stallWatch(now, fr)
        if (!finished) ui.postDelayed({ poll() }, 500)
    }

    /** If Java says nothing for 20 seconds and nothing is drawn, write down where it is, so the log explains the stall. */
    private fun stallWatch(now: Long, frames: Long) {
        val len = log.length() + classFile.length()
        if (len != lastLogLen) { lastLogLen = len; lastGrowth = now; return }
        if (finished || stallReported || frames > 0 || now - lastGrowth < 12_000) return
        stallReported = true
        val loaded = runCatching { classFile.readLines() }.getOrDefault(emptyList())
        val threads = runCatching { File("/proc/self/status").readLines().firstOrNull { it.startsWith("Threads:") } }.getOrNull()
        val crash = File(filesDir, "logs/game-crash.log").takeIf { it.isFile }?.let { runCatching { it.readLines().take(14).joinToString("\n") }.getOrNull() }
        log.appendText("[swift] STALL: no Java output for 12 s. ${loaded.size} classes loaded; last: ${loaded.takeLast(3).joinToString(" | ")}\n[swift] ${threads ?: "threads: ?"}\n" +
            (gameLogTail(2500)?.let { "[swift] Minecraft log (end):\n$it\n" } ?: "") +
            (if (crash != null) "[swift] hs_err:\n$crash\n" else "[swift] no JVM crash file\n"))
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

    // Back opens the game's pause menu (Escape) instead of leaving to the launcher.
    // "Close game" in the top menu is the way out.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        GameBridge.key(256, true)
        Handler(Looper.getMainLooper()).postDelayed({ GameBridge.key(256, false) }, 50)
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
