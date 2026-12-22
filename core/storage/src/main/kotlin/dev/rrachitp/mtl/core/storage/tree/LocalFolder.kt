package dev.rrachitp.mtl.core.storage.tree

import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.RandomAccessSource
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream

/**
 * The only way the app writes to Mihon's storage (DESIGN.md §4.1): series folders in `local/` and the files in them. There is no
 * way to name anything outside, so `downloads/` can't be touched even by a mistake.
 */
interface LocalFolder {
    /** Opens `local/<name>`, creating it (and `local/`) if needed. */
    fun series(name: String): SeriesFolder

    /** Opens `local/<name>` if it exists. */
    fun existing(name: String): SeriesFolder?
}

interface SeriesFolder {
    val name: String

    /** Plain files only; name to size. */
    fun files(): Map<String, Long>

    /** Creates [name], or empties it if it exists. The caller closes the stream. */
    fun write(name: String): OutputStream

    /** For checking what was written. */
    fun source(name: String): RandomAccessSource

    /** Fails if [to] exists: nothing is ever overwritten by a rename. */
    fun rename(
        from: String,
        to: String,
    )

    /** True if it is gone afterwards. */
    fun delete(name: String): Boolean

    /** Removes the folder with everything in it (the checker's test series). */
    fun deleteAll()
}

/** File and folder names that can't leave their folder. */
internal fun requirePlainName(name: String) {
    if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.code == 0 }) throw IOException("not a file name")
}

/** [LocalFolder] over a plain directory: tests, and fixture folders in debug builds. */
class FileLocalFolder(
    root: File,
) : LocalFolder {
    private val local = File(root, "local")

    override fun series(name: String): SeriesFolder {
        requirePlainName(name)
        val dir = File(local, name)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("could not create the series folder")
        return Dir(dir)
    }

    override fun existing(name: String): SeriesFolder? {
        requirePlainName(name)
        return File(local, name).takeIf { it.isDirectory }?.let(::Dir)
    }

    private class Dir(
        private val dir: File,
    ) : SeriesFolder {
        override val name: String get() = dir.name

        private fun file(name: String): File {
            requirePlainName(name)
            return File(dir, name)
        }

        override fun files(): Map<String, Long> = dir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.length() }

        override fun write(name: String): OutputStream = file(name).outputStream()

        override fun source(name: String) = FileChannelSource.open(file(name))

        override fun rename(
            from: String,
            to: String,
        ) {
            if (!file(from).isFile) throw FileNotFoundException(from)
            if (file(to).exists()) throw IOException("the name is taken")
            if (!file(from).renameTo(file(to))) throw IOException("could not rename")
        }

        override fun delete(name: String): Boolean = file(name).let { it.delete() || !it.exists() }

        override fun deleteAll() {
            dir.deleteRecursively()
        }
    }
}
