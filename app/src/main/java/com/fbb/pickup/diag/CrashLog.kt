package com.fbb.pickup.diag

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃留痕。
 * 鸿蒙这类定制系统上崩溃原因不好猜，留一份现场日志，用户能在「设置 → 诊断」里复制出来。
 */
object CrashLog {

    private const val TAG = "CrashLog"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                save(app, thread, error)
            } catch (t: Throwable) {
                Log.e(TAG, "保存崩溃日志失败", t)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(context: Context, thread: Thread, error: Throwable) {
        val dir = File(context.filesDir, "crash")
        dir.mkdirs()
        val file = File(dir, "last-crash.txt")
        val sb = StringBuilder()
        sb.appendLine("时间：" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
        sb.appendLine(
            "设备：" + Build.MANUFACTURER + " " + Build.MODEL +
                "  Android " + Build.VERSION.RELEASE +
                "（API " + Build.VERSION.SDK_INT + "）"
        )
        sb.appendLine("线程：" + thread.name)
        sb.appendLine()
        sb.append(Log.getStackTraceString(error))
        file.writeText(sb.toString())
    }

    fun last(context: Context): String {
        val file = File(File(context.filesDir, "crash"), "last-crash.txt")
        return if (file.exists()) file.readText() else ""
    }

    fun clear(context: Context) {
        val file = File(File(context.filesDir, "crash"), "last-crash.txt")
        if (file.exists()) file.delete()
    }
}
