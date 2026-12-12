# Download Execution And Recovery

`shared-core` owns attempts, account coordination and platform lifecycle hosts.
`storage` owns the database and artifact stores. Root DI constructs the database
and factories. `transport` executes bounded HTTP operations through the clients
and engines configured by core. See [admission and transport validation](downloads.md#admission-quality-and-artifacts)
for the checks before a download enters the queue or starts a transfer.

<a id="why"></a>
## Queue, quota, and recovery

### Claim or resume work

- Use one device-wide FIFO sequence and active slot. Claim only the current
  account's oldest eligible row. A quota-blocked head blocks that account's later
  rows. Keep the account and attempt together during preflight so removing
  another account cannot release that claim. A failed row releases the slot.
- Pause checkpoints for explicit Resume. Cancel removes the record and partial
  artifact. Retry requeues the failed generation. The next claim advances it.
  Discard unsupported local HLS staging. For a missing completed artifact,
  validate the remaining parts against the checkpoint and discard incompatible
  staging under the deletion guard. Requeue and update byte counts together,
  resetting media and checkpoint bytes when staging is discarded.
- Resume All requeues the current account's `Paused` rows and requests one wake
  if any change. `BlockedByQuota` and `Failed` stay in place. Shared and Android TV
  Downloads-screen resume requests one queue wake without targeting a row.
  Lifecycle wake failures go to safe diagnostics only. Native tvOS exposes an
  explicit queue wake, reports scheduling rejection without changing rows and
  keeps screen entry and Refresh passive. Passive app start never wakes the queue.

### Retry a failed transfer

- Preserve a body-channel failure even when the reader returns EOF. Only clean
  early EOF means truncation.
- Within the current execution window, retry only `DownloadFailure.Network` for
  Original and Fixed, at most twice after cancellable delays of 1 and 3 seconds.
  Settle writers and checkpoint first. Reclaim only the same account, epoch,
  failed row and attempt with no competing command, active slot, removal or
  quota conflict. Requeue preserves generation and the exact claim advances it.
  Source, quota, artifact and server-unavailable failures are terminal. Retry
  neither persists a counter nor requests another wake.
- Continued-processing completion checks the exact enrolled rows and generations,
  including late joins. Draining the queue past a failure cannot satisfy that check.

### Reserve disk space

- Require one user-configured allocation for all accounts on the device. Use
  whole decimal GB (minimum 1 GB) and preserve 1 GB of filesystem free space.
  Count completed and partial physical bytes plus outstanding reservations
  at admission and every durable checkpoint. Hold the
  Finalizing reservation until Completed commits.
- Migration 1-to-2 converts only valid whole-number quota settings from GiB to
  decimal GB. Malformed settings become unconfigured and byte counts stay intact.
- Lowering allocation below the sum of physical use and reservations shows
  over-allocation and blocks new work without eviction. Before writing a chunk
  that would exceed its reservation, extend the reservation transactionally
  under both limits or enter `BlockedByQuota`. The estimate does not cap a record.

### Request Android execution

- Use API 34+ user-initiated data transfer jobs or API 33-and-lower foreground
  WorkManager. A missing API 34+ job may reflect a Task Manager Stop. Pause it
  until the user explicitly resumes.
- On API 33+, request notification permission on a best-effort basis immediately
  before Original or Fixed Start in each Android shell. The result affects
  visibility only. Failure to set up the required notification blocks execution
  and leaves safe diagnostics.
- On job stop, start cleanup undispatched and non-cancellable. Bound cancel/join
  and checkpoint of the exact UIDT attempt to five seconds. Without an attempt
  identity, leave checkpoint recovery to the durable process-loss path.

### Request iOS 26 continued processing

- Only explicit Original or Fixed Start, Resume, Resume All and Retry request
  continued processing. Screen entry, recovery, Pause/Cancel follow-up and
  removal-preview dismissal never request time. Show the localized version-dependent
  capability helper in Downloads.
- The OS allowlist in the plist permits identifiers matching the wildcard. While
  active, recheck the pending generation's eligibility immediately before
  scheduling and register its exact identifier once before submission.
  Missing or duplicate registration can raise a fatal OS exception.
  Registration or scheduling rejection keeps foreground transfers available
  and records scheduler diagnostics with the generation.
- Submission grants no execution. On native delivery, require a continued-processing
  task and revalidate its exact wake generation and account epoch before granting
  execution to the existing app-owned writer. Keep registrations and pending
  requests independent of the active task/generation pair. On grant rejection,
  restore the prior active continuation. On completion, detach only the matching
  generation before native cleanup.
- Native Stop or expiration checkpoints to Paused for explicit Resume. Slow
  encoding or Fixed preflight can lead to termination for little progress.
  Report real progress only. The grant carries no guarantee of completion,
  process-death or force-quit survival, or closed-app downloading.

### Settle work when the app leaves the foreground

- Earlier iOS and iOS without an active grant transfer while active. Suspension
  checkpoints to the runnable queue. Desktop transfers while open and checkpoints
  on graceful exit. The next active launch recovers durable state. Both iOS
  qualities retain per-write quota, source, redirect and account-lease checks.
- Fixed settlement waits only for local writer closure and durable checkpoints.
  Stop remote encoding separately with the original device/play-session identity.
  This bounded, app-owned work is best effort and may end on suspension or exit.
  Admission previews still await their cleanup.
- tvOS transfers only while active. The Apple host checkpoints on inactivity
  or termination, blocks late starts and finishes recovery before admitting
  new work on reactivation. tvOS provides neither background execution nor
  durable retention.

### Recover artifacts from checkpoints

- Bind Original and Fixed checkpoints to the attempt generation. For Original,
  subtract any subtitle sidecar bytes from the package checkpoint to find the
  durable main-file length. Truncate only beyond the durable per-part checkpoints.
  Original active-attempt settlement never throws. If checkpointing fails,
  retain the registration's last durable facts. Close both writers independently
  on a best-effort basis under non-cancellable cleanup. Log only the exception
  class under `OriginalDownload`, then clear the registration for later FIFO work.
- For Fixed, re-fetch and authenticate the finite playlists. Require matching
  normalized variant, media sequence and segment identity. Persist only relative
  part names, lengths and completion facts. Keep completed parts when valid,
  restart incomplete segments and reject remote shape changes.
- Cancel duplicate or stale native work before reassociation. Validate staging
  before atomic promotion. After promotion, run the canonical completed HLS
  validator against current reservation, physical and checkpoint facts before
  committing Completed. Invalid or uncertain promotion stays Finalizing for
  recovery. Recovery cannot complete corrupt or partial packages or start duplicate
  transfers. Missing or corrupt completed artifacts fail visibly and remain
  deletable.

### Keep rows and files together

Keep `DownloadDatabase`, journals, checkpoints and staging/completed files apart
from refetchable caches. Use one Android no-backup root or iOS Application Support
subtree excluded from backup. Mobile restore cannot bring back rows without media,
and the allocation returns unconfigured with that subtree. Use one private app-data
subtree on desktop. On tvOS use private Caches for database and media. Apple TV may
reclaim either independently, so verify files on playback, tolerate missing rows
and artifacts in recovery, and explain possible redownloads in the UI.
