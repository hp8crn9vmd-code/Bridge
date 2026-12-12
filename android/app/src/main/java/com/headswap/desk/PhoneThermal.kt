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

    override fun processCpu(): List<ProcessCpu> = try {
        val msPerTick = 1000.0 / Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1)
        val uid = android.os.Process.myUid()
        am?.runningAppProcesses.orEmpty().filter { it.uid == uid }.mapNotNull { p ->
            val ticks = runCatching { ProcessCpu.ticks(File("/proc/${p.pid}/stat").readText()) }.getOrNull()
            ticks?.let { ProcessCpu(p.processName, p.pid, (it * msPerTick).toLong()) }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private companion object {
        const val HEADROOM_FORECAST_S = 10
    }
}
