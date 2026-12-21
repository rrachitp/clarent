package dev.rrachitp.mtl.core.logging

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RedactorTest {
    private val r = Redactor()
    private val fakeKey = "AIza" + "SyD3adb33fC0ffee0123456789abcdefGHIJK"

    @Test
    fun removesGoogleApiKeyAnywhere() {
        val out = r.redact("calling gemini with $fakeKey now")
        assertThat(out).doesNotContain(fakeKey)
        assertThat(out).contains(Redactor.SECRET)
    }

    @Test
    fun removesKeyInUrlQuery() {
        val out = r.redact("GET https://example.test/v1/models?pageSize=5&key=abc123XYZ&x=1")
        assertThat(out).isEqualTo("GET https://example.test/v1/models?pageSize=5&key=${Redactor.SECRET}&x=1")
    }

    @Test
    fun removesHeaderAndJsonSecrets() {
        assertThat(r.redact("x-goog-api-key: s3cr3tvalue")).isEqualTo("x-goog-api-key: ${Redactor.SECRET}")
        assertThat(r.redact("Authorization: Bearer abc.def-ghi")).doesNotContain("abc.def-ghi")
        assertThat(r.redact("""{"apiKey":"hunter2","model":"m"}""")).isEqualTo("""{"apiKey":"${Redactor.SECRET}","model":"m"}""")
        assertThat(r.redact("password=letmein&user=x")).isEqualTo("password=${Redactor.SECRET}&user=x")
    }

    @Test
    fun removesJwtAndEmail() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3OCJ9.c2lnbmF0dXJlMTIz"
        assertThat(r.redact("t $jwt")).doesNotContain(jwt)
        assertThat(r.redact("mail me at someone.name@example.com")).isEqualTo("mail me at [email]")
    }

    @Test
    fun shortensUserPathsAndContentUris() {
        assertThat(r.redact("/storage/emulated/0/Mihon/downloads/a.cbz")).isEqualTo("<storage>/Mihon/downloads/a.cbz")
        assertThat(r.redact("/data/user/0/dev.example.app/files/logs")).isEqualTo("<app>/files/logs")
        assertThat(r.redact("uri=content://com.android.externalstorage.documents/tree/primary%3AMihon done"))
            .isEqualTo("uri=content://com.android.externalstorage.documents/<uri> done")
    }

    @Test
    fun leavesNormalTextAlone() {
        val text = "Translated 12 bubbles on page 3 in 840 ms (model=flash, keyword=tokens)"
        assertThat(r.redact(text)).isEqualTo(text)
    }

    @Test
    fun extraRulesApply() {
        val custom = Redactor(listOf(Redactor.Rule(Regex("SECRET-\\d+"), "[x]")))
        assertThat(custom.redact("id SECRET-42")).isEqualTo("id [x]")
    }

    /** M07: Google's authorization keys (since May 2026), and any secret the app holds, whatever it looks like. */
    @Test
    fun newKeyFormatAndRegisteredSecretsAreRemoved() {
        val auth = "AQ." + "Ab8RN6" + "x".repeat(40)
        assertThat(Redactor().redact("sent $auth to server")).isEqualTo("sent [REDACTED] to server")
        val odd = "zz+odd/secret=value~1"
        assertThat(Redactor().redact("x $odd y")).contains("odd")
        Redactor.registerSecret(odd)
        assertThat(Redactor().redact("x $odd y")).isEqualTo("x [REDACTED] y")
        Redactor.registerSecret("the")
        assertThat(Redactor().redact("the end")).isEqualTo("the end")
    }
}
