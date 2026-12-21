package dev.rrachitp.mtl.core.data

import android.os.StatFs
import java.io.File

/** Disk use of the app's own caches and logs (Settings > Storage, M04). Call from a background thread. */
class AppStorage(
    private val dataDir: File,
    private val free: (File) -> Long = { dir -> StatFs(dir.path).availableBytes },
) {
    val coversDir: File get() = File(dataDir, COVERS)
    private val logsDir: File get() = File(dataDir, LOGS)
    private val crashesDir: File get() = File(dataDir, CRASHES)

    fun coverCacheBytes(): Long = sizeOf(coversDir)

    /** What the on-device language model prepared for faster loading (M08). */
    fun llmCacheBytes(): Long = sizeOf(File(dataDir, LLM_CACHE))

    /** Prepared again the next time the model loads. */
    fun clearLlmCache(): Boolean = File(dataDir, LLM_CACHE).deleteRecursively()

    /** Log files and crash reports (5 x 1 MB at most, DESIGN.md §8). */
    fun logBytes(): Long = sizeOf(logsDir) + sizeOf(crashesDir)

    /** Free space on the storage the app's data lives on. */
    fun freeBytes(): Long = free(dataDir)

    /** Covers are made again from the first page on the next library scan. */
    fun clearCoverCache(): Int = coversDir.listFiles()?.count { it.isFile && it.delete() } ?: 0

    private fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        /** Same folders as DataModule (covers) and AppLogging (logs, crashes), relative to the app's data folder. */
        const val COVERS = "cache/covers"
        const val LLM_CACHE = "cache/llm"
        const val LOGS = "files/logs"
        const val CRASHES = "files/crashes"
    }
}
