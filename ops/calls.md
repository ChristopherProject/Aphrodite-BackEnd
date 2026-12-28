# Group media and call recovery

## Deployment choices

With no SFU variables set, group video uses a WebRTC mesh capped at six seats.
Each participant sends one stream to each peer. Direct calls always use
peer-to-peer WebRTC with the existing ICE configuration.

For larger groups configure **every** app replica with the same dedicated
[LiveKit](https://docs.livekit.io/transport/self-hosting/) project. In this
mode even the first two participants in a group use the SFU, so new members
can join without migrating an ongoing call. The browser publishes one audio
and one video track and subscribes to the other participants. Allow for
per-subscriber downstream bandwidth and device decoding capacity. The SFU
processes media. Disclose the operator and its retention policy to users.

| Setting | Meaning |
| --- | --- |
| `APHRODITE_SFU_URL` | Browser-visible origin such as `wss://calls.example.org`, without path or trailing slash |
| `APHRODITE_SFU_KEY` | Project API key |
| `APHRODITE_SFU_SECRET` | Corresponding secret of at least 32 characters, injected into the server only |
| `APHRODITE_SFU_CAPACITY` | Per-room limit, default 24, configurable from 7 to 64 |
| `APHRODITE_SFU_API_URL` | Optional HTTPS RoomService origin. Defaults to the HTTPS version of the browser URL. |

Use TLS and configure the SFU's advertised media addresses, ICE ports and
TURN for the target networks. Keep room auto-creation enabled and set the
server maximum participants at or above the application's configured limit.
Do not log admission tokens or WebSocket query strings. Incomplete SFU
settings stop startup. Only a loopback browser URL in a non-TLS development
environment can use plain WebSocket. The browser loads the SDK from the
same origin on demand. The Dockerfile includes `livekit-client@2.15.6`.
For a standalone WAR build with SFU support, run these steps before Maven:

```sh
sdk=$(mktemp -d)
npm install --prefix "$sdk" --ignore-scripts --no-save --no-audit --no-fund livekit-client@2.15.6
cp "$sdk/node_modules/livekit-client/dist/livekit-client.umd.js" src/main/resources/static/js/livekit-client.umd.js
```

The room button starts capture only after consent. **Share** requests a
display or tab on browsers with screen capture support. It replaces the
camera feed for all peers without sharing desktop audio. Stop sharing to
restore the previous camera state. Click a participant's video to enlarge
it on browsers that provide full screen support.

## Admission and removal

A successful `POST /web/room-video/{group}/join` reserves one seat per account.
SFU responses include a 40-second room-scoped admission token. Its subject is
a disposable seat ID. The UI obtains labels from the authorized room roster.
A room member renews a 25-second lease every four seconds. The application
stores temporary seat and expiry metadata in `sfu_grants` and rechecks seats
across replicas. It requests removal from the SFU when membership or the
lease ends, including if the browser stopped responding. Removal is
asynchronous. Monitor the gateway's warning logs and test management API
reachability. SDK reconnection and token refresh depend on the SFU's own
policies. Drain calls before changing project credentials or switching mode.

## Recovery and verification

When a direct call's SSE connection moves to another replica, its browser
requests `/web/events?resumeCall=<call-id>`. The new node confirms the caller's
participation and a pending or answered state before updating the Redis
route. The browser reconciles the persistent call status for missed hangups.
Media and mute state survive a signaling reconnect. A negotiating callee
can resend the current answer with a fresh signature. An unacknowledged
frame is never automatically replayed by Redis. Mesh seats reconnect to
their own event streams and rebind after membership validation. SFU media
has an independent SDK connection. Loss of the actual media path, an expired
lease, a page reload or SFU failure can still end a call.

On the disposable Linux CI stack, `ops/failover.mjs` stops the replica
holding the callee's stream during an active audio call and checks that the
same audio streams survive and a remote hangup arrives. `ops/browser-community.mjs`
checks three browsers, live audio and decoded video, mute, camera, sharing a
generated canvas and departure. `sh ops/test-sfu.sh` repeats it on LiveKit
using `ops/compose.sfu.yaml` and temporary credentials. This overlay is
for loopback CI. A separate service test checks that a seventh seat can join,
that the limit holds and that removing a user calls RoomService.

Before rollout, repeat on real phones over Wi-Fi and cellular, with a
representative number of participants. Confirm play-out after interruptions,
device permission prompts, a missed hangup, membership revocation, display
selection and capture stopping when leaving.
