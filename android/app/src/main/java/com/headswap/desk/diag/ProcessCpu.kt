package com.headswap.desk.diag

import java.util.Locale

/** CPU time used so far by one of the app's processes (roadmap 2.5). */
data class ProcessCpu(val name: String, val pid: Int, val cpuMs: Long) {
    companion object {
        /** utime + stime (clock ticks) from the text of /proc/<pid>/stat; null when it cannot be parsed. */
        fun ticks(stat: String): Long? {
            // The command name may contain spaces and parentheses; the fixed fields start after the last ')'.
            val fields = stat.substringAfterLast(')', "").trim().split(Regex("\\s+"))
            if (fields.size < 13) return null
            val utime = fields[11].toLongOrNull() ?: return null
            val stime = fields[12].toLongOrNull() ?: return null
            return utime + stime
        }

        /** Thread or process name from /proc/<id>/stat (between the first '(' and the last ')'). */
        fun comm(stat: String): String? {
            val open = stat.indexOf('(')
            val close = stat.lastIndexOf(')')
            return if (open < 0 || close <= open) null else stat.substring(open + 1, close)
        }

        /**
         * The threads that used the most CPU between two snapshots (thread name -> CPU ms), as a share of one core.
         * Numbered pools ("binder:123_4", "pool-2-thread-7") are summed under one name with '#' for the numbers.
         */
        fun topThreads(start: Map<Int, Pair<String, Long>>, end: Map<Int, Pair<String, Long>>, wallMs: Long, limit: Int = 8): String {
            if (wallMs <= 0 || end.isEmpty()) return "?"
            val byName = HashMap<String, Long>()
            for ((tid, value) in end) {
                val (name, ms) = value
                val before = start[tid]?.takeIf { it.first == name }?.second ?: 0L
                byName.merge(name.replace(Regex("\\d+"), "#"), maxOf(0L, ms - before), Long::plus)
            }
            return byName.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(limit)
                .joinToString(" ") { "\"${it.key}\"=" + String.format(Locale.ROOT, "%.1f", it.value * 100.0 / wallMs) }
                .ifEmpty { "?" }
        }

        /** "app" for the main process, the part after ':' for the others (":delegated" -> "delegated"). */
        fun shortName(processName: String) = processName.substringAfter(':', "app")

        /**
         * Per-process CPU use between two samples, as a percentage of one core. A process absent from [start] (or with
         * a new pid) started during the session, so all of its time counts.
         */
        fun usage(start: List<ProcessCpu>, end: List<ProcessCpu>, wallMs: Long): String {
            if (wallMs <= 0 || end.isEmpty()) return "?"
            val before = start.associateBy { it.name to it.pid }
            return end.sortedBy { it.name }.joinToString(",") { p ->
                val used = p.cpuMs - (before[p.name to p.pid]?.cpuMs ?: 0L)
                shortName(p.name) + ":" + String.format(Locale.ROOT, "%.1f", maxOf(0L, used) * 100.0 / wallMs)
            }
        }
    }
}
