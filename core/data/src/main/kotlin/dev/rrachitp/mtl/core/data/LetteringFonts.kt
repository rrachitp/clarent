package dev.rrachitp.mtl.core.data

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.LetteringFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** The user's own font file. */
data class OwnFont(
    val name: String,
)

enum class FontImport { DONE, UNREADABLE, TOO_LARGE, NOT_A_FONT, NO_LATIN_LETTERS }

/**
 * The fonts translations are set in (ROADMAP M10, ADR 0014): bundled ones from assets/fonts, and one file of the user's, copied
 * into the app and checked before it is kept.
 */
@Singleton
class LetteringFonts
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val loaded = ConcurrentHashMap<String, Typeface>()
    private val changes = MutableStateFlow(0)

    // Plain strings: context.filesDir would touch the disk on the main thread.
    private val dir get() = File(context.applicationInfo.dataDir, "files/fonts")
    private val file get() = File(dir, "own.font")
    private val nameFile get() = File(dir, "own.name")

    /** Changes when a font is added or removed. */
    val own: Flow<OwnFont?> = changes.map { readOwn() }.flowOn(Dispatchers.IO)

    private fun readOwn(): OwnFont? = if (file.isFile) OwnFont(runCatching { nameFile.readText() }.getOrDefault("").ifBlank { "?" }) else null

    /** For dialogue and captions. Reads the disk the first time. */
    fun typeface(font: LetteringFont): Typeface = when (font) {
        LetteringFont.COMIC_NEUE -> asset("ComicNeue-Bold.ttf")
        LetteringFont.COMIC_RELIEF -> asset("ComicRelief-Bold.ttf")
        LetteringFont.BALSAMIQ -> asset("BalsamiqSans-Bold.ttf")
        LetteringFont.PATRICK_HAND -> asset("PatrickHand-Regular.ttf")
        LetteringFont.OWN -> loaded[OWN] ?: loadOwn() ?: asset("ComicNeue-Bold.ttf")
    }

    /** For sound effects. */
    fun soundEffects(): Typeface = asset("Bangers-Regular.ttf")

    private fun asset(name: String): Typeface = loaded.getOrPut(name) { Typeface.createFromAsset(context.assets, "fonts/$name") }

    private fun loadOwn(): Typeface? = file.takeIf { it.isFile }?.let(::parse)?.also { loaded[OWN] = it }

    suspend fun import(uri: String): FontImport = withContext(Dispatchers.IO) {
        val u = Uri.parse(uri)
        try {
            val input = context.contentResolver.openInputStream(u) ?: return@withContext FontImport.UNREADABLE
            input.use { import(displayName(u), it) }
        } catch (e: IOException) {
            Log.w(TAG, "font not readable: ${e.javaClass.simpleName}")
            FontImport.UNREADABLE
        } catch (e: SecurityException) {
            Log.w(TAG, "font not readable: ${e.javaClass.simpleName}")
            FontImport.UNREADABLE
        }
    }

    /** Keeps the old font unless the new one passes every check. */
    fun import(
        name: String,
        input: InputStream,
    ): FontImport {
        dir.mkdirs()
        val tmp = File(dir, "own.tmp")
        try {
            var total = 0L
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) return FontImport.TOO_LARGE
                    out.write(buf, 0, n)
                }
            }
            if (!hasFontHeader(tmp)) return FontImport.NOT_A_FONT
            val face = parse(tmp) ?: return FontImport.NOT_A_FONT
            if (!hasLatin(face)) return FontImport.NO_LATIN_LETTERS
            file.delete()
            if (!tmp.renameTo(file)) return FontImport.UNREADABLE
            nameFile.writeText(name.filter { it.code >= 0x20 }.take(80))
            loaded.remove(OWN)
            changes.value++
            return FontImport.DONE
        } finally {
            tmp.delete()
        }
    }

    private fun parse(f: File): Typeface? = try {
        Typeface.Builder(f).build()
    } catch (e: RuntimeException) {
        Log.w(TAG, "font refused: ${e.javaClass.simpleName}")
        null
    }

    /** Android draws missing letters in its own font, so a font without Latin letters would silently do nothing. */
    private fun hasLatin(face: Typeface): Boolean {
        val own = Paint().apply {
            typeface = face
            textSize = 100f
        }
        val system = Paint().apply { textSize = 100f }
        return listOf("AEIOU", "aeiou", "MWST").any { own.measureText(it) != system.measureText(it) }
    }

    private fun displayName(uri: Uri): String {
        val fallback = uri.lastPathSegment?.substringAfterLast('/') ?: "font"
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: fallback
    }

    companion object {
        private const val TAG = "Fonts"
        private const val OWN = "own"
        const val MAX_BYTES = 20L * 1024 * 1024

        /** TrueType, OpenType (CFF), or a collection. */
        internal fun hasFontHeader(f: File): Boolean {
            val head = ByteArray(4)
            if (f.inputStream().use { it.read(head) } != 4) return false
            return head.contentEquals(byteArrayOf(0, 1, 0, 0)) || String(head, Charsets.ISO_8859_1) in setOf("OTTO", "true", "ttcf")
        }
    }
}
