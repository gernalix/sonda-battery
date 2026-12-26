package io.github.gernalix.sonda.data

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import io.github.gernalix.sonda.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.InputStream

enum class BridgeState { OFFLINE, NEEDS_PERMISSION, AVAILABLE, OLD, DENIED }

class Diagnostics(private val context: Context) {
    private val lock = Mutex()

    fun status() = runCatching {
        when {
            !Shizuku.pingBinder() -> BridgeState.OFFLINE
            Shizuku.isPreV11() || Shizuku.getVersion() < 12 -> BridgeState.OLD
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> BridgeState.AVAILABLE
            Shizuku.shouldShowRequestPermissionRationale() -> BridgeState.DENIED
            else -> BridgeState.NEEDS_PERMISSION
        }
    }.getOrDefault(BridgeState.OFFLINE)

    suspend fun battery(): Snapshot = withService(false) { BatteryCheckin.read(it.reader(), Origin.SHIZUKU) }
    suspend fun trace(): TraceSummary = withService(true) {
        Perfetto.read(it, System.currentTimeMillis(), Origin.SHIZUKU)
    }

    private suspend fun <T> withService(trace: Boolean, read: (InputStream) -> T): T = lock.withLock {
        check(status() == BridgeState.AVAILABLE) { "Avvia Shizuku e autorizza Sonda prima di acquisire." }
        val args = Shizuku.UserServiceArgs(ComponentName(context, ReadOnlyService::class.java))
            .daemon(false).processNameSuffix("sonda_reader").version(1)
        val ready = CompletableDeferred<IReadOnly>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) ready.complete(IReadOnly.Stub.asInterface(binder))
                else ready.completeExceptionally(IllegalStateException("Servizio non raggiungibile."))
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                ready.completeExceptionally(IllegalStateException("Shizuku disconnesso."))
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) { Shizuku.bindUserService(args, connection) }
            // A cold user service can take longer on a busy or power-limited device.
            val service = withTimeoutOrNull(35_000) { ready.await() }
                ?: error("Shizuku non risponde. Controlla che il servizio sia attivo.")
            withContext(Dispatchers.IO) {
                val fd = if (trace) service.trace() else service.battery()
                checkNotNull(fd) { "Acquisizione non disponibile." }
                ParcelFileDescriptor.AutoCloseInputStream(fd).use(read)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                runCatching { Shizuku.unbindUserService(args, connection, true) }
            }
        }
    }
}
