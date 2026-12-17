# Watch Together v1 · TV entry, handover and movies

This local contract includes manual readiness, Start with ready guests, shared transport, movie changes and live social events. Phone pairing, TV screens and file handoff are separate steps.

## Transport and validation

TVs use HTTPS POST `/open` with `Content-Type: application/json`, then one TLS WebSocket GET `/socket` on the same service. Offer exactly three subprotocols in order, `wt1`, OPEN.route and OPEN.slot. Require selection of `wt1`. These public selectors give no membership. Never put the invitation, proofs, media location or profile in headers, paths, query strings, telemetry or logs. Use a generic user agent and no cookies, Origin, redirects or caching. Browser requests are refused on these TV endpoints. The phone contract below is separate.

Each message is one UTF-8 JSON object with required `v` (integer 1) and `type` (exact string from the tables). The listed fields are **in addition** to those two. Every listed input field is required and no extras are accepted. No repeated keys, binary frames or nested inputs except the START exclusion list. Maximum 2,048 UTF-8 bytes including the envelope. Integers in decimal without fraction or exponent. Positive counters are below 9,007,199,254,740,991. Server times and deadlines use epoch milliseconds. Zero deadline means none. The TV uses elapsed realtime for its own clock.

| Field | Representation |
|---|---|
| code | Exactly four ASCII digits as a string, from `0000` through `9999`. Preserve leading zeroes. A retired code cannot be issued again for one hour after replacement, closure or detected hard expiry. |
| route, slot, proof, resume | Each encodes 16 bytes as 22 canonical unpadded base64url characters. Route selects the room. Slot selects the outstanding grant. Keep TV credentials and single-use attach proofs in memory only. The phone has a separate tab-scoped resume proof below. |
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

## Pairing a phone

Render `session.pair.inviteLink()` for the invitation and `session.pair.state.link` for pairing, on the TV service's HTTPS origin. The first is `/#1.i.<code>` for reading or explicitly sharing four digits, with no server call. The second is `/#1.p.<route>.<challenge>` for a single verified TV seat. The page clears the fragment immediately. No room code in the pairing link. Never send either link to an external QR or shortening service.

| Direction | Type | Fields | Result |
|---|---|---|---|
| TV → room | PHONE | id, action | offer replaces an unconfirmed offer on this seat. cancel or revoke ends it, including an approval crossing Back. Disconnect before pairing another phone. |
| Room → TV | PAIR_OFFER | id, challenge, until | Echo offer id. The random 16-byte challenge uses the same encoding as proof. Expires in 60 s or at room expiry, whichever comes first. |
| Phone → service | PAIR | route, challenge | HTTPS JSON POST `/pair`, ten attempts/min per address group at the edge. Consume the challenge once. Receive OPEN and upgrade on `/phone` with the same protocol selectors as TV. Both paths require same HTTPS Origin and refuse cookies. Only a phone grant works here. |
| Phone → service | PHONE_RESUME | route, proof | Same POST, Origin, limits and upgrade as PAIR. Use only the confirmed phone's resume proof. Each success issues a fresh one-use OPEN bound to this pairing. Busy during a TV hold. Expired or pairExpired clears this tab's grant. |
| Phone → room | ATTACH | proof | Same 5 s deadline, capped by OPEN and any offer expiry. No seat or TV authority. A failed first attachment retires the spent QR. A valid resume replaces the previous phone socket and skips comparison. |
| Room → both | PAIR_CHECK | request, comparison, until | Positive room-specific request number, same four ASCII digits and original deadline. Phone also receives remainingMs to avoid wall clock skew. This is the pending state. |
| Either → room | CONFIRM | id, request, allow | Boolean true from both sockets for the same request before expiry. False cancels. Wrong requests fail with pairExpired. |
| Room → both | PAIRED | member, active, phone-only name and resume as specified | Own seat only. True enables social access subject to playback. The active phone receives name on both initial confirmation and resume. Only initial confirmation on the phone includes a fresh random 16-byte resume proof. The TV and all inactive frames carry only member and active. False revokes access and closes the phone. |
| Room → phone | CHAT_READY | value | Boolean. Disable sending while waiting. Only live MESSAGE and REACTION events when eligible. Without the social relay the phone stays waiting. |
| Phone → room | PING | a | Every 15 s from comparison or resume. PONG always has rev 0. Ignore early heartbeats under 10 s apart. Detach a silent socket at 35 s without revoking approval. |
| Phone → room | PHONE | id, action | cancel or revoke disconnects immediately. No TV commands. Phone command ids are independent and increasing on this socket. |

`PAIRED.name` comes from the bound seat's validated TV roster name (1–24 Unicode scalars, at most 64 UTF-8 bytes). Render it as plain text only. Never persist it on the phone or send any other profile data. The phone cannot choose the name.

Store only digests of challenges and proofs on the service, including during the TV's ordinary recovery hold. The phone socket attachment holds member, request and the most recent heartbeat time. Retain approval across movie changes, network changes, phone sleep and same-seat TV recovery. Revoke on explicit disconnect from either side, seat departure or removal, hold expiry or room closure. Disconnect the old phone before approving another. Each phone socket starts with its own command sequence.

Only the approved tab stores the route and phone resume proof in sessionStorage. Never put the proof in history, a URL, cookies, logs or shared storage. On hiding a paired tab, pagehide or socket loss, clear messages and drafts and close the transport. On return or reload, silently resume with a fresh OPEN. Foreground failures back off from 2 to 30 s, respecting throttling up to 60 s. No chat backfill or resend. If the browser blocks tab storage, only the live connection works. After tab storage loss, disconnect on TV before pairing again.

Serve the HTML via the ASSETS binding on the same HTTPS host. The Worker sets connect-src to self plus that exact wss host for older Safari. Keep scripts and styles external and same-origin. No external fonts or images. Confirm the effective header and socket upgrade on mobile in staging.

Read `session.pair.state` on the main loop in Listener.changed. Call `offer()` on Pair Phone or Try Again. OPENING and SCAN allow Cancel. CHECK displays comparison with Cancel focused and `approve(shown)` on Pair. WAITING retains comparison and allows Cancel. EXPIRED offers Try Again and Cancel. On PAIRED use `askDisconnect()`, then `disconnect(shown)` on explicit confirmation. Give Cancel or Back to `back()` first for pairing layers. Never intercept Stop. Clear QR and digits when state changes. Phone styling and localization belong to the screen build.

## Server messages

A successful attach receives WELCOME, TITLE, HOST, PEOPLE and STATE, in order. A newly created host also receives INVITATION. No lobby broadcast goes to a pending socket. A later SNAPSHOT returns TITLE through STATE without private grants or invitation. Replace local state on a new socket, ignore prior socket callbacks, discard old file verification and recheck the chosen link. Never restore a room from disk.

| Type | Fields | Meaning |
|---|---|---|
| WELCOME | member, until, resume, nextId, optional paired | Personal membership, hard room expiry, rotated private resume capability and next command id. paired=true restores the TV's Disconnect action for a previously approved seat. |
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
| SET_TITLE | id, term, g, rev, movie, duration, fpsMilli | In the lobby the host may replace only the current movie’s copy. A different movie requires finish. Both advance generation and reset all guest consent. |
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

Detected loss holds each seat for 30 s, even for a lone host or simultaneous Wi-Fi loss. Store the current roster, title, host term, timeline, resume digests, command IDs, social sequence and rate deadlines with the room entry until closure. Never store message contents. A heartbeat updates only the socket attachment. On wake, reconcile sockets against the stored room and mark missing seats lost even if no close event ran. Keep existing loss deadlines. A storage alarm enforces the deadlines across object unload. The room ends at handover expiry without a connected successor or when the last held seat expires. A voluntary exit frees its seat immediately. The last voluntary exit with no held seats closes the room.

Host exit or loss starts a single 30-second vacancy. Exclusive commands stop during grace. An involuntarily lost host can resume strictly before expiry. Otherwise the lowest numbered connected guest becomes host, even if still waiting. With no connected successor at that deadline the room closes. Restoration, socket takeover by the host and succession advance the term. Discard old picker work and exclusive commands. The former host may rejoin with the code as a new guest.

Only running advances, by the nonnegative elapsed ms since at, capped by duration. Until gives projected end when running, the wait deadline in hold, zero when paused and the idle deadline in lobby or finished. Host changes leave playback anchored. A countdown cancels on host loss. At projected end, silence playback and wait for a new title. A new generation arrives as TITLE then HOST, PEOPLE and STATE. Reset preparation and consent, discard old media callbacks and start at zero only after another Start. Keep the invite, seat order, command IDs and hard deadline. The code stays valid through handover and title changes until explicitly replaced, removal or closure.

Lobby and finished idle expiry is ten minutes. A successful title commit starts a fresh ten minutes in the lobby. Local searches, failed choices, passive joins and PING do not extend it. Hard expiry is six hours from reservation. The full runtime plus countdown must fit at selection and Start.

## Lobby handoff to RoomUi

Read `RoomSession.lobby` on the main loop in `Listener.changed`. Null clears local room controls, countdown and pending confirmations. Clear them on `closed` too. Keep movie art, colors and strings local. Only the host has `session.invitation`. The adapter can use these plain Kotlin values without passing JSON or private connection data to a screen.

- `RoomLobby.seats` contains `RoomViewer(member, name, phase, ready, included, host, you)` in join order. Use member for identity, even with duplicate names. `you` on the lobby returns the local row. `total` counts held seats. `readyCount` counts the prepared host and consenting guests. Show reconnecting immediately on loss. Guest hold expiry is enforced on the server after 30 s. PEOPLE carries no exact guest deadline.
- The host counts on creation or verified fileReady. Guests start joined, then checking or loading, then fileReady or a local exit. A fileReady guest can press Ready. A lobby reconnection or file reload requires new verification and consent. Send `session.ready(shown, true)` when `canReady`, false when `canWithdraw`. Disable repeat OK during `updating`. Back may still withdraw pending consent. Wait for the server roster. Nobody starts automatically.
- Start requires the host and at least one ready guest. Use the displayed RoomState and its original RoomLobby reference. Call `session.start(lobby, without = shown.notReady.isNotEmpty())` once, with no exclusion prompt. A null command result means re-evaluate, never silently apply a changed list. On stale ERROR the session requests a snapshot.
- `seconds` runs 3, 2, 1 from the server start anchor, then 0. The session notifies at each boundary. Host Cancel uses `session.cancelStart(shown)` when `canCancelStart`. A join, departure, removal, disconnect, role change, participating file loss, consent change or participant pause before cutoff clears inclusion. A waiting guest's preparation and rechecks preserve the countdown. File reports in flight from an earlier revision of the same movie remain valid for waiting guests. Send current file phase against the latest revision after confirming the same generation and connection. Reconcile any stale report with the latest snapshot. Show a general waiting note once on transition to `cancelled` per `g, rev`, without naming a person. The flag is local to a TV that saw the countdown. Wait for another host action.
- Disable repeated Start or Cancel while awaiting the response. Debounce Ready taps while allowing immediate withdrawal. During playback `you.included && !you.ready` means the local file needs rechecking. A late viewer who has joined uses Leave to exit.
- During the countdown only included rows are scheduled. After cutoff, `inProgress` covers running, paused and hold. `waiting` means the local TV is still outside playback. Keep these guests in the lobby, including late arrivals. On verification and explicit Ready, wait for included, ready and phase catching. Read `session.positionMs()` again at catch-up, checking current generation and revision. Stay paused for paused or hold. Report watching only after local catch-up. A waiting TV cannot control playback and a catching TV cannot trigger a buffering hold.

## Playback handoff to RoomUi

After verifying the current file and preparing the existing foreground decoder paused, call `PlayerActivity.bindRoomPlayback(session, source, changed)` on its main loop. Pass the verified PlaybackSource for each film, including the second and later titles. The player installs it at index zero for Continue Alone and stall recovery. Keep the returned RoomPlayback for that binding. A null result means the owner, file, player or connection is no longer eligible. Re-evaluate the live foreground state. File preparation and screen entry are separate work. A changed title or new connection requires a new verified binding. The transport stays silent in the lobby, when excluded, on loss and at the end. It never opens a file or socket.

Render the callback's `RoomControls?` only while bound. Null clears the overlay. Use `mode`, `pausedBy`, `waitingFor`, `waitSeconds`, `canSeek`, `canContinue`, `catching` and `retry`. A seek barrier can have no named waiter. A callback with `hostOnly` true is a one-shot seek refusal. Surface stale command rejection through the session listener. Keep the latest controls for `continueEarly(shown)`. Use `pause()`, `play()`, `toggle()` and `seek(targetMs, skip = true)` for explicit actions. Commit a scrub once with `seek(targetMs)`. No automatic skip. A running jump enters hold. Paused jumps stay paused until PLAY enters hold with cause play. Every connected included TV sends buffered for the current revision after landing. Departure removes that seat. All buffered or four seconds releases to running with cause continue and the usual future anchor, without a countdown. Only a buffer hold allows early Continue and retains its ten-second deadline and one-minute stall limit.

Media callbacks report technical readiness only. Initial play and later resumes follow the projected server anchor. At steady play the TV samples drift once a second after settling, using the seek-only policy at 1× until a stable decoded PCM route is proven. Hold expiry requests a snapshot after one second overdue. For a running catch-up or correction, aim ahead by the last measured seek time plus 100 ms, at least 500 ms. Stay silent until READY and the timeline reaches the landing. Offer Retry or Leave after two missed landings, except when the second seek reached its aim but took longer than its lead and fell over 100 ms behind. Allow one final seek in that case. Ten seconds without local readiness also offers Retry or Leave. Retry means verify the current file again and bind the paused decoder afresh. Discard results from an old generation or connection.

For the two-TV sync test, enable DEBUG for the RoomSeek log tag to compare the attempt number, observed time to READY (readyMs, checked after at least 50 ms) and planned lead (leadMs). Check for the local pause on drift correction (normally at least 500 ms) and the catching and watching roster updates on both TVs.

## Leaving and succession in RoomUi

Call `PlayerActivity.attachRoom(session)` before foreground preparation. A null result means the session or screen is unavailable or already claimed. Abort that handoff. Keep the returned RoomExit, render `state` immediately and subscribe to `changed` on the main loop. The binding above reuses that owner. Render the top layer over the latest lobby. Clear old overlays on a null lobby and keep a pending Leave above a title change. Stop always exits locally. The activity owns Back for these layers, including the existing scrub, tracks and player controls. The view owns focus and any nested picker or social subpanels.

- Use `people()`, `member(number)`, `askRemove()` and `confirmRemove(shown)`. Track the selected member by number and use the current `target` for the confirmation. Only a host can remove someone else. Keep the returned command ID with that member to match `Listener.rejected(id, reason)` in People. Null means no command was queued. Wait for the confirmed roster and new invitation. A refusal leaves the seat and old code intact.
- `askLeave()` or host-only `askLeave(end = true)` keeps foreground playback and sound on the shared timeline until a choice is confirmed. Back or Stay calls `back()`. If `readyAgain` is true on Leave, tell this guest they must press Ready again after Stay. Withdrawing consent prevents a surprise start behind the prompt. The group keeps its timeline. Use `exit()` or `continueAlone(shown)` when offered. Pass the displayed State to confirmations. Never carry an old button action across a new state. Solo uses the verified decoder at its current position and resumes ordinary progress tracking. The handoff must supply the correct solo movie and library context for each file.
- `confirmEnd(shown)` enters ENDING, silent with no repeat command. Wait up to two seconds for CLOSED ended before confirming success. A failed send, rejection, disconnect or timeout gives no proof the room ended. Stop and Back during ENDING exit locally at once. Removed viewers see CLOSED removed and return to Join.
- RECONNECT and other terminal screens offer Exit and, if `canContinueAlone`, the solo choice. Keep listening for changes after closure while a verified decoder can become ready. Back is ignored only in the first second of RECONNECT to absorb an accidental menu dismissal. Explicit Exit and Stop are always immediate.
- A brief `onPause` silences this TV while keeping the connection, seat, Ready and binding. During playback a silent TV in the background reports catching and can miss the bounded seek window. The pre-start countdown stays intact through overlays. On return the decoder follows the latest timeline. `onStop` drops the link and callbacks. Within 30 seconds a foreground return attempts same-seat recovery. Recheck the file and bind again on the new connection.
- During grace the roster has no host. Use `previousHost` and the reconnecting or absent row for the departure notice, `hostSeconds` for the countdown and the next confirmed host row for restoration or promotion. Never enable host actions from the timer. Re-evaluate role and discard draft actions on term changes.
- `finished` releases the old source and keeps the room. Keep the roster visible. Guests, including new arrivals, wait or leave. Use `finishedMinutes` for the remaining idle minutes, `endingSoon` for the five-minute hard limit warning and `canChooseMovie` for the host action. Zero idle minutes disables selection pending server confirmation. Map CLOSED idle and expired to “Room Expired”.

## Another movie in RoomUi

Use the same foreground player and RoomExit throughout. Open `exit.openPicker(RoomMoviePicker.catalogue(context))` from Movie Finished. Render `exit.state.picker` on the PICKER layer. Send actions to `exit.picker` with the exact picker State displayed. The activity handles Back. Use `exit.cancelPicker()` to abandon an unsubmitted draft and return to Movie Finished.

- Call `find(query)` for Search or Retry. Show INPUT, SEARCHING, EMPTY, UNAVAILABLE or RESULTS. The normal search pool, ranking, posters and cinema filters supply up to 12 local movies. Do not put results or search terms on the wire. Use `movies` and `focus` on entry to RESULTS and call `select(shown, index)` on OK. Back from MOVIE restores that poster. Back from results returns to input.
- Confirm MOVIE with `sources(shown)`. CHECKING looks up missing recent release dates. Back after a lookup failure returns to the selected poster. Handle SOURCES in the existing source chooser for `shown.movie`. Start a verified local open only when `prepare(shown)` returns a PREPARING state. Keep that instance through the asynchronous work. Stop cancelled work and close stale results before touching the player. Call `failed(opening)` on failure or `prepared(opening, timing)` after the fresh checks and first paused frame. FAILED allows another prepare or Back to Movies. Search and date lookup each have a 30 s ceiling. Preparation has a 60 s ceiling including source open.
- From CONFIRM use `confirm(shown)` once. Back before sending releases the draft and returns to sources. Back during SENDING offers Leave since a sent change may already have committed. Render `tooLong` on Movie Finished or the lobby as “There isn't enough time left in this room.” The three-second start must fit too. Keep SENDING through local idle zero until the server answers. Clock resampling preserves the last known countdown and warning. A disconnect, authority change, failed commit or confirmed expiry drops the draft.
- Only a matching TITLE transfers the paused file. Wait for the new lobby and supply the correct local media and library context before binding playback. On the first replacement roster, show `lobby.change` MOVIE or FILE once per generation. Keep a pending Leave on top. Use `needsFileCheck` to start fresh local verification once per connection and generation. Check both again before accepting a result. Mark the file ready only after successful verification, then require a guest Ready press. The existing invitation, seat order and hard expiry carry over.

## Live social events and RoomUi

| Direction | Type | Fields | Meaning |
|---|---|---|---|
| TV or paired phone → room | REACT | id, emoji | Integer 0–5 in order 👍 ❤️ 😂 😮 😢 👏. One per second across both devices for that seat. |
| Paired phone → room | CHAT | id, text | Trim outer whitespace first. Require 1–160 Unicode scalars and at most 512 UTF-8 bytes. Five attempts per ten seconds per seat, including rejected content. No TV chat input or presets. |
| Room → participating TVs and their paired phones | REACTION | seq, member, name, emoji | Server echo including the sender. No optimistic echo. |
| Same | MESSAGE | seq, member, name, text | Literal plain text. No markup, linkification, fetches or speech. |

Relay only during running, paused or hold after the initial countdown, to and from connected, included and ready seats. A member in the lobby or rechecking the file has no social access. The server supplies identity. The two event types share one increasing room sequence independent of roster and timeline. Six accepted events per rolling second per room, at most four reactions so two slots stay available for chat. Excess events are dropped with throttled and retryMs. Never queue or replay. The TV silently drops refused reactions.

Each connection has a separate flood limit before TV duplicate, eligibility and delivery checks. The relay takes four input frames per second from a TV and six from a phone. Three consecutive connection-limit violations can disconnect that socket. Personal or room delivery limits and invalid content never count as strikes. Invalid content returns badText to the phone only. Reject embedded controls, format characters, unpaired surrogates, line/paragraph separators, obvious links, tags and apparent credentials. Filtering cannot detect every disclosure.

The pairing handler must bind and order active phone commands independently, use `parse(data, "social")` only for that role and pass the parsed CHAT or REACT to `Room.social(ws, seat, m, now)`. It provides `pairs.phone(number)` for active phones and `pairs.end(seat)` for revocation. Use `Room.canSocial(seat, now)` for phone availability. The relay sends ACK or ERROR. Only rate deadlines and the social counter enter room recovery data. No event payloads, log, history or snapshot backfill.

On the main loop read `session.social` in `Listener.changed`. Call `react(shownLobby, RoomReaction)` once on picker confirmation. Null means no send. Focus `lastReaction` initially LIKE. Never delay playback for ACK. Use `hide(chat = ...)`, `hide(reactions = ...)`, `chatHidden`, `reactionsHidden`, `mute(member, value)` and `isMuted(member)` on this TV. Muting hides both types from another member. These choices stay local to this session and do not affect the phone.

Call `safeAreas(chat, reactions)` on entry, including during countdown, and whenever captions, dialogs, loading, controls or other overlap change. Both default false. Pass false for unknown placement, overlap and on leaving the overlay. Hidden items disappear immediately and never replay. Render only `lines` (bottom left, newest last, fade at six seconds) and `reactions` (1.2 seconds, stationary for reduced motion), up to three each. Events expose seq, member, name, value, receivedAt and expiresAt in local elapsed milliseconds. Use member for duplicate names, seq for view reuse and `session.loop.now()` for remaining time. Arrival and expiry both call `changed`. Update only affected views. Clear views, text and animations when items disappear or the session closes. Losing playback clears the lists and requires fresh safe areas.

## Local movie matching

For hosting or choosing another movie, prepare just the host's explicit selection with playback paused. Use the ordinary source open once, including the torrent engine for Peer to Peer. Keep the exact Opened instance. First read the same opened source off main with `RoomIdentity.hostTiming(row, URL(source.url), source.headers, expectedMs, canceled)`. Once the chosen decoder is ready, pass that result to `PlayerActivity.roomHostTiming(source, header)` on the main loop. A separate preparation decoder uses `RoomTiming.forHost(header, duration, fps)` with player values captured on main. Only a missing header permits fallback to the decoder. Even a 0.001 fps discrepancy must not override the sample table. Do not relax exact guest frame-rate equality. This also works for plain and unmarked links. Never probe a torrent before it has been opened by playback. Never use this route for guests or the automated probe.

Ignore stale or canceled results, and wait for preparation before treating a missing measurement as final. Only if neither path yields timing for the chosen copy, show “Can't Use This Copy” and “Pick another copy.” on the G2 card and return to the list focused on the next row. Verify a paused, seekable, non-live, non-HLS movie and actual duration with `RoomIdentity.playable` before calling `host(name, movie, timing)` or `chooseMovie`.

For a guest, call `session.matchGuest(view, rows, expectedMs, previous, incomplete = incomplete)` once with the filtered and ranked replies. Set incomplete on a failed inventory or source, or if the lookup cutoff leaves any answers pending. A partial match can be used. A partial miss keeps the seat. A failed listing must not be supplied as an empty success. Retain previous evidence only in memory with the same open file. Cancel work on departure and discard results from a different connection or generation.

Check up to five eligible rows within one 30 s budget. Only explicit positive cache signals qualify. An extension cannot distinguish a direct file from an unknown resolver. Skip all unmarked rows and native torrent starts. Retry an unreadable row once within budget. Prefer higher advertised height among matches, keeping rank for ties. Skip a row if it cannot improve the choice. No speed test. Prepare only the selected row in the main-loop callback. Recheck changed links and confirm paused seekable playback with `RoomIdentity.playable` before reporting fileReady. A waiting guest must still press Ready.

On a failed recheck for a participating guest, a callback with `copy === previous` means keep and rebind the retained verified decoder. Do not release or reopen it. Report fileReady for that same copy and follow the fresh timeline. Otherwise if any check was inconclusive and no match was found, `session.checkFailed` in Listener.changed requests the guest-only G2 card “Couldn't Check Your Copy” with Try Again (repeat the check) and Leave Room (session.leave). Keep the seat until then.

The first match compares container durations within 1,000 ms inclusive and identical fpsMilli. MKV uses Segment Info and video DefaultDuration. MP4 uses movie duration, the video media timescale and a constant sample delta allowing one clipped final sample after at least 100 regular samples. Missing evidence fails closed. Files with equal timing can still contain different edits. Rechecks on this TV can reuse measured timing for the same confirmed torrent hash and index or the same exact length and first and last 64 KiB fingerprint. Keep all file evidence local. The service receives the movie ID and host timing only. No guest timing, file names, addresses, sizes, hashes or salts.

Only a conclusive miss (no eligible rows or all readable and incompatible) sends ordinary LEAVE immediately. Handle the local `closed("noMatch", 0)` or RoomExit CLOSED reason `noMatch` with “Can't Play This Movie” and Leave on this TV only. Leave dismisses that terminal screen. No host mismatch action. Start includes only ready seats. Members still checking or awaiting consent can join later. A disrupted LEAVE may leave a reconnect hold until expiry.

Drain existing rooms before switching the service and TVs together. Earlier file-check frames are incompatible with the timing-only schema.

## Limits and local checks

The edge allows 60 requests per minute. CREATE allows three per hour and two simultaneous rooms including reservations per IPv4 address or IPv6 /64. Each room keeps a route-salted creator digest until closure. JOIN allows 18 attempts per rolling minute per IPv4 address or IPv6 /48. After three misses, wait one minute, then 2, 4, 8, 16 and 30 minutes. Blocked requests do not extend the wait. A successful lookup clears only the elapsed wait. Retain both the rolling attempt count and misses. The miss count expires six hours after the last miss. Two typos followed by a correct JOIN and another typo 90 minutes later still trigger the one-minute wait. After 30 global misses in ten rolling minutes, everyone must wait until the oldest miss expires, even with a correct code. Creation and credentialed RESUME stay independent. INVITE and REMOVE share a ten-second cooldown and 30 rotations per room. A refusal keeps the prior invitation, grants and seat.

Before staging, provision an independent high-entropy Worker secret named LOOKUP_SECRET for each environment, at least 32 characters. The directory uses HMAC-SHA256 with distinct labels for invitation and JOIN address digests. Missing configuration blocks new rooms and code operations. Drain before changing the secret or enabling the revised directory. Keep the secret outside source, device, logs and object storage.

**Notice for integration and owner review.** Network addresses limit creations and wrong codes. When all TVs disconnect, the service may save names, the movie listing and room state for the 30-second reconnect window plus alarm delay. Provider recovery history can retain deleted data for up to 30 days. A voluntary last Leave without held seats closes immediately. Include this information before enabling room entry.

Each room accepts up to ten outstanding JOIN grants and one RESUME and one PAIR per member, at most 22 pending sockets. Revoking a grant closes its pending socket. Per second each TV gets two administrative commands, one snapshot, four statuses, two Ready changes with priority for withdrawal and two transport requests plus one reserved pause. Three consecutive rate refusals disconnect the socket. The server also closes above 16 KiB pending when the runtime exposes that count.

Creation is switched off in both configurations. The operator must keep it off when any provider metric approaches 80% of its daily quota. With creation explicitly enabled, local checks stop new rooms at ten simultaneous rooms, 22.5 elapsed room-hours per UTC day minus RESERVED_MINUTES, or 40,000 directory calls in a UTC day. These counters cannot measure all provider usage or reserve future viewing time. Existing rooms remain usable within their limits. No paid fallback.

Run `node --test` in watch-worker with Node 24. The local tests substitute in-memory storage, gates and WebSockets. Deployment, platform limits, actual attachment encoding and billing require separate validation and approval.

At the first approved staging smoke test fill six TVs mid-movie with maximum names and a seek hold. Verify wake, deployment reset without close handlers, return within 30 seconds, loss expiry and storage cleanup on closure. Review retention of live room data before staging.
