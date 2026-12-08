# Gallery UI and external-media boundaries

- The fixed gallery toolbar contains Search and More. Calendar/Range, Filters,
  and Meal Photos sit together; the calendar and filter panels can be folded.
  Long-press a photo for the existing select-all/organize/log-meal actions.
- The gallery journal only changes this app's local marks. An external Android
  gallery can move, edit, delete, or change access to a file; those actions are
  never reversed by My Think. History keeps old entries and flags identities that
  no longer match the last accessible MediaStore snapshot.
- Before organizing or undoing, re-query MediaStore and compare URI, creation
  record, modification time, and size. Unknown identity, mismatched local
  after-state, or unreadable media blocks the complete affected operation; no
  partial journal inverse is written. MediaProvider does not expose a cross-app
  transaction, so this is a check of the latest visible metadata, not a guarantee
  against simultaneous external writes or change invisible in that metadata.
- Recheck the original identity on either side of compressing a selected photo.
  An outdated, inaccessible or legacy batch row with no identity pauses the
  upload. Continuing does not retry completed images, and abandoning pending
  items removes only the local queue (not any original or uploaded image).

## Handset acceptance
1. Browse a recent range, toggle search/calendar/filters, scroll and long-press
   a photo. The bottom selection actions remain visible; back clears selection.
2. In the system gallery, rename/move/edit/delete a file selected for a local
   operation; return without restarting. Verify the warning or refreshed list.
3. Organize two images; edit or remove one externally. Undo must not revert
   either mark. History must still show the original operation and the mismatch.
4. Pause a meal batch, change one pending file externally, then resume. It must
   not upload the replacement. Confirm the abandon prompt preserves originals
   and uploaded entries.

## In-place image labels
Open Gallery → Filters to start/pause the local scan, or choose a bilingual label.
A match is applied to the gallery grid, together with the current date and filters.
Matched counts refer to checked photos in the current date range; multiple
labels can refer to the same photo. Order by local use, count, or English name.
Pinned top/bottom labels override that order. The label table and usage stay
on the device. The shared model cache preserves labels across updates and only
re-runs the model when identity/version changes or the prior read failed.
