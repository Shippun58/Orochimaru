package ani.sanin.util

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import ani.sanin.App
import ani.sanin.BuildConfig
import ani.sanin.connections.crashlytics.CrashlyticsInterface
import ani.sanin.others.CrashActivity
import ani.sanin.settings.saving.PrefManager
import ani.sanin.settings.saving.PrefName
import ani.sanin.snackString
import ani.sanin.util.Logger.getDeviceAndAppInfo
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.system.exitProcess

object LogcatBuffer {
    private const val BUFFER_SIZE = 20000
    private val timestampCalendar = ThreadLocal.withInitial { java.util.GregorianCalendar() }
    private val buffer = mutableListOf<String>()
    private val timestamps = mutableListOf<Long>()
    private val lock = Any()
    private var readerThread: Thread? = null
    private var running = false
    private var started = false

    fun start() {
        if (started) return
        started = true
        running = true
        readerThread = Thread({
            try {
                val pid = android.os.Process.myPid()
                val process = Runtime.getRuntime().exec(
                    arrayOf("logcat", "-v", "time", "--pid=$pid")
                )
                val reader = BufferedReader(InputStreamReader(process.inputStream))
                while (running) {
                    val line = reader.readLine() ?: break
                    val ts = parseTimestamp(line)
                    synchronized(lock) {
                        buffer.add(line)
                        timestamps.add(ts)
                        if (buffer.size > BUFFER_SIZE) {
                            buffer.removeAt(0)
                            timestamps.removeAt(0)
                        }
                    }
                }
            } catch (e: Throwable) {
                runCatching { Logger.log("LogcatBuffer stopped: ${e.javaClass.simpleName} ${e.message}") }
                running = false
            }
        }, "LogcatBuffer").apply { isDaemon = true; start() }
    }

    fun pushDirect(message: String) {
        val ts = System.currentTimeMillis()
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(ts))
        val line = "$stamp I/Internal Logger(${android.os.Process.myPid()}): $message"
        synchronized(lock) {
            if (buffer.lastOrNull()?.endsWith(": $message") == true) return
            buffer.add(line)
            timestamps.add(ts)
            if (buffer.size > BUFFER_SIZE) {
                buffer.removeAt(0)
                timestamps.removeAt(0)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            timestamps.clear()
        }
    }

    fun stop() {
        running = false
        readerThread?.interrupt()
        readerThread = null
    }

    fun getLastMinutes(minutes: Int): String {
        val cutoff = System.currentTimeMillis() - minutes * 60_000L
        synchronized(lock) {
            if (buffer.isEmpty()) {
                val direct = runCatching { readLogcatDirect(minutes) }.getOrDefault("")
                if (direct.isNotBlank() &&
                    !direct.startsWith("No logs") &&
                    !direct.startsWith("Failed to read")
                ) return direct
                return runCatching { Logger.readInternalLogLastMinutes(minutes) }
                    .getOrDefault("No logs available.")
            }
            val sb = StringBuilder()
            for (i in buffer.indices) {
                if (timestamps[i] >= cutoff) {
                    sb.appendLine(buffer[i])
                }
            }
            return sb.toString().ifEmpty { "No logs found in the last $minutes minutes." }
        }
    }

    private fun parseTimestamp(line: String): Long {
        if (line.length < 15) return System.currentTimeMillis()
        return try {
            val month = (line[0] - '0') * 10 + (line[1] - '0')
            val day = (line[3] - '0') * 10 + (line[4] - '0')
            val hour = (line[6] - '0') * 10 + (line[7] - '0')
            val min = (line[9] - '0') * 10 + (line[10] - '0')
            val sec = (line[12] - '0') * 10 + (line[13] - '0')
            timestampCalendar.get().apply {
                timeInMillis = System.currentTimeMillis()
                set(java.util.Calendar.MONTH, month - 1)
                set(java.util.Calendar.DAY_OF_MONTH, day)
                set(java.util.Calendar.HOUR_OF_DAY, hour)
                set(java.util.Calendar.MINUTE, min)
                set(java.util.Calendar.SECOND, sec)
            }.timeInMillis
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }
}

private fun readLogcatDirect(minutes: Int): String {
    return try {
        val pid = android.os.Process.myPid()
        val process = Runtime.getRuntime().exec(
            arrayOf("logcat", "-d", "-v", "time", "--pid=$pid")
        )
        val reader = BufferedReader(InputStreamReader(process.inputStream))
        val allLines = reader.readLines()
        reader.close()
        process.destroy()

        val cutoff = System.currentTimeMillis() - minutes * 60_000L
        val recent = allLines.filter { line ->
            try {
                if (line.length < 15) return@filter false
                val month = line.substring(0, 2).toInt()
                val day = line.substring(3, 5).toInt()
                val hour = line.substring(6, 8).toInt()
                val min = line.substring(9, 11).toInt()
                val sec = line.substring(12, 14).toInt()
                val cal = java.util.Calendar.getInstance().apply {
                    timeInMillis = System.currentTimeMillis()
                    set(java.util.Calendar.MONTH, month - 1)
                    set(java.util.Calendar.DAY_OF_MONTH, day)
                    set(java.util.Calendar.HOUR_OF_DAY, hour)
                    set(java.util.Calendar.MINUTE, min)
                    set(java.util.Calendar.SECOND, sec)
                }
                cal.timeInMillis >= cutoff
            } catch (_: Exception) {
                true
            }
        }
        recent.joinToString("\n").ifEmpty { "No logs found in the last $minutes minutes." }
    } catch (e: Exception) {
        "Failed to read logcat: ${e.message}"
    }
}

object Logger {
    var file: File? = null
    private const val MAX_SHARE_TEXT = 100_000
    private const val MAX_LOG_SIZE = 5L * 1024 * 1024
    private const val LOG_ROTATIONS = 3
    private val loggerExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    var focusSnapshot: String = ""
        private set

    fun recordFocusSnapshot(snapshot: String) {
        focusSnapshot = snapshot
    }

    fun init(context: Context) {
        try {
            if (!PrefManager.getVal<Boolean>(PrefName.LogToFile) || file != null) return
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            file = File(dir, "log.txt")
            if (file?.exists() == true) {
                if (file!!.length() > MAX_LOG_SIZE) rotateLog(file!!)
            } else {
                file?.createNewFile()
            }
            file?.appendText("log started\n")
            runCatching { file?.appendText(getDeviceAndAppInfo(context)) }

        } catch (e: Exception) {
            Injekt.get<CrashlyticsInterface>().logException(e)
            file = null
        }
    }

    private fun rotateLog(current: File) {
        val dir = current.parentFile ?: return
        for (i in LOG_ROTATIONS downTo 1) {
            val source = if (i == 1) current else File(dir, "log.${i - 1}.txt")
            if (source.exists()) {
                val target = File(dir, "log.$i.txt")
                target.delete()
                source.renameTo(target)
            }
        }
        current.createNewFile()
    }

    private fun logFiles(): List<File> {
        val f = file ?: return emptyList()
        val dir = f.parentFile ?: return listOf(f)
        return (0..LOG_ROTATIONS).map { i ->
            if (i == 0) f else File(dir, "log.$i.txt")
        }
    }

    fun readFullLog(): String {
        val f = file ?: return "No logs available."
        return try {
            f.readText()
        } catch (e: Exception) {
            "Failed to read log file: ${e.message}"
        }
    }

    fun readInternalLogLastMinutes(minutes: Int): String {
        val f = file ?: return "No logs available."
        if (!f.exists()) return "No logs available."
        val cutoff = System.currentTimeMillis() - minutes * 60_000L
        val dateFormat = SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", Locale.US)
        val out = StringBuilder()
        var include = false
        return try {
            f.readLines().forEach { line ->
                if (line.startsWith("date/time: ")) {
                    val raw = line.removePrefix("date/time: ").substringBefore(" | ")
                    val time = runCatching { dateFormat.parse(raw)?.time ?: 0L }.getOrDefault(0L)
                    include = time >= cutoff
                }
                if (include) out.appendLine(line)
            }
            out.toString().ifEmpty { "No logs found in the last $minutes minutes." }
        } catch (e: Exception) {
            "Failed to read log file: ${e.message}"
        }
    }

    fun saveToDownloads(context: Context): Boolean {
        val name = "sanin_logs_${System.currentTimeMillis()}.txt"
        val text = readFullLog()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return false
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(text.toByteArray(Charsets.UTF_8))
                } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                File(dir, name).writeText(text)
            }
            true
        } catch (e: Exception) {
            Injekt.get<CrashlyticsInterface>().logException(e)
            false
        }
    }

    fun readInternalLog(): String {
        val f = file ?: return "No logs available."
        if (!f.exists()) return "No logs available."
        val tail = try {
            f.inputStream().use { input ->
                val skip = (f.length() - MAX_SHARE_TEXT.toLong()).coerceAtLeast(0)
                input.skip(skip)
                input.readBytes().toString(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            "Failed to read log file: ${e.message}"
        }
        val snapshot = focusSnapshot
        return if (snapshot.isBlank()) tail else "$snapshot\n$tail"
    }

    fun logSync(message: String) {
        if (file == null) {
            Log.i("Internal Logger", message)
            LogcatBuffer.pushDirect(message)
        } else {
            val trace = Thread.currentThread().stackTrace.getOrNull(2)
            runCatching {
                file?.appendText("date/time: ${Date()} | ${trace?.className}.${trace?.methodName}(${trace?.lineNumber})\nmessage: $message\n-\n")
            }
        }
    }

    fun log(message: String) {
        
        
        
        val trace = if (file != null) Thread.currentThread().stackTrace.getOrNull(3) else null
        loggerExecutor.execute {
            if (file == null) Log.i("Internal Logger", message)
            else {
                val className = trace?.className
                val methodName = trace?.methodName
                val lineNumber = trace?.lineNumber
                file?.appendText("date/time: ${Date()} | $className.$methodName($lineNumber)\n")
                file?.appendText("message: $message\n-\n")
            }
        }
    }

    fun log(level: Int, message: String, tag: String = "Internal Logger") {
        val trace = if (file != null) Thread.currentThread().stackTrace.getOrNull(3) else null
        loggerExecutor.execute {
            if (file == null) Log.println(level, tag, message)
            else {
                val className = trace?.className
                val methodName = trace?.methodName
                val lineNumber = trace?.lineNumber
                file?.appendText("date/time: ${Date()} | $className.$methodName($lineNumber)\n")
                file?.appendText("message: $message\n-\n")
            }
        }
    }

    fun log(e: Exception) {
        loggerExecutor.execute {
            if (file == null) e.printStackTrace() else {
                file?.appendText("---------------------------Exception---------------------------\n")
                file?.appendText("date/time: ${Date()} |  ${e.message}\n")
                file?.appendText("trace: ${e.stackTraceToString()}\n")
            }
        }
    }

    fun log(e: Throwable) {
        loggerExecutor.execute {
            if (file == null) e.printStackTrace() else {
                file?.appendText("---------------------------Exception---------------------------\n")
                file?.appendText("date/time: ${Date()} |  ${e.message}\n")
                file?.appendText("trace: ${e.stackTraceToString()}\n")
            }
        }
    }

    fun uncaughtException(t: Thread, e: Throwable) {
        loggerExecutor.execute {
            if (file == null) e.printStackTrace() else {
                file?.appendText("---------------------------Uncaught Exception---------------------------\n")
                file?.appendText("thread: ${t.name}\n")
                file?.appendText("date/time: ${Date()} |  ${e.message}\n")
                file?.appendText("trace: ${e.stackTraceToString()}\n")
            }
        }
    }

    fun shareLog(context: Context) {
        if (file != null) {
            val uri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.provider",
                file!!
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Log file")
                putExtra(Intent.EXTRA_TEXT, readInternalLog())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newUri(context.contentResolver, "Log file", uri)
            }
            context.startActivity(
                Intent.createChooser(shareIntent, "Share log file")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            return
        }

        if (!PrefManager.getVal<Boolean>(PrefName.LoggingEnabled)) {
            snackString("Enable logging first")
            return
        }
        val logs = try {
            val recent = readLogcatLastMinutes(15)
            if (recent.isBlank() || recent.startsWith("No logs")) readLogcat(500) else recent
        } catch (e: Exception) {
            "Failed to read logs: ${e.message}"
        }
        if (logs.isBlank() || logs.startsWith("Failed to read")) {
            snackString("No log file found")
            return
        }
        shareTextAsFile(context, logs, "General logs")
    }

    fun shareTextAsFile(context: Context, text: String, subject: String) {
        val dir = File(context.cacheDir, "shared_logs").apply { mkdirs() }
        val file = File(dir, "sanin_logs_${System.currentTimeMillis()}.txt")
        val snapshot = focusSnapshot
        val payload = if (snapshot.isBlank()) text else "$snapshot\n$text"
        val extraText = if (snapshot.isBlank()) {
            text.takeLast(MAX_SHARE_TEXT)
        } else {
            val room = (MAX_SHARE_TEXT - snapshot.length - 1).coerceAtLeast(0)
            "$snapshot\n${text.takeLast(room)}"
        }
        try {
            file.writeText(payload)
            val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.provider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, extraText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newUri(context.contentResolver, subject, uri)
            }
            context.startActivity(
                Intent.createChooser(shareIntent, "Share logs")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {

            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, extraText)
            }
            context.startActivity(
                Intent.createChooser(fallback, "Share logs")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }

    fun clearLog() {
        logFiles().forEach { it.delete() }
        file = null
        LogcatBuffer.clear()
    }

    fun getDeviceAndAppInfo(context: Context): String {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, 0)
        val versionName = pkgInfo.versionName
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode
        }

        return buildString {
            append("Date/time: ${Date()}\n")
            append("Device: ${Build.MODEL}\n")
            append("OS version: ${Build.VERSION.RELEASE}\n")
            append("App version: $versionName\n")
            append("App version code: $versionCode\n")
            append("SDK version: ${Build.VERSION.SDK_INT}\n")
            append("Manufacturer: ${Build.MANUFACTURER}\n")
            append("Brand: ${Build.BRAND}\n")
            append("Product: ${Build.PRODUCT}\n")
            append("Device: ${Build.DEVICE}\n")
            append("Hardware: ${Build.HARDWARE}\n")
            append("Host: ${Build.HOST}\n")
            append("ID: ${Build.ID}\n")
            append("Type: ${Build.TYPE}\n")
            append("User: ${Build.USER}\n")
            append("Tags: ${Build.TAGS}\n")
            append("Time: ${Build.TIME}\n")
            append("Radio: ${Build.getRadioVersion()}\n")
            append("Bootloader: ${Build.BOOTLOADER}\n")
            append("Board: ${Build.BOARD}\n")
            append("Fingerprint: ${Build.FINGERPRINT}\n")
            append("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
            append("Supported 32 bit ABIs: ${Build.SUPPORTED_32_BIT_ABIS.joinToString()}\n")
            append("Supported 64 bit ABIs: ${Build.SUPPORTED_64_BIT_ABIS.joinToString()}\n")
            append("Is emulator: ${Build.FINGERPRINT.contains("generic")}\n")
            append("--------------------------------\n")
        }
    }

    fun readLogcatLastMinutes(minutes: Int = 2): String {
        val base = LogcatBuffer.getLastMinutes(minutes)
        val snapshot = focusSnapshot
        return if (snapshot.isBlank()) base else "$snapshot\n$base"
    }

    fun readLogcat(maxLines: Int = 500): String {
        return try {
            val pid = android.os.Process.myPid()

            val process = Runtime.getRuntime().exec(
                arrayOf("logcat", "-d", "--pid=$pid", "-v", "time")
            )
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val lines = reader.readLines()
            reader.close()
            process.destroy()

            lines.takeLast(maxLines).joinToString("\n")
        } catch (e: Exception) {
            "Failed to read logcat: ${e.message}"
        }
    }
}

class FinalExceptionHandler : Thread.UncaughtExceptionHandler {
    private val defaultUEH = Thread.getDefaultUncaughtExceptionHandler()
    private val MAX_STACK_TRACE_SIZE = 131071

    override fun uncaughtException(t: Thread, e: Throwable) {
        val stackTraceString = Log.getStackTraceString(e)
        try {
            Injekt.get<CrashlyticsInterface>().logException(e)
        } catch (_: Exception) { }

        if (App.instance?.applicationContext != null) {
            App.instance?.applicationContext?.let { ctx ->
                val lastLoadedActivity = App.instance?.mFTActivityLifecycleCallbacks?.lastActivity

                val report = StringBuilder()
                report.append(getDeviceAndAppInfo(ctx))
                report.append("Thread: ${t.name}\n")
                report.append("Activity: ${lastLoadedActivity}\n")
                report.append("Exception: ${e.message}\n")
                report.append("Stack trace:\n")
                report.append(stackTraceString)
                val reportString = report.toString()
                try {
                    Logger.uncaughtException(t, Error(reportString))
                } catch (_: Exception) { }

                val logcatString = try { Logger.readLogcat() } catch (_: Exception) { "Failed to read logcat" }

                val intent = Intent(ctx, CrashActivity::class.java)

                val trimmedReport = if (reportString.length > MAX_STACK_TRACE_SIZE)
                    reportString.substring(0, MAX_STACK_TRACE_SIZE)
                else reportString

                val trimmedLogcat = if (logcatString.length > MAX_STACK_TRACE_SIZE)
                    logcatString.substring(logcatString.length - MAX_STACK_TRACE_SIZE)
                else logcatString

                intent.putExtra("stackTrace", trimmedReport)
                intent.putExtra("logcat", trimmedLogcat)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                try {
                    ctx.startActivity(intent)
                } catch (_: Exception) { }

                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) { }
            }
        } else {
            try {
                Logger.log("App context is null")
                Logger.uncaughtException(t, e)
            } catch (_: Exception) { }
        }

        try {
            defaultUEH?.uncaughtException(t, e)
        } catch (_: Exception) { }
        android.os.Process.killProcess(android.os.Process.myPid())
        exitProcess(10)
    }
}