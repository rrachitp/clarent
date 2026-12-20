package dev.rrachitp.mtl.ml.runtime

import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import java.security.MessageDigest

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun spec(
    bytes: ByteArray,
    url: String = "https://example.org/m.onnx",
    id: String = "m",
    version: String = "1",
    memoryMb: Int = 8,
    minRamMb: Int = 2048,
) = ModelSpec(
    id = id,
    name = "Model $id",
    purpose = ModelPurpose.SELFTEST,
    version = version,
    format = "onnx",
    url = url,
    sizeBytes = bytes.size.toLong(),
    sha256 = sha256(bytes),
    licence = "MIT",
    licenceUrl = null,
    minRamMb = minRamMb,
    memoryMb = memoryMb,
    source = null,
)
