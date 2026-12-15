# Atoon library work / chapter separation

Approved scope: one original belongs to at most one favorite Atoon work; representative work retained on merge; existing chapter IDs, read state, downloads and original metadata preserved. Work and chapter ratings/counts are independent in the final UI. Merging resets work rating, sums work counts, and retains chapter counts/ratings. All chapter metadata and latest-list-style rows are retained; row tap opens reader, cover long press opens preview, info button opens original detail. Latest list retains original detail and links to the owner. Individual split and full unmerge supported.

## M-A (first build)
- Atoon DB v6 -> v7, additive manga_user keyed by common manga ID. comic_user remains unchanged.
- Seed existing favorite 1:1 works lazily when user data loads, using INSERT OR IGNORE, preserving original stats. Rating/read updates before load also seed the individual work.
- Transitional single-work rating UI mirrors values into both tables; reads increment both in one Atoon DB transaction. Independent rating controls and per-chapter reader accounting will replace this transition before merge is enabled.
- Read-only membership and work projection repository. No chapter parent mutations or merging yet.
- Existing screens, common DB schema, downloads and chapter names unchanged.

## Next
M-B: ownership-aware creation and refresh; preserve original metadata, prevent duplicate registration. M-C: common list row and separate work/original UI. M-D: latest-list membership, per-chapter reader accounting and cache protection. M-E: merge with transactional/recoverable chapter reparenting and download migration. M-F: split, removal, editing and ordering. M-G: integration validation.

Before enabling merge, verify common DB chapter reparenting, history, chapter flags, download paths and recovery across DB/file failures. Keep existing source IDs and no automatic data deletion. One commit/build per cycle; unit and emulator CI remain paused.

## M-E first implementation
- Atomic common-DB chapter reparenting and favorite changes; existing IDs preserved. Atoon DB v8 adds a single durable merge journal and idempotent stats completion. Selected non-representative works become non-favorites rather than being deleted. Representative category retained.
- Download/queue guard: refuse any selected work with a download folder or queued chapter. File migration, split/unmerge and device regression are not yet enabled. No files deleted or moved.
