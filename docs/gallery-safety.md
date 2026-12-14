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

## Read-only Windows album

Gallery opens **手机相册** as before. Tap **电脑相册** on the same Wi-Fi
as the Windows viewer. No URL or local media permission is needed to browse
the PC. For the first connection tap **开始配对**; only approve on Windows
if the two eight-character codes match. Windows chooses the shared folder.
The next visit first checks the last paired private address over Wi-Fi. If the
PC has moved, discovery can locate it again; the certificate must still match.

If discovery fails, paste the PC's private IPv4:port or HTTPS origin into the
address field and tap **直连**. Only an on-link, non-broadcast address is eligible.
**一键诊断** checks the visible Wi-Fi/VPN state, mDNS and UDP separately, then
the entered, remembered or discovered target. The reachability hint is not a
definitive ICMP ping; TCP and pinned HTTPS checks still run. A new connection
waits for **开始配对**; a saved pairing can verify access to the album.
**日志 → 复制日志** copies this attempt, including private network addresses
and a certificate fingerprint prefix, not credentials, codes or photo paths.
No IP ranges are scanned and the app does not change VPN settings.

- Discovery runs only in the PC view, using Android NSD and a subnet
  broadcast on private Wi-Fi. The Android app targets API 35. Revisit
  local-network permissions before raising the target to API 37.
- Discovery is not authentication. Only an anonymous info request can use a
  new self-signed certificate. The comparison binds the leaf fingerprint
  and a fresh phone nonce. Subsequent HTTPS requests pin the certificate.
  A device credential persists in private app preferences (backup disabled).
- Results load in pages of 60; tap an image to inspect its thumbnail.
  The app keeps a bounded in-memory cache only. It does not request originals,
  synchronize, upload, delete, or add PC images to the phone's local catalog.
- Use **刷新** after reconnecting; **⋯ → 解除配对** removes this phone's
  saved credential. Revoke access on Windows to invalidate the token itself.

Handset check: confirm the unpaired and offline states, reject a pairing,
pair again, scroll past 60 thumbnails, back out to the unchanged phone grid,
reopen without pairing, then revoke on Windows and refresh. Use test images.
