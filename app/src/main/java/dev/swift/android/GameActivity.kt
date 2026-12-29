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
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * Starts the selected Minecraft version in the `:jvm` process, drawing into a SurfaceView through libpojavexec.
 * EXPERIMENTAL: input and sound are not wired yet, so the game can be watched but not played. The live log is
 * shown on top; tap the log to hide or show it. Back closes the game.
 */
class GameActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var text: TextView
    private lateinit var log: File
    private var started = false
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val root = FrameLayout(this)
        root.addView(SurfaceView(this).also { it.holder.addCallback(this) }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        text = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); textSize = 11f; typeface = Typeface.MONOSPACE
            setPadding(24, 16, 24, 16); text = "Starting Minecraft…"
            setOnClickListener { alpha = if (alpha > 0.5f) 0.08f else 1f }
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
        val gl4es = File(components, "gl4es-114/lib/libgl4es_114.so").path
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
        GameBridge.setGl4es(gl4es)
        GameBridge.setSurface(holder.surface)
        val jvmArgs = listOf(
            "-Xmx${heap}M", "-Xss1M", "-XX:ErrorFile=${crashFile.path}",
            "-Djava.io.tmpdir=${tmp.path}",
            "-Dorg.lwjgl.librarypath=$natives",
            "-Dorg.lwjgl.glfw.libname=$nativeLibs/libpojavexec.so",
            "-Dorg.lwjgl.opengl.libname=$gl4es",
            "-Dorg.lwjgl.system.allocator=system",
            "-Dglfwstub.windowWidth=$width", "-Dglfwstub.windowHeight=$height", "-Dglfwstub.initEgl=false",
        )
        // The version's own -Djava.library.path comes first in `launch`; ours adds the libraries LWJGL loads by name.
        val args = jvmArgs + launch.map { if (it.startsWith("-Djava.library.path=")) "$it:$nativeLibs" else it }
        // Never log the command: it carries the access token.
        log.appendText("[swift] java: $java\n[swift] heap: ${heap}M, window ${width}x$height\n[swift] starting…\n")
        Thread {
            val result = NativeBridge.runJava(java, args, log.path)
            finished = true
            ui.post { show("\n[runner] $result") }
        }.start()
        poll()
    }

    private fun fail(msg: String) { log.appendText("[swift] $msg\n"); finished = true; show() }

    private fun show(extra: String = "") {
        val body = runCatching { log.readText() }.getOrDefault("").takeLast(2500)
        text.text = "$body$extra"
    }

    private fun poll() {
        if (isFinishing) return
        show()
        if (!finished) ui.postDelayed({ poll() }, 500)
    }

    override fun onDestroy() {
        super.onDestroy()
        // A JVM can't be restarted inside a process, so this process always ends with the screen.
        Process.killProcess(Process.myPid())
    }

    companion object { const val JAVA_HOME = "java_home"; const val VERSION = "version" }
}
