# Endless Paintings — Security & Codebase Audit

## 1. Overview & Architecture
- **Target:** Minecraft `1.21.1` · Fabric Loader `0.20.1` (`>=0.16.0`) · Fabric API `0.116.19+1.21.1` · Java `21` · Mod version `0.4.3`.
- **Dependencies:** Fabric API only (JUnit 5 for tests; no third-party runtime libraries).
- **Source Layout:** Split environment (`src/main` common/server, `src/client` client-only, 3 client-only mixins in `endless_paintings.client.mixins.json` for tooltip styling and actionbar callouts).
- **Core Mechanics:**
  - **Paint Studio (`EaselBlock` / `EaselBlockEntity` / `EaselMenu` / `EaselScreen`):** 2-block-tall easel with per-easel privacy (`PRIVATE` / `TRUSTED` / `PUBLIC`), server-authoritative pixel-paint fuel (`PaintBucketItem`), WIP drafts (`drafts/<uuid>.png`), and deduplicated world image storage (`WorldImageStorage`, SHA-256 keyed).
  - **Tracing Table (`TracingTableBlock` / `TracingTableMenu` / `TracingTableScreen`):** Client-side local image quantization (`ImageQuantizer`, 2–24 colors, `<=128×128`) creating a Paint-by-Numbers `UnfinishedPaintingItem` with `TracingTemplateData` and optional `ArtistPaletteItem` export.
  - **Copy Table (`CopyTableBlock` / `CopyTableMenu`):** Duplicates non-copy `CustomPaintingItem`s using Blank Canvas + Paint Bucket proportional to painted pixel count.
  - **Display & Gallery:** `CustomPaintingEntity` (wall-mounted, sanitized NBT), `DeskFrameBlock` (1×1 tabletop display), `GalleryLampBlock`, `GalleryPlaqueBlock` / `GalleryPlaqueBlockEntity` / `GalleryPlaqueScreen` / `GalleryPlaqueHud` (auto-centered wall nameplate with 2-cell `MAIN`+`EXTENSION` hitbox and 3-line curator note), `VelvetStanchionBlock` + `VelvetRopeSpanBlock` (catenary barrier ropes), `AlbumItem` (up to 16 paintings, signable), `AdminGalleryScreen` + `/endlesspaintings` commands.
  - **Image Streaming:** Flow-controlled, windowed S2C chunk transfer (`ImageTransferManager`, `<=24 KiB` chunks, ACK every 2 chunks, global/per-player caps, silent-client timeout) paired with client `ChunkReassembler` (SHA-256 verification), `ClientDiskCache`, and `ClientTextureCache` (LRU GPU budget).

---

## 2. Findings

### Critical
*No critical vulnerabilities confirmed.* Path traversal, SHA-256 hash validation, server-authoritative paint-cost enforcement, hopper/automation isolation (`WorldlyContainer` with `NO_AUTOMATION_SLOTS`), album/palette stack-count anti-dupe checks, and S2C chunk flow control are implemented and verified.

---

### High

#### H-1. Uncompressed 16 KiB `TracingTemplateData` Stored Directly in `ItemStack` Components (NBT / Sync Bloat)
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/data/TracingTemplateData.java:25-48`, `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:1164-1176`
- **Problem:** `TRACING_TEMPLATE` stores up to `128 × 128 = 16,384` raw bytes (`zoneIndices`) uncompressed directly inside the `UnfinishedPaintingItem` `DataComponent` (`Codec.BYTE_BUFFER` / `ByteBufCodecs.byteArray(MAX_PIXELS)`).
- **Practical Impact:** A single Shulker Box holding 27 max-size tracing canvases carries ~445 KiB of uncompressed component data; multiple shulkers in a chest, ender chest, or player inventory can exceed Minecraft's 2 MiB packet/chunk NBT limits, causing client disconnects or chunk serialization failures (contradicting `UnfinishedPaintingItem`'s design goal of keeping `ItemStack` NBT tiny).
- **Recommended Fix:** Store the quantized template on server disk alongside `drafts/<uuid>.png` (keyed by `DRAFT_ID`) and sync it on demand when the canvas is opened on an Easel, or at minimum RLE/deflate-compress the zone bytes and enforce a strict compressed size cap (e.g., `<= 2 KiB`) on the component.

#### H-2. `handleTracingCreate` Bypasses `createPermission`, Runs `ImageIO.write` on Server Main Thread, and Creates Unaccounted Draft Files
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:1110-1186`
- **Problem:**
  1. Unlike `handleSaveDraft` (`ModNetworking.java:456`) and `handleFinishPainting` (`ModNetworking.java:535`), `handleTracingCreate` does not check `hasCreatePermission(player)`.
  2. It allocates a `128×128` `BufferedImage` and runs `ImageIO.write(img, "PNG", baos)` synchronously on the server main thread on every packet (rate-limited only to 250 ms via `LAST_DRAFT_MS`).
  3. Every call generates a new `UUID` draft file on disk (`saveDraftToDiskAsync`) that is not charged against `perPlayerQuotaBytes` and remains on disk indefinitely when `draftRetentionDays == 0` (the default) if the player discards the item.
- **Practical Impact:** Any Survival player can bypass `OPERATORS`/`CREATIVE_ONLY` creation restrictions, induce main-thread tick spikes via repeated PNG encoding, and grow `<world>/endless_paintings/drafts/` up to `diskQuotaBytes + 16 MiB` regardless of per-player quota.
- **Recommended Fix:** Enforce `hasCreatePermission(player)`, use a dedicated rate-limit map, offload guide PNG encoding to `diskIoExecutor` (re-validating menu/slot state inside `server.execute`), and either defer disk draft creation until the player paints on an Easel or enforce per-player draft quotas.

---

### Medium

#### M-1. Synchronous Disk I/O and PNG Decoding on the Server Main Thread
- **Location:**
  - `src/main/java/ua/smokedev1/endlesspaintings/command/EndlessPaintingsCommand.java:209, 226`
  - `src/main/java/ua/smokedev1/endlesspaintings/menu/CopyTableMenu.java:148-153`
  - `src/main/java/ua/smokedev1/endlesspaintings/item/ArtistPaletteItem.java:101-106`
- **Problem:**
  - `/endlesspaintings ban` and `unban` call `storage.ban(...)` / `storage.unban(...)` synchronously on the server thread (acquiring `WorldImageStorage`'s `synchronized` monitor and writing `banned.json`), whereas `ModNetworking.handleAdminAction` (`ModNetworking.java:843-876`) offloads these to `diskIoExecutor`.
  - `CopyTableMenu.resolvePaintCost` reads PNG files from disk and decodes them with `ImageIO.read` on the main thread when `paintedPixels < 0` (e.g., paintings created via `ACTION_GIVE_COPY` at `ModNetworking.java:884-891` or legacy worlds).
  - `ArtistPaletteItem.extractPaletteCached` reads and decodes PNGs synchronously on the main thread on right-click.
- **Practical Impact:** Server tick stalls on slow disks or monitor contention whenever `diskIoExecutor` is executing `storeIfAbsentDetailed` or `pruneDrafts`.
- **Recommended Fix:** Offload command `ban`/`unban` via `ModNetworking.submitDiskTask(...)`, populate `paintedPixels` when creating admin copies, and move palette extraction / legacy pixel counting off the main thread.

#### M-2. Client-Side Decompression Bomb / OOM Risk When Loading Local Images in `TracingTableScreen`
- **Location:** `src/client/java/ua/smokedev1/endlesspaintings/client/screen/TracingTableScreen.java:195-210`
- **Problem:** `loadLocalImage` verifies file size (`<= maxTracingFileMb`) and magic bytes (`detectFormat`), then calls `ImageIO.read(new ByteArrayInputStream(raw))` directly without checking pre-decode dimensions.
- **Practical Impact:** A small, highly compressed PNG/JPEG with extreme dimensions (e.g., `20000×20000` in <100 KiB) passes the file-size check and attempts to allocate >1.5 GiB during decode, crashing the client JVM with `OutOfMemoryError`.
- **Recommended Fix:** Inspect `reader.getWidth(0)` and `reader.getHeight(0)` via `ImageReader` before `reader.read(0)` (reusing `ImageValidatorAndEncoder`'s dimension/pixel/heap checks) and reject oversized images with an error status.

#### M-3. Unbounded GPU Texture Retention & Cross-Dimension `BlockPos` Collision in `ClientEaselDraftCache`
- **Location:** `src/client/java/ua/smokedev1/endlesspaintings/client/texture/ClientEaselDraftCache.java:29-61, 87-109`
- **Problem:** `drafts` and `artworkHashes` are keyed solely by `BlockPos` (no dimension key) and are never evicted on chunk unload, LRU cap, or dimension change—only on full server disconnect. Additionally, `NativeImage.read(...)` executes synchronously on the client render thread in `onSyncOnRenderThread`.
- **Practical Impact:** Long multiplayer sessions visiting many easels accumulate unreleased `DynamicTexture`s; easels at the same coordinates in different dimensions overwrite each other's cached draft and collide on `dynamic/easel_draft_<x>_<y>_<z>`.
- **Recommended Fix:** Key entries by `(ResourceKey<Level>, BlockPos)` (or clear on dimension change), enforce a bounded LRU cap (e.g., 64 entries) that closes evicted textures, and decode `NativeImage` on a worker thread before GPU upload.

#### M-4. ~~Per-Frame Full-Canvas Pixel Rescans in `EaselScreen`~~ *(Resolved)*
- **Status:** Fixed via single-pass cached `cachedZoneRem` array in `EaselScreen.ensureTracingCountsFresh(...)` invalidated only on canvas/template changes.

#### M-5. Main-Thread Synchronous Disk Fallback on `diskIoExecutor` Queue Saturation
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:390-393, 449-452`
- **Problem:** When the shared 2-thread `diskIoExecutor` (256-task `ArrayBlockingQueue`) rejects a task, `saveDraftToDiskAsync` and `loadUnfinishedDraftIntoEasel` fall back to running `write.run()` / `load.run()` synchronously on the server main thread.
- **Practical Impact:** Under concurrent image-transfer ticks and player burst activity, disk I/O spills directly onto the server main thread.
- **Recommended Fix:** Separate periodic `ImageTransferManager.tick()` and chunk ACKs from draft persistence (dedicated bounded executor or per-UUID coalesced draft queue) so transfer load cannot force draft I/O onto the main thread.

---

### Low

#### L-1. `ArtistPaletteItem` Inventory Right-Click Gives Misleading Client Feedback When Server Copy Fails
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/item/ArtistPaletteItem.java:155-195`
- **Problem:** `overrideStackedOnOther` and `overrideOtherStackedOnMe` always play `SoundEvents.DYE_USE` and return `true` on the client even if the painting's image is missing or banned on the server (where `copyPaletteFromPainting` returns `false`).
- **Practical Impact:** Minor UX confusion when attempting to sample a palette from a painting whose image is unavailable on the server.
- **Recommended Fix:** Play the sound server-side via `player.level().playSound(null, ...)` only when `copyPaletteFromPainting` succeeds.

#### L-2. `EaselBlockEntity.canPlaceItem` Does Not Mirror `EaselMenu`'s Author-Only `CUSTOM_PAINTING` Rule
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/block/EaselBlockEntity.java:635` vs `src/main/java/ua/smokedev1/endlesspaintings/menu/EaselMenu.java:51-57`
- **Problem:** `EaselMenu` restricts inserting `CUSTOM_PAINTING` into `SLOT_INPUT` to non-copy originals authored by the player, whereas `EaselBlockEntity.canPlaceItem` accepts any `CUSTOM_PAINTING`. Currently mitigated by `NO_AUTOMATION_SLOTS` blocking vanilla hoppers, but third-party mods invoking `Container.canPlaceItem` directly could bypass the author check.
- **Recommended Fix:** Restrict `canPlaceItem(SLOT_INPUT, stack)` to `BLANK_CANVAS` and `UNFINISHED_PAINTING` (or validate `!data.copy()` at minimum).

#### L-3. Default `draftRetentionDays = 0` Disables Automatic Orphaned Draft Cleanup
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/config/ServerConfig.java:78`, `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:244-254`
- **Problem:** `draftRetentionDays` defaults to `0` (never prune). Abandoned `UnfinishedPaintingItem` drafts (especially those generated by the Tracing Table) accumulate indefinitely unless an operator manually invokes `/endlesspaintings prune-drafts` or edits the config.
- **Recommended Fix:** Consider a sensible non-zero default (e.g., `30` days) or document the manual pruning requirement clearly for server operators.

---

## 3. Review Coverage & Limitations
- **Reviewed:** `build.gradle`, `gradle.properties`, `fabric.mod.json`, `EndlessPaintingsMod`, `ServerConfig`, `ModNetworking`, `ImageTransferManager`, `WorldImageStorage`, `ImageValidatorAndEncoder`, `TracingTemplateData`, `TracingCreatePayload`, `PaintingData`, `EaselBlock`, `EaselBlockEntity`, `EaselMenu`, `CopyTableBlock`, `CopyTableMenu`, `TracingTableBlock`, `TracingTableMenu`, `DeskFrameBlock`, `VelvetRopeSpanBlock`, `RopeCollisionHelper`, `EndlessPaintingsCommand`, `AlbumItem`, `ArtistPaletteItem`, `CustomPaintingItem`, `PaintBucketItem`, `UnfinishedPaintingItem`, `EndlessPaintingsClient`, `EaselScreen`, `TracingTableScreen`, `CopyTableScreen`, `ClientImageManager`, `ClientTextureCache`, `ClientDiskCache`, `ChunkReassembler`, `ClientEaselDraftCache`, `ImageQuantizer`, `AtelierWidgets`, and all 3 client mixins (`GuiGraphicsTooltipMixin`, `GuiOverlayMessageMixin`, `TooltipRenderUtilMixin`).
- **Limitations:** Static code review only (no live fuzzing, dedicated-server multi-client soak testing, or third-party mod compatibility runtime testing was executed during this audit). No source files were modified.
