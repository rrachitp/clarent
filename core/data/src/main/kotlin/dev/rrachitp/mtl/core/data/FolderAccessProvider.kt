package dev.rrachitp.mtl.core.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.storage.tree.DocTree
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import dev.rrachitp.mtl.core.storage.tree.LocalFolder
import dev.rrachitp.mtl.core.storage.tree.SafDocTree
import dev.rrachitp.mtl.core.storage.tree.SafLocalFolder
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns the saved folder URI into a readable [DocTree] and manages its persisted permission. Only SAF tree URIs are
 * accepted in release builds; `file://` folders (fixture libraries for device tests) work only in debuggable builds.
 */
interface FolderAccessProvider {
    fun hasAccess(uri: String): Boolean

    /** Keeps the permission the folder picker granted across restarts. */
    fun persist(uri: String)

    fun release(uri: String)

    fun open(uri: String): DocTree

    /** False if the folder was picked without write permission, or it was taken back: the user has to pick it again. */
    fun canWrite(uri: String): Boolean

    /** The way to write translations into `local/`, and nowhere else. */
    fun local(uri: String): LocalFolder

    /** Short display form of the folder ("Mihon" for primary:Mihon), never a full path. */
    fun displayName(uri: String): String
}

@Singleton
class AndroidFolderAccessProvider
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) : FolderAccessProvider {
    private val resolver get() = context.contentResolver
    private val debuggable get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    override fun hasAccess(uri: String): Boolean {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return debuggable && File(u.path.orEmpty()).isDirectory
        return resolver.persistedUriPermissions.any { it.uri == u && it.isReadPermission }
    }

    override fun persist(uri: String) {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        try {
            // Write is needed from M10 on (translations go to local/); the picker grants it for trees.
            resolver.takePersistableUriPermission(u, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            resolver.takePersistableUriPermission(u, read)
        }
    }

    override fun release(uri: String) {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.releasePersistableUriPermission(u, flags) }
    }

    override fun open(uri: String): DocTree {
        val u = Uri.parse(uri)
        return when (u.scheme) {
            "content" -> SafDocTree(resolver, u)

            "file" -> {
                if (!debuggable) throw SecurityException("file:// folders are only allowed in debug builds")
                FileDocTree(File(u.path.orEmpty()))
            }

            else -> throw SecurityException("unsupported folder URI scheme")
        }
    }

    override fun canWrite(uri: String): Boolean {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return hasAccess(uri)
        return resolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
    }

    override fun local(uri: String): LocalFolder {
        val u = Uri.parse(uri)
        return when (u.scheme) {
            "content" -> SafLocalFolder(resolver, u)

            "file" -> {
                if (!debuggable) throw SecurityException("file:// folders are only allowed in debug builds")
                FileLocalFolder(File(u.path.orEmpty()))
            }

            else -> throw SecurityException("unsupported folder URI scheme")
        }
    }

    override fun displayName(uri: String): String {
        val u = Uri.parse(uri)
        if (u.scheme == "file") return u.lastPathSegment.orEmpty()
        val id = runCatching { DocumentsContract.getTreeDocumentId(u) }.getOrNull() ?: return ""
        return id.substringAfter(':').substringAfterLast('/').ifEmpty { id.substringBefore(':') }
    }
}
