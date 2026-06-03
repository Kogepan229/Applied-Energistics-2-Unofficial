# ae2nh2 storage redesign progress

## 2026-06-02

- Created `ae2nh2` from `ae2nh` in a separate worktree.
- Phase 1/2 target: replace watcher-driven per-tick full storage scans with exact dirty deltas for direct network insert/extract.
- Initial scope is AE2 core only. Addon exact-delta contracts and Storage Bus graph projection remain later phases.
- Implemented `StorageChangeListener` so `NetworkStorage` can report either exact visible deltas or full-dirty
  fallback to `StorageMonitor`.
- Added `AmountIndexedStorage` and limited exact deltas to storages where visible amount can be read before and after
  mutation. This avoids treating void/creative/overflow acceptance as stored amount growth.
- Added compileable functional regression coverage for exact delta coalescing, simulate no-op behavior, non-indexed
  full fallback, and zero-visible-delta storage.
- Extended Phase 3 regression coverage for watched idle ticks, exact extract-to-zero notifications, watch-all
  coalescing, demand flush through `getAvailableStacks`, mount-triggered full dirty rebuilds, and watcher removal
  during notification.
- Added NetworkStorage exact-delta coverage for multiple mounts, priority-ordered extraction, sticky preferred insert,
  sticky fallback insert, and mixed indexed/non-indexed fallback.
- Added real storage-cell coverage for creative cells, void cells, and void-overflow cells to verify accepted amount is
  not treated as visible stored amount.
- Replaced watcher notification `toArray` copies with a tombstone-based subscriber list that tolerates watcher removal
  during callbacks.
- Added lightweight `StorageMonitor` statistics for watcher counts, watched keys, pending exact-delta keys, full rebuild
  key counts, and exact flush pending/changed key counts. Exposed the monitor from `GridStorageCache` for later debug
  plumbing.
- Started Phase 4 by extracting keyed/watch-all watcher management into `WatchRegistry`, keeping watcher notification
  allocation-free and making the registry easier to evolve independently from `StorageMonitor` flush logic.
- Added a `StorageChangeListener.onDirtyKey` path. `StorageMonitor` now resolves dirty-key hints through
  `AmountIndexedStorage` without a full rescan when possible, while preserving full rebuild fallback for non-indexed
  storage.
- Made `NetworkStorage` implement `AmountIndexedStorage` for direct indexed mounts. Dirty-key notifications now resolve
  through the network without rescanning direct indexed storage, while non-indexed mounts and Storage Bus edges still
  fall back to a full rebuild.
- Added design-aligned `StorageChangeSink` / `ExactDeltaStorage` contracts and wired `NetworkStorage` mount/unmount to
  set and clear sinks. Mounted storage can now report exact deltas, dirty keys, or full dirty changes into the network;
  mutation-time sink notifications are folded into the current network mutation to avoid double counting.
- Made `CellInventory` implement `ExactDeltaStorage` and report visible stored deltas from insert/extract. Made
  `DelegatingMEStorage` forward sinks to exact-delta delegates and clear stale delegate sinks on replacement.
- Continued Phase 4 by splitting full-dirty watcher flushing from complete-list demand reads. Keyed watcher ticks can
  now resolve only watched keys through `AmountIndexedStorage` without a full scan, while watch-all watchers and
  `getCachedStacks` / `getAvailableStacks` still force complete-list rebuilds.
- Added compileable functional regression coverage for keyed full-dirty initial ticks, complete-list demand fallback,
  non-indexed full-dirty fallback, and full-dirty exact-change reprobes.
- Started Phase 5 by adding a lightweight recursive key-amount projection context for Storage Bus linked networks.
  `NetworkStorage.canResolveDirtyKey` / `getStoredAmount` can now walk linked indexed subnet edges without full
  rescans, dedupe diamond paths by network identity, and stop cycles through visited-network tracking.
- Made `StorageBusStorage` apply read visibility and available-content filters to dirty-key amount resolution. Filtered
  out or non-visible keys resolve as zero instead of forcing a full scan.
- Added initial automatic dirty propagation from linked Storage Bus child networks to the parent mount. Child exact
  deltas and dirty-key hints are forwarded as parent dirty-key hints after Storage Bus visibility/filter checks; child
  full-dirty notifications still mark the parent mount full-dirty.
- Replaced mount-time cached Storage Bus link classification in `NetworkStorage` with dynamic bridge state checks.
  Complete-list scans, priority scans, and key amount resolution now see mount-after link changes consistently, including
  local-to-subnet, subnet-to-local, and self-link cases.
- Updated compileable functional regression coverage so indexed Storage Bus edges no longer force keyed watcher full
  rebuilds, child subnet mutations propagate to parent keyed watchers, link swaps detach old child listeners and attach
  new child listeners, and added direct coverage for diamond-path dedupe, cycle handling, Storage Bus filter
  application, and self-link handling.
- Added `StorageGraphProjection` for complete-list and priority-list projection. `NetworkStorage.getAvailableStacks`
  now uses it for external-network graphs, and I/O Port priority iteration now uses direct projection instead of
  constructing `PrioritizedNetworkKeyCounter`.
- Added projection hooks to `NetworkBridge`; `StorageBusStorage` applies read visibility and available-content filters
  through those hooks. Old `NetworkKeyCounter` / `PrioritizedNetworkKeyCounter` methods were kept temporarily as
  migration/debug adapters at this point.
- Finished the main Phase 5 migration by removing the old counter tree-scan hooks from `NetworkBridge` and
  `NetworkStorage` normal query paths. Projection priority iteration now uses its own consumer API.
- Replaced projection dedupe `HashSet<AEKey>` allocation with reusable `AEKey -> seenEpoch` tables scoped by network
  and by `(network, priority)`. Added compileable regression coverage for multiple filtered Storage Bus edges and
  filtered priority projection over a shared subnet.
- Deferred remaining Phase 5 cleanup until Phase 8: remove old counter classes once replacement projection coverage is
  accepted.
- Started Phase 6 by wiring polled unmanaged external storage changes into parent network dirty propagation. Storage
  Bus ticking now reports a full dirty change when its connected `TickingMEStorage` poll returns `URGENT`, covering
  external item/fluid storage fallback scans.
- Tuned polled external storage tick modulation around active storage poll consumers. Active consumers are currently
  watcher-based via `StorageMonitor`; terminal-specific Storage Bus demand is deferred to Phase 7 / TerminalIndex.
- Added debug validation support for polled external storage snapshots. External item/fluid storages can provide a fresh
  debug snapshot, and Storage Bus compares it against visible contents only when debug logging is enabled.
- Deferred remaining Phase 6 work: optional exact-key probe prioritization for level emitters if external storage
  implementations can expose cheap key-specific probes.
- Started Phase 7 with a server-side `TerminalIndex` facade. `ContainerMEMonitorable` now delegates terminal update
  diffing and serial management to the index instead of rebuilding a full `KeyCounter` in the container each tick.
- Added terminal watcher accessors to `IStorageGrid` / `GridStorageCache`. Network-backed terminals attach a watch-all
  storage watcher and read `getCachedInventory()` for full or dirty updates, so idle terminal polls do not call the
  backing `MEStorage.getAvailableStacks`.
- Kept portable / non-grid terminal fallback behavior as snapshot diffing against `MEStorage.getAvailableStacks`.
  Existing terminal packet shape is unchanged, and terminal search/sort/page handling remains client-side in `ItemRepo`
  by design.
- Added compileable functional coverage for cached idle terminal polls, dirty-key terminal updates, craftable-only
  changes, and fallback snapshot diff behavior.
- Hardened Phase 7 terminal watcher attachment. Open containers now re-check their current storage grid before terminal
  update polling and full sends, replacing stale watchers and forcing a fresh full update after grid reassignment.
- Reduced Phase 7 terminal update allocation. Normal container sends now stream `TerminalInventoryEntry` values from
  `TerminalIndex` into a chunking sink instead of materializing a full intermediate entry list before packet creation.
- Removed the server-side defensive entry-list copy in `PacketTerminalInventoryUpdate`; server construction now writes
  directly to the packet buffer and only client deserialization stores received entries.
- Marked Phase 7 complete. Deferred operation-path exact amount lookup and terminal dirty-key allocation tuning are
  treated as later optimization candidates, not Phase 7 completion requirements.
- Defined Phase 8 scope as cleanup / validation / hot-path audit: confirm no old counter tree-scan remains in normal
  query paths, decide whether to keep or remove legacy counter classes, review debug validation coverage, and classify
  remaining full-scan fallbacks.
- Started Phase 8 audit and removed the old counter tree-scan implementation: `NetworkKeyCounter`,
  `PrioritizedNetworkKeyCounter`, `StorageScanContext`, and the legacy counter functional tests are gone. Remaining
  Storage Bus graph coverage is handled by `StorageGraphProjection` / `NetworkStorageFunctionalTest`.
- Added replacement projection regression coverage for the old counter "empty nested path must not hide visible sibling
  path" case, covering both complete-list projection and priority projection.
- Phase 8 full-scan fallback classification:
  - Required complete-list reads: `NetworkStorage.getAvailableStacks`, Storage Monitor demand reads, cell/tool/GUI
    contents display, crafting inventory snapshots, I/O Port transfer enumeration.
  - Designed projection reads: `StorageGraphProjection` local mount collection; external network recursion uses
    projection hooks instead of old counter tree-scan.
  - Debug/validation reads: polled external storage snapshot validation through `DebugPolledExternalStorage`.
  - Later optimization candidates: terminal operation-path `ContainerMEMonitorable.getAvailableStack`, item capability
    sink totals, export bus availability checks, and targeted container/tool exact-key probes.
- Defined Phase 9 scope as final structure cleanup after the Phase 1-7 migration:
  - Shrink `StorageMonitor` into a facade and split dirty accumulation, amount indexing, watch registry, terminal
    indexing, and level-emitter state into focused components.
  - Convert `StorageGraphProjection` from a query-time execution object into a structure-dirty projection plan with
    deterministic priority ordering and reusable marker state.
  - Remove remaining mutation-path listener `ArrayList` copies, terminal dirty/craftable `HashSet` churn, and
    projection / I/O Port scratch allocation where the operation is not an explicit complete-list read.
  - Move exact-key operation paths such as `ContainerMEMonitorable.getAvailableStack`, capability totals, export bus
    availability, and targeted container/tool probes away from complete-list reads.
  - Audit managed addon storage migration to `ExactDeltaStorage` / dirty-key contracts and validate allocation profiles
    for idle terminal, keyed watcher ticks, single-key mutations, and Storage Bus subnet projection.
- Implemented the AE2-core Phase 9 cleanup slice:
  - Split `StorageMonitor` internals into `AmountIndex`, `DirtyAccumulator`, and `StorageMonitorStats` while keeping
    the public facade and existing watcher / cached inventory behavior unchanged.
  - Replaced `NetworkStorage` mutation listener defensive copies with an identity `ListenerList` that supports removal
    during callback through tombstones and compaction.
  - Added cached `NetworkStorage` projection plans for priority groups / mounts and changed `StorageGraphProjection`
    to read those arrays instead of walking the priority map directly for each query.
  - Made projection priority ordering deterministic with explicit priority-path comparison instead of
    `IdentityHashMap` iteration order.
  - Replaced terminal serial bookkeeping with primitive fastutil maps and reusable dirty/craftable key sets.
  - Added `StorageAmounts` exact-key lookup and moved `ContainerMEMonitorable.getAvailableStack` plus finite
    `MEItemIO.getStoredItemsInSink` predicates away from complete-list reads.
  - Reused I/O Port transfer scratch collections for priority duplicate detection and complete-list transfer checks.
  - Kept addon repo migration out of scope for this AE2-core slice; ae2fc / ThE exact-delta contract adoption remains a
    follow-up audit item.
- Verification policy: `functionalTest` cannot be run in this environment. Use `compileJava`, `test`, and
  `compileFunctionalTestJava`; keep functional regression tests compileable for later execution elsewhere.
- Current verification:
  - `./gradlew compileJava`: passed.
  - `./gradlew test`: passed.
  - `./gradlew compileFunctionalTestJava`: passed.
  - `./gradlew spotlessJavaCheck`: passed.
  - `git diff --check`: passed.
