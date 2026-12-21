package dev.rrachitp.mtl

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * M07.fix.string-names: Android merges all modules' strings into one list and silently keeps one of two with the same name.
 * The Translation screen showed the Storage screen's offline text that way (seen in the M07 screenshots).
 */
class StringNamesTest {
    @Test
    fun noTwoModulesUseTheSameStringName() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val name = Regex("<string name=\"(\\w+)\"")
        val files =
            root
                .walkTopDown()
                .onEnter { it.name != "build" && !it.name.startsWith(".") }
                .filter { it.isFile && it.invariantSeparatorsPath.endsWith("src/main/res/values/strings.xml") }
                .toList()
        assertWithMessage("strings.xml files found").that(files.size).isAtLeast(8)
        val owners = files.flatMap { f -> name.findAll(f.readText()).map { it.groupValues[1] to f.relativeTo(root).invariantSeparatorsPath } }.groupBy({ it.first }, { it.second })
        assertWithMessage("string names used by more than one module").that(owners.filterValues { it.size > 1 }).isEmpty()
    }
}
