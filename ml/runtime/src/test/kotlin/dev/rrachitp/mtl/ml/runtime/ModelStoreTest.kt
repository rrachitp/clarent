package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M04.store: atomic install, delete, crash leftovers and disk use. */
class ModelStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(1000) { it.toByte() }

    private fun store() = ModelStore(File(tmp.root, "models"), clock = { 42 })

    private fun download(
        store: ModelStore,
        s: dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec,
        content: ByteArray = bytes,
    ): File = store.partialFile(s).apply {
        parentFile!!.mkdirs()
        writeBytes(content)
    }

    @Test
    fun installMovesTheVerifiedFileIntoPlaceAndRecordsIt() {
        val store = store()
        val s = spec(bytes)
        val part = download(store, s)
        val m = store.install(s, part)
        assertThat(part.exists()).isFalse()
        assertThat(m.file.readBytes()).isEqualTo(bytes)
        // invariantSeparatorsPath: Windows CI writes "\\" (fix M04.fix.windows-path, CI run 50671324291).
        assertThat(m.file.invariantSeparatorsPath).endsWith("models/m/1/model.onnx")
        assertThat(store.installed("m")).isEqualTo(m)
        assertThat(store.isCurrent(s)).isTrue()
        assertThat(store.isCurrent(s.copy(version = "2"))).isFalse()
        assertThat(store.installedAll().map { it.id }).containsExactly("m")
    }

    @Test
    fun newVersionReplacesTheOldOne() {
        val store = store()
        store.install(spec(bytes), download(store, spec(bytes)))
        val v2 = ByteArray(500) { 7 }
        val s2 = spec(v2, version = "2")
        store.install(s2, download(store, s2, v2))
        assertThat(store.installed("m")!!.version).isEqualTo("2")
        assertThat(File(tmp.root, "models/m/1").exists()).isFalse()
    }

    @Test
    fun aFileThatChangedSizeOrVanishedIsNotInstalled() {
        val store = store()
        val m = store.install(spec(bytes), download(store, spec(bytes)))
        m.file.appendBytes(byteArrayOf(1))
        assertThat(store.installed("m")).isNull()
        m.file.delete()
        assertThat(store.installed("m")).isNull()
    }

    @Test
    fun deleteRemovesTheRecordFirstThenTheFiles() {
        val store = store()
        val s = spec(bytes)
        store.install(s, download(store, s))
        download(store, s.copy(version = "2"))
        assertThat(store.delete("m")).isTrue()
        assertThat(store.installed("m")).isNull()
        assertThat(File(tmp.root, "models/m").exists()).isFalse()
        assertThat(store.partialFile(s.copy(version = "2")).exists()).isFalse()
        assertThat(store.delete("m")).isFalse()
    }

    @Test
    fun recoverRemovesLeftoversOfAnInterruptedInstall() {
        val store = store()
        val s = spec(bytes)
        store.install(s, download(store, s))
        // A crash after the file moved but before installed.json was replaced: an unreferenced version folder.
        File(tmp.root, "models/m/2").mkdirs()
        File(tmp.root, "models/m/2/model.onnx").writeBytes(bytes)
        File(tmp.root, "models/m/installed.json.tmp").writeText("{")
        // A model whose record never got written at all.
        File(tmp.root, "models/orphan/1").mkdirs()
        File(tmp.root, "models/orphan/1/model.onnx").writeBytes(bytes)
        assertThat(store.recover()).isAtLeast(3)
        assertThat(File(tmp.root, "models/m/2").exists()).isFalse()
        assertThat(File(tmp.root, "models/orphan").exists()).isFalse()
        assertThat(store.installed("m")).isNotNull()
    }

    @Test
    fun usageCountsInstalledAndPartialBytes() {
        val store = store()
        val s = spec(bytes)
        store.install(s, download(store, s))
        val other = spec(ByteArray(300), id = "other")
        download(store, other, ByteArray(120))
        val u = store.usage()
        assertThat(u.installedBytes).isEqualTo(1000)
        assertThat(u.partialBytes).isEqualTo(120)
        assertThat(u.perModel).containsExactly("m", 1000L)
    }

    @Test
    fun partialInfoRoundTrips() {
        val store = store()
        val s = spec(bytes)
        assertThat(store.partialInfo(s)).isNull()
        val info = ModelStore.PartialInfo(s.url, s.sha256, s.sizeBytes, "\"etag-1\"", null)
        store.writePartialInfo(s, info)
        assertThat(store.partialInfo(s)).isEqualTo(info)
        store.deletePartial(s)
        assertThat(store.partialInfo(s)).isNull()
    }
}
