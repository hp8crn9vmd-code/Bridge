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
