package dev.rrachitp.mtl.core.storage.tree

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.rrachitp.mtl.core.storage.zip.FileChannelSource
import dev.rrachitp.mtl.core.storage.zip.RandomAccessSource
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * A [DocTree] over a Storage Access Framework tree the user picked (Mihon's storage folder). Folders are listed with
 * one [DocumentsContract] query each (much faster than DocumentFile, which queries once per property). Files are
 * opened read-only.
 */
class SafDocTree(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : DocTree {
    override val root: DocNode by lazy {
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        query(DocumentsContract.buildDocumentUriUsingTree(treeUri, id)).firstOrNull()
            ?: throw FileNotFoundException("the picked folder is not available")
    }

    override fun children(dir: DocNode): List<DocNode> = query(DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dir.id))

    override fun openSource(file: DocNode): RandomAccessSource {
        val pfd = resolver.openFileDescriptor(documentUri(file), "r") ?: throw FileNotFoundException(file.name)
        return try {
            FileChannelSource(FileInputStream(pfd.fileDescriptor).channel, pfd)
        } catch (t: Throwable) {
            pfd.close()
            throw t
        }
    }

    override fun openStream(file: DocNode): InputStream = resolver.openInputStream(documentUri(file))?.buffered() ?: throw FileNotFoundException(file.name)

    private fun documentUri(node: DocNode): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, node.id)

    private fun query(uri: Uri): List<DocNode> {
        val out = ArrayList<DocNode>()
        resolver.query(uri, PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out +=
                    DocNode(
                        id = c.getString(0),
                        name = c.getString(1) ?: "",
                        isDirectory = c.getString(2) == Document.MIME_TYPE_DIR,
                        size = if (c.isNull(3)) 0L else c.getLong(3),
                        lastModified = if (c.isNull(4)) 0L else c.getLong(4),
                    )
            }
        } ?: throw FileNotFoundException("no access to the folder (permission revoked?)")
        return out
    }

    private companion object {
        val PROJECTION =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
            )
    }
}
