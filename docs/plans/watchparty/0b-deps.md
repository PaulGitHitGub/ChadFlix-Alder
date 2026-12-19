# Watch Together 0b · Release dependencies

**No reusable OkHttp client ships in the .25 app inputs.** On base 2c5eb951619bcaf83b76a25fc6492714aac779e5 with only 0a JVM tests added, the offline releaseRuntimeClasspath graph resolved without failures. No OkHttp, Okio, AndroidX Startup or Tracing module. The app source and dependency declarations have no OkHttp, Okio or AndroidX Startup references either.

The graph alone omits the file dependency. Enumerating the actual configuration yielded 39 archives including the pinned Nuvio engine 0.1.6. Scanning their class paths, including 23 embedded JARs, found **0 of 9,063 classes** with OkHttp, Okio package, WebSocket or AndroidX Startup names. No OkHttp or AndroidX Startup reference in their Android manifests. This establishes the absence of a supported client API. It does not inspect native internals or a signed APK.

| Runtime area | Resolved baseline |
|---|---|
| Kotlin | stdlib 2.2.10, coroutines Android and core JVM 1.8.1 |
| Media | Media3 1.9.0 including ExoPlayer, HLS and UI, Jellyfin FFmpeg 1.9.0+1, Nuvio 0.1.6 |
| Extraction | NewPipeExtractor v0.27.1, nanojson, jsoup 1.24.1, protobuf-javalite 4.36.2, Rhino 1.8.1 |
| Supporting libraries | AndroidX annotation JVM 1.6.0, core 1.8.0, RecyclerView 1.3.0, Guava 33.3.1-android and transitives |

**Step 1c only.** Owner approved one direct addition if still needed. The §7 candidate is the Android variant of OkHttp 5.5.1. Expect Okio JVM 3.18.1, AndroidX Startup 1.2.0 and Tracing 1.0.0, with possible Kotlin stdlib 2.2.21 and annotation JVM 1.10.0 upgrades. Expect the AndroidX Startup InitializationProvider to discover OkHttp's platform initializer at process startup, even for solo use. These expectations come from the plan. The new archives were neither downloaded nor resolved here.

At 1c inspect the merged manifest, initializer and permissions, verify resolved versions, licenses and hashes, measure signed shrunk APK and cold Home/solo costs against the same inputs, check absence of room traffic outside rooms and audit logs, cookies, redaction and request lifetime. Drop the addition if visible per owner. No dependency, build configuration, device or networking change in 0b.

## Reproduction and evidence

Run `./gradlew --offline :app:dependencies --configuration releaseRuntimeClasspath` with the cached Android toolchain. The task package's build directory holds 0b-release.txt, the read-only 0b-files.gradle init script for `:app:releaseRuntimeFiles`, its 0b-files.log output, and 0b-scan.py. Run the Python script from that directory to reproduce 0b-archives.txt, the sorted archive SHA-256 list and scan counts.

- Graph log SHA-256 `ba12dd897c1bd3202cd731d537a89e0d3460e2e3ae5bffbeb18823c71e4a8d87`.
- Archive inventory SHA-256 `a9adc8952ecdcdb1290b375d9c562d98e676e429f4952dd32b98f25e33422a57`.
