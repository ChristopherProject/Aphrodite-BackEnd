# Open Garden pilot

Use the [single VPS deployment](single/README.md) with its existing keyring.
The web app, membership rules, reminders, follow-up and admin controls run
in the existing JVM. Event data and files use MongoDB and GridFS. No extra
scheduler, matching service or push provider is needed. Deploy the application
and assets together. Reload open clients and configure [mobile builds](../mobile/README.md)
with this same HTTPS host. Start with a verified off-host backup.

## Run the pilot

1. Set up an admin account, hosts and moderators before restricting new
   registrations. Reserve enough spaces for people coming alone in week one.
   Check the [release worksheet](single/GARDEN-RELEASE.md) on staging.
   The invitation panel shows upcoming dates with free seats in the next seven
   days, distinct hosts, available seats, the subset held for solo guests and
   pending invitations. It warns if outstanding invitations already cover the
   supply. These totals do not guarantee that each time, location or activity
   works for each participant. Confirm availability with the hosting groups.
2. To admit only invited participants, set `GARDEN_PILOT_SEATS=100` in the
   private `site.env` and restart using the single-host guide. Values 1–300
   restrict both web and API registration. Zero keeps public registration.
   Existing accounts retain access. The flag limits new registrations,
   so use a dedicated pilot database from the beginning for a closed cohort.
3. In **Open Garden → Pilot results**, issue a code and deliver it privately
   to one consenting adult. Confirm eligibility yourself. The site does not
   verify age, identity or residence. Codes are transferable, displayed
   once, expire in seven days and can be revoked while unused. Do not send
   them in links. An invite does not replace the ordinary OTP. The optional
   registration field is `invitation`. A successful OTP consumes a slot
   atomically before account creation. The slot retains only a used marker.
   An interrupted creation may consume a place. Check aggregate counts
   before adding places. Increase the limit only when hosts can cover them.
   Never lower it mid-pilot. Keep the same mode until follow-up closes.
4. Sign up, select interests and explore. Personal interests are private.
   A profile may optionally show friendship or collaboration intent. A host
   gives the activity a task, a start time and a microphone preference.
   Signed-in visitors see event descriptions, organizer, timing and available
   seats. Filter by topic, today and online, Milan or Bergamo. Explore starts
   with six suggestions at a time. An ongoing meeting can cross midnight.
   Keep addresses, contact details and personal information out of public
   fields. Agree on any meeting point in the group. No GPS permission is
   requested. A roster is available to members.
5. Book one date, review the in-app reminder and export the calendar entry
   if desired. Each weekly date has its own seat count and encrypted group.
   Calendar downloads are snapshots. Check the app for cancellations.
   Check-in starts 15 minutes before the event and closes at the end.
   A check-in records a choice to enter, not minutes played or spoken.
   The title and initial task remain accessible to people who join later.
   Previous encrypted messages are private to the original recipients.
   Microphone-required meetings are capped at six to fit the call. Larger
   groups can use text. The host can hold some seats for people coming
   alone. The reserved quota is included in the total, separately per date.
   Guests self-declare this choice at booking. A cancelled booking releases
   the reserved seat. The API reports the number remaining, without a
   per-person flag in the roster. Others could infer a choice from changes
   in the counts in a small group.
6. Reserve another date independently of any contact request. Two checked-in
   participants can request contact. The other person can decline without
   leaving the group. Existing account privacy and block settings still apply.
   Use Report on events or individual items. See [encrypted history,
   transfers and reporting](chat-encryption.md).
7. An admin can inspect a reported event in the report queue and explicitly
   cancel that date for everyone. This resolves the report and records the
   decision. Participants receive a cancellation notice. Other dates and
   the group's existing chat remain available. Dismissing a case or marking
   it resolved on its own does not cancel anything.

## Follow-up and interpretation

In invitation mode new verified registrations enter the pilot. Existing
staff do not count. In open mode registration starts the clock, with first
Garden visit for pre-existing accounts. The in-app question is optional
on days 7–13 and 30–36. The first list covers people checked into the same
non-cancelled event in the first week. The second asks about voluntary
contact with those selected, including contact elsewhere. A participant
can submit an empty list. People who skipped day 7 stay in the denominator
and skip the follow-up. Existing staff outside the invited cohort do not
appear as choices. No chat, audio or call history is used.

Only reciprocal selections by the same two people at both rounds count.
Each person contributes at most one to the numerator. The admin view shows
enrolled, at least 30 days elapsed, both responses and mutually confirmed
people. Divide the last by all enrolled, including nonrespondents. Report
the response count alongside the result. Wait for the last window to close
before comparing with the experimental goal of 20 in 100. Account deletion
removes that participant's record. Used invitations remain counted.

The service needs temporary selections for matching. No participant list
is sent to an admin. The day-30 answer replaces the first list with the
people selected again. Resolved comparisons remove both nominations.
Unresolved choices wait for the other participant's own response window
to close. An hourly job clears expired choices and retries interrupted
comparisons. Per-person answered and matched flags remain for counting.
Account erasure removes pending references.
These records and event metadata live outside message encryption.

## Signed-in web routes

| Route | Purpose |
|---|---|
| GET /web/garden | Personal calendar, interests, discovery, optional question |
| GET /web/garden/profile/{id} | Public intent and own interests |
| POST /web/garden/profile | Save interests and optional intent |
| POST /web/garden/events | Create 1–8 weekly dates, 2–12 seats including host, 15–240 minutes. Send start in epoch milliseconds and the host time zone. Optional `area` is `online` (default), `milano` or `bergamo`. Optional `soloSeats` is 0 through capacity minus 1. |
| POST /web/garden/events/{id}/join or /leave | Reserve or release a seat. Send `{"solo":true}` on join to take a reserved seat. No body selects an ordinary seat. Check `remaining`, `soloRemaining` and `onlySolo` before offering the action. |
| POST /web/garden/events/{id}/attend or /cancel | Check in or cancel as host |
| POST /web/garden/events/{id}/reminder | Set enabled for this date |
| POST /web/garden/events/{id}/contact | Send or accept a request for a peer |
| POST /web/garden/survey | Answer with day and a list of people |
| GET /web/admin/garden | Aggregate pilot counts, admin only |
| GET or POST /web/admin/garden/invitations | List slots or issue a code, admin only |
| POST /web/admin/garden/invitations/{ref}/revoke | Withdraw one unused code, admin only |

Web links `/garden?view=create`, `/garden?view=preferences` and
`/garden?view=survey` open the corresponding dialog when available.

Booking compares the full roster and solo allocations in the same group document.
Ordinary group invites cannot allocate seats. A conflict requires a fresh
view of availability. Discovery reads at most 250 other current or future
events and 500 personal dates, including up to 30 days of past events.
The list is sized for this pilot. Check capacity on the intended hardware
and review the [protocol limits](chat-encryption.md) before general release.
