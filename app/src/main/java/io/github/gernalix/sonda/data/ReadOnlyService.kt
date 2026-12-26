package io.github.gernalix.sonda.data

import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import io.github.gernalix.sonda.core.Perfetto
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs in Shizuku's disposable user service. The binder accepts no command, script, path,
 * package name or other caller-controlled parameter. Neither operation resets Android stats.
 */
@Keep
class ReadOnlyService : IReadOnly.Stub() {
    override fun battery(): ParcelFileDescriptor = stream(false)
    override fun trace(): ParcelFileDescriptor = stream(true)

    override fun destroy() = exitProcess(0)

    private fun stream(trace: Boolean): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        thread(name = "sonda-reader") {
            val command = if (trace) listOf("/system/bin/perfetto", "--txt", "-c", "-", "-o", "-")
                else listOf("/system/bin/dumpsys", "-t", "25", "batterystats", "-c", "--charged")
            var process: java.lang.Process? = null
            try {
                val child = ProcessBuilder(command).start()
                process = child
                thread(isDaemon = true, name = "sonda-deadline") {
                    if (!child.waitFor(30, TimeUnit.SECONDS)) child.destroyForcibly()
                }
                // Do not mix error output with binary packets, or persist diagnostic text.
                thread(isDaemon = true, name = "sonda-stderr") {
                    runCatching { child.errorStream.use { input ->
                        val scratch = ByteArray(4096)
                        while (input.read(scratch) >= 0) Unit
                    } }
                }
                child.outputStream.use { if (trace) it.write(Perfetto.configuration.toByteArray()) }
                val out = ParcelFileDescriptor.AutoCloseOutputStream(write)
                child.inputStream.use { it.copyTo(out) }
                if (child.waitFor() == 0) out.close() else write.closeWithError("Lettura Android non disponibile.")
            } catch (_: Exception) {
                runCatching { write.closeWithError("Acquisizione interrotta.") }
            } finally {
                if (process?.isAlive == true) process.destroyForcibly()
                runCatching { write.close() }
            }
        }
        return read
    }
}
