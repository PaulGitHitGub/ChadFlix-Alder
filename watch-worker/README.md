# Watch Together server

This folder contains the room service, its local tests and operator tools. This integration includes TV timing, paired phone assets, chat and reactions. The timing protocol is incompatible with the older fingerprint Worker. Keep room creation disabled across that transition and drain before switching. Staging is for approved synthetic trials. Production needs separate owner approval.

## What viewers and operators should expect

The service does not add a TV menu, change solo defaults or handle playback. The integrated TV opens rooms from Home or movie details. Each TV supplies its own movie. A four-digit code admits a viewer immediately and can be forwarded. Everyone can see the chosen name and movie. The host can replace the code or remove a member. Guests confirm Ready. Start includes all ready seats once the host and at least one guest are ready. Others can join later. The host may cancel the three-second start, seek or skip. Anyone may pause and resume. Tracks, captions, local progress and copy choice stay on each TV. Checking up to five explicitly cached rows can delay preparation and can add an already cached entry to a lending account. Only an explicit host selection can start a torrent. The host checks one paused copy. Automatic guest matching excludes unmarked rows. A new movie repeats matching and consent.

The TV sends clock probes and a heartbeat roughly every 15 seconds and checks drift locally each second. The service schedules alarms for actual deadlines. A guest behind an overlay can catch up without holding up a seek. A hold lasts at most ten seconds, normally once a minute. An interrupted TV pauses and retries for up to 30 seconds. Host succession also allows 30 seconds. Back has a one-second guard during reconnect. Stop and Exit remain immediate. Confirmed End silences locally while awaiting closure for at most two seconds. Deployments can interrupt sockets even during maintenance. Viewers can exit or continue alone when the retained player allows. A closed create gate or quota shortage can show Rooms Are Busy or Watch Together Is Unavailable.

A paired phone can type and the protocol supports TV reactions. The integrated TV still needs the invite, player and overlay views. The staging adapter runs only with the -wt-staging version suffix. Demo stays look-only and the plain build has room entry disabled. Treat chat as transient. There is no server chat history or replay. Clear local overlays and paired state on exit. Verify these client flows separately before release.

## Data and limits

- No media bytes, file identifiers, checksums, titles of files, add-on addresses, download links or account credentials go to the service. It sees the movie ID, host runtime and frame rate, names, roster, readiness, position and playback commands. See [the wire contract](WIRE.md). Cloudflare and authorized operators can see live content.
- The Directory stores short-lived routes, keyed invitation and address digests, creator limits, retired codes (one hour), wrong-code pressure (up to six hours) and UTC usage counters. The room stores grant and recovery digests and deadlines. Authenticated socket attachments carry live state. When all TVs disconnect, names, movie and timeline can be held in storage for 30 seconds plus alarm delay. Logical expiry still applies on wake. Provider recovery history may retain deleted records up to 30 days. Never restore expired access. No payload logging, tailing, traces or analytics. Verify provider retention and billing separately.
- Ten concurrent rooms, six TVs each, at most one paired phone per TV when supported. Ten-minute idle lobby or finished screen, six-hour hard lifetime including chained movies. The edge allows 60 requests per minute per address group. Creation allows three per hour and two concurrent per group. Joining allows 18 attempts per minute with escalating delays and a global miss gate. Frames cap at 2,048 bytes.
- Keep billing off. The project's Free budget assumes 100,000 Worker requests and 10 ms CPU per invocation, 100,000 Durable Object requests, 13,000 GB-s, 5 million rows read and 100,000 written per UTC day, plus 5 GB stored. Budget incoming socket frames at 20 per request equivalent. Include upgrades, alarms, storage, the Directory and other workloads. Verify dashboard figures before enabling. Stop creates before **any** quota hits 80%, or if usage cannot be verified. No paid failover. Storage exhaustion can require cleanup.
- Creation also closes at 40,000 Directory calls or 1,350 aggregate elapsed room-minutes per UTC day less RESERVED_MINUTES. Set that headroom in both reviewed configurations before hashing. Existing rooms can continue and start another movie. The gate does not reserve future runtime. Ten rooms awake for two hours at 0.128 GB cost 9,216 GB-s before overhead. Fifteen extra minutes each brings that to 10,368 of the 10,400 GB-s operating ceiling. Do not use the full fixture on Free.

## Offline checks

Use Node 24.21 or later in the Node 24 line, Git, Bash, tar, OpenSSL and cached Wrangler **4.175.0** via npx. From this folder run

```sh
node --test
./install.sh --check
./rollback.sh --check
```

The checks print the target name and SHA-256 of the committed watch-worker archive. Compare with the independently approved hash. Use a clean reviewed checkout. Only committed files enter the temporary deploy directory. Normal tests use in-memory Worker adapters and simulated release metadata. They never run the load fixture or contact Cloudflare.

## Deploy, stop and roll back

Use one operator and a signed-in, least-privileged session on the dedicated chadflix-watch account. Verify the account, Free plan, version history, latest deployment, closed fallback version, bindings, migration v1, privacy settings and asset bundle in the dashboard. Keep logging, preview URLs, shell tracing and terminal recording off. Do not pass secrets as arguments. Both scripts default to **chadflix-watch-staging**. Production requires **--production** and the exact typed action at an interactive terminal within 60 seconds. A check alone cannot change anything. Never run these examples without the corresponding approval.

Supply the independently reviewed archive SHA-256 as HASH for install and rollback, current 100% version UUID as LIVE and matching stopped UUID as GATE. Use the same reviewed variables for rollback, plus the previously approved closed version as OLD. Replace LIVE after each switch. Omit --gate when already stopped. For the first install of a genuinely absent Worker only, use --from new without --gate. Unknown state, partial rollouts and an unconfirmed first install are refused.

```sh
# Stop new creations now, retaining the current script.
./install.sh --from "$LIVE" --gate "$GATE" --stop
# Hand-opened version without a recorded stop version, from its exact source.
./install.sh --from "$LIVE" --stop
# Drain and install with creates off. Set LIVE to the stopped version first.
./install.sh --sha256 "$HASH" --from "$LIVE"
# Only in an approved admission window, from the current stopped deployment.
./install.sh --sha256 "$HASH" --from "$LIVE" --enable
# Drain and restore a specific earlier protected version, including its assets.
./rollback.sh --sha256 "$HASH" --from "$LIVE" --gate "$GATE" --to "$OLD"
```

**Manual emergency stop.** In Cloudflare Dashboard open Workers & Pages, select the exact Worker, open Deployments and roll back to its recorded stopped version. Refuse any changed-secret override. Verify 100% traffic there and ALLOW_CREATES=false. Allow for edge propagation before relying on it.

Selecting a version at 100% does not prove propagation. During a switch a viewer can still see Busy on opening, or get a room on closing if both runtimes still serve the open version. Either a closed edge or a closed Directory now refuses a new room. The stop command returns after version selection. Use the version-bound drain check below before changing code. A CREATE probe can spend an hourly reservation. A failed or false drain check gives no proof of closure.

1. When active, switch only to a protected ALLOW_CREATES=false version with the same script ETag. Retain both UUIDs from each enable operation. The stopped version is the operator stop switch. Existing rooms can join, resume and close. The switch does not depend on a public admin command. A stop needs no archive hash. Without --gate the stop command uploads a closed candidate from the checked-out commit and compares the protected version and script ETag before routing any traffic. Use the exact source and assets of the hand-opened release. An unexpected result leaves routing unchanged.
2. For install or rollback, the stopped Worker and Directory must agree on the deployment ID and closed gate. A read-only GET /drained with the version in If-Match returns only a no-store boolean. This is an aggregate readiness signal, never authorization. Outstanding reservations count as active. An empty directory or a first install needs no fixed delay. Retry outstanding rooms, network failures and unconfirmed responses at 30-second intervals. A legacy version without RELEASE metadata cannot answer this request. Stop it first. Only after independent confirmation that all rooms, reservations and reconnect holds are gone, and that the closed gate has propagated, pass --legacy-empty with the exact current **deployment UUID** from deployments status alongside --from with the stopped **version UUID**. If in doubt leave creates off until the maximum six-hour room lifetime and propagation margin have elapsed. This attestation is refused on an open or drain-aware version. The default maximum wait is 21,720 seconds. Use --wait SECONDS to shorten it. Timeout or a changed deployment aborts the change. Never force through live rooms. Recheck the single active version before switching. Do not run concurrent changes.
3. Install starts closed. The scripts suppress Wrangler output, disk logs and metrics. Only a confirmed missing LOOKUP_SECRET is provisioned, directly from OpenSSL into Wrangler secret put. Never display or save the value. Keep separate environment secrets and never rotate across a live room. An enable operation uploads a matching open version, verifies its code and bindings and checks the closed deployment is empty before routing traffic. Record the printed version IDs. If interrupted, check the deployed version and runtime gate before retrying. General settings alone can show a different uploaded version.
4. Rollback requires an explicit compatible stopped version with the secret and both object bindings. It leaves admission closed. It does not revert storage, erase user data, restore expired grants or undo a schema migration. Switches use Wrangler versions deploy at 100% because Wrangler rollback can automatically force a changed secret in CI. Never accept changed secrets or destructive migrations. After any switch verify deployed bindings, assets, closed admission, counters and older solo playback before reopening. Coordinate incompatible TV and server rollouts while stopped. Confirm that no abandoned rooms or social state survive.

## Deferred load evidence

For an authorized trial, wrap the timed section in `guardedTrial(readMetrics, traffic, closeClients)` from `fixtures/quota.js`. The reader must pass its abort signal through to the request, return aggregate counters and reject incomplete provider data. Traffic must honor cancellation before opening or replacing sockets. The guard checks before starting and every 30 seconds independently of heartbeats. Missing data, a 28-second timeout or any counter at 30% ends the trial. Check the final in-flight result. Close every client on exit. This helper has no transport or credentials. The offline suite replays two synthetic rooms and exercises these deadlines on a fake clock.

Only after the pairing, chat and timing branches are integrated, and with separate test authorization, run `node fixtures/load.js --local-only`. The synthetic fixture uses the real handlers behind the in-memory adapter. It refuses absent phone support, disables external fetch and has no remote mode. It admits a late sixth viewer in each of ten rooms, pairs all 60 phones to 60 TVs and advances two hours of virtual time at 15-second intervals across two movies. It exercises reactions, messages, alarms and closure. Guardrails cap simulated time at 7,204 seconds including setup, 240 edge requests, 62,000 inbound frames and 5,000 alarms. A breach aborts. Check aggregate output only. This cannot measure provider CPU, billed storage, real network latency, browser performance or hibernation. Gather those separately under a smaller approved budget. Never infer zero usage from missing provider data.
