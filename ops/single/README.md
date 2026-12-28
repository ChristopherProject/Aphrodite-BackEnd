# One Linux VPS

Run Nginx, one Spring Boot JVM serving both JSP and the API, authenticated
MongoDB with GridFS, and coturn on one machine. Redis, LiveKit, a second app
node, Kubernetes, R2, Mailpit and a separate monitoring stack are unnecessary.
The existing development and multi-node Compose files remain independent.

## Before installing or upgrading

New registrations default to paused. Follow the [public beta guide](../public-beta.md)
to choose the registration mode, publish the operator details, and check
the release evidence. Existing users keep access when registration pauses.

## First start

Prepare a Linux VPS with Docker Engine, Compose v2.24.4 or newer, OpenSSL 3,
GNU coreutils and a DNS name pointing at the server. Use a valid TLS certificate
and an SMTP account supporting STARTTLS. Open TCP 80/443 for web traffic,
UDP and TCP 3478 for TURN, and UDP 49160–49259 for relayed media. Never expose
MongoDB, port 8080 or port 9091. The VPS needs an externally reachable IPv4
address and a direct, port-preserving path to the TURN relay. A host failure
or maintenance window affects all users.

As the operator, from the project root, create a private directory outside the
checkout. Replace the sample paths and use a new directory for the first setup.

```sh
install -d -m 700 /etc/aphrodite /etc/aphrodite/tls
install -m 600 ops/single/site.env.example /etc/aphrodite/site.env
install -m 600 /path/to/fullchain.pem /etc/aphrodite/tls/fullchain.pem
install -m 600 /path/to/privkey.pem /etc/aphrodite/tls/privkey.pem
```

Set `SITE_NAME` to the exact lower-case hostname with no scheme, port or path.
Set `TURN_IPV4` to the real public address. Set SMTP host, port, sender/login
and password in `/etc/aphrodite/site.env`. Use a single-quoted Compose value
for a password containing dollar signs. Keep optional Web Push settings
empty until the VAPID deployment is ready. For a migration, read the section
below **before** starting an empty site.

Start the complete stack with one command. For later beta updates, use the
[monitoring and rollback guide](operations.md). The first-start script
refuses to rebuild an image pinned by the rollout helper.

```sh
sh ops/single/start.sh
```

The script generates persistent database credentials, application and TOTP
keys and a separate TURN secret at first start. Keep a protected recovery
copy of the whole configuration directory. Only the single coturn configuration
file inside the private key directory needs to be readable by the relay's
container user. Anyone controlling the Docker daemon can read container
environment variables. Avoid publishing rendered Compose configuration or
unfiltered logs. Use `sh ops/single/compose.sh ps` to inspect service state.

Open `https://<SITE_NAME>/login`. Verify mail delivery, register a passkey
and check a call between devices on different networks. The relay policy
defaults to `relay`, which uses VPS bandwidth for every call. Set
`VPS_ICE_POLICY=all` for direct connections with user-selectable relay privacy.
TURN uses WebRTC's encrypted media transport over TCP/UDP without a separate
TURN-over-TLS listener. Some restricted networks may require TURN-over-TLS.
Group video uses mesh with a six-person limit. Recheck CPU, bandwidth, disk
space and the port pool before increasing traffic. The Docker profile supplies
no public test SMTP inbox or default operational dashboards.

Replace both TLS files on renewal, then run
`sh ops/single/compose.sh exec -T web nginx -t` and
`sh ops/single/compose.sh exec -T web nginx -s reload`. A controlled shutdown
is `sh ops/single/compose.sh stop`. Preserve the database volume.

## Local media and migration

`APHRODITE_STORAGE=gridfs` disables the S3 client. New assets have authenticated
same-origin paths under `/web/assets/`. The server validates current visibility
for avatars, published posts and reposts, icons, stickers, direct attachments
and secret media. Direct file access follows the live message or an authorized
forward. Pasting an asset URL creates no grant. Ordinary files without any
remaining references are reclaimed by bounded background sweeps starting
after 24 hours. Ranged reads stream GridFS chunks. Local media resides in
`local_assets`, `private_story` and `room_media`. Documents also use MongoDB.

Secret uploads accept `peerId` and an opaque encrypted file. The local store
records the two accounts used for access control. It cannot infer erasure of
a client-only message. It removes secret media on account erasure of either
participant. A blocked or former contact cannot download the owner's encrypted
file. This does not recall copies already saved on other devices.

For existing installations use an isolated copy and keep the original snapshot
available for rollback. Pause the old writer and its background jobs. Preserve
the original JWT/message key and authenticator key as private files named
`/etc/aphrodite/import-keys/key` and `/etc/aphrodite/import-keys/totp` before
first setup. The helper accepts URL-safe and standard base64 or hexadecimal
secrets of at least 32 characters. Keep the original passkey RP ID and origin.
If message key rotation is in progress, finish it first or supply the previous
key securely during migration.

1. Run `sh ops/single/setup.sh`, then `sh ops/single/compose.sh up -d --wait mongo`.
   Restore the application database including all GridFS collections into
   this fresh private instance. Keep the original bucket intact. Place an
   export of its object keys under an isolated directory readable by UID
   10001, with the original relative paths and no unrelated files.
2. Run the offline importer against that copy. It starts no HTTP listener.
   Replace the example origin with the previous complete media prefix.

```sh
sh ops/single/compose.sh build app
sh ops/single/compose.sh run --rm --no-deps \
  -v /srv/isolated-media-export:/import:ro \
  -e OFFLINE_IMPORT=yes -e LEGACY_MEDIA_BASE=https://media.example.org/ \
  app --import-local-media
```

3. Check the reference count and representative avatars, feed items, stickers,
   icons, direct attachments and forwards. The importer accepts the original
   uploader's object-key format and validated media types. It never follows
   network URLs. It updates references conditionally and can resume after
   interruption. Resolve missing objects and verify remaining old URLs before
   decommissioning the old bucket. The tool leaves unmatched URLs and source
   objects untouched. Existing user-encrypted secret histories may contain
   old absolute URLs that the server cannot rewrite. Preserve authorized access
   to those encrypted objects until users have moved their files. Allow legacy
   public stories to expire first. Invalidate old public objects and cached
   copies separately after validation.
4. Start the new service and verify it in isolation before switching traffic.

## Encrypted off-host recovery

Copy `ops/single/backup.env.example` to `/etc/aphrodite/backup.env` with mode
0600. Set a dedicated remote restic repository and its credentials. Store a
strong restic password in `/etc/aphrodite/backup-password` with mode 0600 and
an independent copy off-host. Initialize only a **new** repository.

```sh
sh ops/single/backup.sh init
sh ops/single/backup.sh save
sh ops/single/backup.sh check
```

The optional backup container is transient. A save stops the JVM during the
dump and encrypted upload, then starts it again on exit. This causes downtime.
Allow enough encrypted local scratch space for a full database dump. Install
the [one-minute monitor](operations.md#health-and-error-monitoring) to check
the status-only Nginx error count, service health, free resources and the
last successful save and full repository check. For a daily schedule
with a checkout at `/opt/aphrodite`, an example operator crontab entry is
`15 2 * * * /bin/sh /opt/aphrodite/ops/single/backup.sh save`.

Follow [isolated recovery](../backup/README.md#recover-to-a-new-environment)
using `RESTORE_BUCKET=@gridfs` and a new database. No rclone target is required.
The dump includes all media and the application and authenticator keys. Keep
SMTP, push, TLS and host settings separately recoverable. Validate the restore
and reconcile subsequent account deletions and revocations before cutover.
The recovery drill uses disposable targets and never replaces an existing site.

## Checks

Run `sh ops/single/check.sh prepare` for certificate, keyring and simulated
monitoring and rollback checks.
The full `sh ops/single/check.sh` uses test TLS, a unique Compose project and
loopback-only listeners to verify startup, the login page, HTTPS headers,
MongoDB authentication, the TURN listener, packaged offline import and
an encrypted backup and restore. The check requires a local Docker socket.
It tests HTTPS login over TLS 1.2 with ECDHE and AES-GCM, then TLS 1.3,
and verifies the rendered cipher policy and disabled session tickets.
These transport settings leave [message encryption](../chat-encryption.md)
and its static device keys unchanged.

The rehearsal seeds a synthetic Garden roster and two GridFS chunks with
the app stopped. It saves and checks a temporary local restic repository,
restores into another database on the same throwaway MongoDB server under
a different restricted user, compares both app keys, checks the roster,
attendance, index and ordered bytes against both databases, then boots a
single JVM on the recovered database and fetches the login page over HTTPS.
`VPS_RECOVERY_OK` times this whole sequence, including backup. A small
fixture on local storage cannot predict real off-host restoration time.
The Java integration test
`LocalAssetsIntegrationTest` verifies live file access, range-ready resources,
cleanup and offline object import. `bash ops/backup/drill.sh` exercises both
storage layouts. CI cannot prove public DNS, mobile calling or provider
delivery on an operator's actual VPS.

## Open Garden staging baseline

Run `sh ops/single/garden-check.sh` from the repository root on an isolated
Linux **staging** host. It accepts no address or credentials. Prepare the
current application image tagged `aphrodite-garden-check:local` from this
checkout, the images `mongo:7.0.16` and `axllent/mailpit:v1.27.4`, Node 22,
Playwright 1.56.1 under `ops/node_modules` and its matching Chromium headless
shell ahead of time. For a prebuilt project image, use
`docker image tag <image-for-this-commit> aphrodite-garden-check:local`.
The check uses the local Linux Docker socket and refuses to build or pull
images. Leave loopback ports 8080, 8081 and 8025 free.

The script starts a fresh development Compose project with one application
JVM, MongoDB/GridFS and a temporary Mailpit test inbox. Two loopback listeners
reach the same JVM so [the existing browser journey](../browser-garden.mjs)
can use three isolated browser profiles. The exercise uses synthetic signups
and disposable data. It requires no application secrets, public traffic,
Redis, external mail delivery or extra production services. The project
and its volumes are removed on exit.

Record `GARDEN_SINGLE_OK` and the elapsed milliseconds in the
[release worksheet](GARDEN-RELEASE.md). This single wall-clock sample
includes browser startup and registration. It does not measure concurrent
capacity, production TLS, TURN, backup availability or user retention.
The next step runs a fixed mix of 720 operations from 12 synthetic accounts
on this same JVM. Save the STACK_LOAD and STACK_OP lines with the host
specification. The script compares both ends of all 120 acknowledged
messages. The reported throughput includes browser encryption and UI route
latency on loopback. It is a regression baseline, never a user limit.
The same users then share one six-person activity. Eleven
concurrent guests compete for five free seats including two reserved for
solo guests. Record the `GARDEN_BOOKINGS` line. The runner verifies the
five winners, six expected conflicts, exact roster and seat counts after
the five guests leave. This exercise runs only on the disposable local stack.
Use the [release worksheet](GARDEN-RELEASE.md) to collect both rehearsals
together, check phone results and record review decisions before rollout.
