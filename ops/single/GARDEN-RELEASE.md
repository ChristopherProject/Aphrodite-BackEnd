# Open Garden release worksheet

Copy this sheet to private release records. All checks start pending.
Never paste logs, endpoint names, participant names, messages, credentials,
device IDs, recovery files or codes into it. Use a short issue reference for
a failed check. Record the same revision across all rows.

| Build and scope | Value |
|---|---|
| Commit and packaged build | Pending |
| Staging host class, CPU count and RAM | Pending |
| Android and iOS major versions | Pending |
| Review date and release decision | Pending |

| Evidence | Status | Measurement or issue |
|---|---|---|
| Disposable production-profile rehearsal via `sh ops/single/check.sh` | Pending | VPS_OK and VPS_RECOVERY_OK elapsed_ms |
| Single JVM with `sh ops/single/garden-check.sh` | Pending | GARDEN_SINGLE_OK, journey_ms, STACK_LOAD (one replica) and GARDEN_BOOKINGS (5 accepted, 6 conflicts, 5 released) |
| Three [physical phone checks](../devices/README.md), Android and iOS, including native push, background calls and repeat booking | Pending | Offline checker gap count |
| Consent off and on for chat and group, confirmed by staging moderator | Pending | Only selected excerpts visible |
| History restored on a new profile, original session revoked, new messages received | Pending | Text and photo checks |
| Independent protocol review and operational capacity review | Pending | Review references |
| Test profiles, recovery files, reports and temporary test route removed | Pending | Cleanup confirmed |

For each row, replace Pending with Pass, Fail or Not run after checking the
evidence. The right-hand column initially names what to collect. A successful
synthetic journey cannot clear a real-device or independent review item.

## Collect staging evidence

Choose latency and rehearsal budgets in milliseconds with the operator before
running the checks. Copy [reviews.example.json](reviews.example.json) into a
private directory **outside** the checkout as `reviews.json`. Use the full 40-character commit
in this file and on all three phones. Record the signed app build numbers and
their corresponding commit privately. Leave pending fields blank or null.

Use an isolated staging VPS in the intended resource class. Follow the
[Garden baseline prerequisites](README.md#open-garden-staging-baseline).
Keep ports 13478 and 18443 free too. Use a clean checkout and build the
test image using the local Linux daemon. Set `RECORDS` to an existing
private directory. Run from the repository root.

```sh
umask 077
: "${RECORDS:?set a private directory outside the checkout}"
docker --host unix:///var/run/docker.sock build -t aphrodite-garden-check:local \
  --label "org.opencontainers.image.revision=$(git rev-parse HEAD)" .
bash ops/single/rehearse.sh > "$RECORDS/staging.txt"
```

The wrapper filters both disposable runs to seven lines of aggregate results.
It checks the source revision and image label at both ends. Retain the output
only on success. Run independently from any live service. The production
profile checks restoration. The fixed workload uses the development profile
on the same machine. Record the actual host type, free disk space, CPU, peak
memory and TURN bandwidth in the private capacity review. A passing result
does not predict the number of real users the VPS can support.

## Review and sign off

1. Have an independent reviewer assess this revision and document the scope,
   decision, unresolved items and follow-up owner. Include the custom protocol
   interfaces, trust in the device directory, group membership, history
   transfer and the limitations in [chat encryption](../chat-encryption.md).
   Static device keys do not provide forward secrecy for stored messages.
   Mark `staticKeyLimitsAccepted` only after a deliberate acceptance of this
   limitation for the intended pilot. A requirement for forward secrecy
   leaves this field false and keeps the release pending.
2. Run [phone checks](../devices/README.md) with a separate staging moderator.
   Have A and B report two distinct synthetic encrypted texts from the other
   tester in each of a direct chat and a non-channel group. Leave the optional
   description empty. Send the first with consent off. In the second, select
   the excerpt and verify its preview. Check that the admin queue has no
   excerpt. Inspect individual cases and confirm only the opted-in texts
   appear, marked as reporter statements. Neither files nor disappearing
   messages should offer attachment of text. Close the cases, refresh the
   queue and verify the excerpts are gone. Stop the rollout and record a
   private issue if any result differs. Never copy text into the worksheet.
3. Enter the private decision references for independent review, moderator
   verification and capacity review only after each approves this build.
   Use issue-style references such as `OPS-123`. Keep the actual decisions
   in the private records. Confirm cleanup after removing temporary routes,
   test accounts, recovery material and local staging data. Keep only the
   minimum needed to validate the release, then remove the phone exports.

```sh
node ops/single/release.mjs "$RECORDS/staging.txt" "$RECORDS/reviews.json" \
  "$RECORDS/aphrodite-A.json" "$RECORDS/aphrodite-B.json" "$RECORDS/aphrodite-C.json"
```

Exit 0 means the supplied evidence is complete and within both declared
budgets. Exit 1 lists missing checks or failed budgets. Exit 2 indicates
invalid inputs. This offline tool checks consistency. It cannot authenticate
reviewers, attest hardware, validate signatures or approve a launch. It has
no deployment action. Keep the final decision with the release owner.

## Public registration

The command above checks pilot evidence. For public access also run the
[public release check](../public-beta.md#decide-whether-to-open) with the
approved notice snapshot, staffed moderation, off-host recovery, rollback,
alert delivery, signed builds, observed first use, and actual week-one supply.
Keep registration paused if the evidence is incomplete.

## Pilot follow-up

Use only consenting adults in the pilot. Schedule hosts and a moderator, then
offer each invited participant an activity in the first week. Check the
optional day 7 and day 30 questions on their actual dates. Record only the
aggregate counts for enrolled people, both responses and mutually confirmed
contacts. Keep non-respondents in the denominator. The experimental target
is 20 in 100. Do not copy matching pairs or infer relationships from chats.
