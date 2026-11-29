package com.fredsystems.brilliantboard.util

import android.content.Context
import java.io.File

data class CrashEntry(
    val name: String,
    val timestampMillis: Long,
    val text: String,
)

/** Persists unexpected exceptions so failures can be diagnosed instead of vanishing. */
object CrashLogger {
    private const val MAX_ENTRIES = 20

    private fun directory(context: Context) = File(context.filesDir, "crash-logs")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val dir = File(context.filesDir, "crash-logs")
                dir.mkdirs()
                val file = File(dir, "crash-${System.currentTimeMillis()}.txt")
                file.writeText(buildString {
                    append("Thread: ${thread.name}\n")
                    append("Time: ${System.currentTimeMillis()}\n")
                    append("Error: ${error.javaClass.name}: ${error.message}\n\n")
                    error.stackTrace.take(40).forEach { append("\t$it\n") }
                    append("\nCaused by:\n")
                    var cause = error.cause
                    var depth = 0
                    while (cause != null && depth < 5) {
                        append("${cause.javaClass.name}: ${cause.message}\n")
                        cause.stackTrace.take(20).forEach { append("\t$it\n") }
                        cause = cause.cause
                        depth++
                    }
                })
                rotate(context)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun rotate(context: Context) {
        runCatching {
            directory(context).listFiles()
                ?.filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_ENTRIES)
                ?.forEach { it.delete() }
        }
    }

    fun history(context: Context, limit: Int = MAX_ENTRIES): List<CrashEntry> = runCatching {
        directory(context).listFiles()
            ?.filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(limit)
            ?.map { file ->
                CrashEntry(
                    name = file.name,
                    timestampMillis = file.name.removePrefix("crash-").removeSuffix(".txt")
                        .toLongOrNull() ?: file.lastModified(),
                    text = file.readText().take(3000),
                )
            }
            .orEmpty()
    }.getOrDefault(emptyList())

    fun clearEntry(context: Context, name: String): Boolean = runCatching {
        File(directory(context), name).delete()
    }.getOrDefault(false)

    fun clearAll(context: Context): Int = runCatching {
        val files = directory(context).listFiles()
            ?.filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }
            .orEmpty()
        files.forEach { it.delete() }
        files.size
    }.getOrDefault(0)

    fun latest(context: Context): String? = history(context, limit = 1).firstOrNull()?.text
}
