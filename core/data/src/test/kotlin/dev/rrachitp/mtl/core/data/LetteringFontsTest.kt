package dev.rrachitp.mtl.core.data

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.LetteringFont
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.InputStream

/** M10.fonts: the bundled fonts load and are different, each has its licence, and only a real font replaces the user's own. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LetteringFontsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fonts = LetteringFonts(context)

    private fun width(face: Typeface) = Paint().apply {
        typeface = face
        textSize = 100f
    }.measureText("Wait! Did you hear that?")

    private fun asset(name: String) = context.assets.open("fonts/$name")

    @Test
    fun bundledFontsLoadWithTheirLicences() {
        val widths = LetteringFont.entries.filter { it != LetteringFont.OWN }.map { width(fonts.typeface(it)) } + width(fonts.soundEffects()) + width(Typeface.DEFAULT)
        assertThat(widths.toSet()).hasSize(6)
        val files = context.assets.list("fonts")!!.toList()
        for (font in files.filter { it.endsWith(".ttf") }) {
            val licence = asset(font.substringBefore('-') + "-OFL.txt").use { it.readBytes().decodeToString() }
            assertThat(licence).contains("SIL OPEN FONT LICENSE Version 1.1")
        }
    }

    @Test
    fun theUsersOwnFontIsCheckedBeforeItIsKept() = runBlocking {
        // A Windows host may refuse to rename a font file that was just loaded (it is still mapped). Android and Linux allow it.
        assumeFalse("not on a Windows host", System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val neue = width(fonts.typeface(LetteringFont.COMIC_NEUE))
        assertThat(fonts.own.first()).isNull()
        assertThat(width(fonts.typeface(LetteringFont.OWN))).isEqualTo(neue)

        assertThat(asset("Bangers-Regular.ttf").use { fonts.import("Mine.ttf", it) }).isEqualTo(FontImport.DONE)
        val mine = width(fonts.typeface(LetteringFont.OWN))
        assertThat(mine).isEqualTo(width(fonts.soundEffects()))
        assertThat(fonts.own.first()).isEqualTo(OwnFont("Mine.ttf"))

        assertThat(fonts.import("x.ttf", "not a font".byteInputStream())).isEqualTo(FontImport.NOT_A_FONT)
        assertThat(fonts.import("x.ttf", ByteArray(0).inputStream())).isEqualTo(FontImport.NOT_A_FONT)
        val endless =
            object : InputStream() {
                override fun read() = 0

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) = len
            }
        assertThat(fonts.import("x.ttf", endless)).isEqualTo(FontImport.TOO_LARGE)
        assertThat(width(LetteringFonts(context).typeface(LetteringFont.OWN))).isEqualTo(mine)
        assertThat(fonts.own.first()).isEqualTo(OwnFont("Mine.ttf"))
    }
}
