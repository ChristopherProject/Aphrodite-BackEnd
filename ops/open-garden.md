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
   The pilot results panel shows upcoming dates with free seats in the next
   seven days, distinct hosts, available seats and the subset held for solo
   guests. The overview and separate counts for Online, Milano and Bergamo
   remain available in public mode. A host in two areas counts once overall.
   An area button prepares a new date for that area for review before posting.
   Zero supply and outstanding invitations that cover the remaining supply
   trigger warnings. Reopen the panel to refresh counts. Confirm availability
   with hosts and arrange moderator coverage before recruiting participants.
2. Complete the [operator notice](public-beta.md). To admit only invited
   participants set `APHRODITE_BETA_MODE=pilot` and `GARDEN_PILOT_SEATS=100`
   in the private `site.env` and recreate the app. Values 1–300 restrict
   both web and API registration. Public mode requires zero and the
   explicit setting `APHRODITE_BETA_MODE=public`.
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

## After the first meeting

The web root and normal web sign-in open Garden during an active managed pilot
or public beta. An explicit room invitation keeps priority. Direct links to
chat, groups and calls still work. The PWA keeps its existing app ID and starts
at the web root. First registration follows the existing invite/interest rule.

* **Highlights** draws at most three distinct bookable dates from the filtered
  list. It looks for a live date or one starting within an hour, a final seat,
  a proposal from a shared meeting or a host you met. Disabling suggestions
  removes both personal picks. A **Quick plan** prepares an editable draft.
* **Meet again** works even for a single date. After check-in, reopen the
  date from Calendar or People and review the draft. It defaults to the next
  future occurrence of that weekday and time. Publishing creates one **open**
  event with its own room and independent seats. The link to the original
  date only appears for participants who still share that check-in with the
  new host. Leaving, cancellation, visibility changes and the 30-day cutoff
  remove that link. No automatic membership, messages or contact requests.
* **People** shows actions directly on each row. Send, accept or decline
  explicitly. A direct chat link appears for mutual contacts. Reopen the
  meeting for the full roster, blocking, reporting and new dates.
* **Availability** is separate from the one-shot private seat alert. A
  positive choice lasts until local midnight in the selected device zone.
  Mutual contacts permitted to see online presence can see your username
  and open a chat. Withdraw at any time. The server checks the expiry on
  every read and a TTL index cleans up. An open page refreshes each minute.
* **Profile** offers three optional 120-character answers, visible to
  mutual contacts by default. A wider audience is opt-in. The profile's
  discovery rules and bilateral blocking still apply. Clear all answers
  to delete the card. Saved topic preferences remain private.

## Interest groups and small projects

Open **Clubs** or `/garden?view=clubs`. The directory includes your groups
and up to 150 recently created open previews, filtered by name and topic.
Preview fields include the organizer, name, topic, description and size.
Joining a group is explicit. Each group has up to 24 members. Its ordinary
encrypted chat persists between dates. The existing call limit is unchanged.
Owners can pause admission, reopen, moderate and transfer ownership in the
room. Members can leave. Removing a member prevents them from joining again.

Owners can start one shared project, add up to 12 tasks, reopen a completed
task or explicitly delete the board. Writers claim, release and finish
their own tasks. Concurrent claims use a conditional update in the group
document. Departure releases unfinished work. Refresh the list for changes
made by another member. Anyone in the group, including later members, can
read the board. Task states distinguish personal and occupied work without
publishing assignee names. Project text, profile cards, availability and
event links are server-readable metadata. Keep private details in chat.
Update the published operator notice and retention record before enabling
these features. Account export includes the card, active availability and
boards with the requester's assignments. Erasure clears personal links.

Deploy server, JSP and static assets together. Existing rooms without the
optional fields need no migration. The existing JVM creates Mongo indexes
on startup. No additional service, protocol key or background worker is needed.
Before reverting to a build without club membership checks, pause access
and review any clubs created since the upgrade.

## First visit

The optional **How to join** guide is always reachable from the Garden banner
or `/garden?view=guide`. It explains booking visibility, check-in, contact by
mutual choice and reporting. Browsing the guide needs no tracking flag.
The brief welcome is based on the visible booking and watch data. A person
can explore without setting interests or enabling alerts.

An empty result offers one-filter changes with counts from the viewer's own
event list, including full dates with waitlists. A new search never changes
an active Tonight alert. Its shortcut focuses the controls without subscribing.
An editable draft uses the selected topic, first saved interest or gaming and
the chosen area or Online. Four places include one for a solo guest. Only
**Publish** creates an actual event. No demonstration accounts or dates appear.

### Moderated first-use check

Use an isolated staging build and invite consenting adults unfamiliar with
the app. Give each person space to explore independently before offering help.

1. Begin with no dates. Ask the person to prepare an activity, leave without
   publishing and explain whether anyone was contacted. Confirm the calendar
   stays empty and no alert was activated. Have them find the guide again.
2. Ask a real test host to schedule a meeting with a solo place. Check the
   week summary, switch to a different area or topic on the participant's
   phone, then recover the meeting by clearing just one filter.
3. Before booking, ask who will see their name. Check they can reserve,
   cancel, return from Calendar and find the report action without coaching.
   Repeat with keyboard navigation. Include the signed mobile clients and
   their embedded Web screen.
4. Record only aggregate completion counts, voluntary feedback and steps
   where help was needed. Resolve any surprise booking, disclosure or alert
   before expanding access. Remove test accounts and dates afterwards.

## Tonight, waitlists and meeting people

* **Tonight** uses the selected topic and area, or any if blank. The first
  eligible live or upcoming date before the viewer's next local midnight
  generates one private alert. The server computes that deadline from the
  browser's IANA time zone, including clock changes. No public presence
  flag, automatic direct message, location permission or booking is involved.
  Change filters by turning off the active alert and starting a new one.
  If you enable Tonight again and the same date still matches, the app
  refreshes that notice and marks it unread without adding a duplicate.
* **Waitlist** appears on sold-out dates and when all open seats are held
  for solo guests. Choose whether a solo place counts. Each person gets one
  notice when eligible. Order confers no priority. Recheck availability
  and confirm a normal booking to claim a seat. Cancel a watch from Calendar.
  Multiple eligible watchers may get an alert about the same place.
* **Icebreakers** are local, editable suggestions while the event room is
  open to writers. Cycle three questions for its topic, insert one into an
  empty draft and choose whether to send it through normal group encryption.
* **People** lists checked-in people from your own non-cancelled dates,
  most recent shared meeting first. Both people must have checked in.
  Leaving, blocking and changes in visibility affect the list. Reopening
  a date sends no request. A private conversation still needs mutual consent.
* **Host attendance** counts finished dates with at least one guest on
  the roster in the last 90 days. A confirmed meeting requires both host
  and guest check-in. Cancellations count only in the denominator. The app
  excludes handovers recorded since this release and shows aggregate counts
  once three dates qualify. The count can change after departures. It
  measures recorded check-ins, without verifying presence or personal safety.
* **Suggestions** are computed on the device from attended, completed dates
  in the past 30 days. Within today and later dates, returning series
  take precedence over a past topic, then explicit interests. Live dates
  and active seat alerts take priority. Disable suggestions in preferences.
  Ranking and People never read surveys, chats, call records or GPS.

Watches expire at midnight or the event end. MongoDB TTL handles cleanup.
The JVM checks every 15 seconds, including seats released from outside
Garden. The in-app activity link opens the date. Optional browser push and
[native alerts](native-push.md) use generic text. Delivery timing depends on
the device and provider. Expired and blocked opportunities are filtered
before opening the event. Watch settings are server-side metadata, included
in the owner's account export and removed on deletion.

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
people. It also shows individual window starts and closures at 7/14 and
30/37 days, first replies and missed deadlines. A missed second response
only counts if the person answered the first. All displayed rates divide
by the entire enrolled cohort, including nonrespondents. Report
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
| POST /web/garden/profile | Save interests, optional intent and optional boolean `suggestions` |
| POST /web/garden/tonight | `{"enabled":true,"topic":"gaming","area":"bergamo","solo":true,"zone":"Europe/Rome"}` or `{"enabled":false}` |
| POST /web/garden/events/{id}/waitlist | `{"enabled":true,"solo":false}` or `{"enabled":false}` |
| POST /web/garden/events | Create 1–8 weekly dates, 2–12 seats including host, 15–240 minutes. Send start in epoch milliseconds and the host time zone. Optional `area` is `online` (default), `milano` or `bergamo`. Optional `soloSeats` is 0 through capacity minus 1. |
| POST /web/garden/events/{id}/join or /leave | Reserve or release a seat. Send `{"solo":true}` on join to take a reserved seat. No body selects an ordinary seat. Check `remaining`, `soloRemaining` and `onlySolo` before offering the action. |
| POST /web/garden/events/{id}/attend or /cancel | Check in or cancel as host |
| POST /web/garden/events/{id}/reminder | Set enabled for this date |
| POST /web/garden/events/{id}/contact | Send or accept a request for a peer |
| POST /web/garden/events/{id}/again | Publish a single meeting after a shared check-in using the usual plan with weeks set to 1 |
| GET or POST /web/garden/presence | Read offers or update your own using enabled and zone |
| GET /web/garden/card/{peer}, POST /web/garden/card | Read permitted answers or save making, learning, ask and audience (friends or everyone) |
| GET or POST /web/garden/clubs | List clubs or create one with name, topic and description |
| POST /web/garden/clubs/{id}/join or /admission | Join or change admission as owner with open |
| POST /web/garden/clubs/{id}/projects | Start a project with title and tasks |
| POST /web/garden/clubs/{id}/projects/{project}/tasks or /clear | Append a task with text or clear the board |
| POST /web/garden/clubs/{id}/tasks/{task}/{action} | Claim, release, complete or reopen |
| POST /web/garden/survey | Answer with day and a list of people |
| GET /web/admin/garden | Aggregate pilot counts, admin only |
| GET or POST /web/admin/garden/invitations | List slots or issue a code, admin only |
| POST /web/admin/garden/invitations/{ref}/revoke | Withdraw one unused code, admin only |

`/garden?view=met` opens People. Web links `/garden?view=create`, `/garden?view=preferences` and
`/garden?view=survey` open the corresponding dialog when available.

Booking compares the full roster and solo allocations in the same group document.
Ordinary group invites cannot allocate seats. A conflict requires a fresh
view of availability. Discovery reads at most 250 other current or future
events and 500 personal dates, including up to 30 days of past events.
The list is sized for this pilot. Check capacity on the intended hardware
and review the [protocol limits](chat-encryption.md) before general release.
