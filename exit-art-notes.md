# HDR Exit artwork

The signed candidate displayed blurred artwork on all 48 timed HDR opens. On the 1080p Android TV emulator, the first visible dialog frame reached frame commit in a median **31.38 ms**, compared with **32.52 ms** for the predecessor. The artwork starts loading after that frame commits on hardware-accelerated Android 10 and later. The measurements cover the emulator. Physical Shield timing and Dolby Vision output still need verification.

## What the viewer sees

With Confirm Before Exit on, Back opens the existing prompt over dimmed HDR10 or Dolby Vision video. A cached episode still gets first choice, followed by the series or movie backdrop. The image fades in behind the choices under the SDR glass tint. No available cached image, disabled animations, or a result arriving after the opening window leaves the original dark scrim in place for that open. Existing cached art can predate a provider's latest update. Exit does no fetching or prefetching during playback and introduces no menu, preference or first-run download.

## Measurements

Both signed APKs ran in the same Android TV API 31 emulator at 1920 × 1080, with host GPU rendering, a 1× animation scale and the same local ST2084 video. The image fixture was a 1920 × 1080 JPEG behind a cached HTTP redirect. Two alternating runs of 24 opens per APK measured every sample, including the first open of each run. Timing began immediately before dispatching the Back down/up pair to the real player. A window frame-commit callback marked the first pre-draw with positive dialog alpha. This measures submission to the swap chain. Panel scan-out and the physical remote are outside that measurement.

| Measurement | Predecessor median / p95 | Candidate median / p95 |
| --- | --- | --- |
| Back to first visible dialog frame commit | 32.52 / 93.80 ms | 31.38 / 72.28 ms |
| Back down/up handler wall time | 2.68 / 22.22 ms | 2.78 / 13.32 ms |
| Sampled decode plus one frost, 32 calls | — | 6.23 / 14.73 ms wall |
| Decode plus frost thread CPU time | — | 5.05 / 6.70 ms |

The decode benchmark called the signed release's decoder and blur on the instrumentation thread with the JPEG bytes in memory. It excludes cache I/O, executor queue time and GPU upload. The largest measured decode-plus-blur time was 32.30 ms. The 240 × 135 ARGB output occupied **129,600 bytes**. Frost also temporarily uses two 129,600-byte pixel arrays at that size. The episode fixture measured 240 × 120 and 115,200 bytes. These costs occur once per successful open.

The new code attaches one bitmap and animates view alpha. It creates no artwork bitmap, pixel array or application drawing object per frame. The pre-draw listener removes itself before loading. A 1.2-second method trace during playback with Exit closed recorded 1,183 methods and zero calls to the image decoder or frost. The server saw two requests while the pre-existing player loaded the redirect and JPEG and zero subsequent requests during the timed opens or the uncached-still check.

## Functional and lifecycle checks

- A separately cached 2:1 episode still won over the 16:9 series backdrop. An uncached episode still fell back to the cached backdrop without a fixture-server request. With neither image, the frame remained empty.
- With all six existing worker threads held past the fade, the prompt appeared and the frame stayed empty even after the pool was released. Twelve immediate Back/resume pairs left the player able to open the dialog again. The harness verified recycling of each displayed bitmap after dismissal.
- An SDR BT.709 clip took the original PixelCopy path and produced a blurred video frame. The setting, trailer and live gates retain their existing tests. The HDR10 and Dolby Vision paths use the same existing HDR classifier.
- The worker uses the existing image URL sizing, HTTP response cache, sampled software decoder and frost algorithm. A cache-only read accepts up to 8 MiB of encoded image bytes. The UI thread does no image I/O, decode or blur. Before API 29 the worker starts from a main-queue post after the visible pre-draw. That older path received source review only.
- Resume, removal and Activity pause cancel the work without waiting. Identity, dismissal, finishing, paused state, fade completion and the 150 ms deadline guard late delivery. An in-progress native decode or current box-blur pass can finish before the worker observes cancellation. No new job starts during closed-dialog playback. Stop and Yes still finish immediately, and the known Stop overlap remains on the backlog.

## Build and rollback evidence

| Item | Identifier |
| --- | --- |
| Source base | `a2ae49cdbc4a5c5e923127b77d60f712f9b2dbc5` |
| Implementation | `f2f7d060f0654768648df28b105f21a071fd9899` |
| Rollback APK, ChadFlix-subs2.apk | `423d59538f7aa8ee8e5c66cba61f5545cfaa60595b70a9d56482fd4deb71d341` |
| Candidate APK, ChadFlix-exit-art.apk | `55cf676e062cdf7c6faf519726f328ceca5fc2df6970e7e157ef6b7d6541266a` |
| Signing certificate SHA-256 | `9b037c215c6b24789506d4f3ac736ceff3e045ef3ddcfa7803794fe936681dd3` |

The requested build script returned zero, verified the signer and produced versionCode 22. The delivery matched Gradle's APK byte for byte. The base tree equals the approved subtitle build at `4e2206019eea2b5a156ebba0339f5865de8e0bc2`. The prior Exit review, RC decisions and toggle review were checked. The translation correction landed at `eb93137`, and the subtitle recheck's README request landed at the source base.

The single implementation commit touches six files, with 117 additions and six deletions including the README and test. The size covers ordering against the first visible frame, cache-only loading, cancellation and bitmap ownership. The timer scan in the release bundle records the pre-draw, frame-commit and one-shot delivery callbacks. The change introduces no repeating timer or polling job.

All **447 app tests in 50 suites passed** with zero failures, errors or skips, including seven Exit tests. Both installer tests passed. In the release folder, `exit-art/test.sh` runs the app and installer suites. The hash-checked `exit-art/install.sh` and `exit-art/rollback.sh` each accept an explicit serial. On the isolated emulator, installation, rollback to the exact predecessor and reinstallation all passed their installed-byte checks. Each used data-preserving package replacement. This change adds no persisted data or migration.

The release folder contains the raw measurements and fixtures under `exit-art/perf`, including the initial software-renderer attempt that timed out during dismissal. Its samples were excluded when the complete comparison was rerun on the host GPU. The builder used no physical TV. Independent Fable review of this exact artifact and the tester's Shield checks remain open.
