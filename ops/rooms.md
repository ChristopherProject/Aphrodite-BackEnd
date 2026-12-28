# Group and channel collaboration

## Using a room

Open **Participants** to manage membership. The owner can select **Permissions**
next to a participant, assign any combination of the four privileges below, and
repeat for other members. Clearing all grants returns someone to ordinary
membership. Existing posting rights are independent of administrative grants.

| Permission | Actions |
| --- | --- |
| Invite | Add participants by exact username, create or revoke the shared link and QR |
| Members | Remove ordinary participants |
| Writers | Change posting rights for ordinary participants |
| Pin | Pin, replace or unpin the message displayed above the timeline |

Delegated administrators cannot change another administrator or the owner.
Owners keep all grants. A transfer remains an explicit choice under **Transfer
ownership and leave**. Removing someone also revokes the active invitation.

To invite people, create a link under **Participants** and copy it or show
the QR. One link is active per conversation and expires after 24 hours.
Creating a new one immediately replaces the old link. Anyone with the link
and a signed-in account can preview the name and opt in, subject to block
checks. Joining a channel grants read access. Existing members retain their
posting rights. Revocation prevents new joins. It does not remove people
who have already joined.

Use the action menu on a message for reactions, quoted replies, editing
your text or pinning. A quote retains an excerpt of up to 180 characters
from the original message. Click a quote or the pinned banner to jump
to the source. Pick a participant via **@** or type their exact username.
Mention notifications apply to up to 20 unique handles per post and edits
notify only newly mentioned participants.

The toolbar accepts JPEG, PNG, MP4 video, MPEG/MP4/WebM/Ogg audio up
to 49 MiB, or PDF, ZIP, CSV and TXT up to 8 MiB. Tap the microphone to
start a voice note, then stop and send or cancel. Switching rooms or
reaching the five-minute recording limit discards the recording. The
browser must support MediaRecorder and allow microphone access.

Create a poll with a question and 2–8 distinct options, one per line.
Each member has a single changeable vote, including read-only channel
subscribers. The timeline shows the totals and your selection. Tap your
choice again to withdraw it. The server stores votes by user ID to enforce
one selection per member.

## Storage and rollout

- [New group content is encrypted on the client](chat-encryption.md). The
  sender is warned when a member has no registered active device. That member
  cannot read messages sent during the gap. A new
  member can see previous encrypted records but cannot open their content.
  Channels keep the existing server-readable format.
- Deploy matching application and frontend versions on every replica. No
  manual schema migration is required. Existing owners retain management
  rights and existing rooms start without delegated grants.
- Include MongoDB collections `room_media.files` and `room_media.chunks`
  in backups and capacity calculations. The application stores binary content
  in GridFS, verifies current membership on every fetch, and streams bytes
  with HTTP range support. Account erasure removes the author's attachments,
  votes and grants. Copies that recipients downloaded remain on their devices.
- The room document holds `grants`, `pinned_message` and an invitation digest,
  issuer and deadline. Deployment must preserve the browser's HTTP Origin.
  QR images are generated on the application server without external requests.
  The token travels in the URL fragment and is submitted in a POST body.
- Group events use the existing SSE and Redis room relay. The application
  emits a separate RoomMention event for the notification center. The
  offline history setting stores local text previews and file names only.

## Browser API

All paths below are relative to `/web/groups/{room}`. Use signed-in browser
requests, with form fields unless the table specifies JSON or multipart.
Use POST for mutations except the explicit DELETE action.

| Path | Parameters or behavior |
| --- | --- |
| `/permissions/{user}` | JSON array of grant names from `invite`, `members`, `writers`, `pin` |
| `/invite` | POST creates a link and PNG data URL. DELETE revokes the link |
| `/invite/open` | `token` and `join=false` for preview or `join=true` to accept |
| `/send` | `message` (encrypted envelope in groups) and optional `replyTo` |
| `/messages/{id}/edit` | `message` (fresh envelope in groups) |
| `/messages/{id}/pin` | `enabled` |
| `/messages/{id}/react` | `emoji`, empty to withdraw |
| `/polls` | JSON with `question` and `options`. Groups put both texts and choices in the `question` envelope and send index strings in `options`. |
| `/messages/{id}/vote` | `choice` is a zero-based index or -1 to withdraw |
| `/attachment` | Multipart `file`. Groups send encrypted bytes as file.bin with an encrypted `message` field. |
| `/attachment/{id}` | GET returns encrypted group bytes for local decryption. Channels support inline media and document downloads. |

## Verification

Run the MongoDB-backed `RoomActionsIntegrationTest` with
`APHRODITE_INTEGRATION=true` on a disposable MongoDB instance, and
`node ops/browser-rooms.mjs` against the isolated two-replica test setup.
The browser test uses two independent accounts, a synthetic microphone
and a mobile viewport.
