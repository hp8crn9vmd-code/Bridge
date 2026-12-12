package com.headswap.desk

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import com.headswap.desk.aa.ThermalSource
import com.headswap.desk.diag.ProcessCpu
import java.io.File

/** Нагрев телефона из PowerManager: статус (API 29) и прогноз headroom на 10 с (API 30; на старых и без HAL - NaN). */
class PhoneThermal(ctx: Context) : ThermalSource {
    private val am = ctx.getSystemService(android.app.ActivityManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val battery = ctx.getSystemService(BatteryManager::class.java)

    override fun status(): Int = try {
        pm?.currentThermalStatus ?: 0
    } catch (_: Exception) {
        0
    }

    override fun headroom(): Float = if (Build.VERSION.SDK_INT < 30) Float.NaN else try {
        pm?.getThermalHeadroom(HEADROOM_FORECAST_S) ?: Float.NaN
    } catch (_: Exception) {
        Float.NaN
    }

    override fun batteryPercent(): Int = try {
        battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
    } catch (_: Exception) {
        -1
    }

    private val msPerTick by lazy { 1000.0 / Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1) }

    /**
     * The app's processes: those ActivityManager reports, plus any /proc entry owned by this UID (Android can leave
     * a service process out of runningAppProcesses).
     */
    override fun processCpu(): List<ProcessCpu> = try {
        val uid = android.os.Process.myUid()
        val names = HashMap<Int, String>()
        am?.runningAppProcesses.orEmpty().filter { it.uid == uid }.forEach { names[it.pid] = it.processName }
        File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.forEach { pid ->
            if (pid !in names && runCatching { Os.stat("/proc/$pid").st_uid == uid }.getOrDefault(false)) {
                val cmd = runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrNull()
                if (!cmd.isNullOrBlank()) names[pid] = cmd
            }
        }
        names.mapNotNull { (pid, name) ->
            val ticks = runCatching { ProcessCpu.ticks(File("/proc/$pid/stat").readText()) }.getOrNull()
            ticks?.let { ProcessCpu(name, pid, (it * msPerTick).toLong()) }
        }
    } catch (_: Exception) {
        emptyList()
    }

    override fun threadCpu(): Map<Int, Pair<String, Long>> = try {
        File("/proc/self/task").list().orEmpty().mapNotNull { it.toIntOrNull() }.mapNotNull { tid ->
            val stat = runCatching { File("/proc/self/task/$tid/stat").readText() }.getOrNull() ?: return@mapNotNull null
            val name = ProcessCpu.comm(stat) ?: return@mapNotNull null
            val ticks = ProcessCpu.ticks(stat) ?: return@mapNotNull null
            tid to (name to (ticks * msPerTick).toLong())
        }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    private companion object {
        const val HEADROOM_FORECAST_S = 10
    }
}
