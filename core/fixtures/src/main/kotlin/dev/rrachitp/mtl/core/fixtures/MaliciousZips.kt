package dev.rrachitp.mtl.core.fixtures

/**
 * The hostile and broken archives that the safe CBZ reader must refuse (M03 AC). The same catalogue runs in JVM unit
 * tests and on the phone (StorageDeviceTest), so the Android file-descriptor path is covered too.
 *
 * [reason] is a `ZipRejectReason` or `ImageRejectReason` name; [phase] says when it must be caught: when the archive
 * is opened (central directory), when the entry is read, or when the page header is checked.
 */
object MaliciousZips {
    enum class Phase { OPEN, READ, PAGE }

    data class Case(
        val id: String,
        val reason: String,
        val phase: Phase,
        val bytes: () -> ByteArray,
    )

    private val page = TinyImages.png(4, 4)

    private fun one(entry: RawZip.Entry) = RawZip().add(entry).build()

    val cases: List<Case> =
        listOf(
            Case("zip-slip-parent", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("../../evil.png", page)) },
            Case("zip-slip-absolute", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("/data/local/tmp/evil.png", page)) },
            Case("zip-slip-backslash", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("..\\..\\evil.png", page)) },
            Case("zip-slip-drive", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("C:/evil.png", page)) },
            Case("zip-slip-inner", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("pages/../../evil.png", page)) },
            Case("control-character", "UNSAFE_PATH", Phase.OPEN) { one(RawZip.Entry("001\u0000.png", page)) },
            Case("too-many-entries", "TOO_MANY_ENTRIES", Phase.OPEN) {
                RawZip().apply { repeat(5_001) { add("%05d.png".format(it), byteArrayOf(1)) } }.build()
            },
            Case("bomb-ratio", "RATIO_TOO_HIGH", Phase.OPEN) { one(RawZip.Entry("001.png", ByteArray(8 * 1024 * 1024), deflate = true)) },
            Case("bomb-lying-size", "SIZE_MISMATCH", Phase.READ) {
                one(RawZip.Entry("001.png", ByteArray(8 * 1024 * 1024), deflate = true, declaredSize = 1_000))
            },
            Case("entry-too-large", "ENTRY_TOO_LARGE", Phase.OPEN) { one(RawZip.Entry("001.png", page, deflate = true, declaredSize = 200L * 1024 * 1024)) },
            Case("bomb-overlapping", "OVERLAPPING_ENTRIES", Phase.OPEN) {
                RawZip().add(RawZip.Entry("001.png", page)).add(RawZip.Entry("002.png", page, shareDataOf = 0)).build()
            },
            Case("duplicate-names", "DUPLICATE_NAME", Phase.OPEN) { RawZip().add("001.png", page).add("001.png", page).build() },
            Case("encrypted", "ENCRYPTED", Phase.OPEN) { one(RawZip.Entry("001.png", page, flags = 0x0801)) },
            Case("unsupported-method", "UNSUPPORTED_METHOD", Phase.OPEN) { one(RawZip.Entry("001.png", page, methodOverride = 12)) },
            Case("zip64", "ZIP64_UNSUPPORTED", Phase.OPEN) { RawZip().add("001.png", page).apply { zip64Locator = true }.build() },
            Case("multi-disk", "MULTI_DISK", Phase.OPEN) { RawZip().add("001.png", page).apply { diskNumber = 1 }.build() },
            Case("local-name-mismatch", "LOCAL_HEADER_MISMATCH", Phase.READ) { one(RawZip.Entry("001.png", page, localName = "../x.png")) },
            Case("bad-crc", "CRC_MISMATCH", Phase.READ) { one(RawZip.Entry("001.png", page, crcOverride = 0x12345678)) },
            Case("truncated", "NOT_A_ZIP", Phase.OPEN) { RawZip().add("001.png", page).build().let { it.copyOf(it.size - 30) } },
            Case("not-a-zip", "NOT_A_ZIP", Phase.OPEN) { ByteArray(4096) { (it * 31).toByte() } },
            Case("image-side-too-long", "SIDE_TOO_LONG", Phase.PAGE) { one(RawZip.Entry("001.png", TinyImages.pngHeaderOnly(100_000, 100_000))) },
            Case("image-too-many-pixels", "TOO_MANY_PIXELS", Phase.PAGE) { one(RawZip.Entry("001.png", TinyImages.pngHeaderOnly(60_000, 60_000))) },
        )
}
