# ADR 0007: Library storage (Room 3, own safe ZIP reader, SAF via DocumentsContract, Coil 3)

Date: 2026-12-20 · Status: accepted · Milestone: M03

## Context
M03 reads Mihon's downloads (untrusted CBZ files and image folders) from a folder the user picks, keeps a library
database, and shows covers. Every choice here touches security (hostile archives), memory (chapters must stream) or
long-term maintenance (schema migrations).

## Decisions
1. **Room 3 (`androidx.room3` 3.0.3) instead of Room 2.8.** Room 2.x is in maintenance mode since Room 3.0 (July 2026).
   Room 3 is Kotlin/KSP-only and suspend-first, which matches the codebase. Driver: `AndroidSQLiteDriver`
   (framework SQLite, comes with `room3-runtime`), so no extra native library ships. The exported schema JSON lives in
   `core/database/schemas/` and is a unit-test asset: `DatabaseMigrationTest` (room3-testing `MigrationTestHelper`
   under Robolectric) creates the oldest version and migrates step by step; `SchemaGuardTest` fails if a version file
   or a migration step is missing. Every schema change bumps the version and adds its step in the same chat.
2. **Own ZIP reader (`SafeZip`) instead of `java.util.zip.ZipFile`/`ZipInputStream`.** `ZipFile` needs a file path
   (SAF gives a file descriptor) and trusts headers; `ZipInputStream` reads local headers only (no central directory,
   so no entry count before reading, and it can be fooled by data descriptors). `SafeZip` reads the central directory
   through positional reads on a `FileChannel` (works for plain files and SAF descriptors), checks every limit before
   inflating anything (entries, sizes, total, ratio, names, encryption, method, ZIP64, multi-disk, overlapping data),
   then streams each entry through a 16 KB window while verifying the real size and CRC. Inflation uses the platform
   `Inflater` (raw deflate). ZIP64 is refused on purpose: chapters are far below its limits, and refusing removes a
   class of parsing bugs. 22 hostile fixtures (`core/fixtures`, built byte by byte by `RawZip`) run on the JVM and on
   the phone.
3. **Image limits from headers.** Page sizes come from the first bytes (JPEG markers up to 4 MB in, PNG, WebP,
   GIF, BMP, AVIF/HEIF `ispe`); a page over 65 000 px on a side or 150 MP is refused before any decoder sees it.
4. **ComicInfo.xml: small own reader, no XML library.** It reads only the root's direct children, never processes a
   DOCTYPE and decodes only the 5 predefined and numeric entities, so XXE and entity expansion can't happen.
5. **SAF through `DocumentsContract` queries, not `DocumentFile`.** One query per folder (DocumentFile queries per
   property). The tree is read-only by interface (`DocTree` has no write methods); writing to `local/` arrives in M10
   behind a separate, narrower interface. The permission is taken with read + write (write is needed from M10), and
   is re-checked on every start and resume. `file://` folders are accepted only in debuggable builds (device-test
   fixtures).
6. **Coil 3 (`coil-compose` 3.7.0) for cover images.** Covers are generated once (top of the first page, sampled
   with `BitmapRegionDecoder`, 360 px wide JPEG, cache capped at 40 MB) and loaded from files by Coil, which handles
   memory caching, sizing and cancellation. No network module is included.

## Consequences
- A ZIP feature the reader doesn't support (ZIP64, encryption, methods other than stored/deflate) shows the chapter
  as "can't be read" with the reason, instead of risking a bad parse.
- Room 3 is newer than Room 2.8; if a Room 3 bug blocks us, moving back means renaming packages, not redesigning.
