# G3 collection stabilization

- Carry display aliases forward when creating a new group from existing groups. Preserve original URL identity and all download files.
- Replace aliases in a single Atoon SQLite transaction when editing; remove aliases of detached members and dissolved groups. Former group rows and aliases after remerge remain available for recovery/inspection; no global destructive cleanup.
- Revalidate selected group membership inside the common DB merge transaction; reject duplicate original URLs as well as duplicate IDs.
- Remove unused original-detail dialog; use alias even if catalogue metadata is absent. Reuse a single favorites snapshot for stats.
- Common DB and Atoon DB are separate: alias persistence is atomic within its own DB, not across both databases. Crash between commits may leave old display aliases, never requires moving original downloads. Old v8 physical merge journal remains supported.
- Validation still required on device: fresh install and upgrades, groups with downloaded originals, group-to-group merge, detach/remove/unmerge, aliases and order, history/continue reading, native and scoped library, restart, rating/counts. Backup/restore of custom Atoon metadata remains outside this phase. Automated unit and emulator jobs remain paused by request. Compile/signature/publish and vendor-boundary audit continue.
