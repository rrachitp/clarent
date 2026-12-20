package dev.rrachitp.mtl.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class ResourceScopeTest {
    private class Res(
        val name: String,
        val log: MutableList<String>,
        val fail: Boolean = false,
    ) : AutoCloseable {
        override fun close() {
            log += name
            if (fail) error("close failed: $name")
        }
    }

    @Test
    fun closesInReverseOrder() {
        val log = mutableListOf<String>()
        resourceScope { scope ->
            scope.own(Res("a", log))
            scope.own(Res("b", log))
            scope.own(Res("c", log))
        }
        assertThat(log).containsExactly("c", "b", "a").inOrder()
    }

    @Test
    fun keepsClosingWhenOneFailsAndRethrowsFirstError() {
        val log = mutableListOf<String>()
        val error =
            assertThrows(IllegalStateException::class.java) {
                resourceScope { scope ->
                    scope.own(Res("a", log, fail = true))
                    scope.own(Res("b", log, fail = true))
                    scope.own(Res("c", log))
                }
            }
        assertThat(log).containsExactly("c", "b", "a").inOrder()
        assertThat(error).hasMessageThat().contains("b")
        assertThat(error.suppressed.map { it.message }).containsExactly("close failed: a")
    }

    @Test
    fun closeIsIdempotentAndOwnAfterCloseFails() {
        val log = mutableListOf<String>()
        val scope = ResourceScope()
        scope.own(Res("a", log))
        scope.close()
        scope.close()
        assertThat(log).containsExactly("a")
        assertThrows(IllegalStateException::class.java) { scope.own(Res("b", log)) }
    }
}
