# Komora development handover

- Development branch: komora-dev; do not change master.
- Goal: site-specific comic extractors feeding a common local comic storage/reader pipeline.
- Baseline: Build #18 passed APK and emulator smoke; user confirmed actual image import on device.
- Current task: extract DC parser into registry and common model, retain existing UI and storage layout. Live smoke URL: https://m.dcinside.com/board/comic_new6/7195099. Verify ordered nonempty files and source metadata. Unit tests cover registry and HTML parsing.
- Current task verification: pending CI; do not claim pass before checking Actions logs.
- Next: discuss import UI with user before making UI changes. Series grouping and other sites later.
- Keep one commit per task to avoid duplicate builds. Existing Maven mirror and Gradle caching stay enabled.
