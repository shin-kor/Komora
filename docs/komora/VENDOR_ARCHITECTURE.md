# Vendor architecture and extension guide

## Boundary
- Common Komikku-derived code invokes VendorRegistry, VendorDetail, LocalVendorLibraryBadge, VendorHome and LocalWorkOperations/LocalWorkLibraryDelete; it must not import concrete Atoon/DCtoon implementation classes.
- VendorAdapter implementations own source, home entry, metadata UI, cover retrieval, read accounting and library classification. Registry owns adapter registration, filter composition and dispatch.
- Atoon lives under ui/komora/atoon. DCtoon implementation remains under ui/komora; moving all existing DCtoon classes/packages is deliberately deferred to avoid changing persisted worker/class identities and working storage paths.
- Local work operations are shared by all local works, not exclusively DCtoon. Preserve LocalSource ID 0 and origin metadata.
- VendorHome retains existing DCtoon updates tab and shared download integration, without changing navigation or saved data.

## Adding a vendor
1. Define a stable source ID and implement source and collection behavior in the vendor package.
2. Implement VendorAdapter; provide key, label, home and applicable optional hooks. Direct library identity uses the source ID; indirect identity uses libraryIds.
3. Register the adapter in VendorRegistry. Review filter defaults in domain LibraryPreferences when adding a new vendor; existing persisted selections must be preserved or migrated explicitly.
4. Implement detail UI through VendorDetail and authorContent; avoid concrete imports in common UI.
5. Preserve common mangas.favorite and chapter progress semantics. Keep vendor-specific data separate and use non-destructive migrations.
6. Run the boundary audit, compile and test the APK on a device. Use one commit/build per cycle.

## Validation
- .github/scripts/komora-vendor-audit.py scans all tracked Kotlin/Java source files, lists direct symbol matches and extension-hook references outside vendor implementation/tests, and reports fork-point diffs.
- The fork-point baseline is 15610e67e4a13e20f104bc515923ddcdc6a92fdc, the merge base of master and komora-dev at build #139. It is not the current upstream release.
- Audit rejects concrete vendor imports outside implementation/test directories. Other symbol matches are reported for manual review, not assumed to be defects.
- Unit and emulator tests remain paused by user request. Audit is static; APK compile/signature/publish and device regression are separate.
- Do not change master, signing, app ID, existing source IDs, DB version or user data as part of boundary cleanup.
