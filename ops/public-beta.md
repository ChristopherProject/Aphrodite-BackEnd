# Open Garden public beta on one VPS

Release the web app and API together on the existing JVM. Nginx,
MongoDB/GridFS and TURN remain on that VPS. A local monitor cannot report
a total host outage. Maintain a separate encrypted backup copy and a contact
route that works during downtime. No release script sends invitations or uploads apps.

## Configure admission

**Upgrade impact.** The production profile defaults to paused, including
upgrades with no beta settings. Existing users retain sign-in, support,
export and deletion. Check the effective mode before announcing the beta.
The non-production profile retains the previous development flow when no
mode is set. Never expose the development profile.

Set these in the private `site.env` from the [single VPS guide](single/README.md).
The notice fields below are public. Use the approved wording and no secrets
or private records. Use a single line of plain text for each field with
Compose quoting as needed. Operator text is shared across locales. Include
translations for the served audiences in these values.

| Setting | Operator action |
|---|---|
| `APHRODITE_BETA_MODE` | Use unquoted `paused`, `pilot` or `public`. Start paused. |
| `GARDEN_PILOT_SEATS` | Set 1–300 for pilot or 0 for public. Pausing need not change the cap. |
| `APHRODITE_BETA_OPERATOR` | Supply legal name and contact details, DPO or representative if applicable, and staffed support hours. Up to 500 characters. |
| `APHRODITE_BETA_CONTACT` | Supply a monitored public mailbox for privacy, account deletion, reports and appeals. Check delivery before opening. |
| `APHRODITE_BETA_VERSION` | Set a unique version for each set of published terms and notices, up to 48 letters, digits, dots, underscores or hyphens starting with a letter or digit. Keep each reviewed copy privately. |
| `APHRODITE_BETA_BASIS` | Specify purposes and their legal bases, legitimate interests where applicable, required and optional fields, consequences and any automated decisions. |
| `APHRODITE_BETA_RECIPIENTS` | Describe actual hosting, backup, mail, media relay, SMS and notification providers, locations, transfers and applicable safeguards. |
| `APHRODITE_BETA_RETENTION` | Give durations or criteria for accounts, messages and metadata, media, surveys, moderation, logs, backups and deletion. |

The last three fields accept up to 4,000 characters each. Check the complete
notice on the target build. The included text is a starting point for the
operator's legal review. Review the [Italian privacy authority's guidance](https://www.garanteprivacy.it/diritti/diritto_essere_informati),
[Apple review guidelines](https://developer.apple.com/app-store/review/guidelines/)
and [Google Play data policy](https://support.google.com/googleplay/android-developer/answer/10144311)
for the service and distribution channels actually used. Check the app's
data flows against the disclosures and record approval before inviting users.

With access limited to the launch team, provision original staff through
the standard registration flow on a privately reachable instance. Use the
existing operator role process. Confirm staff sign-in before enabling
invite-only mode. Avoid opening a fresh public endpoint to set up the first admin.
Apply environment changes by recreating the app with its approved image.
A container restart alone does not reread Compose environment variables.
If an image is pinned, use the [pinned update instructions](single/operations.md).
Check `GET /web/beta` after every mode change. Unknown modes, incomplete
notices and conflicting seat limits keep managed registration paused.

## New registration and help

The public page is `/beta`. Short paths `/privacy`, `/terms`, `/rules` and
`/delete-account` open the corresponding sections. Check these while signed
out and in the embedded clients. The mailbox is also shown as plain text
for browsers that cannot open mail links. Keep it staffed during a pause.

In pilot and public mode read `open`, `mode` and `version` from
`GET /web/beta`. Show the terms and rules before asking for the two separate
declarations. Both form and API starts require `beta_version` matching
`version`, `adult=true` and `terms=true`. The API uses JSON booleans. Keep
the existing `invitation` for the pilot. Older registration clients must be
updated before enabling either mode. Confirmation checks the recorded mode
and version again. Account export includes the two declarations, mode,
version and timestamp. No date of birth or identity document is collected
here. The declarations do not establish a person's age. Existing accounts
have no retroactive receipt. Review existing users' eligibility separately
or start with an isolated cohort. This flow does not opt anyone into
marketing, surveys or push.

Custom session headers, message envelopes, signaling and secret chat remain
unchanged. Retain the limitations in [chat encryption](chat-encryption.md)
in the review and public claims. Staff the [support queue](support.md)
and abuse reports separately. Keep the public contact accessible to people
unable to sign in or use the app.

## Decide whether to open

1. Complete the [release worksheet](single/GARDEN-RELEASE.md), including
   the isolated restore and load checks, three phones, the report consent
   exercise, capacity review and independent protocol review on this build.
2. Run an invited pilot. On three fresh profiles, observe a newcomer trying
   to find an event, leave a waitlist, check in, decline a contact, find help,
   submit feedback and locate account deletion. Give the goal without click
   instructions. Record completion, time and blockers. Repeat after fixes.
3. Confirm week-one plans with hosts. In the Garden admin panel review actual
   free seats and solo availability per area. Check coverage at the times and
   topics advertised. Plan the first wave conservatively. Carry a backup
   activity and a staffed reporting route. Avoid demo accounts in discovery.
4. Exercise [monitoring and a compatible rollback](single/operations.md)
   on a disposable deployment. Verify alert delivery and an independent
   restore of the off-host copy. Test the [distribution builds](../mobile/RELEASE.md)
   on provisioned phones. Check both production push providers if advertised.
5. Keep the approved settings on the paused site and save only the public
   `GET /web/beta` JSON response to `notice.json` in the private records.
   Complete the public fields in `reviews.json`. Use decision references
   like `OPS-42` for each completed review, the exact version in
   `noticeVersion`, and integer counts for `week.hosts`, `week.free`,
   `week.solo` and `week.expectedGuests`. Keep private details out of Git.

```sh
node ops/single/release.mjs --public "$RECORDS/notice.json" \
  "$RECORDS/staging.txt" "$RECORDS/reviews.json" \
  "$RECORDS/aphrodite-A.json" "$RECORDS/aphrodite-B.json" "$RECORDS/aphrodite-C.json"
```

The public check adds notice version, staff coverage, external recovery,
alert delivery, rollback, first-use observation, mobile builds and scheduled
supply to the pilot evidence. It expects hosts and solo space and enough
open seats for the planned wave. This offline consistency check cannot
verify signatures, certify compliance, authorize access or enable signups.
Compare the actual notice with its approved copy. The operator makes the
decision. After acceptance, set `public` and zero seats together, recreate
the app, recheck the effective mode, and follow the first cohort closely.
Public mode has no automatic admission cap. Switch back to `paused` if
capacity, moderation or availability falls short. Keep login and support
available. No database rollback is part of a registration pause.
