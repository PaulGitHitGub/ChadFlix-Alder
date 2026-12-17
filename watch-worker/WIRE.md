# Watch Together v1 · TV entry

This is the implemented 1b contract for the 1c client. The server currently stops at a lobby. Election, title replacement, manual Ready, playback, phones and social frames are later steps. Do not send them to this version. The reducer has no live transport yet.

## Transport and validation

Use HTTPS POST `/open` with `Content-Type: application/json`, then one TLS WebSocket GET `/socket` on the same service. Offer exactly two subprotocols in order, `wt1` then the public route string. Require selection of `wt1`. A route gives no membership. Never put the invitation, proofs, media location or profile in headers, paths, query strings, telemetry or logs. Use a generic user agent and no cookies, Origin, redirects or caching. Browser requests are refused in this TV-only phase.

Each message is one flat UTF-8 JSON object with required `v` (integer 1) and `type` (exact string from the tables). The listed fields are **in addition** to those two. Every listed input field is required and no extras are accepted. No repeated keys, binary frames, input arrays or nested values. Maximum 2,048 UTF-8 bytes including the envelope. Integers in decimal without fraction or exponent. Positive counters are below 9,007,199,254,740,991. Server times and deadlines use epoch milliseconds. Zero deadline means none. The TV uses elapsed realtime for its own clock.

| Field | Representation |
|---|---|
| code | Eight uniformly random symbols from `23456789ABCDEFGHJKLMNPQRSTUVWXYZ`. Display 4+4. JOIN accepts ASCII lowercase and removes ASCII spaces and hyphens from 8–16 input characters. |
| route, proof, resume, salt | Each encodes 16 bytes as 22 canonical unpadded base64url characters. Route is a routing handle. Keep both capabilities in memory only. |
| movie, duration | Canonical lowercase tt plus 7–10 ASCII digits, and positive integer movie length in ms up to 21,600,000. |
| check | Full 32-byte SHA-256 digest in 43 canonical unpadded base64url characters. See file check below. |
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
| OPEN (reply) | route, proof, until | Connect immediately. This new, single-use attach proof is bound to the route and operation. Valid at most 10 s, capped by room expiry. |

Send ATTACH as the first text frame within five seconds of upgrade and before OPEN.until. Use OPEN.proof in each case.

| Original request | ATTACH fields |
|---|---|
| CREATE | proof, movie, duration, salt, check, name |
| JOIN | proof, name |
| RESUME | proof |

The room serializes the final seat check with proof consumption, removal and invite changes. Six TVs including host and disconnected holds. A valid sixth attachment wins even if more OPEN replies are in flight. A rotation voids unconsumed JOIN proofs. A successful resume takes over the same member number, fences any previous socket and rotates the resume capability. A failed resume must never silently turn into a fresh join.

## Server messages

A successful attach receives WELCOME, TITLE, HOST, PEOPLE and STATE, in order. A newly created host also receives INVITATION. No lobby broadcast goes to a pending socket. A later SNAPSHOT returns TITLE through STATE without private grants or invitation. Replace local state on a new socket, ignore prior socket callbacks, discard old file verification and recheck the chosen link. Never restore a room from disk.

| Type | Fields | Meaning |
|---|---|---|
| WELCOME | member, until, resume, nextId | Personal membership, hard room expiry, rotated private resume capability and next command id. |
| TITLE | g, movie, duration, salt, check | Current movie check. Admission to the lobby does not establish a local file match. |
| HOST | term, member, previous, until | Active host has until 0. In grace, member is 0, previous identifies the former host and until is the deadline. |
| PEOPLE | g, seq, members | Array in join order. Each row is `[number, name, phase, ready, included]`. Phases here are joined, fileReady and reconnecting. Only the initially prepared host starts ready. Included is false in this lobby. Disambiguate duplicate labels locally. |
| STATE | g, rev, mode, media, at, until, cause, actor | Initial generation and revision are 1. Mode lobby, position and anchor time 0, until the idle deadline, cause create, actor host. |
| INVITATION | code, until | Sent only to the issuing host on creation, replacement or removal. Until is the upper bound. Cache in memory only. A reconnected host without a display copy may request a new code. |
| PONG | a, b, c, rev | Echo of TV send timestamp, server receipt and reply times, current revision. |
| ACK | id | Command accepted or duplicate without replay. |
| ERROR | reason, retryMs, optional id | Sent instead of ACK. No raw exception text. |
| CLOSED | reason | Terminal. Stop sending and discard room credentials. |

## Commands after WELCOME

| Type | Fields | Behavior |
|---|---|---|
| PING | a, rev | Nonnegative elapsed realtime ms and known revision. Unicast PONG only. |
| SNAPSHOT | id, g, rev | Refresh the current full snapshot, then ACK. |
| INVITE | id, term, action | Current host only. Action is the literal string new. Replace the code after local confirmation. |
| REMOVE | id, term, member | Current host only, targeting a guest. Revoke its seat, refresh roster and replace the code. |
| LEAVE | id | Best effort, immediate local exit. Never wait for ACK. |
| END | id, term, g | Confirmed current host only, close everyone. No ACK on terminal close. |

Use snapshots on stale state. Duplicate command numbers do not repeat a mutation. Admin activity may send a full updated snapshot to each TV. A roster change sends HOST and PEOPLE. Cases that close the socket include malformed frames and unsuccessful ATTACH. ERROR reasons here are invalid, badName, version, expired, full, busy, forbidden, timeout, stale, unavailable and throttled. Only throttled has a nonzero retry hint of 1,000 ms. Avoid automatic retry loops. CLOSED reasons here are left, removed, ended, empty, idle, expired, server and noSuccessor. Transport loss can occur without a terminal frame.

Send five clock probes about 150 ms apart on connection, then a heartbeat every 15 s. A fresh five-probe burst is allowed after 30 s. Suspend playback on loss. A silent seat disconnects at 35 s. A detected loss holds the seat for 30 s if another TV remains. A voluntary exit frees it immediately. Host loss or exit prevents exclusive commands during grace. In 1b the room closes if the host does not return by the deadline. Succession follows in 1b.1. No connected TVs closes the room immediately. Passive joins and PING do not reset the 10-minute lobby idle deadline. Hard expiry is six hours from reservation.

## File check

Use a fresh random 16-byte salt per host file choice. Concatenate the four ASCII tag bytes, raw salt, one unsigned byte of movie ID length, ASCII movie ID and the method-specific bytes. Hash once. Share only salt and check. Never send filenames, sizes, hashes of provider identifiers, locations or account information.

- WT1F uses the exact file length in eight big-endian bytes, then the first and last 65,536 bytes in that order. Use the actual prepared link on each TV after placeholder and duration checks. This permits mixed direct and native routes.
- WT1A uses 20 raw v1 infohash bytes followed by the explicit nonnegative index in four big-endian bytes. Verify the engine binding. The two methods never compare equal by substitution.

The method is inside the digest. Compare the full result locally using the received salt. No host size hint. No list sweep. At most three eligible guest candidates in normal order. Refresh or reconnect requires new reads. A successful check still needs the later local preparation and manual readiness gates.

## Limits and local checks

The edge binding allows 60 requests per address per minute. The directory limits creation to three per hour and failed code lookups to five per minute per address. Each room accepts at most 16 outstanding grants and 12 unattached sockets. Limit each TV to two administrative commands and one snapshot per second. Three consecutive rate refusals disconnect the socket. The server also closes above 16 KiB pending when the runtime exposes that count. No message history or chat commands in this step.

Creation is switched off in both configurations. The operator must keep it off when any provider metric approaches 80% of its daily quota. With creation explicitly enabled, local checks stop new rooms at ten simultaneous rooms, 22.5 elapsed room-hours per UTC day minus RESERVED_MINUTES, or 80,000 directory calls in a UTC day. These counters cannot measure all provider usage or reserve future viewing time. Existing rooms remain usable within their limits. No paid fallback.

Run `node --test` in watch-worker with Node 24. The local tests substitute in-memory storage, gates and WebSockets. Deployment, platform limits, actual attachment encoding and billing require separate validation and approval.
