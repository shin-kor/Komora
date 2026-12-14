# Komora development handover

- Branch: komora-dev; never modify master.
- Baseline: Build #19 compiled and unit tests passed. User confirmed live DC import on device; CI live URL test removed by request.
- Current scope A-C: fixed signing (requires KOMORA_SIGNING_BUNDLE repository secret), monotonic CI version code, signature check, direct single APK prerelease, split build/smoke jobs, same-APK reinstall data marker test, dedicated import screen, URL analysis, cover/source/count preview, title edit, selection, progress, cancellation cleanup.
- Signing fingerprint SHA-256: 70c3ac439eb0c052c45bbd1dc3dbd4b4924e4bcf87d79375e7fedd6da67ecdc7. Never commit signing bundle. If secret absent, build only test artifacts and skip publish.
- Existing unsigned-by-fixed-key builds may require one final reinstall; backup first. Cross-version update test still required after fixed signing is enabled. Same-APK reinstall is not cross-version verification.
- No live network download in CI. Unit HTML fixture and invalid URL smoke remain.
- Verify Actions before marking complete. Next: series and chapter management, other sites.
- Preserve upstream reader, local storage and extension ABI. One commit per work item.

- Build #20 failed before job execution: corrupted workflow from text substitution. Reconstructed signing step, restored build and verification steps, and corrected Compose scope imports. Key file validated against expected certificate; GitHub secret registration not confirmed. Test-only ARM64 artifact labeled distinctly when secret is missing.

- User instruction: unless explicitly asked not to modify or build, diagnose failures, fix, commit, trigger build and inspect available test results without asking for another instruction.
- Build #22 compiler failure: legacy UrlComicImporter.import call in BrowseSourceScreen. Both import entry points now use ComicImportScreen; local-source entry returns to previous screen. Local paging refresh after returning remains to be verified.

- D phase: initial series container detection, editable chapter ranges, selection, existing local work selection, sequential saving with per-chapter URL marker. Mobile actual markup not verified; legacy marker migration and cross-version test pending. No live URL in CI.

- E phase initial: automatic library registration and chapter synchronization, ComicInfo XML work/chapter metadata, source URL opening from manga detail, old single-source marker duplicate check, reuse upstream editing, cover and sorting. No destructive folder moves implemented: chapter rename/delete, physical merge/split, full reconciliation and backup/restore of image files remain pending. Verify actual LocalSource XML parsing and auto registration on device. Existing backup metadata is not a media backup.

- E/F combined: local management screen reachable by source label or web button, per-chapter origin, metadata rename preserving folder and DB chapter ID, verified copy to another work (non-destructive merge/split building block), folder backup and non-overwriting restore, canonical DC URL identity and registry display names. Original delete/move, reading-state migration for copied/restored chapters, DB+media unified backup and additional site adapters remain pending. No live DC test. Validate SAF copy/restore on device before destructive functionality.

- E/G iteration: multi-selection, confirmed move/delete with pre-operation verified backup, reading state and bookmark copying, per-work media + chapter-state backup/restore, read-only DB/folder consistency report, foreground multiline URL queue with failed/pending retry and session history; extractor image URL validation hook. Move/delete are sequential, not atomic across files and DB; recovery backup retained. Full DB/settings backup uses upstream backup separately. HIT/blog adapters need verified site URLs and HTML; not implemented. Persistent background queue/history and complete source-work removal on merge not implemented. Verify storage provider and real data before relying on destructive operations.

- General-audience webcomic extension: explicit xkcd host adapter, canonical numbered post, scoped comic image, title and note metadata, registry and fixture tests; updated unsupported-site smoke assertion. No hitomi.la adapter added. Real network import not tested; no external-site live CI test.

## UI-first iteration
- DCtoon is the only active Komora acquisition adapter, registered as a built-in Source with stable ID 0x4B4F4D4F52414443L. Browse > Sources > DCtoon opens the dedicated import screen; removed duplicate local and More import entries. DCtoon is available independently of language selection, but omitted in smart search and NSFW-only mode. The actual host dcinside.com and site selectors remain unchanged. xkcd adapter and fixture tests removed; existing stored media and origin metadata remain readable. LocalSource.ID, library registration and storage paths unchanged. Source-level recent history is session-only; persistent history and full UI audit remain pending. No live external URL CI import test.
- User convention: “작업 시작해” means implement, commit, push, and trigger build without extra approval within the agreed scope. No scheduled automation.

## Common downloads iteration
- Persistent request JSON + WorkManager foreground worker; serialized batch execution, 1–5 parallel image requests using shared OkHttp, bounded retries and chapter checkpoints. Queue accessible from existing Download Queue and import screen; stop/restart resumes at chapter boundary, not byte-level. Notifications update per chapter. Local work chapter add replaces recommendation button, locks target and title. Current-post image list collapsed; optional page previews, removed PHP URL text, title gallery suffix fixed. Custom sort and per-series preview remain separate work; live download and real upgrade not verified.

## Build 32 hotfix and DCtoon catalogue
- Fix nonexistent new work lookup: check directory before origins/chapter scanning. Missing folder is normal for new imports; existing target validation remains strict. Existing failed queue requests can be resumed. DCtoon source opens collected library works filtered by stored DC origin, with add, chapter-add, refresh and download management. Global foreground download error dialog offers retry/dismiss; import analysis errors also show dialog. No new site or sort work in this hotfix. Live import validation remains pending.

## Local deletion and chapter custom order
- Local work delete dialog defaults to preserving files, integrated with library selection and manga toolbar. Queue targets invalidated under worker mutex. Custom chapter order stored in sourceOrder and custom flag, with sync preserving ranks when active and reader using same comparator. Dedicated editor from selection or overflow. Atoon deferred. Further source list/UI/download improvements pending.

## Catalogue and progress iteration
- DCtoon cover list, search, multi-select delete and persisted sort controls, manual work order via up/down controls; persisted import parallelism and page-level progress. Grid mode, global library custom sort, per-image resumption, individual series previews and complete unified queue still pending. Atoon deferred.

## UI consistency iteration
- User-approved: existing chapter multi-selection + inline drag handle, reuse local browse UI, confirm download popup before returning. Reuse BrowseSourceContent and BrowseSourceToolbar with local DB Manga instances, source preferences, search/display modes, selection/delete and sort. No DCtoon proxy DB records. Existing chapter item drag writes rank on release, selection retained; no external ordering screen navigation. Import/download/manage use existing AppBar + Scaffold. Download enqueue confirmation includes count and manage shortcut. Fine-tuning live drag animation and completion messaging still pending real device checks. Atoon deferred. Before future development, ask decision questions when needed, include final 기타 free text, repeat follow-ups as necessary; after confirmation implement/commit/push/build directly.

## Chapter drag feedback and local chapter deletion
- Approved: delete selected local chapter files and DB records after explicit confirmation, hide local download check icons, preserve the work even with zero chapters. Separate catalogue identity from chapter duplicate markers. DCtoon static paging explicitly reports end-of-pagination. Inline drag starts on handle long-press with haptic, lifted row, preview order and animated neighbours; DB order committed on release. Error snackbar for deletion failure; real-device validation required. Atoon deferred.

## CI testing temporarily paused
- User decision (2026-12-14): pause automated unit tests and emulator smoke tests to reduce CI time; preserve existing test sources/scripts for later resumption. Keep compile, formatting, APK application ID/label validation, fixed signing verification, and ARM64 APK release. Publishing now depends on successful build only. Do not report automated tests as passed for builds under this policy. Resume tests only when requested. Real-device functionality remains unverified unless separately tested.

## DCtoon multi-series / index posts
- User-selectable series, index excluded from chapters; optional representative cover for new works; missing and overlapping number warnings; canonical URL dedup and numeric sorting. Same chapter label with different URL has separate suffixed folder. Index without images allowed. Desktop fallback on index analysis; mobile markup not verified. Automated tests and Atoon paused.

## Shallow per-chapter inspection and failure isolation
- Main page discovers direct series only. Compare canonical URLs with selected work before inspecting new chapter HTML in batches of three; 300ms between batches. Reuse extracted main page and inspected image URLs/referrer, no recursive series discovery or image byte retrieval except optional preview. Default deselect duplicates, suspected indexes, zero images, failed or uninspected pages. User can opt in to nonduplicate candidates. Destination/series changes recompute. Download queue skips duplicate URLs before network, accepts selected index body images, continues after per-entry failure, persists failure list and supports individual retry. Cached URL fallback refreshes HTML once. Existing retry history retained. Automated tests paused; live site and device checks required.

## Series extraction follow-up
- #41 device screenshot confirms index recognized as single post. Public desktop page has two explicit [시리즈] headings and 95 bullet links; first link resolves via desktop short permalink /comic_new3/10567416. Support desktop short URLs and explicit heading/bullet discovery beyond known CSS classes. No hardcoded work or post IDs. Raw mobile/desktop HTML unavailable to development environment; live device validation required.

## Work matching, import UI and origins
- Recommend existing registered local work by exact normalized title or canonical origin URL intersection; only one match is preselected; existing destination requires confirmation before download. Ambiguous matches remain selectable. Import screen uses fixed bottom download action, overflow bulk input, compact cover, destination dialog, chapter filters, separate rename dialog. Main import URL persisted independently of chapter URL markers; origin screen opens/copies work and chapter links. Long-press a local chapter then use link action. Legacy works fall back to recorded catalogue URL; no invented URL for missing metadata. #42 extractor unchanged. Tests paused; real-device UI verification pending.

## DCtoon manual recommendations
- Separate 신규 회차 tab in place of visible legacy UpdatesTab. Existing update implementation remains. Manual scan only, fixed comic_new6 recommendation listing, default seven calendar days (KST), date picker, sequential pages (600 ms interval, maximum 500), explicit error/partial save. Match normalized title and manual aliases by complete substring, all matching works, no automatic aliases. Per-manga ID and URL storage using AtomicFile; exclude/restore, edit name, multi-select/direct single-post download via existing queue, remove successful entries, reconcile on tab entry. Per-work settings and badge reflect enabled works. No library view change. No automated tests; live listing raw HTML unavailable, verify selectors and date/pagination on device.

## Search history
- Add separate history icon to 신규 회차. Retain latest 5 scans, checkpoint all parsed regular posts from each fetched page including outside-date rows, historical per-work matching statuses, error and cancellation. Details support title/URL filter, copy/open, manual recommendation to enabled existing DCtoon work, exclude recovery only on explicit manual selection. No network-free reanalysis, no main screen redesign. Notices/ads and unparseable rows are not recorded by current crawler. Existing #44 history unavailable. Automated tests paused.

## Recommendation tab visual polish
- UI only: compact summary, existing MangaCover.Book, expandable work headers, compact chapter rows, edit/download buttons, secondary actions in overflow, long-press selection with native AppBar action mode, bottom batch action, progress indicator, empty/loading states. Keep direct history icon and date/refresh actions. No matching, crawler, storage, exclusion or download worker changes. Actual visual/device verification pending.

## Search history UI refinement
- Search history list and detail use compact native Compose rows, search toggle, status filter dropdown, themed status text, URL hidden in list, tap opens original, overflow detail/copy/manual recommendation and direct add for unmatched. Detail dialog shows date, related works, historical statuses, URL. No per-post page field in new JSON; legacy field ignored on read. Keep total scanned pages. Flat URL-deduplicated display preserves first occurrence order. Matching/crawler/manual recommendation logic unchanged. Existing data readable. Device verification pending.

## Catalogue performance
- Shared lazy process cache from the existing library DB flow; persist per-work DCtoon membership keyed by folder/chapter count/fetch time. Display saved recommendations first; DB titles/covers updated asynchronously. No eager full filesystem scan from Home badge; no redundant JSON writes. Explicit recommendation scans/manual checks retain authoritative origin lookup. Both main screen scroll states retained in process. First index creation may populate gradually; actual performance not device measured. External storage edits without DB changes may need explicit scan or cache refresh.

## Atoon foundation (provider not installed)
- Native Atoon entry, isolated SQLite metadata/detail/sample/cache tables, provider contract for main/detail/image requests, cursor pagination and fixed random sample indices, 2 GiB file cache LRU primitives, large-cover list and long-press preview UI scaffold, cache statistics/settings, HttpSource page/chapter mapping skeleton. No real host/HTML or mock content shipped. Online reader image headers/cache integration, favorites/download actions, automatic visible sample fetch, query-string filters, merge/split and protection binding are not finished. Existing DCtoon matching untouched. Atoon displays a preparation screen until a real provider is implemented.


### Atoon URL settings and desktop design

- Settings persist a user-editable HTTPS Base URL (default https://example.com), with validation and reset. Saving does not activate a provider, fetch remote content, or delete library data.
- Remote provider remains unconnected. Future approved providers must namespace their work IDs by source identity before storing data.
- Desktop integration is design-only: synchronize library metadata and logical chapter/merge structure, not files or device-specific paths. PC archives remain local and may open in Honeyview or another external viewer.

## Atoon native reader bridge
- Catalogue click now inserts/reuses a non-favorite native Manga record and opens MangaScreen; native refresh uses the existing one-chapter AtoonSource mapping. Reader image requests send the detail-page Referer. Missing comic metadata reports an error instead of silently succeeding. No real provider or HTML selectors were added: target URL and markup are not available. Provider-specific authentication, chapter mapping, image cache integration and live reader verification remain pending. Automated tests remain paused.

## Atoon catalogue first iteration
- User-provided Korean list page 2 contains 25 cards (19 fairytale, 2 picturebook, 4 illustrated). Native catalogue provider reads title, first cover, artist links, tags, language, type, posted date, namespaced ID and detail URL; follows numbered next-page links. Default HTTPS base URL updated to atoon.com, with old placeholder migrated. Existing custom URL retained. No script execution. Search, sort, series persistence, samples, detail/reader and image cache integration are deferred; catalogue click displays preparation message. No live network validation or automated tests performed. Refresh resets pagination after an error.
