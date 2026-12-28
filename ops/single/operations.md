# Monitor and roll back one VPS

Use the local Linux Docker socket, Bash, GNU coreutils, OpenSSL, curl, Git,
awk and flock. The scripts use the existing Compose services. Keep the
checkout, Docker access and the private configuration under operator control.
Use the same checkout path and `VPS_HOME` throughout a release. The examples
assume `/opt/aphrodite` and `/etc/aphrodite`.

## Health and error monitoring

After the first [backup and repository check](README.md#encrypted-off-host-recovery),
run the sample manually. Install the example timer on the host if using systemd.
Adjust the service path or `VPS_HOME` before installation when necessary.

```sh
bash ops/single/monitor.sh
install -m 644 ops/single/aphrodite-monitor.{service,timer} /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now aphrodite-monitor.timer
journalctl -u aphrodite-monitor.service --since '15 minutes ago'
```

A successful sample prints aggregate response and error counts and
`VPS_HEALTHY`. Any failure exits nonzero. A completed sample with problems
lists the affected checks after `VPS_ALERT`. Assign an on-call operator and
test the approved alert channel before opening registration. The timer
writes locally by default. A VPS outage
also stops this monitor. Check public reachability from an independent
device and plan for a host outage.

| Check | Initial alert threshold and response |
|---|---|
| `http` | At least three 5xx responses and more than 2% errors in the last five minutes, or no usable sample. Check service health and recent updates. |
| `mongo`, `app`, `turn`, `web` | Expect one running container per service and healthy app and database. Check `sh ops/single/compose.sh ps`. |
| `registration`, `login` | Check loopback HTTPS with the site's actual host and certificate. Verify the login form and that the registration mode matches the unquoted value in site.env. |
| `turn_listener` | Check local TCP 3478. Verify actual media and public UDP separately with two phones. |
| `certificate` | Renew the installed certificate at least 14 days before expiry and reload Nginx. |
| `database_disk` | Keep at least 1 GiB free and usage below 90% on the MongoDB volume filesystem. Check backup scratch space separately. |
| `memory` | Keep at least 128 MiB and 10% of host RAM available. Check service pressure before expanding the pilot. |
| `backup_save`, `backup_check` | Require successful save within 26 hours and full repository check within eight days. Investigate failures and verify restore separately. |

The Nginx HTTPS access format records only a constant tag and the status
code. Docker adds timestamps and rotates three local files of up to 5 MB
each. The sample counts at most the last 50,000 log lines of the current
web container. The login and policy checks contribute two requests per
minute. Rotation and recreation can shorten the window. No status endpoint
or dashboard is published. Keep application logs private.

Schedule daily saves and weekly full checks through `backup.sh`. A save
pauses the JVM and can trigger an expected alert during maintenance.
The wrapper invalidates the corresponding local freshness marker on
attempt and sets it on success. Updating the repository configuration
also requires a new save and check. Only a separate restore rehearsal
can confirm recoverability.

## Optional email on failure and recovery

The timer service runs `notify-health.sh` after each sample. Mail is off by
default. To enable it, first configure a local sendmail-compatible relay
for the service account. Store relay credentials in the mailer's private
configuration. With the new unit installed and reloaded, create
`/etc/aphrodite/monitor.recipient` with mode 0600. Put one plain, approved
email address on a single line. Use the same private `VPS_HOME` as the
monitor if overriding the default path. No second application host is needed.

The first failed sample, including a timeout, submits a fixed notice to
`sendmail -i -t`. Further failures stay silent until the first passing
sample submits a recovery notice. No request or journal data is forwarded.
The local `monitor.alerted` marker changes only after successful handoff.
If handoff fails, the unit records `VPS_NOTIFICATION_FAILED` and retries
on the next matching sample. Local acceptance cannot prove inbox delivery.
Validate the relay and recipient on staging and check the mail queue.

Remove `monitor.recipient` to stop mail. Clear `monitor.alerted` while
delivery is disabled if changing recipients. Running `monitor.sh` by
itself never sends mail. The isolated test uses a dummy mailer with no
access to the system mail command.

## Compatible app updates

The rollout helper replaces only the app container and its packaged web
assets. Users will see downtime. Schedule a maintenance window, keep
traffic paused outside the stack and close active calls. Apply it only
after installing the beta-aware baseline using the [first-start guide](README.md).
Both images must support the same registration policy, database schema,
keyring, configuration, client protocols and browser asset compatibility.
Test those assumptions and the [release checklist](GARDEN-RELEASE.md) first.
For migrations or policy changes, perform a separately reviewed cutover.
Never roll back to an older build that ignores registration controls.

Build from a clean, trusted checkout. Record the reviewed revision and the
local Docker image ID. Retain the active and previous images and space for
both. Do not prune or retag them during the rollback window.

```sh
set -eu
revision=$(git rev-parse HEAD)
test -z "$(git status --porcelain --untracked-files=normal -- src/main pom.xml Dockerfile ops/single compose.single.yaml)"
image=$(docker --host unix:///var/run/docker.sock build -q \
  --label "org.opencontainers.image.revision=$revision" .)
sh ops/single/backup.sh save
sh ops/single/backup.sh check
bash ops/single/monitor.sh
bash ops/single/rollout.sh deploy "$image" "$revision" --compatible
```

Wait for the existing app to become healthy again after the backup.
`--compatible` records the operator's judgment for this invocation.
The script compares the revision label and checkout, validates the policy
label on both local images, checks the baseline, and requires a fresh
repository check after the last save. Labels cannot verify the provenance
of an image. Keep the checkout and configuration unchanged while switching.

The helper serializes with the backup lock. It writes one private checkpoint,
tags the previous image locally, pins the new image and runs Compose with
pulls, builds and dependency updates disabled. It verifies the active image
ID, readiness, HTTPS login and registration mode. If the switch fails,
it attempts to reinstate the original image, verifies it and exits nonzero
even if recovery succeeds. Verify calls, moderation and booking manually
before reopening traffic. Reload active browser tabs.

For a regression after a successful update, or after an interrupted switch,
run the following with the same checkout and unchanged configuration.

```sh
bash ops/single/rollout.sh rollback --compatible
bash ops/single/monitor.sh
```

Rollback refuses changed configuration, an unrelated running image or a
missing prior image. It leaves MongoDB, GridFS, keys, Nginx and TURN in place.
If recovery fails, maintain the traffic pause, inspect service status and
preserve the checkpoint. Reconcile any incompatible writes before choosing
a recovery plan. Do not overwrite the database with an old snapshot.

`compose.sh` automatically honors the selected image in `app.pin`. Once
pinned, use `sh ops/single/compose.sh up -d --wait --no-build` for normal
restarts. The first-start script refuses to rebuild a pinned image. Each
successful update retains only the immediately previous rollback target.

## Disposable verification

`bash ops/single/test-operations.sh` uses temporary fake system tools and
containers with no network. It simulates backup errors, staleness, status
counting, a failed candidate, a registration discrepancy and a manual
rollback. The full `sh ops/single/check.sh` additionally exercises real
loopback TLS, paused registration, the Nginx 5xx signal when the JVM stops,
and image policy and Compose pin configuration in a disposable project.
Rehearse the live host procedure on isolated test data before rollout.
