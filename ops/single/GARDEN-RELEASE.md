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
| Disposable production-profile rehearsal via `sh ops/single/check.sh` | Pending | VPS_OK |
| Single JVM with `sh ops/single/garden-check.sh` | Pending | GARDEN_SINGLE_OK, journey_ms, STACK_LOAD (one replica) and GARDEN_BOOKINGS (5 accepted, 6 conflicts, 5 released) |
| Three [physical phone checks](../devices/README.md), Android and iOS, including independent repeat booking | Pending | Offline checker gap count |
| Consent off and on for chat and group, confirmed by staging moderator | Pending | Only selected excerpts visible |
| History restored on a new profile, original session revoked, new messages received | Pending | Text and photo checks |
| Independent protocol review and operational capacity review | Pending | Review references |
| Test profiles, recovery files, reports and temporary test route removed | Pending | Cleanup confirmed |

For each row, replace Pending with Pass, Fail or Not run after checking the
evidence. The right-hand column initially names what to collect. A successful
synthetic journey cannot clear a real-device or independent review item.

Use only consenting adults in the pilot. Schedule hosts and a moderator, then
offer each invited participant an activity in the first week. Check the
optional day 7 and day 30 questions on their actual dates. Record only the
aggregate counts for enrolled people, both responses and mutually confirmed
contacts. Keep non-respondents in the denominator. The experimental target
is 20 in 100. Do not copy matching pairs or infer relationships from chats.
