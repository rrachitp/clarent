package dev.rrachitp.mtl.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import dev.rrachitp.mtl.core.database.ChapterEntity
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.mihon.PageRef
import dev.rrachitp.mtl.core.storage.tree.DocNode
import dev.rrachitp.mtl.core.storage.tree.DocTree
import java.io.File

/**
 * Cover thumbnails: the top of the first page of a series' first chapter, decoded with sampling (never at full size),
 * saved as a small JPEG in the cache folder. The folder is capped at [maxBytes] (oldest files deleted first), and the
 * file name includes the chapter's modification time, so a re-downloaded chapter gets a new cover.
 */
class CoverStore(
    private val dir: File,
    private val maxBytes: Long = 40L * 1024 * 1024,
    private val targetWidth: Int = 360,
) {
    fun fileFor(
        seriesId: Long,
        chapter: ChapterEntity,
    ): File = File(dir, "$seriesId-${chapter.id}-${chapter.lastModified}.jpg")

    /** Returns the cached cover, or builds it. Null if the page can't be read or decoded. */
    fun coverFor(
        seriesId: Long,
        chapter: ChapterEntity,
        tree: DocTree,
    ): File? {
        val file = fileFor(seriesId, chapter)
        if (file.isFile) return file
        val node = DocNode(chapter.documentId, chapter.entryName, chapter.kind == "FOLDER", chapter.size, chapter.lastModified)
        val bitmap =
            runCatching {
                val archive = if (node.isDirectory) ChapterArchive.openFolder(tree, node) else ChapterArchive.openCbz(tree, node)
                archive.use { a -> topOf(a, a.pages.firstOrNull() ?: return null, targetWidth) }
            }.getOrNull() ?: return null
        try {
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!tmp.renameTo(file)) tmp.delete()
        } finally {
            bitmap.recycle()
        }
        trim()
        return file.takeIf { it.isFile }
    }

    /** Oldest covers go first once the folder is over its cap. */
    fun trim() {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        /** The top of a page in the 2:3 form of a cover (tall strips show their top part), at least [targetWidth] wide if the page is. */
        fun topOf(
            archive: ChapterArchive,
            page: PageRef,
            targetWidth: Int,
        ): Bitmap? {
            val info = archive.probe(page)
            val height = minOf(info.height, info.width * 3 / 2)
            var sample = 1
            while (info.width / (sample * 2) >= targetWidth) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return archive.open(page).use { s ->
                BitmapRegionDecoder.newInstance(s)?.let { d ->
                    try {
                        d.decodeRegion(Rect(0, 0, info.width, height), opts)
                    } finally {
                        d.recycle()
                    }
                }
            } ?: archive.open(page).use { BitmapFactory.decodeStream(it, null, opts) }
        }
    }
}
