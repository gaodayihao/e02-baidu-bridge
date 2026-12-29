package com.e02.baidubridge.lsposed.config

import android.util.Log
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified trace logger for both Xposed hook processes and the module UI.
 * Writes to logcat ("E02BaiduBridge"), XposedBridge.log (when loaded inside a hooked process),
 * and appends to a rotating file so field tests work even without a live adb session.
 */
object BridgeLogger {

    const val TAG = "E02BaiduBridge"
    const val LOG_FILE_PATH = "/data/local/tmp/e02_baidu_bridge.log"
    const val EXPORT_DIR = "/sdcard/Download"
    private const val MAX_LOG_BYTES = 1_048_576L
    private const val KEEP_BYTES = 524_288

    private val lock = Any()
    private val lineTimeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileTimeFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun log(scope: String, message: String) {
        val tagged = "[$scope] $message"
        runCatching { Log.i(TAG, tagged) }
        runCatching { XposedBridge.log("$TAG $tagged") }

        val line = synchronized(lock) {
            val ts = lineTimeFormat.format(Date())
            "$ts $tagged\n"
        }
        appendToFile(line)
    }

    private fun appendToFile(line: String) {
        synchronized(lock) {
            runCatching {
                val file = File(LOG_FILE_PATH)
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val bytes = file.readBytes()
                    val start = (bytes.size - KEEP_BYTES).coerceAtLeast(0)
                    FileOutputStream(file, false).use { out ->
                        out.write(bytes, start, bytes.size - start)
                    }
                }
                FileOutputStream(file, true).use { out ->
                    out.write(line.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    fun ensureWritableViaSu(): Boolean = runSu(
        "touch '$LOG_FILE_PATH' && chmod 666 '$LOG_FILE_PATH'",
    ).first == 0

    fun readTailViaSu(lines: Int = 200): String {
        val (code, out) = runSu("tail -n $lines '$LOG_FILE_PATH' 2>&1")
        if (code == 0 && out.isNotBlank()) return out
        return runCatching {
            val file = File(LOG_FILE_PATH)
            if (!file.exists()) return@runCatching "(日志文件不存在: $LOG_FILE_PATH)"
            file.readLines().takeLast(lines).joinToString("\n")
        }.getOrElse { "(读取日志失败: ${it.message})" }
    }

    fun clearViaSu(): Boolean = runSu(
        ": > '$LOG_FILE_PATH' && chmod 666 '$LOG_FILE_PATH'",
    ).first == 0

    fun exportToDownloadViaSu(): String? {
        val stamp = synchronized(lock) { fileTimeFormat.format(Date()) }
        val dst = "$EXPORT_DIR/e02_baidu_bridge_$stamp.log"
        val (code, _) = runSu(
            "mkdir -p '$EXPORT_DIR' && cp '$LOG_FILE_PATH' '$dst' && chmod 644 '$dst'",
        )
        return if (code == 0) dst else null
    }

    private fun runSu(command: String): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = proc.waitFor()
            code to out
        }.getOrElse { -1 to (it.message ?: "su failed") }
    }
}
