package dev.swift.android

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Process
import java.io.File

/**
 * Runs Java in a separate process (`:jvm`) and writes the outcome to `<log>.done`.
 * The process always ends itself afterwards, so every run starts clean.
 */
class JvmProbeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val home = intent?.getStringExtra(HOME)
        val log = intent?.getStringExtra(LOG)
        val args = intent?.getStringArrayListExtra(ARGS) ?: arrayListOf("-version")
        if (home == null || log == null) { stopSelf(); return START_NOT_STICKY }
        Thread {
            val result = NativeBridge.runJava(home, args, log)
            File("$log.done").writeText(result)
            Process.killProcess(Process.myPid())
        }.start()
        return START_NOT_STICKY
    }

    companion object {
        private const val HOME = "home"
        private const val LOG = "log"
        private const val ARGS = "args"

        /** Deletes the old result, then starts Java. Output goes to [log]; poll [resultFile] for the end. */
        fun start(ctx: Context, javaHome: String, log: File, args: List<String>) {
            log.parentFile?.mkdirs()
            log.delete(); resultFile(log).delete()
            ctx.startService(Intent(ctx, JvmProbeService::class.java)
                .putExtra(HOME, javaHome).putExtra(LOG, log.path).putStringArrayListExtra(ARGS, ArrayList(args)))
        }

        fun resultFile(log: File) = File(log.path + ".done")
    }
}
