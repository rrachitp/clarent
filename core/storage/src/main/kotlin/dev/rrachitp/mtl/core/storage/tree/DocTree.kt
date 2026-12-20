package dev.rrachitp.mtl.core.storage.tree

import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.RandomAccessSource
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** A file or folder in a [DocTree]. [id] is opaque (a SAF document id, or a relative path for [FileDocTree]). */
data class DocNode(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    /** Milliseconds since the epoch; 0 when the provider doesn't say. */
    val lastModified: Long,
)

/**
 * Read-only view of a folder tree. The scanner only needs to list folders and open files, so implementations have no
 * way to write, rename or delete: Mihon's downloads are never changed (DESIGN.md §4.1). Writing to `local/` arrives
 * with export (M10) as a separate, narrower interface.
 */
interface DocTree {
    val root: DocNode

    fun children(dir: DocNode): List<DocNode>

    /** Random access to a file (archives). The caller owns and closes it. */
    fun openSource(file: DocNode): RandomAccessSource

    /** Sequential read of a file (loose page images). The caller closes it. */
    fun openStream(file: DocNode): InputStream
}

/** A [DocTree] over a plain directory: tests, the fake library, and debug-only fixture folders on the phone. */
class FileDocTree(
    private val rootDir: File,
) : DocTree {
    override val root: DocNode = node(rootDir, "")

    override fun children(dir: DocNode): List<DocNode> {
        val f = resolve(dir)
        val list = f.listFiles() ?: return emptyList()
        return list.map { node(it, if (dir.id.isEmpty()) it.name else "${dir.id}/${it.name}") }
    }

    override fun openSource(file: DocNode): RandomAccessSource = FileChannelSource.open(resolve(file))

    override fun openStream(file: DocNode): InputStream = resolve(file).inputStream().buffered()

    private fun resolve(node: DocNode): File {
        val f = if (node.id.isEmpty()) rootDir else File(rootDir, node.id)
        // Ids come from this tree, but never let one escape the root.
        val rootPath = rootDir.canonicalPath
        val path = f.canonicalPath
        if (path != rootPath && !path.startsWith(rootPath + File.separator)) throw FileNotFoundException("outside the tree: ${node.id}")
        return f
    }

    private fun node(
        f: File,
        id: String,
    ) = DocNode(id = id, name = f.name, isDirectory = f.isDirectory, size = if (f.isFile) f.length() else 0L, lastModified = f.lastModified())
}
