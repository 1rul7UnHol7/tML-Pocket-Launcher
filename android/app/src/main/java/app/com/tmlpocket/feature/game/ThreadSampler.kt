package app.com.tmlpocket.feature.game

import android.content.Context
import java.io.File

object ThreadSampler {
    @Volatile private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val shared = File("/storage/emulated/0/tML Pocket Launcher")
        val dir = if (shared.isDirectory && shared.canWrite()) shared
                  else (context.getExternalFilesDir(null) ?: context.filesDir)
        val out = File(dir, "thread-sampler.log")
        Thread({
            runCatching { out.writeText("") }
            while (true) {
                val sb = StringBuilder("== ${System.currentTimeMillis()}\n")
                File("/proc/self/task").listFiles()
                    ?.sortedBy { it.name.toIntOrNull() ?: 0 }
                    ?.forEach { t ->
                        runCatching {
                            val stat = File(t, "stat").readText()
                            val comm = stat.substring(stat.indexOf('(') + 1, stat.lastIndexOf(')'))
                            val f = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
                            val wchan = runCatching { File(t, "wchan").readText().trim() }.getOrDefault("")
                            sb.append("${t.name} $comm ${f[0]} cpu=${f[11].toLong() + f[12].toLong()} $wchan\n")
                        }
                    }
                runCatching { out.appendText(sb.toString()) }
                Thread.sleep(1000)
            }
        }, "tml-thread-sampler").apply { isDaemon = true }.start()
    }
}
