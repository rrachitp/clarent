package dev.rrachitp.mtl.core.logging

/**
 * Removes secrets and personal paths from text before it is logged, written to a crash file or exported
 * (DESIGN.md §7). It is applied by [Log] to every message and stack trace, and again by the diagnostics
 * exporter, so a sink never sees raw secrets.
 */
class Redactor(
    extraRules: List<Rule> = emptyList(),
) {
    data class Rule(
        val pattern: Regex,
        val replacement: String,
    )

    private val rules = DEFAULT_RULES + extraRules

    fun redact(text: String): String {
        // Exact secrets first: a pattern below could otherwise cut one in half and leave the rest readable.
        val clean = knownSecrets.fold(text) { acc, secret -> acc.replace(secret, SECRET) }
        return rules.fold(clean) { acc, rule -> rule.pattern.replace(acc, rule.replacement) }
    }

    companion object {
        const val SECRET = "[REDACTED]"
        private const val MIN_SECRET = 8

        /** Secrets the app holds right now, whatever they look like (longest first). Memory only. */
        @Volatile
        private var knownSecrets: List<String> = emptyList()

        /**
         * Removes [secret] from everything logged, crashed or exported from now on (M07). Google changed its API key
         * format in 2026, so a pattern alone is not enough. Values under 8 characters are ignored (they would match
         * ordinary words).
         */
        @Synchronized
        fun registerSecret(secret: String) {
            if (secret.length < MIN_SECRET || secret in knownSecrets) return
            knownSecrets = (knownSecrets + secret).sortedByDescending { it.length }
        }

        val DEFAULT_RULES: List<Rule> =
            listOf(
                // Google API keys: "AIza..." (standard keys) and "AQ." (authorization keys).
                Rule(Regex("AIza[0-9A-Za-z_\\-]{30,}"), SECRET),
                Rule(Regex("\\bAQ\\.[0-9A-Za-z_\\-]{20,}"), SECRET),
                // "Authorization: Bearer xyz" and bare "Bearer xyz".
                Rule(Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=\\-]+"), "Bearer $SECRET"),
                // key=value / key: value / "key":"value" for secret-looking names.
                Rule(
                    Regex(
                        "(?i)(\"?\\b(?:x-goog-api-key|api[_-]?key|key|access[_-]?token|refresh[_-]?token|token|secret|password|passwd)\\b\"?\\s*[:=]\\s*\"?)([^\\s\"'&,;}]+)",
                    ),
                    "$1$SECRET",
                ),
                // ?key=... and &key=... in URLs.
                Rule(Regex("(?i)([?&]key=)[^&\\s\"']+"), "$1$SECRET"),
                // JSON Web Tokens.
                Rule(Regex("\\beyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}"), SECRET),
                // E-mail addresses.
                Rule(Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"), "[email]"),
                // Shared storage and app-private paths: keep the useful tail, hide the user part.
                Rule(Regex("/storage/emulated/\\d+/"), "<storage>/"),
                Rule(Regex("/storage/[0-9A-F]{4}-[0-9A-F]{4}/"), "<sdcard>/"),
                Rule(Regex("/data/(?:user/\\d+|data)/[A-Za-z0-9._]+/"), "<app>/"),
                // Content URIs: keep the provider, hide the document path.
                Rule(Regex("(content://[A-Za-z0-9._\\-]+)/[^\\s\"']+"), "$1/<uri>"),
            )
    }
}
