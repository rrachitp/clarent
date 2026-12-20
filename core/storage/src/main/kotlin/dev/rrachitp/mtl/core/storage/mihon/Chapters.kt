package dev.rrachitp.mtl.core.storage.mihon

import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfoParser
import dev.rrachitp.mtl.core.storage.image.ImageHeader
import dev.rrachitp.mtl.core.storage.image.ImageInfo
import dev.rrachitp.mtl.core.storage.image.ImageLimits
import dev.rrachitp.mtl.core.storage.tree.DocNode
import dev.rrachitp.mtl.core.storage.tree.DocTree
import dev.rrachitp.mtl.core.storage.zip.SafeZip
import dev.rrachitp.mtl.core.storage.zip.ZipEntryInfo
import dev.rrachitp.mtl.core.storage.zip.ZipLimits
import java.io.Closeable
import java.io.InputStream

/** How a chapter is stored in Mihon's downloads folder. */
enum class ChapterKind { CBZ, FOLDER }

/** File-name rules shared by the scanner and the chapter reader. */
object PageNames {
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "heif", "heic", "jxl", "bmp")
    private val ARCHIVE_EXTENSIONS = setOf("cbz", "zip")
    private val UNSUPPORTED_ARCHIVES = setOf("cbr", "rar", "cb7", "7z", "cbt", "tar", "epub")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isImage(name: String): Boolean = extension(name) in IMAGE_EXTENSIONS

    fun isArchive(name: String): Boolean = extension(name) in ARCHIVE_EXTENSIONS

    fun isUnsupportedArchive(name: String): Boolean = extension(name) in UNSUPPORTED_ARCHIVES

    /** Hidden files, macOS resource forks and Mihon's in-progress downloads (`*_tmp`, `*.tmp`). */
    fun isIgnored(name: String): Boolean = name.startsWith('.') || name.endsWith("_tmp") || name.endsWith(".tmp") || name == "__MACOSX"

    /** A page inside an archive: an image file that is not hidden and not under __MACOSX. */
    fun isPageEntry(path: String): Boolean {
        if (path.endsWith('/')) return false
        val segments = path.split('/')
        if (segments.any { it == "__MACOSX" || it.startsWith('.') }) return false
        return isImage(segments.last())
    }

    /** "page2.jpg" before "page10.jpg"; ties broken by the plain string so the order is total. */
    val naturalOrder: Comparator<String> =
        Comparator { a, b ->
            val r = compareNatural(a.lowercase(), b.lowercase())
            if (r != 0) r else a.compareTo(b)
        }

    private fun compareNatural(
        a: String,
        b: String,
    ): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                if (ca != cb) return ca - cb
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

/** One page of an opened chapter. */
data class PageRef(
    val index: Int,
    val name: String,
)

/**
 * An opened chapter (CBZ or image folder). Pages are listed up front; page bytes are streamed one at a time, and each
 * page's header is checked against [ImageLimits] before any bytes reach a decoder.
 */
class ChapterArchive private constructor(
    private val zip: SafeZip?,
    private val tree: DocTree?,
    private val folderPages: Map<String, DocNode>,
    val pages: List<PageRef>,
    val comicInfo: ComicInfo?,
    private val imageLimits: ImageLimits,
) : Closeable {
    /** Reads only the page's header and checks its size. */
    fun probe(page: PageRef): ImageInfo = rawStream(page).use { imageLimits.check(ImageHeader.probe(it)) }

    /** The page's bytes, after its header passed [probe]. The caller closes the stream. */
    fun open(page: PageRef): InputStream {
        probe(page)
        return rawStream(page)
    }

    private fun rawStream(page: PageRef): InputStream = if (zip != null) zip.open(zip.entry(page.name)!!) else tree!!.openStream(folderPages.getValue(page.name))

    override fun close() {
        zip?.close()
    }

    companion object {
        fun openCbz(
            tree: DocTree,
            file: DocNode,
            zipLimits: ZipLimits = ZipLimits(),
            imageLimits: ImageLimits = ImageLimits(),
        ): ChapterArchive {
            val zip = SafeZip.open(tree.openSource(file), zipLimits)
            try {
                val names = zip.entries.map(ZipEntryInfo::name).filter(PageNames::isPageEntry).sortedWith(PageNames.naturalOrder)
                val info =
                    zip.entries
                        .firstOrNull { it.name.equals("ComicInfo.xml", ignoreCase = true) }
                        ?.takeIf { it.size <= ComicInfoParser.MAX_BYTES }
                        ?.let { ComicInfoParser.parse(zip.readBytes(it, ComicInfoParser.MAX_BYTES)) }
                return ChapterArchive(zip, null, emptyMap(), names.mapIndexed(::PageRef), info, imageLimits)
            } catch (t: Throwable) {
                zip.close()
                throw t
            }
        }

        fun openFolder(
            tree: DocTree,
            dir: DocNode,
            imageLimits: ImageLimits = ImageLimits(),
        ): ChapterArchive {
            val children = tree.children(dir)
            val images = children.filter { !it.isDirectory && !PageNames.isIgnored(it.name) && PageNames.isImage(it.name) }.associateBy { it.name }
            val names = images.keys.sortedWith(PageNames.naturalOrder)
            val info =
                children
                    .firstOrNull { !it.isDirectory && it.name.equals("ComicInfo.xml", ignoreCase = true) && it.size <= ComicInfoParser.MAX_BYTES }
                    ?.let { node -> tree.openStream(node).use { s -> ComicInfoParser.parse(readCapped(s, ComicInfoParser.MAX_BYTES)) } }
            return ChapterArchive(null, tree, images, names.mapIndexed(::PageRef), info, imageLimits)
        }

        private fun readCapped(
            input: InputStream,
            max: Int,
        ): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) return ByteArray(max + 1)
            }
            return out.toByteArray()
        }
    }
}
