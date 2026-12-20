package dev.rrachitp.mtl.core.logging

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the "Export diagnostics" zip: device/app info, log files and crash files. Every text file is
 * redacted again on the way out, so the export is safe even if an older log predates a redaction rule.
 * Files are streamed line by line, never fully loaded.
 */
class DiagnosticsExporter(
    private val redactor: Redactor,
) {
    fun export(
        output: File,
        info: Map<String, String>,
        logFiles: List<File>,
        crashFiles: List<File>,
    ): File {
        output.parentFile?.mkdirs()
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("info.txt"))
            val infoText = info.toSortedMap().entries.joinToString("\n", postfix = "\n") { "${it.key}: ${it.value}" }
            zip.write(redactor.redact(infoText).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            addAll(zip, "logs", logFiles)
            addAll(zip, "crashes", crashFiles)
        }
        return output
    }

    private fun addAll(
        zip: ZipOutputStream,
        folder: String,
        files: List<File>,
    ) {
        files.filter { it.isFile }.forEach { file ->
            zip.putNextEntry(ZipEntry("$folder/${file.name}"))
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line -> zip.write((redactor.redact(line) + "\n").toByteArray(Charsets.UTF_8)) }
            }
            zip.closeEntry()
        }
    }
}
