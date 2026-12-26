package io.github.gernalix.sonda

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class Window(val hours: Int = 24, val fixed: TimeRange? = null) {
    fun range(at: Long) = fixed ?: TimeRange(at - hours * HOUR, at)
}
data class Dashboard(
    val now: Sample,
    val window: Window,
    val range: TimeRange,
    val prefs: Preferences,
    val data: ArchiveData,
    val discharge: Discharge,
    val anomaly: Comparison?,
    val rankings: Map<Origin, Ranking>,
    val cycles: Map<Origin, Ranking>,
    val foreground: List<Foreground>,
    val labels: Map<String, String>,
    val permission: Boolean,
    val bridge: BridgeState,
    val studies: Map<Long, StudyReport>,
    val demo: Boolean = false,
) {
    fun label(user: Consumer) = user.packages.singleOrNull()?.let { labels[it] } ?: user.title
    val bestRank get() = rankings.values.filter { it.rows.isNotEmpty() }.maxByOrNull { it.range?.end ?: 0L }
    val lastCycle get() = cycles.values.maxByOrNull { it.range?.end ?: 0L }
}

fun analyze(
    live: Sample, window: Window, range: TimeRange, prefs: Preferences, data: ArchiveData,
    foreground: List<Foreground>, labels: Map<String, String>, permission: Boolean,
    bridge: BridgeState, demo: Boolean,
): Dashboard {
    val history = intervals(data.snapshots)
    val available = data.snapshots.groupBy { it.origin }
    return Dashboard(
        live, window, range, prefs, data,
        discharge(data.samples, range), batteryComparison(data.samples, range),
        available.mapValues { rank(history, range, origin = it.key) },
        available.mapValues { rank(history, range, it.value.last()) },
        foreground, labels, permission, bridge,
        data.studies.associate { it.id to studyReport(it, data.runs, data.studySamples) }, demo,
    )
}

fun demoDashboard(at: Long, window: Window = Window()): Dashboard {
    val data = Example.create(at)
    return analyze(data.samples.last(), window, window.range(at),
        Preferences(true, 15, Place.HOME, true), data, Example.foreground, Example.labels, true,
        BridgeState.AVAILABLE, true)
}

class SondaModel(application: Application) : AndroidViewModel(application) {
    private val repo = (application as SondaApp).repository
    private val mutex = Mutex()
    private var window = Window()
    private var demoAt: Long? = null
    private val _state = MutableStateFlow<Dashboard?>(null)
    val state = _state.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _initialError = MutableStateFlow(false)
    val initialError = _initialError.asStateFlow()
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            repo.backgroundChange.drop(1).collect { reload() }
        }
    }

    private suspend fun calculate(): Dashboard {
        val preview = demoAt
        if (preview != null) return demoDashboard(preview, window)
        val live = repo.instant()
        val range = window.range(live.time)
        val data = repo.load(range)
        val access = repo.reader.usageAllowed()
        val foreground = if (access) repo.reader.foreground(range) else emptyList()
        val packages = (data.snapshots.takeLast(4).flatMap { item -> item.consumers.flatMap { it.packages } } +
            foreground.map { it.packageName }).toSet()
        return analyze(live, window, range, repo.preferences(), data, foreground, repo.reader.labels(packages),
            access, repo.diagnostics.status(), false)
    }

    private fun update(operation: String? = null, block: suspend () -> String? = { null }) {
        viewModelScope.launch(Dispatchers.IO) {
            mutex.withLock {
                _busy.value = operation
                try {
                    val message = block()
                    _state.value = calculate()
                    _initialError.value = false
                    if (message != null) messages.send(message)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (_state.value == null) _initialError.value = true
                    messages.send(when (e) {
                        is IOException -> "Lettura o scrittura interrotta. Verifica il file e riprova."
                        is SecurityException -> "Accesso negato. Controlla le autorizzazioni della fonte."
                        is IllegalArgumentException, is IllegalStateException ->
                            e.message?.takeIf { it.length in 4..145 && it.firstOrNull()?.isUpperCase() == true }
                                ?: "Dati non validi o non disponibili."
                        else -> "Operazione non riuscita. Controlla la fonte e riprova."
                    })
                } finally {
                    _busy.value = null
                }
            }
        }
    }

    private fun real(operation: String, block: suspend () -> String?) = update(operation) {
        if (demoAt == null) block() else "Esci dalla demo per usare i dati del telefono."
    }

    fun reload() = update()
    fun resume() = update {
        if (demoAt == null) repo.resume()
        null
    }
    fun refreshLive() {
        if (state.value?.demo != false || mutex.isLocked) return
        viewModelScope.launch(Dispatchers.IO) {
            val current = _state.value ?: return@launch
            val live = runCatching { repo.instant() }.getOrNull() ?: return@launch
            _state.compareAndSet(current, current.copy(now = live, bridge = repo.diagnostics.status()))
        }
    }

    fun message(text: String) { messages.trySend(text) }
    fun demo(enable: Boolean) = update {
        demoAt = if (enable) System.currentTimeMillis() else null
        window = Window()
        null
    }
    fun select(value: Window) = update {
        window = value
        null
    }

    fun configure(value: Preferences) = real("Aggiorno le impostazioni") {
        repo.configure(value)
        null
    }
    fun record() = real("Registro una lettura") {
        repo.record()
        if (window.fixed != null) window = Window()
        "Lettura salvata sul telefono."
    }
    fun capture() = real("Leggo i contatori di Android") {
        val snapshot = repo.capture()
        window = Window()
        "Salvati ${snapshot.consumers.size} UID. Trovi il ciclo in Analisi."
    }
    fun trace() = real("Traccia Perfetto in corso · 10 s") {
        val trace = repo.trace()
        "Traccia salvata · ${trace.threads.size} thread in evidenza."
    }
    fun importFile(uri: Uri, trace: Boolean) = real("Analizzo il file sul dispositivo") {
        val timestamp = repo.importReport(uri, trace)
        if (!trace) {
            window = if (timestamp < System.currentTimeMillis() - DAY || timestamp > System.currentTimeMillis())
                Window(fixed = TimeRange(timestamp - DAY, timestamp)) else Window()
        }
        if (trace) "Traccia importata. Apri Tracce CPU per esaminarla."
        else "Report importato. Apri Analisi per vedere il ciclo."
    }
    fun export(uri: Uri) = real("Creo il database SQLite") {
        repo.export(uri, window)
        "Archivio SQLite esportato."
    }
    fun addStudy(title: String, a: String, b: String, minutes: Int) = real("Creo la prova") {
        repo.newStudy(title, a, b, minutes)
        "Prova creata. Prepara la prima configurazione."
    }
    fun start(id: Long, variant: Variant) = real("Avvio la sessione") {
        repo.start(id, variant)
        "Sessione $variant avviata."
    }
    fun end(cancel: Boolean) = real("Termino la sessione") {
        repo.end(cancel)
        if (cancel) "Sessione annullata." else "Sessione salvata."
    }
    fun deleteStudy(id: Long) = real("Elimino la prova") {
        repo.deleteStudy(id)
        "Prova eliminata."
    }
    fun clear() = real("Elimino lo storico") {
        repo.clear()
        window = Window()
        "Dati locali eliminati e monitoraggio disattivato."
    }
}
