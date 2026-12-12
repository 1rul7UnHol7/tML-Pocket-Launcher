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
            var armed = false
            var stall = 0
            while (true) {
                val sb = StringBuilder("== ${System.currentTimeMillis()}\n")
                var dxvkTotal = 0L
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
                            if (comm.startsWith("dxvk-")) { dxvkTotal += cpu; dxvkDelta += delta }
                            else if (!comm.startsWith("tml-thread")) otherMax = maxOf(otherMax, delta)
                            sb.append("$tid $comm ${f[0]} cpu=$cpu $wchan\n")
                        }
                    }
                if (dxvkTotal > 300L) armed = true
                stall = if (armed && dxvkDelta <= 3L && otherMax >= 50L) stall + 1 else 0
                sb.append("## armed=$armed dxvkDelta=$dxvkDelta otherMax=$otherMax stall=$stall\n")
                runCatching { out.appendText(sb.toString()) }
                if (stall >= 8) {
                    runCatching { out.appendText("== STALL DETECTED, sending SIGABRT\n") }
                    Process.sendSignal(Process.myPid(), 6)
                    stall = -1000000
                }
                Thread.sleep(1000)
            }
        }, "tml-thread-sampler").apply { isDaemon = true }.start()
    }
}
