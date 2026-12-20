# ADR 0004: Wrapper checksum + wrapper validation instead of full dependency verification (for now)

Date: 2026-12-20 · Status: accepted

The roadmap planned Gradle dependency verification (`verification-metadata.xml`). Dependabot's update PRs do not
regenerate that file, so every monthly update PR would fail until edited by hand. For now the build relies on:
a pinned Gradle distribution checksum (`distributionSha256Sum`), the `gradle/actions/wrapper-validation` CI job,
exact versions in the version catalog, and HTTPS repositories only. Full verification is reconsidered before the
v1.0 release (M15) together with the security review.
