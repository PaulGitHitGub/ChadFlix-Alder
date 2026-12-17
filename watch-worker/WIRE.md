# Watch Together v1 · TV entry, handover and movies

This local contract includes manual readiness, Start Without Them, shared transport and movie changes. Phones, social frames, TV screens and file handoff are separate steps.

## Transport and validation

Use HTTPS POST `/open` with `Content-Type: application/json`, then one TLS WebSocket GET `/socket` on the same service. Offer exactly three subprotocols in order, `wt1`, OPEN.route and OPEN.slot. Require selection of `wt1`. These public selectors give no membership. Never put the invitation, proofs, media location or profile in headers, paths, query strings, telemetry or logs. Use a generic user agent and no cookies, Origin, redirects or caching. Browser requests are refused in this TV-only phase.

Each message is one UTF-8 JSON object with required `v` (integer 1) and `type` (exact string from the tables). The listed fields are **in addition** to those two. Every listed input field is required and no extras are accepted. No repeated keys, binary frames or nested inputs except the START exclusion list. Maximum 2,048 UTF-8 bytes including the envelope. Integers in decimal without fraction or exponent. Positive counters are below 9,007,199,254,740,991. Server times and deadlines use epoch milliseconds. Zero deadline means none. The TV uses elapsed realtime for its own clock.

| Field | Representation |
|---|---|
| code | Exactly four ASCII digits as a string, from `0000` through `9999`. Preserve leading zeroes. A retired code cannot be issued again for one hour after replacement, closure or detected hard expiry. |
| route, slot, proof, resume | Each encodes 16 bytes as 22 canonical unpadded base64url characters. Route selects the room. Slot selects the outstanding grant. Keep the private proof and resume capability in memory only. |
| movie, duration | Canonical lowercase tt plus 7–10 ASCII digits, and positive integer movie length in ms up to 21,600,000. |
| fpsMilli | Video frames per second rounded to thousandths as a positive integer up to 1,000,000. For example, 24000/1001 becomes 23976. |
| name | The previewed profile name, unpadded, 1–24 Unicode scalars, at most 64 UTF-8 bytes, including a letter, number or symbol. No control, format, surrogate, line or paragraph separator, scheme link or www prefix. Reserved normalized labels include Host, You, System, Server and Admin, case insensitive. |
| member, term, g, rev, seq | Stable room-local member number, host term, movie generation, timeline revision and roster sequence. Positive integers except member 0 during host vacancy. |
| id | Positive increasing command number per TV membership, carried over socket replacement. Use nextId on WELCOME. No offline queue. |

## Open, then attach

Use a ten-second HTTP deadline. HTTP application responses are JSON with status 200, including ERROR. Treat a refused upgrade, failed transport, unexpected response or wrong major version as a failed connection. Never treat a bootstrap as permission to play.

| POST type | Fields | Meaning |
|---|---|---|
| CREATE | none | Host prepared the file locally. Reserve one room for at most 10 s. |
| JOIN | code | Anyone with the current code may request entry. No approval, second code or reserved guest seat. |
| RESUME | route, member, proof, g, rev | Use the last WELCOME.resume as proof. The observed generation and revision are hints. Always consume the fresh snapshot. |
| OPEN (reply) | route, slot, proof, until | Connect immediately. This new, single-use attach proof is bound to the route, slot and operation. Valid at most 10 s, capped by room expiry. |

Only one pending socket may use a slot. Upgrade requires an unspent grant. Send ATTACH as the first text frame within five seconds of upgrade and before OPEN.until. The first frame consumes that slot. Use the matching OPEN.proof in each case. A new RESUME supersedes the previous pending attempt for that member. Discard stale replies and callbacks.

| Original request | ATTACH fields |
|---|---|
| CREATE | proof, movie, duration, fpsMilli, name |
| JOIN | proof, name |
| RESUME | proof |

The room serializes the final seat check with proof consumption, removal and invite changes. Six TVs including host and disconnected holds. A valid sixth attachment wins even if more OPEN replies are in flight. A rotation voids unconsumed JOIN proofs. A successful resume takes over the same member number, fences any previous socket and rotates the resume capability. A failed resume must never silently turn into a fresh join.

## Server messages

A successful attach receives WELCOME, TITLE, HOST, PEOPLE and STATE, in order. A newly created host also receives INVITATION. No lobby broadcast goes to a pending socket. A later SNAPSHOT returns TITLE through STATE without private grants or invitation. Replace local state on a new socket, ignore prior socket callbacks, discard old file verification and recheck the chosen link. Never restore a room from disk.

| Type | Fields | Meaning |
|---|---|---|
| WELCOME | member, until, resume, nextId | Personal membership, hard room expiry, rotated private resume capability and next command id. |
| TITLE | g, movie, duration, fpsMilli | Current movie timing. Admission to the lobby does not establish a local file match. |
| HOST | term, member, previous, until | Active host has until 0. In grace, member is 0, previous identifies the former host and until is the deadline. |
| PEOPLE | g, seq, members | Array in join order. Each row is `[number, name, phase, ready, included]`. Phases include joined, reconnecting and preparation states below. Only the prepared host starts ready. Included is false in the lobby. Disambiguate duplicate labels locally. |
| STATE | g, rev, mode, media, at, until, cause, actor | Initial generation and revision are 1. Mode lobby, position and anchor time 0, until the idle deadline, cause create, actor host. Later modes are running, paused, hold and finished. Other causes are title, start, cancelStart, play, pause, seek, skip, buffer, continue and finish. Omit the name for automatic actor 0 and any actor who has left PEOPLE. |
| INVITATION | code, until | Sent only to the issuing host on creation, replacement or removal. Until is the upper bound. Cache in memory only. A reconnected host without a display copy may request a new code. |
| PONG | a, b, c, rev | Echo of TV send timestamp, server receipt and reply times, current revision. |
| ACK | id | Command accepted or duplicate without replay. |
| ERROR | reason, retryMs, optional id | Sent instead of ACK. No raw exception text. |
| CLOSED | reason | Terminal. Stop sending and discard room credentials. A socket close without CLOSED is a transport loss. Pause locally and attempt RESUME within the hold. |

## Commands after WELCOME

| Type | Fields | Behavior |
|---|---|---|
| PING | a, rev | Nonnegative elapsed realtime ms and known revision. Unicast PONG only. |
| SNAPSHOT | id, g, rev | Refresh the current full snapshot, then ACK. |
| INVITE | id, term, action | Current host only. Action is the literal string new. Replace the code after local confirmation. |
| REMOVE | id, term, member | Current host only, targeting a guest. Revoke its seat, refresh roster and replace the code. |
| LEAVE | id | Best effort, immediate local exit. Never wait for ACK. A valid LEAVE on the current socket always releases the seat, even with an already used id. |
| END | id, term, g | Confirmed current host only, close everyone. No ACK on terminal close. |
| SET_TITLE | id, term, g, rev, movie, duration, fpsMilli | Host commits a prepared movie only after finish. Lobby file replacement is rejected. |
| STATUS | id, g, rev, phase, rtt | Round trip in ms, integer 0–1500. Preparation phases checking, loading and fileReady. A local decoder failure withdraws readiness with loading. Participants may report catching or watching. Buffering, buffered and finished are timeline inputs spelled `buffering`, `buffered` and `finished`. |
| READY | id, g, rev, value | Boolean consent. Timing match and fileReady required. A waiting viewer joining playback must give fresh consent, then catch up. A withdrawal cancels the countdown or pauses within the first three seconds after start. Later withdrawal by a participant is stale. Use LEAVE to exit. |
| START | id, term, g, rev, seq, exclude | Prepared host and at least one occupied guest seat. Use `[]` for unanimity. Otherwise confirm exactly all unready guest numbers, one to five unique positive integers. Any mismatch or old seq is stale. |
| CANCEL_START | id, term, g, rev | Host only before initial playback. A roster change, withdrawal or participating PAUSE also cancels. |
| PAUSE, PLAY | id, g, rev | Included and verified viewers, also during grace. After RESUME, send STATUS fileReady after rechecking before either control. Pause may target a prior revision of this movie. |
| SEEK, SKIP | id, g, rev, term, media | Participating host only, absolute integer ms. Seek clamps within the movie. Skip must move forward and leave at least one second. |
| CONTINUE | id, g, rev, term | Participating host releases a wait early, including a guest resume deferred to the wait deadline. |

Use snapshots on stale state. Retry a throttled SNAPSHOT once after retryMs. Duplicate command numbers are ignored except for LEAVE. Send best-effort LEAVE even if ATTACH is still awaiting WELCOME. A roster change sends HOST, PEOPLE and STATE. The server validates names on entry. Accept server-vetted names of 1–64 UTF-8 bytes in PEOPLE, including symbols newer than the local Unicode tables. Cases that close the socket include malformed frames and unsuccessful ATTACH. ERROR reasons here are invalid, badName, version, expired, full, busy, forbidden, timeout, stale, tooLong, unavailable and throttled. Throttled has a positive retryMs up to one hour, busy can carry the earliest owned-room expiry up to six hours. Otherwise retryMs is zero. Show the remaining wait before another manual JOIN. Never automatically retry a code. CLOSED reasons here are left, removed, replaced, ended, empty, idle, expired, server and noSuccessor. A live socket replaced by a successful RESUME receives terminal CLOSED replaced. Ignore callbacks from an abandoned connection from the moment recovery starts. Transport loss can occur without a terminal frame.

Send five clock probes about 150 ms apart on connection, then a heartbeat every 15 s. If unanswered, probe once more after 3 s and reconnect after another 3 s without reply. On an offset jump suspend drift corrections and resample on this socket. Keep the last good anchor for transport until the new estimate arrives. Never carry it onto another socket. Allow a fresh five-probe burst after 30 s, retaining the window through object sleep. A silent seat disconnects at 35 s. Detachment for silence or throttling closes the socket without CLOSED. Keep the in-memory resume capability, pause locally and use a fresh OPEN and ATTACH. Only a new WELCOME and current snapshot restore membership on the socket.

After a mid-movie RESUME, an included TV (host too) must recheck its file, prepare it and send STATUS fileReady for the current generation and revision before pause, play or host transport is permitted. The TV becomes catching. A waiting seat or a new movie still requires fresh Ready.

Detected loss holds each seat for 30 s, even for a lone host or simultaneous Wi-Fi loss. With no connected TVs, the room temporarily saves the roster, title timing, timeline and resume digests in Durable Object storage. The first successful TV attach clears this copy. A storage alarm enforces the deadlines across object unload. The room ends at handover expiry without a connected successor or when the last held seat expires. A voluntary exit frees its seat immediately. The last voluntary exit with no held seats closes the room.

Host exit or loss starts a single 30-second vacancy. Exclusive commands stop during grace. An involuntarily lost host can resume strictly before expiry. Otherwise the lowest numbered connected guest becomes host, even if still waiting. With no connected successor at that deadline the room closes. Restoration, socket takeover by the host and succession advance the term. Discard old picker work and exclusive commands. The former host may rejoin with the code as a new guest.

Only running advances, by the nonnegative elapsed ms since at, capped by duration. Until gives projected end when running, the ten-second wait deadline in hold, zero when paused and the idle deadline in lobby or finished. Host changes leave playback anchored. A countdown cancels on host loss. At projected end, silence playback and wait for a new title. A new generation arrives as TITLE then HOST, PEOPLE and STATE. Reset preparation and consent, discard old media callbacks and start at zero only after another Start. Keep the invite, seat order, command IDs and hard deadline. The code stays valid through handover and title changes until explicitly replaced, removal or closure.

Lobby and finished idle expiry is ten minutes. Passive joins and PING do not extend it. Hard expiry is six hours from reservation. The full runtime plus countdown must fit at selection and Start.

## Lobby handoff to RoomUi

Read `RoomSession.lobby` on the main loop in `Listener.changed`. Null clears local room controls, countdown and pending confirmations. Clear them on `closed` too. Keep movie art, colors and strings local. Only the host has `session.invitation`. The adapter can use these plain Kotlin values without passing JSON or private connection data to a screen.

- `RoomLobby.seats` contains `RoomViewer(member, name, phase, ready, included, host, you)` in join order. Use member for identity, even with duplicate names. `you` on the lobby returns the local row. `total` counts held seats. `readyCount` counts the prepared host and consenting guests. Show reconnecting immediately on loss. Guest hold expiry is enforced on the server after 30 s. PEOPLE carries no exact guest deadline.
- The host counts on creation or verified fileReady. Guests start joined, then checking or loading, then fileReady or a local exit. A fileReady guest can press Ready. A lobby reconnection or file reload requires new verification and consent. Send `session.ready(shown, true)` when `canReady`, false when `canWithdraw`. Disable repeat OK during `updating`. Back may still withdraw pending consent. Wait for the server roster. Nobody starts automatically.
- For `canStartEveryone` call `session.start(shown)`. For `canStartWithout`, use the exclusion list in `shown.notReady` without a confirmation dialog (all unready guests, even a sole guest or a held seat). Pass that same RoomLobby instance to `session.start(shown, without = true)`. This includes people still checking or awaiting consent. A null command result means re-evaluate, never silently apply a changed list. On stale ERROR the session requests a snapshot.
- `seconds` runs 3, 2, 1 from the server start anchor, then 0. The session notifies at each boundary. Host Cancel uses `session.cancelStart(shown)` when `canCancelStart`. A join, departure, removal, disconnect, role change, participating file loss, consent change or participant pause before cutoff clears inclusion. A waiting guest's preparation and rechecks preserve the countdown. File reports in flight from an earlier revision of the same movie remain valid for waiting guests. Send current file phase against the latest revision after confirming the same generation and connection. Reconcile any stale report with the latest snapshot. Show a general waiting note once on transition to `cancelled` per `g, rev`, without naming a person. The flag is local to a TV that saw the countdown. Wait for another host action.
- Disable repeated Start or Cancel while awaiting the response. Debounce Ready taps while allowing immediate withdrawal. During playback `you.included && !you.ready` means the local file needs rechecking. A late viewer who has joined uses Leave to exit.
- During the countdown only included rows are scheduled. After cutoff, `inProgress` covers running, paused and hold. `waiting` means the local TV is still outside playback. Keep these guests in the lobby, including late arrivals. On verification and explicit Ready, wait for included, ready and phase catching. Read `session.positionMs()` again at catch-up, checking current generation and revision. Stay paused for paused or hold. Report watching only after local catch-up. A waiting TV cannot control playback and a catching TV cannot trigger a buffering hold.

## Playback handoff to RoomUi

After verifying the current file and preparing the existing foreground decoder paused, call `PlayerActivity.bindRoomPlayback(session, changed)` on its main loop. Keep the returned RoomPlayback for that binding. A null result means the owner, file, player or connection is no longer eligible. Re-evaluate the live foreground state. File preparation and screen entry are separate work. A changed title or new connection requires a new verified binding. The transport stays silent in the lobby, when excluded, on loss and at the end. It never opens a file or socket.

Render the callback's `RoomControls?` only while bound. Null clears the overlay. Use `mode`, `pausedBy`, `waitingFor`, `waitSeconds`, `canSeek`, `canContinue`, `catching` and `retry`. A seek barrier can have no named waiter. A callback with `hostOnly` true is a one-shot seek refusal. Surface stale command rejection through the session listener. Keep the latest controls for `continueEarly(shown)`. Use `pause()`, `play()`, `toggle()` and `seek(targetMs, skip = true)` for explicit actions. Commit a scrub once with `seek(targetMs)`. No automatic skip. The server decides whether to release the hold and retains its ten-second deadline and one-minute stall limit.

Media callbacks report technical readiness only. Initial play and later resumes follow the projected server anchor. At steady play the TV samples drift once a second after settling, using the seek-only policy at 1× until a stable decoded PCM route is proven. Hold expiry requests a snapshot after one second overdue. For a running catch-up or correction, aim ahead by the last measured seek time plus 100 ms, at least 500 ms. Stay silent until READY and the timeline reaches the landing. Offer Retry or Leave after two missed landings, except when the second seek reached its aim but took longer than its lead and fell over 100 ms behind. Allow one final seek in that case. Ten seconds without local readiness also offers Retry or Leave. Retry means verify the current file again and bind the paused decoder afresh. Discard results from an old generation or connection.

For the two-TV sync test, enable DEBUG for the RoomSeek log tag to compare the attempt number, observed time to READY (readyMs, checked after at least 50 ms) and planned lead (leadMs). Check for the local pause on drift correction (normally at least 500 ms) and the catching and watching roster updates on both TVs.

## Leaving and succession in RoomUi

Call `PlayerActivity.attachRoom(session)` before foreground preparation. A null result means the session or screen is unavailable or already claimed. Abort that handoff. Keep the returned RoomExit, render `state` immediately and subscribe to `changed` on the main loop. The binding above reuses that owner. Render the top layer over the latest lobby. Clear old overlays on a null lobby and keep a pending Leave above a title change. Stop always exits locally. The activity owns Back for these layers, including the existing scrub, tracks and player controls. The view owns focus and any nested picker or social subpanels.

- Use `people()`, `member(number)`, `askRemove()` and `confirmRemove(shown)`. Track the selected member by number and use the current `target` for the confirmation. Only a host can remove someone else. Keep the returned command ID with that member to match `Listener.rejected(id, reason)` in People. Null means no command was queued. Wait for the confirmed roster and new invitation. A refusal leaves the seat and old code intact.
- `askLeave()` or host-only `askLeave(end = true)` pauses this TV. Back or Stay calls `back()`. If `readyAgain` is true on Leave, tell this guest they must press Ready again after Stay. Withdrawing consent prevents a surprise start behind the prompt. The group keeps its timeline. Use `exit()` or `continueAlone(shown)` when offered. Pass the displayed State to confirmations. Never carry an old button action across a new state. Solo uses the verified decoder at its current position and resumes ordinary progress tracking. The handoff must supply the correct solo movie and library context for each file.
- `confirmEnd(shown)` enters ENDING, silent with no repeat command. Wait up to two seconds for CLOSED ended before confirming success. A failed send, rejection, disconnect or timeout gives no proof the room ended. Stop and Back during ENDING exit locally at once. Removed viewers see CLOSED removed and return to Join.
- RECONNECT and other terminal screens offer Exit and, if `canContinueAlone`, the solo choice. Keep listening for changes after closure while a verified decoder can become ready. Back is ignored only in the first second of RECONNECT to absorb an accidental menu dismissal. Explicit Exit and Stop are always immediate.
- A brief `onPause` silences this TV while keeping the connection, seat, Ready and binding. During playback a silent TV (including a Leave or End prompt) reports catching so other TVs can seek without waiting for it. The pre-start countdown stays intact through overlays. On return the decoder follows the latest timeline. `onStop` drops the link and callbacks. Within 30 seconds a foreground return attempts same-seat recovery. Recheck the file and bind again on the new connection.
- During grace the roster has no host. Use `previousHost` and the reconnecting or absent row for the departure notice, `hostSeconds` for the countdown and the next confirmed host row for restoration or promotion. Never enable host actions from the timer. Re-evaluate role and discard draft actions on term changes.
- `finished` releases the old source and keeps the room. Use `finishedMinutes` and `canChooseMovie`. After successful preparation and confirmation, call `chooseMovie(originalState, movie, timing)` once. Retain the original picker authority until the reply. Only a new TITLE and lobby commit the switch. Recheck each guest file and obtain fresh consent. No player, picker or session is restored from disk.

## Local movie matching

For hosting or choosing another movie, prepare just the host's explicit selection with playback paused. Use the ordinary source open once, including the torrent engine for Peer to Peer. Keep the exact Opened instance. First read the same opened source off main with `RoomIdentity.hostTiming(row, URL(source.url), source.headers, expectedMs, canceled)`. Once the chosen decoder is ready, pass that result to `PlayerActivity.roomHostTiming(source, header)` on the main loop. A separate preparation decoder uses `RoomTiming.forHost(header, duration, fps)` with player values captured on main. Only a missing header permits fallback to the decoder. Even a 0.001 fps discrepancy must not override the sample table. Do not relax exact guest frame-rate equality. This also works for plain and unmarked links. Never probe a torrent before it has been opened by playback. Never use this route for guests or the automated probe.

Ignore stale or canceled results, and wait for preparation before treating a missing measurement as final. Only if neither path yields timing for the chosen copy, show “Can't Use This Copy” and “Pick another copy.” on the G2 card and return to the list focused on the next row. Verify a paused, seekable, non-live, non-HLS movie and actual duration with `RoomIdentity.playable` before calling `host(name, movie, timing)` or `chooseMovie`.

For a guest, call `session.matchGuest(view, rows, expectedMs, previous)` once with the full, successfully fetched and normally filtered and ranked list. A failed listing must not be supplied as an empty success. Retain previous evidence only in memory with the same open file. Cancel work on departure and discard results from a different connection or generation.

Check up to five eligible rows within one 30 s budget. Only explicit positive cache signals qualify. An extension cannot distinguish a direct file from an unknown resolver. Skip all unmarked rows and native torrent starts. Retry an unreadable row once within budget. Prefer higher advertised height among matches, keeping rank for ties. Skip a row if it cannot improve the choice. No speed test. Prepare only the selected row in the main-loop callback. Recheck changed links and confirm paused seekable playback with `RoomIdentity.playable` before reporting fileReady. A waiting guest must still press Ready.

On a failed recheck for a participating guest, a callback with `copy === previous` means keep and rebind the retained verified decoder. Do not release or reopen it. Report fileReady for that same copy and follow the fresh timeline. Otherwise if any check was inconclusive and no match was found, `session.checkFailed` in Listener.changed requests the guest-only G2 card “Couldn't Check Your Copy” with Try Again (repeat the check) and Leave Room (session.leave). Keep the seat until then.

The first match compares container durations within 1,000 ms inclusive and identical fpsMilli. MKV uses Segment Info and video DefaultDuration. MP4 uses movie duration, the video media timescale and a constant sample delta allowing one clipped final sample after at least 100 regular samples. Missing evidence fails closed. Files with equal timing can still contain different edits. Rechecks on this TV can reuse measured timing for the same confirmed torrent hash and index or the same exact length and first and last 64 KiB fingerprint. Keep all file evidence local. The service receives the movie ID and host timing only. No guest timing, file names, addresses, sizes, hashes or salts.

Only a conclusive miss (no eligible rows or all readable and incompatible) sends ordinary LEAVE immediately. Handle the local `closed("noMatch", 0)` or RoomExit CLOSED reason `noMatch` with “Can't Play This Movie” and Leave on this TV only. Leave dismisses that terminal screen. No host mismatch action. Start Without Them still covers members waiting for consent or preparation. A disrupted LEAVE may leave a reconnect hold until expiry.

Drain existing rooms before switching the service and TVs together. Earlier file-check frames are incompatible with the timing-only schema.

## Limits and local checks

The edge allows 60 requests per minute. CREATE allows three per hour and two simultaneous rooms including reservations per IPv4 address or IPv6 /64. Each room keeps a route-salted creator digest until closure. JOIN allows 18 attempts per rolling minute per IPv4 address or IPv6 /48. After three misses, wait one minute, then 2, 4, 8, 16 and 30 minutes. Blocked requests do not extend the wait. A successful lookup clears only the elapsed wait. Retain both the rolling attempt count and misses. The miss count expires six hours after the last miss. Two typos followed by a correct JOIN and another typo 90 minutes later still trigger the one-minute wait. After 30 global misses in ten rolling minutes, everyone must wait until the oldest miss expires, even with a correct code. Creation and credentialed RESUME stay independent. INVITE and REMOVE share a ten-second cooldown and 30 rotations per room. A refusal keeps the prior invitation, grants and seat.

Before staging, provision an independent high-entropy Worker secret named LOOKUP_SECRET for each environment, at least 32 characters. The directory uses HMAC-SHA256 with distinct labels for invitation and JOIN address digests. Missing configuration blocks new rooms and code operations. Drain before changing the secret or enabling the revised directory. Keep the secret outside source, device, logs and object storage.

**Notice for integration and owner review.** Network addresses limit creations and wrong codes. When all TVs disconnect, the service may save names, the movie listing and room state for the 30-second reconnect window plus alarm delay. Provider recovery history can retain deleted data for up to 30 days. A voluntary last Leave without held seats closes immediately. Include this information before enabling room entry.

Each room accepts up to ten outstanding JOIN grants and one RESUME per member, at most 16 pending sockets. Revoking a grant closes its pending socket. Per second each TV gets two administrative commands, one snapshot, four statuses, two Ready changes with priority for withdrawal and two transport requests plus one reserved pause. Three consecutive rate refusals disconnect the socket. The server also closes above 16 KiB pending when the runtime exposes that count.

No chat storage, history panel, backfill or preset replies. Future chat is phone-typed and shown briefly on the TV. Keep only visible messages until they disappear. Remote reactions stay separate. This step accepts no chat frames.

Creation is switched off in both configurations. The operator must keep it off when any provider metric approaches 80% of its daily quota. With creation explicitly enabled, local checks stop new rooms at ten simultaneous rooms, 22.5 elapsed room-hours per UTC day minus RESERVED_MINUTES, or 40,000 directory calls in a UTC day. These counters cannot measure all provider usage or reserve future viewing time. Existing rooms remain usable within their limits. No paid fallback.

Run `node --test` in watch-worker with Node 24. The local tests substitute in-memory storage, gates and WebSockets. Deployment, platform limits, actual attachment encoding and billing require separate validation and approval.

At the first approved staging smoke test fill six TVs mid-movie with maximum names and a seek hold. Verify attachment writes and wake, shared disconnect across unload, 30-second storage expiry and cleanup on return. Review storage retention for this temporary recovery data before staging.
