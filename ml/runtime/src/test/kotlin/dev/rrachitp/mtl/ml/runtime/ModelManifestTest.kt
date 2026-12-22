package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.OnnxModels
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestException
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog
import dev.rrachitp.mtl.ml.runtime.manifest.ModelManifestParser
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M04.manifest: the model list format, its validation and the override file. */
class ModelManifestTest {
    @get:Rule val tmp = TemporaryFolder()

    private val raw = "https://raw.githubusercontent.com/owner/repo/main"

    private fun entry(
        id: String = "det-1",
        url: String = "https://example.org/m.onnx",
        sha: String = "a".repeat(64),
        purpose: String = "detection",
        size: Long = 1000,
        extra: String = "",
    ) = """{"id":"$id","name":"Detector","purpose":"$purpose","version":"1.0","format":"onnx","url":"$url","sizeBytes":$size,"sha256":"$sha","licence":"Apache-2.0","minRamMb":3000,"memoryMb":120$extra}"""

    private fun manifest(vararg entries: String) = """{"schema":1,"models":[${entries.joinToString(",")}]}"""

    @Test
    fun parsesEveryFieldAndExpandsTheRepoPlaceholder() {
        val specs = ModelManifestParser.parse(manifest(entry(url = "{repoRaw}/models/x.onnx", sha = "AB".repeat(32), extra = ",\"licenceUrl\":\"{repoRaw}/LICENSE\",\"source\":\" test \"")), raw)
        val s = specs.single()
        assertThat(s.url).isEqualTo("$raw/models/x.onnx")
        assertThat(s.licenceUrl).isEqualTo("$raw/LICENSE")
        assertThat(s.sha256).isEqualTo("ab".repeat(32))
        assertThat(s.purpose).isEqualTo(ModelPurpose.DETECTION)
        assertThat(s.fileName).isEqualTo("model.onnx")
        assertThat(s.source).isEqualTo("test")
        assertThat(s.minRamMb).isEqualTo(3000)
        assertThat(s.memoryMb).isEqualTo(120)
    }

    @Test
    fun refusesUnsafeOrBrokenEntries() {
        val cases =
            mapOf(
                "plain http" to manifest(entry(url = "http://example.org/m.onnx")),
                "file url" to manifest(entry(url = "file:///sdcard/m.onnx")),
                "short sha" to manifest(entry(sha = "abc")),
                "non-hex sha" to manifest(entry(sha = "z".repeat(64))),
                "unknown purpose" to manifest(entry(purpose = "mining")),
                "id with slash" to manifest(entry(id = "../evil")),
                "zero size" to manifest(entry(size = 0)),
                "too big" to manifest(entry(size = ModelManifestParser.MAX_SIZE_BYTES + 1)),
                "duplicate id" to manifest(entry(), entry()),
                "wrong schema" to """{"schema":2,"models":[]}""",
                "not json" to "models: none",
            )
        for ((name, text) in cases) {
            val e = assertThrows(name, ManifestException::class.java) { ModelManifestParser.parse(text, raw) }
            assertThat(e.message).isNotEmpty()
        }
    }

    @Test
    fun overrideReplacesSameIdAndAddsNewOnes() {
        val base = ModelManifestParser.parse(manifest(entry(id = "m-a"), entry(id = "m-b")), raw)
        val extra = ModelManifestParser.parse(manifest(entry(id = "m-b", size = 5), entry(id = "m-c")), raw)
        val merged = ModelManifestParser.merge(base, extra)
        assertThat(merged.models.map { it.id }).containsExactly("m-a", "m-b", "m-c").inOrder()
        assertThat(merged.find("m-b")!!.sizeBytes).isEqualTo(5)
        assertThat(merged.source).isEqualTo(ManifestSource.Override(replaced = 1, added = 1))
    }

    @Test
    fun catalogUsesTheOverrideFileOrSaysWhyItWasIgnored() = runTest {
        val file = File(tmp.root, "manifest.json")
        val catalog = ModelCatalog({ manifest(entry(id = "m-a")) }, { file }, raw)
        assertThat(catalog.manifest().source).isEqualTo(ManifestSource.Bundled)

        file.writeText(manifest(entry(id = "m-a", size = 7), entry(id = "m-z")))
        val m = catalog.reload()
        assertThat(m.models.map { it.id }).containsExactly("m-a", "m-z")
        assertThat(m.find("m-a")!!.sizeBytes).isEqualTo(7)

        file.writeText(manifest(entry(id = "m-q", url = "http://insecure.example/m.onnx")))
        val rejected = catalog.reload()
        assertThat(rejected.models.map { it.id }).containsExactly("m-a")
        assertThat((rejected.source as ManifestSource.OverrideRejected).reason).contains("https")
    }

    /** The bundled list, the committed self-test file and its generator must agree (models/README.md). */
    @Test
    fun bundledManifestMatchesTheCommittedSelftestModel() {
        val root = File(System.getProperty("mtl.repoRoot") ?: "../..")
        val text = File(root, "ml/runtime/src/main/assets/models/manifest.json").readText()
        val specs = ModelManifestParser.parse(text, raw)
        val selftest = specs.single { it.purpose == ModelPurpose.SELFTEST }
        assertThat(selftest.url).isEqualTo("$raw/models/selftest/selftest-matmul-v1.onnx")
        val file = File(root, "models/selftest/selftest-matmul-v1.onnx")
        assertThat(file.length()).isEqualTo(selftest.sizeBytes)
        assertThat(ModelDownloader.sha256(file)).isEqualTo(selftest.sha256)
        assertThat(file.readBytes()).isEqualTo(OnnxModels.matMul(OnnxModels.SELFTEST_N))
    }

    /**
     * M05: the bundled detector entry is pinned (a Hugging Face revision, not "main"), HTTPS, Apache-2.0 as in ADR 0009,
     * and the test-model script that CI uses downloads exactly the same file.
     */
    @Test
    fun detectorEntryIsPinnedAndMatchesTheTestModelScript() {
        val root = File(System.getProperty("mtl.repoRoot") ?: "../..")
        val specs = ModelManifestParser.parse(File(root, "ml/runtime/src/main/assets/models/manifest.json").readText(), raw)
        val detector = specs.single { it.purpose == ModelPurpose.DETECTION }
        assertThat(detector.url).startsWith("https://huggingface.co/ogkalu/comic-text-and-bubble-detector/resolve/")
        assertThat(detector.url).doesNotContain("/resolve/main/")
        assertThat(detector.licence).isEqualTo("Apache-2.0")
        val script = File(root, "scripts/fetch-test-models.sh").readText()
        assertThat(script).contains(detector.url)
        assertThat(script).contains(detector.sha256)
    }

    /** M08.catalog: both language models are pinned, open, list their backends, and CI runs the recommended one. */
    @Test
    fun languageModelsArePinnedAndMatchTheTestModelScript() {
        val root = File(System.getProperty("mtl.repoRoot") ?: "../..")
        val specs = ModelManifestParser.parse(File(root, "ml/runtime/src/main/assets/models/manifest.json").readText(), raw).filter { it.purpose == ModelPurpose.TRANSLATION }
        assertThat(specs.map { it.id }).containsExactly("gemma-4-e2b", "gemma-4-e4b").inOrder()
        for (s in specs) {
            assertThat(s.url).matches("https://huggingface\\.co/litert-community/gemma-4-E[24]B-it-litert-lm/resolve/[0-9a-f]{40}/gemma-4-E[24]B-it\\.litertlm")
            assertThat(s.licence).isEqualTo("Apache-2.0")
            assertThat(s.backends).containsExactly(Accelerator.GPU, Accelerator.CPU).inOrder()
            assertThat(s.fileName).isEqualTo("model.litertlm")
        }
        val script = File(root, "scripts/fetch-test-models.sh").readText()
        assertThat(script).contains(specs.first().url)
        assertThat(script).contains(specs.first().sha256)
    }

    @Test
    fun backendsAreForLanguageModelsAndAlwaysInTheSameOrder() {
        fun llm(extra: String) = manifest(entry(purpose = "translation", extra = extra).replace("\"onnx\"", "\"litertlm\""))
        assertThat(ModelManifestParser.parse(llm(""), raw).single().backends).containsExactly(Accelerator.GPU, Accelerator.CPU).inOrder()
        assertThat(ModelManifestParser.parse(llm(",\"backends\":[\"cpu\",\"npu\",\"gpu\"]"), raw).single().backends).containsExactly(Accelerator.GPU, Accelerator.NPU, Accelerator.CPU).inOrder()
        assertThat(ModelManifestParser.parse(manifest(entry()), raw).single().backends).isEmpty()
        assertThrows(ManifestException::class.java) { ModelManifestParser.parse(llm(",\"backends\":[\"tpu\"]"), raw) }
        assertThrows(ManifestException::class.java) { ModelManifestParser.parse(manifest(entry(extra = ",\"backends\":[\"gpu\"]")), raw) }
    }

    /** M06: the same for the text recognition entry (ADR 0010). */
    @Test
    fun ocrEntryIsPinnedAndMatchesTheTestModelScript() {
        val root = File(System.getProperty("mtl.repoRoot") ?: "../..")
        val specs = ModelManifestParser.parse(File(root, "ml/runtime/src/main/assets/models/manifest.json").readText(), raw)
        val ocr = specs.single { it.purpose == ModelPurpose.OCR }
        assertThat(ocr.url).matches("https://huggingface\\.co/fumetodev/PP-OCRv6_small_rec_manga_ONNX/resolve/[0-9a-f]{40}/.+\\.onnx")
        assertThat(ocr.licence).isEqualTo("Apache-2.0")
        val script = File(root, "scripts/fetch-test-models.sh").readText()
        assertThat(script).contains(ocr.url)
        assertThat(script).contains(ocr.sha256)
    }

    /** M09.model.pinned: the same for the inpainting entry (ADR 0013). */
    @Test
    fun inpaintingEntryIsPinnedAndMatchesTheTestModelScript() {
        val root = File(System.getProperty("mtl.repoRoot") ?: "../..")
        val specs = ModelManifestParser.parse(File(root, "ml/runtime/src/main/assets/models/manifest.json").readText(), raw)
        val lama = specs.single { it.purpose == ModelPurpose.INPAINTING }
        assertThat(lama.url).matches("https://huggingface\\.co/Liiesl/lama-manga-onnx-quant/resolve/[0-9a-f]{40}/.+\\.onnx")
        assertThat(lama.licence).isEqualTo("Apache-2.0")
        val script = File(root, "scripts/fetch-test-models.sh").readText()
        assertThat(script).contains(lama.url)
        assertThat(script).contains(lama.sha256)
    }

    /** The app's self-test check uses the same weights and answer as the fixture generator. */
    @Test
    fun selfTestAnswerMatchesTheGenerator() {
        assertThat(SelfTest.N).isEqualTo(OnnxModels.SELFTEST_N)
        for (i in 0 until 256 step 17) for (j in 0 until 256 step 13) assertThat(SelfTest.weight(i, j)).isEqualTo(OnnxModels.weight(i, j))
        assertThat(SelfTest.expected).isEqualTo(OnnxModels.expectedForOnes(256))
    }

    /** M07.fix.cpu-models: on the S25 both vision models are faster without XNNPACK (reading 801 against 2008 ms a page). */
    @Test
    fun visionModelsAreMarkedFasterOnCpu() {
        val models = ModelManifestParser.parse(java.io.File("src/main/assets/models/manifest.json").readText(), "https://example.org/r").associateBy { it.id }
        assertThat(models.getValue("comic-detector-v4s").fasterOnCpu).isTrue()
        assertThat(models.getValue("ppocr-v6s-manga").fasterOnCpu).isTrue()
        assertThat(models.getValue("lama-manga").fasterOnCpu).isTrue()
        assertThat(models.getValue("selftest-matmul").fasterOnCpu).isFalse()
        // Only the text removal model was fastest with six (S25, 22 Dec 2026).
        assertThat(models.filterValues { it.threads != null }.mapValues { it.value.threads }).containsExactly("lama-manga", 6)
    }
}
