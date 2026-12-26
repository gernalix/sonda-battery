package io.github.gernalix.sonda.core

import java.io.InputStream

/**
 * Small streaming decoder for the public Trace / TracePacket fields used by Sonda.
 * Supports regular and compact sched_switch. No code, SQL or paths are accepted from a trace.
 * Field numbers follow protos/perfetto/trace in the Perfetto project.
 */
object Perfetto {
    private const val MAX_TRACE = 32 * 1024 * 1024
    private const val MAX_PACKET = 8 * 1024 * 1024

    val configuration = """
        duration_ms: 10000
        buffers { size_kb: 12288 fill_policy: RING_BUFFER }
        data_sources { config {
          name: "linux.ftrace"
          ftrace_config {
            ftrace_events: "sched/sched_switch"
            ftrace_events: "power/cpu_frequency"
            compact_sched { enabled: true }
          }
        } }
        data_sources { config {
          name: "linux.process_stats"
          process_stats_config { scan_all_processes_on_start: true record_thread_names: true }
        } }
        data_sources { config {
          name: "android.power"
          android_power_config { battery_poll_ms: 1000 collect_power_rails: true }
        } }
    """.trimIndent()

    fun read(input: InputStream, at: Long, origin: Origin = Origin.ADB): TraceSummary {
        val src = input.buffered()
        val state = State()
        var bytes = 0
        var packets = 0
        while (true) {
            val tag = src.read()
            if (tag < 0) break
            require(tag == 10) { "Attesa una traccia binaria Perfetto non compressa (.pftrace)." }
            var len = 0L
            var shift = 0
            while (true) {
                val n = src.read()
                require(n >= 0 && shift <= 28) { "Intestazione Perfetto incompleta." }
                len = len or ((n.toLong() and 127) shl shift)
                shift += 7
                if (n < 128) break
            }
            require(len <= MAX_PACKET) { "Pacchetto Perfetto troppo grande." }
            bytes += len.toInt() + 1 + shift / 7
            require(bytes <= MAX_TRACE && ++packets <= 300_000) { "Traccia troppo grande. Usa una cattura breve." }
            val packet = ByteArray(len.toInt())
            var offset = 0
            while (offset < len) {
                val n = src.read(packet, offset, packet.size - offset)
                require(n > 0) { "Traccia Perfetto interrotta." }
                offset += n
            }
            Wire(packet).fields { id, value ->
                when (id) {
                    1 -> state.bundle(value.message())
                    2 -> state.tree(value.message())
                    6 -> state.clock(value.message())
                    40 -> state.power(value.message())
                    50, 133 -> error("Usa una traccia Perfetto non compressa.")
                }
            }
        }
        return state.finish(at, origin)
    }

    private class Wire(val bytes: ByteArray, var pos: Int = 0, val end: Int = bytes.size) {
        var number = 0L
        private var start = 0
        private var size = -1
        private fun take(n: Int) {
            require(n >= 0 && n <= end - pos) { "Campo Perfetto troncato." }
            pos += n
        }
        fun int(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                require(pos < end) { "Valore Perfetto troncato." }
                val b = bytes[pos++].toInt() and 255
                value = value or ((b.toLong() and 127) shl shift)
                if (b < 128) return value
            }
            error("Valore Perfetto non valido.")
        }
        fun fields(f: (Int, Wire) -> Unit) {
            while (pos < end) {
                val tag = int().toInt()
                require(tag > 0) { "Campo Perfetto non valido." }
                size = -1
                number = 0L
                when (tag and 7) {
                    0 -> number = int()
                    1 -> { take(8); continue }
                    2 -> {
                        size = int().toInt()
                        start = pos
                        take(size)
                    }
                    5 -> { take(4); continue }
                    else -> error("Codifica Perfetto non supportata.")
                }
                f(tag ushr 3, this)
            }
        }
        fun message(): Wire {
            require(size >= 0) { "Tipo di campo Perfetto inatteso." }
            return Wire(bytes, start, start + size)
        }
        fun label(): String {
            require(size >= 0)
            return cleanLabel(String(bytes, start, minOf(size, 256), Charsets.UTF_8))
        }
    }

    private data class Task(val name: String, val uid: Int?)
    private data class Switch(val at: Long, val next: Int)
    private data class Meter(var first: Long, var last: Long, var at: Long, var broken: Boolean = false)

    private class State {
        private val processes = mutableMapOf<Int, Task>()
        private val groups = mutableMapOf<Int, Int>()
        private val names = mutableMapOf<Int, String>()
        private val holders = mutableMapOf<Int, Switch>()
        private val consumed = mutableMapOf<Int, Long>()
        private val railNames = mutableMapOf<Int, String>()
        private val energy = mutableMapOf<Int, Meter>()
        private var min = Int.MAX_VALUE
        private var max = 0
        private var first = Long.MAX_VALUE
        private var last = 0L
        private var switches = 0L
        private var incomplete = false
        private var wallOffsetNs: Long? = null
        private var reliableClock = true

        /** Align kernel boot time to wall time only when a paired Perfetto ClockSnapshot exists. */
        fun clock(data: Wire) {
            var real: Long? = null
            var boot: Long? = null
            data.fields { id, v ->
                if (id == 1) {
                    var type = 0
                    var stamp = 0L
                    var multiplier = 1L
                    var relative = false
                    v.message().fields { key, item ->
                        when (key) {
                            1 -> type = item.number.toInt()
                            2 -> stamp = item.number
                            3 -> relative = item.number != 0L
                            4 -> multiplier = item.number
                        }
                    }
                    if (!relative && multiplier > 0 && stamp in 1..Long.MAX_VALUE / multiplier) {
                        if (type == 1) real = stamp * multiplier
                        if (type == 6) boot = stamp * multiplier
                    }
                }
            }
            val utc = real ?: return
            val uptime = boot ?: return
            if (utc / 1_000_000 !in 946684800000L..4102444800000L || uptime > utc) return
            val offset = utc - uptime
            val existing = wallOffsetNs
            if (existing != null && kotlin.math.abs(existing - offset) > 1_000_000_000L) reliableClock = false
            if (existing == null) wallOffsetNs = offset
        }

        fun tree(data: Wire) {
            data.fields { id, field ->
                if (id !in 1..2) return@fields
                var pid = 0
                var tgid = 0
                var uid: Int? = null
                var name = ""
                field.message().fields { key, v ->
                    when {
                        key == 1 -> pid = v.number.toInt()
                        id == 1 && key == 3 && name.isEmpty() -> name = v.label().substringBefore(' ').substringAfterLast('/')
                        id == 1 && key == 5 -> uid = v.number.toInt()
                        id == 2 && key == 2 -> name = v.label()
                        id == 2 && key == 3 -> tgid = v.number.toInt()
                    }
                }
                if (pid <= 0) return@fields
                if (id == 1) processes[pid] = Task(name, uid)
                else {
                    if (tgid > 0) groups[pid] = tgid
                    if (name.isNotBlank()) names[pid] = name
                }
                require(groups.size + processes.size + names.size < 100_000) { "Troppi thread." }
            }
        }

        fun bundle(data: Wire) {
            var cpu = 0
            var lost = false
            // Protobuf fields can arrive in any order, including lost_events after the events.
            Wire(data.bytes, data.pos, data.end).fields { id, v ->
                if (id == 1) cpu = v.number.toInt()
                if ((id == 3 && v.number != 0L) || id == 8) lost = true
                if (id == 5 && v.number != 0L) reliableClock = false
            }
            require(cpu in 0..255)
            if (lost) {
                incomplete = true
                holders.remove(cpu)
            }
            data.fields { id, v ->
                when (id) {
                    2 -> event(cpu, v.message())
                    4 -> compact(cpu, v.message())
                }
            }
        }

        private fun event(cpu: Int, event: Wire) {
            var ts = 0L
            var next = -1
            var previous: Int? = null
            var task = ""
            event.fields { id, v ->
                when (id) {
                    1 -> ts = v.number
                    4 -> v.message().fields { key, item ->
                        when (key) {
                            2 -> previous = item.number.toInt()
                            5 -> task = item.label()
                            6 -> next = item.number.toInt()
                        }
                    }
                    11 -> v.message().fields { key, item ->
                        if (key == 1 && item.number in 1..20_000_000L) {
                            min = minOf(min, item.number.toInt())
                            max = maxOf(max, item.number.toInt())
                        }
                    }
                }
            }
            if (next >= 0) switch(cpu, ts, next, task, previous)
        }

        private fun compact(cpu: Int, data: Wire) {
            val table = mutableListOf<String>()
            var times: Wire? = null
            var pids: Wire? = null
            var comms: Wire? = null
            data.fields { id, v ->
                when (id) {
                    1 -> times = v.message()
                    3 -> pids = v.message()
                    5 -> {
                        require(table.size < 65536)
                        table.add(v.label())
                    }
                    6 -> comms = v.message()
                }
            }
            val t = times ?: return
            val p = pids ?: error("Traccia priva degli ID dei thread.")
            val c = comms
            var ts = 0L
            while (t.pos < t.end) {
                ts += t.int()
                val name = if (c != null && c.pos < c.end) table.getOrNull(c.int().toInt()) else null
                switch(cpu, ts, p.int().toInt(), name.orEmpty(), null)
            }
            require(p.pos == p.end) { "Eventi CPU incoerenti." }
        }

        private fun switch(cpu: Int, ts: Long, next: Int, name: String, previous: Int?) {
            require(++switches <= 1_500_000 && ts >= 0 && next >= 0) { "Traccia CPU fuori limite." }
            val old = holders.put(cpu, Switch(ts, next))
            if (next > 0 && name.isNotEmpty()) names.putIfAbsent(next, name)
            require(names.size <= 50_000 && consumed.size <= 50_000) { "Troppi thread nella traccia." }
            first = minOf(first, ts)
            last = maxOf(last, ts)
            if (old == null) return
            val dt = ts - old.at
            if (dt !in 0..60_000_000_000L || (previous != null && previous != old.next)) {
                incomplete = true
                return
            }
            // TID 0 is the per-core idle task. Neither open boundary is guessed.
            if (old.next > 0 && dt > 0) consumed[old.next] = (consumed[old.next] ?: 0L) + dt
        }

        fun power(data: Wire) {
            data.fields { id, payload ->
                if (id != 1 && id != 2) return@fields
                var key = 0
                var name = ""
                var ts = 0L
                var value: Long? = null
                payload.message().fields { field, v ->
                    when {
                        field == 1 -> key = v.number.toInt()
                        id == 1 && field == 2 -> name = v.label()
                        id == 2 && field == 2 -> ts = v.number
                        id == 2 && field == 3 -> value = v.number
                    }
                }
                require(key in 0..4095) { "Indice di alimentazione non valido." }
                if (id == 1) railNames[key] = name
                value?.takeIf { it >= 0 }?.let {
                    val meter = energy.getOrPut(key) { Meter(it, it, ts) }
                    if (ts < meter.at || it < meter.last) meter.broken = true
                    meter.at = ts
                    meter.last = it
                }
            }
        }

        fun finish(at: Long, origin: Origin): TraceSummary {
            val threads = consumed.entries.sortedByDescending { it.value }.take(100).map { (tid, ns) ->
                val pid = groups[tid] ?: tid.takeIf { processes.containsKey(it) }
                val process = processes[pid]
                ThreadCpu(tid, pid, process?.name?.ifBlank { null }, names[tid] ?: "TID $tid", ns, process?.uid)
            }
            val rails = energy.mapNotNull { (key, m) ->
                if (m.broken || m.last <= m.first) null
                else Rail(railNames[key]?.ifBlank { null } ?: "Rail $key", m.last - m.first)
            }.sortedByDescending { it.energyUws }
            require(threads.isNotEmpty() || rails.isNotEmpty()) {
                "Nessun intervallo CPU o contatore energetico leggibile. Abilita sched_switch."
            }
            val offset = wallOffsetNs?.takeIf { reliableClock && first < last && it <= Long.MAX_VALUE - last }
            return TraceSummary(
                at, origin, if (first < last) last - first else 0, threads,
                min.takeIf { max > 0 }, max.takeIf { it > 0 }, rails, incomplete,
                consumed.values.sum(), switches, holders.size,
                offset?.let { (first + it) / 1_000_000 }, offset?.let { (last + it) / 1_000_000 },
            )
        }
    }
}
