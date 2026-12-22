package dev.rrachitp.mtl.core.storage.export

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfoWriter
import dev.rrachitp.mtl.core.storage.mihon.PageNames
import dev.rrachitp.mtl.core.storage.tree.LocalFolder
import dev.rrachitp.mtl.core.storage.tree.NoWriteAccessException
import dev.rrachitp.mtl.core.storage.tree.SeriesFolder
import dev.rrachitp.mtl.core.storage.zip.SafeZip
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Takes the pictures of a chapter one after the other, in reading order. */
fun interface PageSink {
    /** [write] sends the picture's bytes; nothing of it is kept in memory here. */
    suspend fun page(
        extension: String,
        write: (OutputStream) -> Unit,
    )
}

/** What to write besides the pages. */
data class ChapterExport(
    /** Folder in `local/`. */
    val seriesDir: String,
    /** File name without ".cbz": the original chapter's, which is how the library recognises a translation. */
    val baseName: String,
    /** Goes into the archive; Mihon shows its title, number and translator. */
    val info: ComicInfo,
    /** Goes into the series folder unless one is there. */
    val seriesInfo: ComicInfo,
    /** Writes cover.jpg unless there is a cover. */
    val cover: ((OutputStream) -> Unit)? = null,
)

enum class ExportFailure { NO_WRITE_ACCESS, STORAGE_FULL, NO_PAGES, NOT_WRITTEN }

sealed interface ExportOutcome {
    data class Done(
        val seriesDir: String,
        val fileName: String,
        val pages: Int,
        val bytes: Long,
        /** An earlier translation of the chapter was replaced. */
        val replaced: Boolean,
    ) : ExportOutcome

    data class Failed(
        val reason: ExportFailure,
        val detail: String,
    ) : ExportOutcome
}

/**
 * Writes a translated chapter as CBZ into Mihon's `local/` folder (ROADMAP M10). Pages stream straight into the archive. It grows
 * under a name Mihon ignores (`*.tmp`), is read back, and only then gets its real name, so Mihon never sees half a chapter. An
 * earlier version is moved aside first and comes back if anything goes wrong, also after the app was killed ([recover]).
 */
class ChapterWriter(
    private val folder: LocalFolder,
) {
    suspend fun export(
        chapter: ChapterExport,
        pages: suspend PageSink.() -> Unit,
    ): ExportOutcome {
        val isNew = runCatching { folder.existing(chapter.seriesDir) == null }.getOrDefault(false)
        var dir: SeriesFolder? = null
        try {
            dir = folder.series(chapter.seriesDir)
            recover(dir, chapter.baseName + ".cbz")
            return write(dir, chapter, pages)
        } catch (e: NoWriteAccessException) {
            return failed(ExportFailure.NO_WRITE_ACCESS, e)
        } catch (e: NoPagesException) {
            cleanUp(dir, isNew)
            return failed(ExportFailure.NO_PAGES, e)
        } catch (e: IOException) {
            cleanUp(dir, isNew)
            return failed(if (isFull(e)) ExportFailure.STORAGE_FULL else ExportFailure.NOT_WRITTEN, e)
        } catch (t: Throwable) {
            // Cancelled, or a page could not be made: leave nothing behind, then let the caller know.
            cleanUp(dir, isNew)
            throw t
        }
    }

    private suspend fun write(
        dir: SeriesFolder,
        chapter: ChapterExport,
        pages: suspend PageSink.() -> Unit,
    ): ExportOutcome {
        val final = chapter.baseName + ".cbz"
        val new = temporary(final, NEW)
        var count = 0
        dir.write(new).use { raw ->
            val out = raw.buffered(BUFFER)
            val zip = Archive(out)
            try {
                // Pictures are compressed already.
                zip.setLevel(0)
                val sink =
                    PageSink { extension, write ->
                        currentCoroutineContext().ensureActive()
                        require(PageNames.isImage("x.$extension")) { "not a picture: $extension" }
                        zip.putNextEntry(ZipEntry("%04d.%s".format(++count, extension)))
                        write(KeepOpen(zip))
                        zip.closeEntry()
                    }
                sink.pages()
                if (count == 0) throw NoPagesException()
                zip.putNextEntry(ZipEntry(INFO))
                zip.write(ComicInfoWriter.write(chapter.info.copy(pageCount = count)))
                zip.closeEntry()
                zip.finish()
            } finally {
                zip.release()
            }
            out.flush()
            // On the disk before the old version goes. Not every provider can do it.
            (raw as? FileOutputStream)?.let { runCatching { it.fd.sync() } }
        }
        check(dir, new, count)
        currentCoroutineContext().ensureActive()
        seriesFiles(dir, chapter)

        val files = dir.files()
        val existing = files.keys.firstOrNull { it.equals(final, ignoreCase = true) }
        if (existing != null) {
            val old = temporary(existing, OLD)
            dir.delete(old)
            dir.rename(existing, old)
            try {
                dir.rename(new, final)
            } catch (e: IOException) {
                runCatching { dir.rename(old, existing) }
                throw e
            }
            dir.delete(old)
        } else {
            dir.rename(new, final)
        }
        Log.i(TAG, "chapter written: $count pages, ${(files[new] ?: 0) / 1024} KB, replaced ${existing != null}")
        return ExportOutcome.Done(dir.name, final, count, files[new] ?: 0, existing != null)
    }

    /**
     * The compressor's memory is outside the Java heap and stays until it is ended (M11.fix.compressor-released). Not with close(): that
     * would write the end of the archive also after a failure.
     */
    private class Archive(
        out: OutputStream,
    ) : ZipOutputStream(out) {
        fun release() = def.end()
    }

    /** The archive must open and hold every page before it takes the place of anything. */
    private fun check(
        dir: SeriesFolder,
        name: String,
        pages: Int,
    ) = SafeZip.open(dir.source(name)).use { zip ->
        val found = zip.entries.count { PageNames.isPageEntry(it.name) && it.size > 0 }
        if (found != pages || zip.entry(INFO) == null) throw IOException("the archive is not complete: $found of $pages pages")
    }

    /** Details and cover for Mihon. The chapter does not fail for them: Mihon shows it without. */
    private fun seriesFiles(
        dir: SeriesFolder,
        chapter: ChapterExport,
    ) {
        val names = dir.files().keys
        fun missing(name: String) = names.none { it.equals(name, ignoreCase = true) }
        // Keeps covers out of the phone's gallery, as Mihon itself does.
        optional(NO_MEDIA) { if (missing(NO_MEDIA)) dir.write(NO_MEDIA).close() }
        optional(INFO) { if (missing(INFO)) dir.write(INFO).use { it.write(ComicInfoWriter.write(chapter.seriesInfo)) } }
        val cover = chapter.cover
        if (cover != null && names.none { it.substringBeforeLast('.').equals("cover", ignoreCase = true) && PageNames.isImage(it) }) {
            try {
                dir.write(COVER).use { out -> out.buffered(BUFFER).also(cover).flush() }
            } catch (e: IOException) {
                Log.w(TAG, "cover not written", e)
                dir.delete(COVER)
            }
        }
    }

    private fun optional(
        what: String,
        block: () -> Unit,
    ) = try {
        block()
    } catch (e: IOException) {
        Log.w(TAG, "$what not written", e)
    }

    private fun cleanUp(
        dir: SeriesFolder?,
        isNew: Boolean,
    ) {
        if (dir == null) return
        try {
            recover(dir)
            if (isNew && dir.files().keys.none(PageNames::isArchive)) dir.deleteAll()
        } catch (e: IOException) {
            Log.w(TAG, "could not clean up", e)
        }
    }

    private class NoPagesException : IOException("no pages")

    private class KeepOpen(
        out: OutputStream,
    ) : FilterOutputStream(out) {
        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) = out.write(b, off, len)

        override fun close() = flush()
    }

    companion object {
        private const val TAG = "Export"
        private const val BUFFER = 64 * 1024
        const val INFO = "ComicInfo.xml"
        const val COVER = "cover.jpg"
        private const val NO_MEDIA = ".nomedia"
        internal const val NEW = ".new.tmp"
        internal const val OLD = ".old.tmp"
        private const val MAX_NAME_BYTES = 250

        /** File systems stop at 255 bytes; a very long chapter name is replaced by a number then. */
        internal fun temporary(
            name: String,
            suffix: String,
        ): String = (name + suffix).takeIf { it.toByteArray().size <= MAX_NAME_BYTES } ?: "%08x%s".format(name.hashCode(), suffix)

        /**
         * After a crash or a kill: unfinished files go, a chapter that was moved aside gets its name back. A very long name can't be
         * told from its number; such a file waits until its chapter ([name]) is written again.
         */
        fun recover(
            dir: SeriesFolder,
            name: String? = null,
        ) {
            val names = dir.files().keys
            for (n in names.filter { it.endsWith(NEW) }) dir.delete(n)
            for (n in names.filter { it.endsWith(OLD) }) {
                val original = n.removeSuffix(OLD).takeIf(PageNames::isArchive) ?: name?.takeIf { temporary(it, OLD) == n } ?: continue
                if (names.none { it.equals(original, ignoreCase = true) }) dir.rename(n, original) else dir.delete(n)
            }
        }

        private fun isFull(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any { t -> t.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } }

        private fun failed(
            reason: ExportFailure,
            e: Throwable,
        ): ExportOutcome.Failed {
            Log.w(TAG, "chapter not written: $reason", e)
            return ExportOutcome.Failed(reason, e.message ?: e.javaClass.simpleName)
        }
    }
}
