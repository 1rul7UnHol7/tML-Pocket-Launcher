package app.com.tmlpocket.feature.game

import android.content.Context
import android.os.Process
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
            val prev = HashMap<Int, Long>()
            var stall = 0
            while (true) {
                val sb = StringBuilder("== ${System.currentTimeMillis()}\n")
                var dxvkDelta = 0L
                var otherMax = 0L
                File("/proc/self/task").listFiles()
                    ?.sortedBy { it.name.toIntOrNull() ?: 0 }
                    ?.forEach { t ->
                        runCatching {
                            val tid = t.name.toInt()
                            val stat = File(t, "stat").readText()
                            val comm = stat.substring(stat.indexOf('(') + 1, stat.lastIndexOf(')'))
                            val f = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
                            val cpu = f[11].toLong() + f[12].toLong()
                            val wchan = runCatching { File(t, "wchan").readText().trim() }.getOrDefault("")
                            val delta = cpu - (prev.put(tid, cpu) ?: cpu)
                            if (comm.startsWith("dxvk-")) dxvkDelta += delta
                            else if (comm != "tml-thread-sampler" && delta > otherMax) otherMax = delta
                            sb.append("$tid $comm ${f[0]} cpu=$cpu $wchan\n")
                        }
                    }
                runCatching { out.appendText(sb.toString()) }
                stall = if (dxvkDelta == 0L && otherMax >= 90L) stall + 1 else 0
                if (stall >= 15) {
                    runCatching { out.appendText("== STALL DETECTED, sending SIGABRT for a tombstone\n") }
                    Process.sendSignal(Process.myPid(), 6)
                    stall = -1000000
                }
                Thread.sleep(1000)
            }
        }, "tml-thread-sampler").apply { isDaemon = true }.start()
    }
}
