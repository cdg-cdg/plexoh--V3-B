package com.cdgapp.plexoh.data.diagnostics

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class DiagnosticLogger @Inject constructor(
    @ApplicationContext context: Context
) {
    private val logFile = File(context.filesDir, FILE_NAME)
    private val lock = Any()
    private val _logs = MutableStateFlow(readLog())
    val logs: StateFlow<String> = _logs.asStateFlow()

    init {
        instance = this
    }

    fun installCrashHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            log("Crash", "Hilo ${thread.name}", error)
            previousHandler?.uncaughtException(thread, error)
        }
    }

    fun log(source: String, message: String, error: Throwable? = null) {
        val stackTrace = error?.stackTraceToString().orEmpty()
        val entry = buildString {
            append(timestamp())
            append(" [")
            append(source)
            append("] ")
            append(message)
            if (error != null) {
                append(": ")
                append(error.message ?: error.javaClass.simpleName)
                appendLine()
                append(stackTrace)
            }
        }

        synchronized(lock) {
            logFile.parentFile?.mkdirs()
            logFile.appendText("$entry\n")
            val contents = logFile.readText()
            if (contents.length > MAX_LOG_CHARS) {
                logFile.writeText(contents.takeLast(MAX_LOG_CHARS))
            }
            _logs.value = readLog()
        }
    }

    fun clear() {
        synchronized(lock) {
            if (logFile.exists() && !logFile.delete()) {
                error("No se pudo eliminar el archivo de diagnóstico")
            }
            _logs.value = ""
        }
    }

    fun exportTo(context: Context, uri: android.net.Uri) {
        synchronized(lock) {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(readLog())
            } ?: error("No se pudo exportar el archivo de diagnóstico")
        }
    }

    private fun readLog(): String = synchronized(lock) {
        if (logFile.exists()) logFile.readText().takeLast(MAX_LOG_CHARS) else ""
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())

    companion object {
        const val FILE_NAME = "plexoh_diagnostico.txt"
        private const val MAX_LOG_CHARS = 256_000

        @Volatile
        private var instance: DiagnosticLogger? = null

        fun record(source: String, message: String, error: Throwable? = null) {
            instance?.log(source, message, error)
        }
    }
}
