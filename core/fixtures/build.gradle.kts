plugins {
    alias(libs.plugins.mtl.jvm.library)
}

// Test fixtures in plain Kotlin (no Android): fake Mihon folders, tiny images, hand-built hostile ZIP files.
// Used by JVM unit tests and by device tests; never by app code.
