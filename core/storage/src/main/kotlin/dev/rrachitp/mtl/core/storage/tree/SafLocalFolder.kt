package dev.rrachitp.mtl.core.storage.tree

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.RandomAccessSource
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream

/** [LocalFolder] over the Storage Access Framework tree the user picked. Needs its write permission. */
class SafLocalFolder(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : LocalFolder {
    private val tree = SafDocTree(resolver, treeUri)

    override fun series(name: String): SeriesFolder {
        requirePlainName(name)
        val local = child(tree.root, LOCAL, true) ?: create(tree.root, Document.MIME_TYPE_DIR, LOCAL)
        return Dir(child(local, name, true) ?: create(local, Document.MIME_TYPE_DIR, name))
    }

    override fun existing(name: String): SeriesFolder? {
        requirePlainName(name)
        return child(tree.root, LOCAL, true)?.let { child(it, name, true) }?.let(::Dir)
    }

    /** Shared storage ignores upper and lower case, so a lookup must too, or it would create "Name (1)". */
    private fun child(
        dir: DocNode,
        name: String,
        directory: Boolean,
    ): DocNode? {
        val found = tree.children(dir).filter { it.isDirectory == directory }
        return found.firstOrNull { it.name == name } ?: found.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    private fun uri(node: DocNode): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, node.id)

    private fun create(
        parent: DocNode,
        mime: String,
        name: String,
    ): DocNode {
        val created = guarded { DocumentsContract.createDocument(resolver, uri(parent), mime, name) } ?: throw IOException("could not create a file in Mihon's folder")
        val node = DocNode(DocumentsContract.getDocumentId(created), nameOf(created), mime == Document.MIME_TYPE_DIR, 0, 0)
        if (!node.name.equals(name, ignoreCase = true)) {
            // The provider chose another name ("name (1)"): Mihon would show a second series or chapter.
            guarded { DocumentsContract.deleteDocument(resolver, created) }
            throw IOException("the folder did not accept the file name")
        }
        return node
    }

    private fun nameOf(uri: Uri): String = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: throw FileNotFoundException("the new file is not there")

    /** A revoked permission arrives as SecurityException, a full or removed card as an unchecked exception of the provider. */
    private fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw NoWriteAccessException(e)
    } catch (e: IllegalArgumentException) {
        throw IOException("the folder refused the change", e)
    } catch (e: IllegalStateException) {
        throw IOException("the folder refused the change", e)
    } catch (e: UnsupportedOperationException) {
        throw IOException("the folder can't do this", e)
    }

    private inner class Dir(
        private val dir: DocNode,
    ) : SeriesFolder {
        override val name: String get() = dir.name

        private fun find(name: String): DocNode? {
            requirePlainName(name)
            return child(dir, name, false)
        }

        private fun require(name: String): DocNode = find(name) ?: throw FileNotFoundException(name)

        override fun files(): Map<String, Long> = tree.children(dir).filter { !it.isDirectory }.associate { it.name to it.size }

        override fun write(name: String): OutputStream {
            // octet-stream: with a known type the provider would add its own extension.
            val node = find(name) ?: create(dir, "application/octet-stream", name)
            return guarded { resolver.openOutputStream(uri(node), "wt") } ?: throw FileNotFoundException(name)
        }

        override fun source(name: String): RandomAccessSource {
            val pfd = resolver.openFileDescriptor(uri(require(name)), "r") ?: throw FileNotFoundException(name)
            return try {
                FileChannelSource(FileInputStream(pfd.fileDescriptor).channel, pfd)
            } catch (t: Throwable) {
                pfd.close()
                throw t
            }
        }

        override fun rename(
            from: String,
            to: String,
        ) {
            requirePlainName(to)
            if (find(to) != null) throw IOException("the name is taken")
            val renamed = guarded { DocumentsContract.renameDocument(resolver, uri(require(from)), to) }
            if (renamed != null && !nameOf(renamed).equals(to, ignoreCase = true)) {
                guarded { DocumentsContract.renameDocument(resolver, renamed, from) }
                throw IOException("the folder did not accept the file name")
            }
        }

        override fun delete(name: String): Boolean {
            val node = find(name) ?: return true
            return try {
                guarded { DocumentsContract.deleteDocument(resolver, uri(node)) }
            } catch (_: FileNotFoundException) {
                true
            }
        }

        override fun deleteAll() {
            guarded { DocumentsContract.deleteDocument(resolver, uri(dir)) }
        }
    }

    private companion object {
        const val LOCAL = "local"
    }
}

/** The app may read the picked folder but not write to it (or not any more). The user has to pick it again. */
class NoWriteAccessException(
    cause: Throwable? = null,
) : IOException("no permission to write to Mihon's folder", cause)
