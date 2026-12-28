# Aphrodite snapshots and isolated recovery

The backup covers a complete application MongoDB database, the current object
bytes and paths in a dedicated S3 or Cloudflare R2 bucket, and a small set of
configuration key files. For the [single VPS](../single/README.md) set the media
bucket to `@gridfs` on both backup and restore. This skips rclone and uses the
MongoDB archive for all file bytes. [Restic](https://restic.readthedocs.io/) encrypts the
bundle as a single snapshot. Redis presence and signaling are transient.

## Rehearse on disposable data

On a Linux host with Docker Compose v2, run from the project root.

```sh
bash ops/backup/drill.sh
```

The drill builds a tools image and starts two independent MongoDB servers and
S3Mock on an internal network under a unique project name. It publishes no ports,
mounts no host data and reads no application credentials. Initial image pulls
require registry access. A temporary repository holds synthetic test data.

The exercise checks a database message, indexes, the ordered bytes of multi-chunk
`private_story`, `local_assets` and `room_media` GridFS objects, an S3 photo, and generated key
files. It checks the original data remains intact and tests refusal to reuse a
bucket, database and key directory. The second pass runs without any remote
media configuration. Look for `RESTORE_DRILL_OK` and `GRIDFS_RESTORE_OK`. The wrapper
removes its own disposable project and volumes on exit.

## Configure an actual backup host

1. Install Bash, GNU coreutils, diffutils, findutils, MongoDB Database Tools
   (`mongodump` and `mongorestore`), mongosh, rclone and restic. The drill
   uses MongoDB 7.0.16, restic 0.17.3 and rclone 1.68.2. Use compatible versions
   for the source and recovery MongoDB servers.
2. Install this directory under `/opt/aphrodite/ops/backup` and create an
   unprivileged `aphrodite-backup` system account and group. Give that user a
   private, encrypted work volume at `/var/lib/aphrodite-backup` with room
   for one full database dump and a full media copy. Temporary plaintext
   files are removed at script exit. Check this volume after an abrupt stop.
3. Copy `backup.env.example` to `/etc/aphrodite/backup.env`. Keep all config
   files private to the service account. `MONGO_CONFIG` is a JSON file
   containing only the `uri` field, for example
   `{"uri":"mongodb://mongo:27017/"}`. Use a database-less connection URI
   with the correct authentication source and TLS settings. Grant read, list
   collections and list indexes on the application database. The URI is
   read by the database tools and mongosh from that file.
4. Configure an [rclone S3 remote](https://rclone.org/s3/) named `media`
   with read/list access to the dedicated media bucket. For R2 use the
   Cloudflare provider and the deployment's endpoint. Store the configuration
   at `RCLONE_CONFIG`. No source deletion permissions are required.
5. Provision `KEY_DIRECTORY/key` and `KEY_DIRECTORY/totp` from the protected
   application configuration. These contain the JWT/message key and authenticator
   encryption key respectively. These filenames match the local configuration
   volume. Optional files are `previous`, `vapid-public` and `vapid-private`.
   Other provider credentials, deployment settings and trust stores must be
   recoverable independently. Keep the restic password outside this directory.
6. Use a dedicated off-host repository with a separately retained recovery
   password, restricted access and independent retention protection. The local
   path in the example is for rehearsal. Initialize a **new** repository once
   with `restic init` under the backup account after loading the environment.
   Use `restic snapshots --tag aphrodite-v1` to inspect existing snapshots.
   No automatic deletion or pruning is configured.

## Consistency and schedule

Choose a consistent source before scheduling. Pause application writes and
background workers during the dump and media copy, or provide synchronized
read-only snapshots of MongoDB and the media bucket to the backup process.
The script does not stop the live application. A standalone database dump and
a separate object listing cannot guarantee a common point in time under writes.
Pre/post inventory detects changed index names and non-TTL collection counts,
but cannot detect every in-place edit. TTL collections can expire naturally.
Use an operator-managed continuous backup for tighter recovery objectives.

With the environment loaded and write consistency arranged, first run
`bash vault.sh save`. The script checks downloaded objects byte for byte,
creates a manifest, writes one snapshot and checks repository metadata. Budget
for the extra bucket reads and transfer costs. Install the two systemd units
under `/etc/systemd/system`, then run as the host administrator.

```sh
systemctl daemon-reload
systemctl enable --now aphrodite-backup.timer
systemctl list-timers aphrodite-backup.timer
```

The default schedule is 02:15 UTC daily with catch-up after downtime. Ensure
catch-up jobs have the same consistency guarantees. Monitor service exits and
the age of the last successful snapshot. Run `bash vault.sh check` periodically
for a full data read. Separate the restore and retention administrator from the
routine backup account. Plan retention for deleted accounts and expired content.

## Recover to a new environment

Use a separate, isolated recovery host and a trusted repository. Set the restore
variables in the example. Provide a database-less URI for the recovery server,
a new database named `aphrodite_restore_<name>`, an existing empty bucket named
`aphrodite-restore-<name>` on a writable rclone S3 remote named `target`, and an
absolute path for a **new** key directory. Grant writes only on those targets.
Keep the restored bucket private. Give the recovery process exclusive use.

```sh
bash vault.sh check
restic snapshots --tag aphrodite-v1
bash vault.sh restore latest
```

You can replace `latest` with a specific snapshot ID. Restic verification and
the checksum manifest run before populating the targets. The script reserves
the database with a marker collection, remaps namespaces, restores indexes and
checks the inventory. It copies objects with `--immutable`, re-reads their bytes
and compares restored keys. The reservation marker is kept. Partial targets
are left isolated for investigation. Repeat with fresh targets after a failure.

This is a logical backup. It does not preserve MongoDB users, cluster topology,
bucket policies, object versions, arbitrary S3 headers or DNS. Validate media
content types and configure the original media hostname or a controlled mapping
for stored absolute URLs. Reconcile deletions since the snapshot and invalidate
old sessions and pending authentication state before opening the restored app.
Keep outgoing mail, push and scheduled workers isolated during verification.
Restore the keys into protected application configuration, test representative
chat, story and authenticator flows, then decide separately on traffic cutover.
The drill never performs cutover.
