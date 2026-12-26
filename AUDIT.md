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

#### H-1. ~~Uncompressed 16 KiB `TracingTemplateData` Stored Directly in `ItemStack` Components~~ *(Resolved)*
- **Status:** Fixed in `TracingTemplateData.java` (`compressZones` / `decompressZones` with `"Z1"` Deflate header, strict `MAX_PIXELS` zip-bomb cap, and `MAX_SERIALIZED_ZONE_BYTES = 4096` guard in `ModNetworking.handleTracingCreate`). Legacy uncompressed templates remain readable.

#### H-2. ~~`handleTracingCreate` Bypasses `createPermission`, Runs `ImageIO.write` on Server Main Thread, and Creates Unaccounted Draft Files~~ *(Resolved)*
- **Status:** Fixed in `ModNetworking.handleTracingCreate`: enforces `hasCreatePermission(player)`, uses dedicated `LAST_TRACING_MS` (500 ms), offloads `BufferedImage`/`ImageIO.write` to `diskIoExecutor`, and re-validates menu/slot state inside `server.execute(...)` before consuming the Blank Canvas or writing the draft file.

---

### Medium

#### M-1. Synchronous Disk I/O and PNG Decoding on the Server Main Thread *(Partially Resolved)*
- **Resolved:** `/endlesspaintings ban` and `unban` in `EndlessPaintingsCommand.java` now offload disk writes via `ModNetworking.submitDiskTask(...)`.
- **Remaining:** `CopyTableMenu.resolvePaintCost` (legacy paintings with `paintedPixels < 0`) and `ArtistPaletteItem.extractPaletteCached` still read/decode on the server thread (bounded by 500 ms cooldown & 128-entry LRU cache).

#### M-2. ~~Client-Side Decompression Bomb / OOM Risk When Loading Local Images in `TracingTableScreen`~~ *(Resolved)*
- **Status:** Fixed via pre-decode `ImageReader.getWidth(0)` / `getHeight(0)` bounds (`<= 8192×8192`, `<= 32 MP`, `<= 25% maxMemory`) in `TracingTableScreen.decodeSafeLocalImage(...)`.

#### M-3. ~~Unbounded GPU Texture Retention & Cross-Dimension `BlockPos` Collision in `ClientEaselDraftCache`~~ *(Resolved)*
- **Status:** Fixed in `ClientEaselDraftCache.java` with dimension-scoped `DraftKey(dimensionId, pos)` and a bounded LRU `LinkedHashMap` (`MAX_CACHED_DRAFTS = 64`) that closes evicted `DynamicTexture`s.

#### M-4. ~~Per-Frame Full-Canvas Pixel Rescans in `EaselScreen`~~ *(Resolved)*
- **Status:** Fixed via single-pass cached `cachedZoneRem` array in `EaselScreen.ensureTracingCountsFresh(...)` invalidated only on canvas/template changes.

#### M-5. Main-Thread Synchronous Disk Fallback on `diskIoExecutor` Queue Saturation
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:390-393, 449-452`
- **Problem:** When the shared 2-thread `diskIoExecutor` (256-task `ArrayBlockingQueue`) rejects a task, `saveDraftToDiskAsync` and `loadUnfinishedDraftIntoEasel` fall back to running `write.run()` / `load.run()` synchronously on the server main thread.
- **Practical Impact:** Under concurrent image-transfer ticks and player burst activity, disk I/O spills directly onto the server main thread.
- **Recommended Fix:** Separate periodic `ImageTransferManager.tick()` and chunk ACKs from draft persistence (dedicated bounded executor or per-UUID coalesced draft queue) so transfer load cannot force draft I/O onto the main thread.

---

### Low

#### L-1. ~~`ArtistPaletteItem` Inventory Right-Click Gives Misleading Client Feedback When Server Copy Fails~~ *(Resolved)*
- **Status:** Fixed in `ArtistPaletteItem.java` — `SoundEvents.DYE_USE` is now played server-side only when `copyPaletteFromPainting` succeeds.

#### L-2. ~~`EaselBlockEntity.canPlaceItem` Does Not Mirror `EaselMenu`'s Author-Only `CUSTOM_PAINTING` Rule~~ *(Resolved)*
- **Status:** Fixed in `EaselBlockEntity.java` (`canPlaceItem` now rejects copied paintings in `SLOT_INPUT`). Also added `PushReaction.DESTROY` on `ModBlocks.GALLERY_PLAQUE` to prevent piston separation of `MAIN`/`EXTENSION`.

#### L-3. Default `draftRetentionDays = 0` Disables Automatic Orphaned Draft Cleanup
- **Location:** `src/main/java/ua/smokedev1/endlesspaintings/config/ServerConfig.java:78`, `src/main/java/ua/smokedev1/endlesspaintings/network/ModNetworking.java:244-254`
- **Problem:** `draftRetentionDays` defaults to `0` (never prune). Abandoned `UnfinishedPaintingItem` drafts (especially those generated by the Tracing Table) accumulate indefinitely unless an operator manually invokes `/endlesspaintings prune-drafts` or edits the config.
- **Recommended Fix:** Consider a sensible non-zero default (e.g., `30` days) or document the manual pruning requirement clearly for server operators.

---

## 3. Review Coverage & Limitations
- **Reviewed:** `build.gradle`, `gradle.properties`, `fabric.mod.json`, `EndlessPaintingsMod`, `ServerConfig`, `ModNetworking`, `ImageTransferManager`, `WorldImageStorage`, `ImageValidatorAndEncoder`, `TracingTemplateData`, `TracingCreatePayload`, `PaintingData`, `EaselBlock`, `EaselBlockEntity`, `EaselMenu`, `CopyTableBlock`, `CopyTableMenu`, `TracingTableBlock`, `TracingTableMenu`, `DeskFrameBlock`, `VelvetRopeSpanBlock`, `RopeCollisionHelper`, `EndlessPaintingsCommand`, `AlbumItem`, `ArtistPaletteItem`, `CustomPaintingItem`, `PaintBucketItem`, `UnfinishedPaintingItem`, `EndlessPaintingsClient`, `EaselScreen`, `TracingTableScreen`, `CopyTableScreen`, `ClientImageManager`, `ClientTextureCache`, `ClientDiskCache`, `ChunkReassembler`, `ClientEaselDraftCache`, `ImageQuantizer`, `AtelierWidgets`, and all 3 client mixins (`GuiGraphicsTooltipMixin`, `GuiOverlayMessageMixin`, `TooltipRenderUtilMixin`).
- **Limitations:** Static code review only (no live fuzzing, dedicated-server multi-client soak testing, or third-party mod compatibility runtime testing was executed during this audit). No source files were modified.
