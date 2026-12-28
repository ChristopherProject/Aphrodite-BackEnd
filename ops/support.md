# Support and moderation during the public beta

## Help and feedback

Signed-in participants select **Settings → Help and feedback** at `/support`.
Choose a technical problem, an idea, an account question or a privacy
question. Submit up to 1,500 characters. Direct people who cannot sign in
to the operator contact published on `/beta`. Never ask for passwords,
one-time codes, chat history or recovery material.

Open **My requests** and select **Refresh** to see a reply. The team can
send one response. Closing a request stops further responses and keeps
any reply visible to its owner. Deleting it removes the whole request
from the live database. For follow-up, open a new request and summarize
only the remaining issue. This channel is asynchronous. It has no
emergency response, email or push delivery.

The form sends only the category and typed text. The server associates it
with the signed-in account. Request and reply text use existing server
encryption at rest and remain readable to administrators handling open
requests. The inbox and queue return summaries. A separate detail action
loads the text. No chat, diagnostic log, media or device data is attached.
Each submission, reply or closure resets the 30-day expiry. Expired records
disappear from reads and exports immediately. MongoDB TTL removes them in
the background. Account export includes the owner's unexpired requests and
replies. Erasure deletes their requests. Backups have their own retention
schedule. The owner can attempt five submissions per hour per running JVM.

## Staff coverage

1. Before opening signups, assign a named moderator, a backup and an
   escalation contact for each published coverage window. Use individual
   accounts with the existing admin role. Confirm those accounts are
   authorized for the other powers this role carries. Keep unrestricted
   account inspection disabled. Announce the staffed hours on the beta
   notice and provide a contact that works without signing in.
2. Open **Admin → Reports** first. Prioritize urgent safety cases and
   time-sensitive events. Review only the reported item and any explicitly
   shared excerpt. Check the original context and the limits of a reporter
   statement. Follow the [Garden moderation procedure](open-garden.md).
   Document the reason for intervention in restricted case records. Assign
   disputed decisions to another reviewer. Avoid copying personal content.
3. Open **Admin → Support requests** at `/admin/support`. The queue lists
   open requests, oldest first. Read the selected request, reproduce
   technical issues with synthetic data, and send one clear response.
   If a reply conflicts with closure or a colleague's reply, refresh.
   Requests leave the staff queue on reply, closure, deletion or expiry.
4. Direct reports of abuse to **Report** on the affected content or profile
   so the moderation tools can act on it. Route privacy requests to the
   designated contact. Avoid soliciting identifying details in the ticket.
   Escalate unresolved incidents to the response lead before shift change.
5. Record only counts, the age of the oldest pending request and unresolved
   issue references at handoff. Pause admissions if coverage lapses or the
   team cannot address urgent cases. Verify both queues and the public
   contact with synthetic requests before resuming.

## Rehearsal

Use one staging member, a second member and a separate moderator. Submit
a synthetic ticket, verify that the second inbox stays empty, answer from
the queue and refresh the owner's inbox. Confirm the reply, close and
delete it, and verify disappearance after reloading. Check the abuse
workflow and episode-specific consent separately in the
[release worksheet](single/GARDEN-RELEASE.md). The Java integration tests
cover admin replies, access boundaries, expiry, export and account
erasure. The Chromium journey covers submission, ownership and withdrawal.
