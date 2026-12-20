# ADR 0003: Android Lint + ktlint now, detekt later

Date: 2026-12-20 · Status: accepted

The roadmap listed detekt. The latest stable detekt (1.23.8) is built for older Kotlin versions, and detekt 2.0 is
still alpha. Using either with Kotlin 2.5 risks false failures or an alpha dependency. M01 therefore uses Android
Lint (abortOnError) and ktlint 1.8 through Spotless. detekt is added when 2.x is stable (FUTURE_ADDONS.md).
