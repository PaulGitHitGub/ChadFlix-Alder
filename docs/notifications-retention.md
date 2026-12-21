# Notifications retention evidence

This source change is based on Overnight `a06fc15b9e602059a02abc73e1659069cafe77db`, tree `e565fc49f91fcabc9fc521033996a89027a7cf36`. The unchanged signed Overnight APK hashes to `216d8e340072e1caf88c122ccc0843fd371787a5e9b3468b8cd365d9fc2fff50`. Published .29 source is `d8b22fa683566f78507d2e6503fca484f45efc3d` and the sole staged restore hashes to `8b08c7519f4df3e63b65055afcfcae6c0f8f81671554fb4539a6d3a9d27f26c3`. No APK was built from this change.

## Viewer and data behavior

- New per-profile Notifications preferences, Friends filters, names, seen state and update bookkeeping use the `showing:Notifications:` namespace. Both versions already clear that prefix for the exact deleted profile suffix. No owner or account migration runs. Earlier bare lab keys are ignored. The existing account, removal-count and source check still gates delayed Friends delivery. New Episodes stays on its shared key, and App Updates and Pop-up Banner remain TV-wide.
- Films and episodes keep the stock log and its 50-card limit. Friends, sign-in and update cards use a separate capped log. The bell shows the newest 50 eligible cards across the two logs. Supplemental refresh, read and dismissal preserve stock log bytes and absence. The center still initializes eligible stock history on its first ordinary read when there is something to retain. Clear All covers eligible rows in both stores, including eligible rows beyond the display limit. Rows hidden by an alert preference stay saved. The existing single editor for Friends now writes its own log only. App Updates uses that editor pattern for both its version marker and card.
- The six new Quick Settings IDs are unpinned by default and save their positions under profile-scoped optional keys. Which Friends and Which Activity disappear from Quick Settings and reorder when unavailable, then return with their retained positions. The common pin list keeps the stock format, so stock can still read and edit shared pins. Old lab-only entries in the common list are ignored without a startup rewrite. Explicit changes save the current supported pin list.

## Seven-rule record

1. No playback, Stop/Exit or Back change. The known Stop overlap remains backlog. Physical timing and focus remain unverified.
2. Source change is limited to five Kotlin files and corresponding fixtures. The three storage boundaries share the existing profile suffix cleanup, bell data codec and optional pin mechanism. The combined source delta exceeds the small-fix target because it separates both history writers, retains existing bell behavior and handles pin availability and focus.
3. One retention concern across three related storage paths. My Lists, Gradle, version, manifest, package and deployment are untouched.
4. Viewer behavior is listed above. The added-source-line scan below returned exit 1 with no matches. No timer, polling, network request, background worker or delay was introduced.
5. Supplemental writes and their bookkeeping use one editor. Stock reads, updates and explicit destructive actions retain their existing data scope. There is no new blocking operation or one-way migration. Profile deletion on either version already removes the new keys. Older data lost by a previously run lab build cannot be recreated by this change.
6. Added tests cover both history caps, absent stock history, supplemental refresh/read/clear, stock rewrite and return, profile cleanup and exact suffix, inert legacy keys, and unavailable pin return. Adapted existing JVM and Android scene fixtures to the new storage contract without removing assertions. The six predecessor synthetic state scenarios passed with `python3 -B ../test_retention.py`. They exercise the plan and pinned predecessor mechanics. Kotlin compilation, the new JVM and Robolectric cases, install/rollback and live data restoration were outside this worker's scope. Run the standard JVM suite and the existing Robolectric opt-in selection for `NotificationsPageTest`, `NotifyCenterScenesTest`, `NotifyProbeTest` and `ReleasesTest`.
7. Source inputs checked against the original Notifications recovery hold, Friends delivery and ordering recheck, and the Overnight integration/artifact reviews. The old 350 artifacts remain excluded. Independent successor review and live rollback proof remain open.

`git diff --check` passed. The full-index binary diff across `app/src` has SHA-256 `11a8a9c635c54a5a43884e7e37b90418ef4590283282ba326c39db2dd06f60c0`. Unchanged files were checked by `git diff --exit-code` for the manifest, app Gradle definitions, My Lists and Watchlists.

```sh
git diff --no-color -U0 a06fc15b HEAD -- app/src/main |
  rg '^\+[^+]' |
  rg -in '\b(timer|poll(ing)?|await|sleep|thread|schedule(d|r)?)\b|postDelayed|\.join\(|Executor|CountDownLatch|ValueAnimator|TimerTask|\.wait\('
```
