# ADR 0014: Lettering, comic fonts and the export into Mihon's Local source

Date: 2026-12-22 · Status: accepted, decision 2 (dividing words) replaced by ADR 0016 · Milestone: M10

## Context
After text removal (ADR 0013) the English has to go into bubbles made for vertical Japanese, and the pages into Mihon as a chapter.
M09 also left two questions: how fast and how large the text removal model really is on the phone.

## Decisions
1. **The room is read from the page.** `ShapeFinder` grows the ground around the text until it meets the bubble's outline, so real
   forms, tails and drawings inside a bubble count. Where the ground says nothing (screentone, open outlines) a rounded form of the
   detector's box is used. Texts that share a bubble share its room.
2. **Fitting is arithmetic, not trial drawing.** `TextFitter` measures each word once and tries sizes from large to small; lines are
   divided by dynamic programming so that they are of even length. A slightly smaller size with even lines wins over the largest one.
   Words are divided only when the text would otherwise be hard to read. The hyphenation is a simple rule for that rare case, not a
   dictionary.
3. **No text is ever cut.** Too long: first the margin goes, then the size, and at last the text runs over its bubble and is marked
   (`LetteringStatus`) for the review editor (M12).
4. **One size per page.** Dialogue is limited to 1.15 times the page's typical size, as in printed comics.
5. **Fonts:** Comic Neue Bold (default), Comic Relief, Balsamiq Sans, Patrick Hand, and Bangers for sound effects, unchanged from
   Google Fonts, 0.8 MB together, SIL OFL 1.1 with the licence texts in the app. The user can add one TTF or OTF; it is copied and
   checked (size, header, loads, has Latin letters).
6. **Sound effects** are told from captions by their words (`SoundEffects`), because the detector can't. In doubt it is a caption.
   Default is a small note beside the original: it costs no text removal on artwork and hides none.
7. **Written as JPEG, quality 92.** A page with nothing to change is copied bit for bit. A strip above 6 MP becomes several pictures,
   cut where no lettering stands; other pages above 24 MP are halved. One picture is in memory at a time.
8. **`ChapterWriter` streams into `<name>.cbz.new.tmp`** (Mihon ignores `*.tmp`), reads the archive back, moves an earlier version
   aside, renames, and deletes the old one. A provider can't overwrite by renaming, hence the detour; `recover()` puts an old version
   back after a kill.
9. **`LocalFolder` can only name `local/<series>/<file>`.** Writing outside is not a check that could be forgotten: there is no way
   to say it.
10. **Series details are ComicInfo.xml, not details.json.** Mihon's source (read on 2026-12-22, commit `e432937`) converts JSON to
    ComicInfo.xml and calls its JSON support temporary. Details and cover are written once; the user's own stay.
11. **A series keeps its folder.** The name template only names new series, and two series with the same title never share a folder.
12. **Text removal: Fast is the default now, and the model runs on the CPU provider.** On the S25 one window took 5846 ms on the CPU
    and 9458 ms on XNNPACK. With 2.75 windows a page that is about 16 s, against 0.2 s for Fast, for an average error of 6.1 against
    6.3 (held-out pages 8.1 against 8.9 and 9.7 against 13.6). Even twice the speed from more threads would leave about 8 s. Best stays
    one tap away.

## Results
143 texts on the 14 fixture pages (true boxes, English of natural length, Android's text engine on the JVM): every word is there, no
pixel outside a bubble, 4 texts with a divided word (always "Ridiculous" in a bubble about 90 px wide). These pages were also used for
tuning; they are drawings with clean bubbles. Real pages are judged in M15.

With the boxes of the real detector and recogniser (`WholePageTest`), 132 texts were found and placed: none left its bubble, one was
smaller than comfortable (a bubble 82 px wide). This test showed a flaw of ADR 0013: the recogniser's boxes for vertical lines all
reach down to the longest line, so on round bubbles they crossed the outline, and text removal wiped parts of it (up to 157 pixels). An
outline that crosses the empty end of a line box now counts as an outline. M09's own scores did not change.

A PC run of the text removal model (Python, ONNX Runtime 1.29, 3 rounds) went back to 246 MB after every close and did not grow.
The phone is measured by the checker in a fresh process.

## Consequences
- Captions and notes may cover a little artwork. M12 lets the user move and resize them.
- The English keeps no bold or italic from the original, and always black or white letters, whatever colour the original had.
- `Translator` in Mihon says "machine translation", so nobody takes it for a scanlator's work.
- The Best setting is used less now; whether more threads help is measured by the checker (`inpaintThreads*Ms`).
