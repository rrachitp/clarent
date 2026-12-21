package dev.rrachitp.mtl.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M04.storage-usage: the Storage screen's numbers for covers and logs. */
class AppStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun countsCoversAndLogsAndClearsOnlyCovers() {
        val data = tmp.root
        File(data, "cache/covers").mkdirs()
        File(data, "cache/covers/1-1-0.jpg").writeBytes(ByteArray(300))
        File(data, "cache/covers/2-5-0.jpg").writeBytes(ByteArray(200))
        File(data, "files/logs").mkdirs()
        File(data, "files/logs/app-0.log").writeBytes(ByteArray(1000))
        File(data, "files/crashes").mkdirs()
        File(data, "files/crashes/crash-1.txt").writeBytes(ByteArray(50))
        val storage = AppStorage(data, free = { 123L })
        assertThat(storage.coverCacheBytes()).isEqualTo(500)
        assertThat(storage.logBytes()).isEqualTo(1050)
        assertThat(storage.freeBytes()).isEqualTo(123)
        assertThat(storage.clearCoverCache()).isEqualTo(2)
        assertThat(storage.coverCacheBytes()).isEqualTo(0)
        assertThat(storage.logBytes()).isEqualTo(1050)
    }

    @Test
    fun missingFoldersCountAsEmpty() {
        val storage = AppStorage(File(tmp.root, "nothing"), free = { 0 })
        assertThat(storage.coverCacheBytes()).isEqualTo(0)
        assertThat(storage.logBytes()).isEqualTo(0)
        assertThat(storage.clearCoverCache()).isEqualTo(0)
    }

    @Test
    fun thePreparedLanguageModelIsCountedAndCleared() {
        val data = tmp.newFolder("llm")
        val storage = AppStorage(data, free = { 0 })
        assertThat(storage.llmCacheBytes()).isEqualTo(0)
        File(data, "cache/llm/m-1").mkdirs()
        File(data, "cache/llm/m-1/weights").writeBytes(ByteArray(700))
        assertThat(storage.llmCacheBytes()).isEqualTo(700)
        assertThat(storage.clearLlmCache()).isTrue()
        assertThat(storage.llmCacheBytes()).isEqualTo(0)
    }
}
