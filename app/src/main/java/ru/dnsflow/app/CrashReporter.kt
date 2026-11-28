package ru.dnsflow.app

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Crashes become GitHub issues. The crash is written to a file at once (the process is dying,
 * no network then); on the next start every saved crash is sent as an issue and deleted once
 * GitHub accepted it. The repository is public, so a report holds only the app version, the
 * phone model and the stack trace — no acceptance data, no employee name.
 */
object CrashReporter {
    private const val TAG = "CrashReporter"
    private const val ISSUES = "https://api.github.com/repos/Smotree/DnsFlow/issues"
    private const val MAX_TRACE = 12_000

    private fun dir(context: Context) = File(context.filesDir, "crashes")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(app, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(context: Context, thread: Thread, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString().take(MAX_TRACE)
        val report = JSONObject()
            .put("title", title(context, error))
            .put("version", version(context))
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            .put("thread", thread.name)
            .put("time", System.currentTimeMillis())
            .put("trace", trace)
        dir(context).mkdirs()
        File(dir(context), "crash-${System.currentTimeMillis()}.json").writeText(report.toString())
    }

    /** "Сбой 2.5: IllegalStateException в ReviewScreen.kt:120". */
    fun title(context: Context, error: Throwable): String {
        val root = generateSequence(error) { it.cause }.last()
        val where = root.stackTrace.firstOrNull { it.className.startsWith("ru.dnsflow") } ?: root.stackTrace.firstOrNull()
        val place = where?.let { " в ${it.fileName}:${it.lineNumber}" }.orEmpty()
        return "Сбой ${version(context)}: ${root.javaClass.simpleName}$place"
    }

    private fun version(context: Context) =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Sends crashes saved earlier; quiet when there is no token or no internet (tried again next start). */
    suspend fun sendPending(context: Context) = withContext(Dispatchers.IO) {
        val token = BuildConfig.ISSUES_TOKEN
        val files = dir(context).listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        if (token.isEmpty() || files.isEmpty()) return@withContext
        for (f in files) {
            val report = runCatching { JSONObject(f.readText()) }.getOrNull()
            if (report == null) {
                f.delete()
                continue
            }
            val sent = runCatching { post(token, report) }
                .onFailure { Log.w(TAG, "send failed", it) }
                .getOrDefault(false)
            if (!sent) return@withContext
            f.delete()
        }
    }

    private fun post(token: String, r: JSONObject): Boolean {
        val body = buildString {
            appendLine("Автоматический отчёт о сбое приложения.")
            appendLine()
            appendLine("- Версия: ${r.optString("version")}")
            appendLine("- Телефон: ${r.optString("device")}")
            appendLine("- Поток: ${r.optString("thread")}")
            appendLine("- Время: ${java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(r.optLong("time")))}")
            appendLine()
            appendLine("```")
            appendLine(r.optString("trace"))
            appendLine("```")
        }
        val conn = (URL(ISSUES).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(JSONObject().put("title", r.optString("title")).put("body", body).toString().toByteArray()) }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_CREATED) Log.w(TAG, "GitHub answered $code")
            return code == HttpURLConnection.HTTP_CREATED
        } finally {
            conn.disconnect()
        }
    }
}
