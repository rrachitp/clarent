# ADR 0015: The queue, the foreground service and checkpoints

Date: 2026-12-22 · Status: accepted · Milestone: M11

## Context
A chapter takes minutes, a queue of chapters hours, most of it while the user reads something else. Android stops, kills and
throttles such work, and a killed job must not start from the beginning. Checked against Android's documentation on 2026-12-22:

- Since Android 16, WorkManager's workers count against a runtime quota, with a foreground notification or not: about 20 minutes in
  an hour for an app in active use, about 10 minutes in 4 to 24 hours for one that is used less. No limit while the phone charges
  or the app is on screen. The documentation recommends starting a foreground service directly for long work.
- A foreground service can't be started from the background (Android 12), with few exceptions. The types `dataSync` and
  `mediaProcessing` may run six hours a day in the background (Android 15); bringing the app to the front starts the count again.
- Android 17 limits the memory of an app by the phone's RAM and ends apps that exceed it.

## Decisions
1. **Two hosts, one runner.** `QueueRunner` works the queue off and does not know who runs it. What the user starts runs in
   `TranslationService`, a foreground service started while the app is on screen. `QueueWorker` (WorkManager) is the safety net after a
   kill, a reboot or the end of the six hours, and the host for what auto-translate finds in the background. The service takes over
   from the worker, never the other way round.
2. **Service type `mediaProcessing`**, "time-consuming operations on media assets", from Android 15 on; `dataSync` ("local file
   processing") before, where the other does not exist. Started with Android's own `startForeground`: `ServiceCompat` in androidx.core
   1.20.0 removes types newer than Android 14.
3. **Three passes over a chapter** (read all pages, translate them together, make all pictures, then write the archive) instead of
   page after page: one kind of model in memory at a time, the language model loaded once per chapter, several pages in a request.
4. **A checkpoint per page and pass** in the database (`page_work`: found boxes and texts, English, finished pictures) and finished
   pictures in `no_backup/jobs/<chapter>/`. A job goes on with the first page that lacks something. The boxes and texts are kept after
   the chapter is finished; the review editor (M12) needs them. Pages of a file that was replaced are thrown away; other settings
   only make the pictures anew.
5. **A job that kills the app is given up** after three starts without a finished page in between. Otherwise a page that needs too
   much memory would end the app every quarter of an hour for ever.
6. **What passes by itself is waited for** (no connection, busy service: without end, in growing pauses; memory: five times). What the
   user has to put right fails at once and says how.
7. **One page never holds up a chapter.** If the engines answer but not usefully, the page is asked for alone, and then keeps its
   original text. The Queue says how many pages did.
8. **Heat:** stop at Android's thermal status "severe", go on at "light" or better. The service waits up to ten minutes for that.
   Battery: stop at 15% without a charger. Both can't be switched off. Charging only and Wi-Fi only are settings.
9. **Auto-translate takes only what is new:** downloaded and first seen after it was switched on. The file's time alone would take a
   library that was copied to a new phone, the scan's time alone one whose folder was picked again; both would cost the user money.
   A chapter that was cancelled or cleared keeps its row in the database and is not taken again.
10. **A look for downloads every hour** (WorkManager's periodic work, battery not low), and after every scan while the app is open.
    Android offers no reliable signal for a folder of another app.

## Consequences
- With the app in the background and no charger, auto-translate advances in pieces of at most ten minutes, within the quota.
- The on-device language model needs about 3 GB. In the background Android 17 may end the app for that; the log then names the reason
  (`ExitReasons`), and decision 5 ends the job. How the S25 behaves is not known yet.
- Finished pictures take about as much space as the chapter until it is written.
- `jobs` existed since version 1 of the database but was never used; version 3 makes it anew.
