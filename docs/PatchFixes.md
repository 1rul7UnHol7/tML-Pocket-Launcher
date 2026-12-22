# PatchFixes (`C:\MTPort-preview\external\tML-Pocket-Patches`)

> **Original audit baseline:** `C:\MTPort-preview\external\tML-Pocket-Patches` (`preview` @ `2f6bc31` + uncommitted WIP) inside `C:\MTPort-preview` (`preview` @ `ad5c7c38`).
> **Verified patch revision** [`86b21170333d7ee53b99d87206ed4825aa10532c`](https://github.com/Khuraie/tML-Pocket-Patches/commit/86b21170333d7ee53b99d87206ed4825aa10532c) on `preview`
> **Created:** 2026-12-21
> **Rules:**
> - Keep edits scoped to `C:\MTPort-preview` / `external/tML-Pocket-Patches`.
> - Ask before committing, pushing, publishing APKs, or installing on a device.
> - Mark items `[x]` only after audit findings are resolved and verified.

---

## Items

### `[x]` PF-1. Fix Calamity `DrawParticleCollectionFast` crash on Save & Exit — `[P0 · Crash]`
- **Status:** Resolved, including Audit #2. The tests race both shader dictionary levels against clears and exercise the invalidated-enumerator fallback.
- **Evidence:** `tML-crash-319abec5-d053-4323-8f8e-0ba5069b733b_(1).zip` (`0.2.1.36`, Xiaomi 2412DPC0AG / Mali-G720 / .NET 11):
  `System.InvalidOperationException: Enumeration has either not started or has already finished.` at `Dictionary<,>.Enumerator.IDictionaryEnumerator.get_Key()` inside `CalamityPerfPatch.DrawParticleCollectionFast` right after `Saving modded world data`.
- **Files:**
  - `external/tML-Pocket-Patches/Game/Performance/CalamityPerfPatch.cs` (`ParticleSyncLock`, `OnParticleHandlerWorldUnload`, `TrySnapshotBlendLists`, `TrySnapshotShaderLists`, `DrawParticleCollectionFast`, `DrawParticlesWithShadersFast`, `OnParticleHandlerUpdate`, `ResetState`)
  - `external/tML-Pocket-Patches/Tests/Program.cs` (`TestCalamityParticleSnapshotConcurrentClear`)
- **Root cause:** `WorldGen.SaveAndQuitCallBack` runs `SystemLoader.OnWorldUnload()` on a `.NET TP Worker` thread after setting `Main.gameMenu = true`. `CalamityMod.Particles.GeneralParticleHandler.OnWorldUnload()` calls `.Clear()` on `particlesToDraw`, `particlesToDraw_Pixelated`, and `particlesToDraw_CustomShader` while the main thread is still inside `Main.DoDraw` → `DrawBackgroundBlackFill` → `DrawParticleCollectionFast`. Resetting `_count = 0` between `MoveNext()` and `IDictionaryEnumerator.Key` trips `_index == _dictionary._count + 1` (`1 == 0 + 1`) and crashes the engine.
- **Fix:** Synchronize `GeneralParticleHandler.OnWorldUnload` with `ParticleSyncLock`; snapshot dictionary entries into reusable scratch lists under the lock (with an `InvalidOperationException` fallback) before releasing the lock to draw; guard `SpriteBatch.Begin`/`End` with `try`/`finally`; guard `OnParticleHandlerUpdate` under the same lock.
- **Initial checks:** `MobileLauncher.slnx` Release build (0 warnings/0 errors), `MobileLauncher.Patches.Tests` (741/741 passed), `scripts/checks/ModCompatibility` (2,547/2,547 passed).

### `[x]` PF-2. Fix Champion of Cosmos / Fargo `Main.OnPreDraw` dangling render target wipe — `[P0 · Rendering Bug]`
- **Status:** Resolved, including Audits #1 and #3. The cadence and lighting-only paths select a single owner and report the restore match separately.
- **Evidence:** `tML-game-4367265694735084143.zip` (`0.2.1.36`, Meizu Lucky 08 / Adreno 710 / GLES 3.2, `rtCadence=2`, `empty=l`, `filterBypass=on`, `FargowiltasSouls` v2.0.0.5) + decompiled `FargowiltasSouls.dll` v2.0.0.5 and `tModLoader.dll`.
- **Files:**
  - `external/tML-Pocket-Patches/Game/Performance/RenderTargetCachePatch.cs` (`DeviceRenderTargetCountRef`, `TryPatchDoDrawBackBufferRestore`, `EnsureBackBufferBound`)
  - `external/tML-Pocket-Patches/Tests/Program.cs` (`TestDoDrawBackBufferRestoreBeforeClear`)
- **Root cause:** Six Fargo's Souls `Main.OnPreDraw` renderers — including Champion of Cosmos's `EridanusDeathrayRenderer.PrepareDeathrayTarget` and `BlackHoleRenderer.PrepareBlackHoleTarget`/`PrepareOverHoleTarget` (plus `FlameFieldRenderer`, `SceneDarknessRenderer`, `ShockwaveRenderer`, `ScreamParticleRenderer`) — bind their offscreen `RenderTarget2D` and never call `GraphicsDevice.SetRenderTarget(null)`. Vanilla Terraria masks this because one round-robin `RenderTiles`/`RenderWalls`/`RenderBackground`/`RenderWater` pass runs every frame and ends with `SetRenderTarget(null)`. When `RenderTargetCachePatch` parks `Main.renderCount = -1` or skips an empty `RenderWater` pass (`~62.5%` of gameplay frames), nothing unbinds the mod target before `Main.DoDraw` runs `GraphicsDevice.Clear(Color.Black)`:
  1. `Clear(Color.Black)` wipes `OverHoleTarget` / `DeathrayTarget` to opaque black `(0,0,0,255)` (breaking `BlackHoleDistortion` and erasing beams).
  2. When no screen filter is active (`FilterBypass`), `BeginCapture` does not run, so the entire world and UI draw into `DeathrayTarget` instead of the backbuffer (flickering/black frames and GLES texture feedback when `DrawDeathrayTarget` samples `DeathrayTarget`).
- **Fix:** Inject `EnsureBackBufferBound(GraphicsDevice)` right before `GraphicsDevice.Clear(Color.Black)` in `Main.DoDraw` to call `gd.SetRenderTarget(null)` whenever `renderTargetCount > 0`.
- **Initial checks:** `TestDoDrawBackBufferRestoreBeforeClear` confirmed exact 1-site IL match on real `Terraria.Main.DoDraw` (741/741 tests passed).

---

## Audit (2026-12-21)

**What this change does:** Adds thread synchronization and safe snapshots around Calamity's particle draw/update/world-unload collections, and restores the backbuffer before `Main.DoDraw` clears the screen so skipped tile/water render-target passes cannot leave a mod's `OnPreDraw` render target bound.

**Load assumed:** Single-player and hosted mobile Android sessions (`60–120 FPS`, `FargowiltasSouls` v2.0.0.5 + `CalamityMod` v2.2.4, CoreCLR 10/11, OpenGL ES 3.2 and Vulkan).

### Resolved blocking finding

1. **`LightingBudgetPatch` still parks `Main.renderCount = -1` with no backbuffer restore when `RenderTargetCadence == 0`** (`Game/Performance/RenderTargetCachePatch.cs:L124-129`, `Game/Performance/LightingBudgetPatch.cs:L219-226`)
   - **What this is:** `RenderTargetCachePatch` only installs `TryPatchDoDrawBackBufferRestore` when `config.RenderTargetCadence > 0`.
   - **Problem:** When `RenderTargetCadence` is `0` (disabled) and `LightingUpdateBudget >= 2` (or `thermalStep=on`), `LightingBudgetPatch.OnDoLightTiles` still sets `Main.renderCount = -1` on throttled frames, skipping every vanilla `Render*()` pass without `EnsureBackBufferBound` installed.
   - **Fix:** Install the `Main.DoDraw` backbuffer-restore IL edit whenever either `RenderTargetCachePatch` or `LightingBudgetPatch` can park `Main.renderCount` (e.g., expose `RenderTargetCachePatch.InstallBackBufferRestore(created)` and call it from `LightingBudgetPatch.Install` when `!RenderTargetCachePatch.IsRoundRobinManaged`, or install it once in `RenderTargetCachePatch` whenever either feature is active).
   - **If we skip it:** Any player running with `RenderTargetCadence = 0` and `LightingUpdateBudget >= 2` (or thermal step-down) still hits the Champion of Cosmos / Fargo black-screen and wiped-beam bug.

### Resolved test and diagnostic findings

2. **`TrySnapshotShaderLists` has no regression test** (`Game/Performance/CalamityPerfPatch.cs:L680-718`, `Tests/Program.cs:L943-996`)
   - **What this is:** `TrySnapshotShaderLists` is the two-level dictionary snapshot (`Effect -> BlendState -> List`) used by `DrawParticlesWithShadersFast` to prevent the same `OnWorldUnload` race on `particlesToDraw_CustomShader`.
   - **Problem:** `TestCalamityParticleSnapshotConcurrentClear` only exercises `TrySnapshotBlendLists`, leaving the nested shader-dictionary snapshot and its `InvalidOperationException` fallback untested.
   - **Fix:** Add a concurrent clear/read test for `TrySnapshotShaderLists` in `TestCalamityParticleSnapshotConcurrentClear` using `RuntimeHelpers.GetUninitializedObject(typeof(Effect))` as the key.
   - **If we skip it:** A regression in custom-shader particle snapshotting would not fail the test suite.

3. **Silent failure if `TryPatchDoDrawBackBufferRestore` matches 0 sites** (`Game/Performance/RenderTargetCachePatch.cs:L267-274`)
   - **What this is:** `TryPatchDoDrawEmptyTargets` sums the counts from `backgroundTarget`, `waterTarget`, and `TryPatchDoDrawBackBufferRestore`, returning `patched > 0`.
   - **Problem:** Because the first two matches already make `patched == 2`, a mod IL edit or future tML change that breaks the 3-instruction `get_GraphicsDevice -> Color.get_Black -> Clear` pattern causes `TryPatchDoDrawBackBufferRestore` to silently return `0` while startup still logs `compositeSkip=2/2`.
   - **Fix:** Track the backbuffer-restore match separately and log its active/skipped status (e.g., `backbufferRestore=on/off` in `[MobilePerfRenderTarget] Active:`).
   - **If we skip it:** If an external ILHook breaks the match later, the Champion of Cosmos bug returns with zero hint in the game log.

### Verdict

**All three audit findings passed the host regression suite.**

**Not checked:** On-device Android gameplay (Champion of Cosmos on Adreno 710 GLES + Vulkan, and Calamity Save & Exit on Mali-G720 / .NET 11) has not been run yet.

---

## Verification summary

Both Release builds finished with zero warnings and errors in the audit and P0 run and again after P1. The patch suite passed 770 checks after the first batch and 796 after the second. All 2,549 ModCompatibility checks passed both times. The tests use the local tModLoader and FNA references. Android gameplay and frame rates remain unmeasured.

### P2 verification for preview 0.2.1.40

After the self-audit, the Release builds of `MobileLauncher.slnx` and the patch tests at `86b2117` each finished with zero warnings and errors. All 892 patch checks and 2,549 ModCompatibility checks passed. ModConfigRegression, GameplayInput (including the simulated I/O retry) and all four PeTextures cases also passed.

The ARM64 preview APK (version code `1040488`) passed `apksigner` v3 verification with the same certificate as 0.2.1.39, `check-apk.ps1` and a separate `check-runtime-assets.py` run. All 35 payload hashes matched the manifest and the packaged patch DLL matched the tested assembly. Gradle reported nine warnings in unchanged Kotlin files.

The audit covered target ownership and discard behavior, shader and texture state, thread access during world unload, and per-frame allocations. The tests exercise managed FNA and tModLoader behavior and inspect compiled hooks. No Android or MuMu run was performed. FPS and live GLES output remain unmeasured. The main performance tradeoffs are an extra native copy on previously direct scaled frames, live NPC scans on misses and an idle check across chest slots.

## Full Patch Scan Findings (2026-12-21)

Full read-only audit of `external/tML-Pocket-Patches/Game/Performance/` (+ `Game/Rendering/FullscreenPresentPatch.cs`), cross-checked against `PerfConfig.cs`, `PerfPatchManager.cs`, `build/game-references/tModLoader.dll`, and `CalamityMod.dll` v2.2.4. False positives (`TilePaintFastPathPatch` tree indices, `RenderHotPathPatch` `ChatManager` scale², `ApplyFlamethrowerBackpack` on Calamity 2.2.4) were verified and excluded.

### P0 — Default-On Missing Effects, Flickering, Crashes & GPU Corruption

#### `[x]` PF-3. Destructive dust/gore culling and `maxDustToDraw` freezing newer particles — `[P0 · Missing Effects]`
- **Verification** The real NewDust IL matched the viewport guard. Sparse slot and burst tests cover 600, 2,000 and 3,500 particles. The draw hook calls tML’s scaled frame bounds.
- **Gate:** Default-on in all presets (`OffscreenDustCulling`, `OffscreenGoreCulling`, `MaxActiveDustBudget`: 600 low / 2000 rec / 3500 high / 6000 flagship; `ThermalStepDownMode`).
- **Files:** `Game/Performance/ParticleBudgetPatch.cs:379-574, 636-645`
- **Root cause:**
  1. `OnNewDust` / `OnNewGore` return dummy slots (`Main.maxDust` / `Main.maxGore`) outside 480px (240px low-end). Mods spawning at `(0,0)` / dummy coords and setting `d.position` afterward lose all dust; modded dust (`>= DustID.Count`) never gets `SpecialDustCullMargin` (1080px).
  2. `OnUpdateDust` deactivates dust outside 480px/240px ignoring `scale`/`velocity`; `OnGoreUpdate` deactivates gore outside 640px/400px and skips `orig` with `timeLeft -= 2` in 320–640px; `ShouldDrawGore` hardcodes `128×128`.
  3. `OnDoUpdateInWorld` lowers `Main.maxDustToDraw` (2000 / 1000 throttled / 600 low / 300 throttled) while `Dust.NewDust` still allocates up to 6000 — slots `>= maxDustToDraw` freeze completely and never draw, dropping newer Calamity/Infernum/Fargo/NoxusBoss trails and telegraphs.
- **Perf impact:** **Medium risk if done naively** (disabling dust/gore budgets altogether hurts low-end bullet-hell FPS). **Zero-regression fix:** keep draw-time culling, fix `(0,0)` dummy-spawn + modded-dust margin in `OnNewDust`, derive gore draw bounds from texture × `scale`, and enforce the budget by **evicting/capping at spawn time** rather than lowering `Main.maxDustToDraw` below `Dust.NewDust`'s allocation range (same 600/2000/3500 active cap, zero frozen/hidden slots).

#### `[x]` PF-4. Projectile visual culling tightens below vanilla fluff (400px < 480px), dropping boss beams/trails — `[P0 · Missing Effects]`
- **Verification** Tests cover the 480 px minimum, larger vanilla margins, fractional scale and an actual PreDraw override.
- **Gate:** Default-on in all presets (`OffscreenVisualDrawCulling = true`).
- **Files:** `Game/Performance/ParallelAndLockPatch.cs:1081-1129, 1188-1237`
- **Root cause:** `ComputeEffectiveProjectileDrawMargin` clamps ordinary projectiles to `400px` (tighter than vanilla `DrawScreenCheckFluff = 480`) and `ShouldDrawProjectile` ignores `proj.scale < 2f`. Modded boss beams, deathrays, telegraphs, whips, and procedural vertex-strip trails with small hitboxes and custom `PreDraw` disappear whenever `proj.position` is >400px offscreen even while spanning the screen.
- **Perf impact:** **Negligible with targeted fix.** Keep culling active on vanilla and non-`PreDraw` projectiles; only raise the floor from `400px` back to vanilla `480px` (`DrawScreenCheckFluff`), account for `proj.scale`, and exempt modded projectiles (`type >= ProjectileID.Count`) that actually override `PreDraw`.

#### `[x]` PF-5. `EntityReplayPatch` caches `k == 0` draws, hiding culled entities and flickering procedural/primitive mod VFX — `[P0 · Missing/Flickering Effects]`
- **Verification** Regression tests reject empty captures and recognize manual trails. The replay key checks projectile appearance and zoom.
- **Gate:** Default-on in `rec`/`high`/`flagship` (`ReplayEntityDraws = true`, active at >60 FPS / uncapped / `HighFPSSupport`).
- **Files:** `Game/Performance/PerfFixes/EntityReplayPatch.cs:489-765`
- **Root cause:** `FinishEntityRecord` marks `shot.Valid = true` even when `k == 0` sprites were emitted and `_appliedDraws` did not change. Entities culled on frame 1 of a tick stay invisible for the entire tick even after camera pan; mods queueing Luminance/Calamity/NoxusBoss/Infernum primitives/pixelation in `PreDraw`/`PostDraw` without `SpriteBatch` or `ApplySamplers` flicker at 60 Hz or vanish. Also ignores manual `oldPos` trails when `TrailingMode < 0` and omits `scale`/`alpha`/`frame`/`direction`/`spriteDirection`/`Zoom` from cache validation.
- **Perf impact:** **Zero regression** (only stops falsely caching `k == 0` empty/procedural draws; normal multi-sprite `SpriteBatch` entities still replay at full speed). **Fix direction:** Never cache/replay shots with `k == 0`, check `oldPos[0] != Vector2.Zero` instead of `TrailingMode`, and include `scale`/`alpha`/`frame`/`direction`/`spriteDirection`/`Zoom` in the cache key.

#### `[x]` PF-6. `LuminancePerfPatch` particle `OnWorldUnload` vs `OnDrawParticles` concurrent crash race — `[P0 · Crash]`
- **Verification** A copied bucket survives a clear and the next snapshot drops the previous entries. Manual rendering and unload use the same lock.
- **Gate:** Default-on in all presets (`HotLoopPooling = true`).
- **Files:** `Game/Performance/LuminancePerfPatch.cs:1632-1682, 1725-1747`
- **Root cause:** Same Save & Exit TP-worker vs main-thread race as `PF-1`: `OnParticleWorldUnload` clears `_manualDrawCollections` and `_manualRenderers[type].Particles` without locking while `OnDrawParticles` iterates `DrawCollectionsByBlendState` (`for i < count` without bounds re-check) and `_manualRenderers`.
- **Perf impact:** **Zero regression** (one uncontended lock + reusable scratch snapshot per blend bucket, `<5 µs`). **Fix direction:** Mirror `PF-1` (shared lock + snapshot lists + `try`/`finally` around `sb.End()`) across Luminance `ParticleManager` update/draw/unload.

#### `[x]` PF-7. `LazyTexturesPatch` skips `VertexTextures` pre-resolve (`GL_TEXTURE0` clobber) and publishes stand-ins before registration — `[P0 · GPU State Corruption]`
- **Verification** Compiled hook checks cover dirty vertex and pixel samplers and registration before publication.
- **Gate:** Default-on in all presets (`LazyTextures = true`).
- **Files:** `Game/Performance/PerfFixes/LazyTexturesPatch.cs:236-256, 500-538, 716-723`
- **Root cause:**
  1. `PreResolveSamplers` only scans `gd.Textures`, never `gd.VertexTextures`. A deferred stand-in bound to a vertex sampler resolves mid-`ApplySamplers`, calling `OPENGL_CreateTexture2D` which overwrites `GL_TEXTURE0` without marking `modifiedSamplers[0] = true`.
  2. `TryDefer` calls `SubmitLoadedContentFast(asset, standIn, ...)` *before* inserting `standIn` into `StandIns`, updating `_unresolvedStandInCount`, and calling `SetAssetWaitFast` — concurrent binds draw the 1×1 transparent `_sentinelTexture`.
- **Perf impact:** **Zero regression** (`modifiedVertexSamplers` is a 4-bool check, zero cost when clean; `TryDefer` reorder is free). **Fix direction:** Pre-resolve dirty `gd.VertexTextures` in `PreResolveSamplers` and dirty `modifiedSamplers[0]` on any resolution; register `StandIns`/`_unresolvedStandInCount`/`SetAssetWaitFast` *before* `SubmitLoadedContentFast`.

#### `[x]` PF-8. Projectile shader-bucketing reorders dyed draws & caps at 1000; Calamity liquid light skipped on tiles — `[P0 · Layering & Lighting]`
- **Verification** Checks cover one ordered projectile loop and liquid emission on nonempty liquid cells. Compared the loop with Main.DrawProjectiles.
- **Gate:** Always-on when `mobile-perf` active (`EntityAndLightingFastPathPatch`) / default-on all presets (`ParallelAndLockPatch`).
- **Files:** `Game/Performance/EntityAndLightingFastPathPatch.cs:605-681`, `Game/Performance/ParallelAndLockPatch.cs:1690-1723, 2070-2075`
- **Root cause:**
  1. `TryFastDrawProjectiles` draws all unshaded projectiles first and sorts shaded ones by shader ID, breaking vanilla index draw order between dyed and undyed projectiles, and caps iteration at `ShadedProjIndices.Length` (1000).
  2. `TileLightScanner` fast path only calls Calamity's `SpecialLiquidDrawingSystem.ApplyLiquidEmit` when `!hasTile && liquidAmount > 0`, dropping liquid emission lighting on submerged platforms, plants, coral, furniture, and actuated blocks.
- **Perf impact:** **Zero regression** (dyed projectiles are rare, adjacent batching keeps the win without breaking z-order; `ApplyLiquidEmit` still only runs on tiles with `liquidAmount > 0`). **Fix direction:** Only batch adjacent projectiles with matching shader ID (or guard behind opt-in) and fall back when `Main.maxProjectiles > 1000`; drop the `!hasTile` guard on `useDelegateLiquids`.

---

### P1 — Default-On Visual, Shader, Liquid, Mod & UI Abnormalities

#### `[x]` PF-9. Liquid dry-skip hides Shimmer, clobbers `WaterShaderData` RT & misses SP liquid edits — `[P1 · Missing Liquids]`
- **Verification** Independent renderer visibility and both distortion clears are covered. Verified the PlaceLiquid signature and inspected the full Shimmer scan.
- **Gate:** Default-on in all presets (`HotLoopPooling = true`).
- **Files:** `Game/Performance/EngineFastPathPatch.V4.cs:560-627, 899-906, 1213-1328, 1420-1536`
- **Root cause:**
  1. `ViewportHasAnyLiquid` short-circuits on the first normal water tile when `!mayHaveShimmer`, leaving `hasShimmer = false` so `OnLiquidDrawShimmer` silently skips Shimmer visible near screen edges, via zoom/binoculars, or right after teleport.
  2. `OnWaterShaderPreDraw` trusts stale `_liquidViewportHasAny` (runs before `RenderWater` and is skipped on cached RT frames), clears `_distortionTarget` without clearing `_distortionTargetSwap`, and unconditionally calls `gd.SetRenderTarget(null)` clobbering any bound RT.
  3. SP/host direct liquid mutations (`SquareTileFrame` / `PlaceLiquid` with `numLiquid == 0`) don't bump `_liquidMutationEpoch`, staying invisible up to 15 ticks; dry flags are global rather than per-`LiquidRenderer`.
- **Fix direction:** Scan until both `hasNormal && hasShimmer` (remove `!mayHaveShimmer` short-circuit); check `SceneMetrics` + save/restore previous RT + clear `rtSwap` in `OnWaterShaderPreDraw`; bump `_liquidMutationEpoch` on `SquareTileFrame`/`PlaceLiquid` and scope dry flags per renderer.

#### `[x]` PF-10. Infinite SP dry-viewport RT cache hides unframed tile/wall edits; water behind half-blocks skipped — `[P1 · Missing Tiles/Liquids]`
- **Verification** Tests cover single-player and multiplayer cache expiry, mutation invalidation and liquid behind a half-block.
- **Gate:** Default-on in all presets (`RenderTargetCadence`, `TileBatching`).
- **Files:** `Game/Performance/RenderTargetCachePatch.cs:524-547, 935-951`, `Game/Performance/WorldRenderFastPathPatch.cs:491-495`
- **Root cause:**
  1. `CanReuseViewportTileScanCache` has no TTL in SP (`netMode != 1`) when `numLiquid == 0`, so direct `Main.tile[x,y]` edits (arena spawns, silent liquid/wall edits) stay invisible indefinitely until camera movement crosses a tile boundary.
  2. `OnDrawLiquidBehindTiles` skips tiles with `blocksWater[type] && tile.Slope == SlopeType.Solid` without checking `!tile.IsHalfBlock` (half-blocks have `Slope == Solid`), hiding liquid behind hammered half-blocks.
- **Fix direction:** Apply a bounded TTL (e.g., 15 ticks) in SP when any clean-empty flag is active; add `&& !tile.IsHalfBlock` in `OnDrawLiquidBehindTiles`.

#### `[x]` PF-11. Stale GPU state in `GpuBandwidthFastPathPatch` and `ShaderWarmupPatch` — `[P1 · Stale GPU State]`
- **Verification** Checks inspect target, viewport and scissor reads, effect pass tracking and warmup sampler restoration. Native state still needs device testing.
- **Gate:** Always-on (`GpuBandwidthFastPathPatch`) / default-on on cold stamp (`ShaderWarmupPatch`).
- **Files:** `Game/Performance/GpuBandwidthFastPathPatch.cs:626-685`, `Game/Performance/ShaderWarmupPatch.cs:520-549, 674-712, 892-955`
- **Root cause:**
  1. `TryFastSkipApplyState` only checks `rtBound` (`renderTargetCount > 0`), missing RT-to-RT height/instance changes (GLES `glScissor` Y-flip depends on RT height), `ScissorRectangle` changes, and native MojoShader `state_changes` inside `.fx` passes.
  2. `StepWarmup` binds its 4×4 `_target` over any active `prevTargets` (wiping `DiscardContents` `OnPreDraw` RTs), nulls `Textures[0..3]` without restoring them, leaves samplers `4..15` / vertex samplers / native `.fx` state dirty, and leaves `Main.pixelShader` bound.
- **Fix direction:** Invalidate `_lastRasterDevice` when RT instance/height or `ScissorRectangle` changes (and after `.fx` passes); bail out of `StepWarmup` if `prevTargets.Length > 0` and restore all touched textures/samplers/shader state.

#### `[x]` PF-12. Over-aggressive offscreen draw, lighting, wave-mask, particle & sky skips — `[P1 · Missing Effects]`
- **Verification** Tests cover custom item drawing, the three lighting areas and an active underground sky. Wave uploads track renderer identity as well as generation.
- **Gate:** Default-on (`OffscreenVisualDrawCulling`) / always-on when `mobile-perf` active.
- **Files:** `Game/Performance/EntityHookDispatchPatch.cs:399-432, 673-713`, `Game/Performance/EntityAndLightingFastPathPatch.cs:336-367, 454-505, 538-567`, `Game/Performance/SimulationAndWorldFastPathPatch.cs:780-799`, `Game/Performance/ParticleBudgetPatch.cs:493-521`, `Game/Performance/ParallelAndLockPatch.cs:1293-1327`
- **Root cause:**
  1. `OnNpcDrawEffects` skips `ModNPC`/`GlobalNPC.DrawEffects` outside 520px/320px for worm segments linked via `ai[]` (not `realLife`) and scaled non-bosses.
  2. `TryFastDrawItems` culls dropped items >256px by unscaled hitbox, dropping oversized items and modded loot beams/pillars (`PreDrawInWorld`/`PostDrawInWorld`).
  3. `OnAddLight` drops dynamic lights outside lagged `_activeProcessedArea ± 40` tiles during fast dashes, teleports, or zoom-outs.
  4. `waveMaskGate` shares one static `_waveMaskGeneration` across all `LiquidRenderer` instances.
  5. `TrySkipDrawSurfaceBG` skips `SkyManager.Instance.DrawToDepth` and modded underground boss skies/overlays below `worldSurface + 400px`.
  6. `OnParticleRendererDraw` / `OnParticleRendererDrawVisualCull` point-cull `ABasicParticle` ignoring scale/size, clipping large flares/rings.
- **Perf impact:** **Negligible with targeted fix.** Keep offscreen culling on normal vanilla entities; only include `scale` + exempt custom `PreDrawInWorld` items / active `SkyManager` skies / custom `ABasicParticle` subclasses, union `_workingProcessedArea` + live viewport in `OnAddLight` (4 int compares), and track wave-mask generation per `LiquidRenderer`.

#### `[x]` PF-13. `LuminancePerfPatch` metaball corruption, primitive scissor clipping & pixelation target guards — `[P1 · Mod VFX Bugs]`
- **Verification** A recursive metaball test preserves appended particles and updates the original tail. Pixel target checks cover disposal, content loss and batch closure.
- **Gate:** Default-on in all presets (`HotLoopPooling = true`).
- **Files:** `Game/Performance/LuminancePerfPatch.cs:548-557, 658, 689-717, 1079-1094, 1164-1259, 2442-2495`, `Game/Performance/CalamityPerfPatch.cs:431-443`
- **Root cause:**
  1. `OnMetaballUpdate` compacts `particles` in-place *before* detecting `particles.Count != n`, permanently duplicating live entries and skipping tail updates when a particle spawns another; static `_currentMetaballOwner` NREs on re-entrant `Update()`.
  2. `ApplyIsolatedPrimRasterizer` sets `ScissorRectangle` to `Main.screenWidth/Height` instead of `gd.Viewport.Bounds`; `RenderQuad`/`PrivateRender` swaps `CullNone` for `IsolatedCullNoneScreen` (`ScissorTestEnable = true`) without setting `ScissorRectangle`; ring buffer checks `IsContentLost` but omits `IsDisposed`.
  3. `PrimitivePixelationSystem` caches `Queue<Action>` refs once at install, omits null/disposed RT guards and `try`/`finally` around `sb.End()` (also missing in `CalamityPerfPatch.OnDrawPixelTargets`), and unconditionally calls `SetRenderTarget(null)`.
- **Fix direction:** Compact metaballs only after full scan + pass owner as 2-arg param; use `gd.Viewport.Bounds` + set scissor on swap + check `IsDisposed`; add RT/disposed checks, `try`/`finally`, and save/restore RTs.

#### `[x]` PF-14. Mod-specific VFX/dialogue bugs (Calamity metaballs, NoxusBoss tile targets, StarsAbove dialogue) — `[P1 · Missing Mod VFX]`
- **Verification** Tests cover a partial lease failure and retry, clearing NoxusBoss demand on unload and an unknown dialogue category. A demand read during a discard-only capture waits for the next safe recording pass.
- **Gate:** Default-on in all presets (`ModPackFixes`, `HotLoopPooling`).
- **Files:** `Game/Performance/PerfFixes/ModPackFixes.Calamity.cs:557-638`, `Game/Performance/NoxusBossPerfPatch.cs:332-430`, `Game/Performance/PerfFixes/ModPackFixes.Mods.cs:881-915`
- **Root cause:**
  1. `ModPackFixes.Calamity.BeforePrepareMetaballs` catches any exception (e.g., EGL context loss/resize during `RecreateMetaballTargets`) and sets `_metaballs = null`, permanently leaving released Calamity metaballs invisible until mod reload; `RenderTargetDescriptor.From(rt)` snapshots stale pre-resize dimensions.
  2. `NoxusBossPerfPatch.IsPermafrostKeepOnScreen` ignores `Main.GameViewMatrix.Zoom` (misses Keep when zoomed out), never resets `_cachedCosmicWaterFilter`/ticks on world unload, and gives 1-frame blank/stale tile/liquid targets on first demand after 120 idle ticks.
  3. `ModPackFixes.Mods.StarsDialogueAlreadyArchived` returns `true` (skip) when `category` is unknown, silently dropping new/unknown StarsAbove dialogues.
- **Fix direction:** Isolate per-metaball recreate exceptions without nulling `_metaballs` while `MetaballReleased.Count > 0`; divide screen bounds by zoom + reset on unload in NoxusBoss; fail open (`return false;`) on unknown StarsAbove categories.

#### `[x]` PF-15. UI scissor/SpriteBatch clobber, `InterfaceListPerTick` stale layers, `PlayerReplay` cache leak & `TickSplit` error leak — `[P1 · UI & Replay Bugs]`
- **Verification** Tests cover disabled scissor rectangles, camera movement, zoom and partial interpolation failure. Inspected the per-player caches and UI batch restore paths.
- **Gate:** Always-on (`UiAndInventoryFastPathPatch`) / default-on presets (`InterfaceListPerTick`, `ReplayEntityDraws`, `SplitTicks`).
- **Files:** `Game/Performance/UiAndInventoryFastPathPatch.cs:255-347`, `Game/Performance/PerfFixes/TextAndUiFastPathPatch.cs:769-813`, `Game/Performance/PerfFixes/EntityReplayPatch.cs:787-1095`, `Game/Performance/PerfFixes/HighFpsFramePatch.cs:513-565, 662-812`
- **Root cause:**
  1. `TryFastUiElementDraw` intersects with `gd.ScissorRectangle` even when `ScissorTestEnable == false` (skipping `DrawChildren` on stale rects), enables `overflowRasterizer` when `!OverflowHidden` under `UseImmediateMode`/`OverrideSamplerState`, and hardcodes default `BlendState`/`SamplerState`/`effect: null`/`Main.UIScaleMatrix` on batch resume.
  2. `InterfaceListPerTick` only bypasses `gameMenu/gamePaused/playerInventory/inFancyUI`, missing `mapFullscreen`, `ingameOptionsWindow`, `editChest`, `editSign`, `npcChatText`, open chests, and per-frame `ModifyInterfaceLayers` hooks (e.g., InnoVault input) at >60 FPS.
  3. `PlayerReplay` assigns shared mutable `EmptyIntCache` to `DustCache`/`GoreCache` (leaking ghost dust/gore if any layer appends), omits arm/mount/armor/dye fields from `PlayerLook`, and `DustReplay` misses dusts panning into view mid-tick.
  4. `TickSplit` `catch when (Main.ignoreErrors)` disables `_tsActive` without calling `_tsEnd` on already-begun interpolators, freezing/corrupting interpolation.
- **Fix direction:** Gate scissor intersect on `ScissorTestEnable` & preserve rasterizer/batch state; expand `InterfaceListPerTick` bypass flags; clear/per-slot `DustCache`/`GoreCache` + expand `PlayerLook`; always close `_tsEnd` in error path.

#### `[x]` PF-16. `FullscreenPresentPatch` permanent EGL→SdlGpu lock, stale 250–500 ms bounds & spurious resets — `[P1 · Android Present]`
- **Verification** A simulated EGL loss falls back to Android bounds, retries EGL and invalidates cached dimensions on a window event.
- **Gate:** Always-on on Android (`Runtime/PatchSession.cs`).
- **Files:** `Game/Rendering/FullscreenPresentPatch.cs:113-195, 267-333, 368-376`
- **Root cause:** A single transient `probeEgl` failure (e.g. `EGL_NO_SURFACE` on resume) permanently locks `_surfaceBackend = SdlGpu`, stopping scaled `Present(...)` on EGL devices; surface/display size caches last 250–500 ms across rotation/PIP/insets; `SynchronizeDrawableSize` calls `device.Reset(parameters)` with unchanged parameters and drops the frame on `SdlGpu`.
- **Fix direction:** Don't permanently lock `SdlGpu` after one failed probe; invalidate size cache on window/surface/focus changes; avoid no-op `device.Reset` frame drops.

#### `[x]` PF-17. `LazyTexturesPatch` `ModCodeScanner` skips generics/reflection `GetData`/`SetData` — `[P1 · Mod Pixel Access]`
- **Verification** Scanner fixtures cover generic types, generic methods and a delegate. Open generics, detected indirect pixel access and failed hooks use real textures for the owning mod. Dynamically constructed reflection names cannot be identified statically.
- **Gate:** Default-on in all presets (`LazyTextures = true`).
- **Files:** `Game/Performance/PerfFixes/LazyTexturesPatch.cs:347-366, 395-427, 1340-1348`
- **Root cause:** `Texture2D.GetData`/`SetData` are only rewritten in non-generic, JIT-accepted mod IL methods. Calls from generic types/methods, delegates, or reflection hit the shared 1×1 `_sentinelTexture` (wrong pixels, size-mismatch crashes, or corrupting `_sentinelTexture` globally).
- **Fix direction:** Scan generic types/methods in `ModCodeScanner` or detour `GetData`/`SetData` to resolve stand-ins before touching pixels.

---

### P2 — Opt-In, Low-Preset & Edge-Case Abnormalities

#### `[x]` PF-18. `DecoupledWorldScalePatch` hijacks custom captures and leaves `Main.screenTarget` blank for mod shaders — `[P2 · Opt-In]`
- **Verified at `86b2117`** Only the scene manager and its own screen target can start a scaled capture. Resolve to the native scene before downstream processing, match MRT attachments without mutating caller arrays, and restore shader screen-size values after upload. Tests cover custom targets, secondary MRT slots, binding restoration and native versus custom UV sizes.
- **Gate:** Opt-in (`TML_DECOUPLED_WORLD_SCALE=1` / `TML_DYNAMIC_RES_SCALE=1`).
- **Files:** `Game/Performance/DecoupledWorldScalePatch.cs:443, 502-517, 609-647`
- **Root cause:** `OnBeginCapture` binds `_worldTarget1` even when `screenTarget1 != Main.screenTarget`; fast-path `OnEndCapture` never writes `Main.screenTarget` (breaking distortion/refraction/afterimage shaders that sample it); `OnSetRenderTargets` ignores MRT calls (`Length > 1`); `gl_FragCoord / ScreenSize` shaders shift UVs to top-left quadrant.

#### `[x]` PF-19. `MultiplayerPerfPatch` over-throttling in `WeakPcMode` & `HideOtherPlayersAttacks` + 30s `TileStreaming` freeze — `[P2 · Low Preset / Opt-In]`
- **Verified at `86b2117`** Remote players update every tick. Only ordinary remote shots qualify for throttling or hiding. Held weapons, summons, special AI, modded shots, NPC attacks and PvP stay active and visible. A continuous missing-section wait ends after 30 ticks (about half a second at 60 ticks/s). Tests cover exclusions, timeout and rearming.
- **Gate:** `WeakPcMode` default-on `low` only; `HideOtherPlayersAttacks` opt-in; `TileStreaming` default-on all presets.
- **Files:** `Game/Performance/PerfFixes/MultiplayerPerfPatch.cs:53, 275-350, 493-605`
- **Root cause:** `WeakPcMode` throttles minions/sentries/beams/whips/hooks/remote players to 1/6 tick by hitbox alone; `HideOtherPlayersAttacks` hides held weapons, minions, whips, yoyos, flails, and NPC-owned friendly `owner == 0` projectiles; `TileStreaming` zeroes player velocity for up to 1800 ticks (30s) on missing sections.

#### `[x]` PF-20. Edge-case hygiene bundle (mutable caches, InnoVault, Luminance filter blend, Smart Cursor, BlurAhead) — `[P2 · Edge Cases]`
- **Verified at `86b2117`** Keep per-instance ammo and allowed-mod sets, copy constant collections, and let OmniSwing evaluate live item and config state. Tests cover sparse sync, cloud and particle cleanup, universal and throwing InnoVault hooks, opaque filter output and runtime technique changes, early blur presentation, modded tools, culture-aware item clones, head cosmetics, direct NPC and chest writes, and hook rebuild diagnostics.
- **Files & triggers:**
  - `ModPackFixes.Calamity.cs:1091-1124` & `ModPackFixes.Mods.cs:390-491, 1218-1258`: shared mutable singletons (`GetSharedEmptyAmmo`, `GetThrowerAllowedMods`, `ApplyConstantGetters`).
  - `ModPackFixes.Mods.cs:223-242, 712-716, 836-842` & `CalamityPerfPatch.cs:1063-1081`: `ApplyOmniSwingCache` ignores per-item prefixes/config; `ListSetOrAppend` shifts indices on out-of-order writes; `_skyCloudLastTs` not reset on world unload; `DrainSpawnQueue` leaks `DeadCollectionCleanupScratch` on exception.
  - `ModPackFixes.InnoVault.cs:66-123, 381-383, 421-425`: `NameWalker.AffixName` missing `try`/`finally`, universal overrides ignore `ModifyAffixName`, `OverrideTypes.Has` checks `ByID` only.
  - `LuminancePerfPatch.cs:191-247, 2207-2288`: `OnApplyScreenFilters` composites with `AlphaBlend` over uncleared `screenTarget1`; `EffectParamSlotCache` ignores runtime `CurrentTechnique` changes.
  - `PerfFixes/HighFpsFramePatch.cs:387-427`: `BlurAhead` lazy `_blurPresent` is `null` if settled before `OnHoldPresent`.
  - `UiAndInventoryFastPathPatch.cs:383-414`: `IsPureCombatWeaponForSmartCursor` disables Smart Cursor on modded tools with `damage > 0`.
  - `PerfFixes/TextAndUiFastPathPatch.cs:352-380`: `ItemTags` shares live mutable `Item` instances across snippets without language invalidation.
  - `EngineFastPathPatch.V4.cs:90-137` (`MapHeadCacheKey` omits beard/faceFlower), `EngineFastPathPatch.cs:227-311` (`npcLookupCache` misses direct `Main.npc[]` writes), `PerfFixes/AssetMemoryPatch.cs:833-872` (`TrimHookMemory` silent catch), `SimulationAndWorldFastPathPatch.cs:526-618` (`OnUpdateChestFrames` misses direct mod frame mutations).

---

## 2026-12-22 Bounty Report #1 Fixes (`0.2.1.41-preview`, `FancyLighting` + Warmup + `LazyTextures`)

> Evidence: `/bounty` Report #1 (`d6n5S0HTop.zip`, `nj1GWoVq8M.mp4`, Samsung `SM-X730` Mali-G925 GLES 3.2, `0.2.1.41-preview`) and follow-up `fTHvegrzVi.zip` (confirmed `rtCadence=0` alone left `blurAhead=on` active).
> **Verification (`0.2.1.42-preview`, submodule `09be336`):** `MobileLauncher.slnx` Release build (`0` warnings / `0` errors), `MobileLauncher.Patches.Tests` (`910/910` checks passed, `+18` new checks in `TestFancyLightingAndWarmupFixes`), and `:app:compileDebugKotlin` (`BUILD SUCCESSFUL`).

#### `[x]` PF-21. Guard `HighFpsFramePatch` (`BlurAhead`) against external lighting-engine hooks (`FancyLighting`) — `[P0 · Visual Blackout / Data Race]`
- **Gate:** Default-on in `rec`/`high`/`flagship` (`BlurLightInBackground = true`).
- **Files:** `Game/Performance/PerfFixes/HighFpsFramePatch.cs` (`HasExternalLightingHooks`, `InstallBlurAhead`), `Tests/Program.cs` (`TestFancyLightingAndWarmupFixes`).
- **Root cause:** `InstallBlurAhead` never called `IlConflictGuard.Inspect(...)`. `OnStartBlur` bypasses `orig(self)` on `LightingEngine.ProcessBlur` (skipping `FancyLighting`'s `SetLightMapArea` and `Main.renderCount = 2`) and executes `LightMap.Blur()` on a ThreadPool worker, running `FancyLighting`'s `SmoothLighting.GetAndBlurLightMap` off-thread without locking against `Main.DoDraw`.
- **Fix:** Skip `InstallBlurAhead` when `IlConflictGuard.Inspect` detects external IL hooks or detours on `LightingEngine.ProcessBlur`, `LightMap.Blur`, `LightingEngine.ProcessArea`, or `LightingEngine.Present` (deliberately NOT gating on `LightingEngine.UpdateLightDecay`, which `CalamityMod` hooks and `OnStartBlur` runs on the main thread).

#### `[x]` PF-22. Disable `RenderTargetCachePatch` round-robin parking on external `RenderTiles`/`RenderTiles2` hooks — `[P1 · Visual Desync]`
- **Gate:** Default-on in all presets (`RenderTargetCadence = 2..3`).
- **Files:** `Game/Performance/RenderTargetCachePatch.cs` (`_allowRoundRobinParking`, `DetectExternalTargetDrawHooks`, `OnMainDoDraw`, `ResetState`), `Tests/Program.cs` (`TestFancyLightingAndWarmupFixes`).
- **Root cause:** `DetectExternalTargetDrawHooks` disabled `emptySkip` for hooked `RenderWater`/`RenderBackground`/`RenderWalls`/`RenderBlack`, but never checked `Main.RenderTiles`/`Main.RenderTiles2` and kept parking `Main.renderCount = -1`, fighting `FancyLighting`'s `Main.renderCount = 2` sync.
- **Fix:** Set `_allowRoundRobinParking = false` only when `Main.RenderTiles` or `Main.RenderTiles2` has external hooks (keeping `rtCadence` active for wall-only hooks such as `SpiritReforged`, keeping `IsRoundRobinManaged` true so `LightingBudgetPatch` does not park behind its back, and keeping `EnsureBackBufferBound` / PF-2 active). Log `parking=on|mod` in `[MobilePerfRenderTarget] Active:`.

#### `[x]` PF-23. Skip open generic methods/types in `LazyTexturesPatch` load-time request hook loop — `[P1 · MonoMod Detour Corruption]`
- **Gate:** Default-on in all presets (`LazyTextures = true`).
- **Files:** `Game/Performance/PerfFixes/LazyTexturesPatch.cs` (`CanHookLoadTimeRequestMethod`, `HookLoadedModPixelAccess`), `Tests/Program.cs` (`TestFancyLightingAndWarmupFixes`).
- **Root cause:** Line 382 (`FindLoadTimeTextureRequestMethods`) lacked the `target.ContainsGenericParameters` guard present on line 359 (`FindPixelAccessMethods`). Creating `new ILHook(target, RewriteOwnRequests)` on an open generic method threw `ArgumentException: Invalid type owner for DynamicMethod` followed by `MonoMod.Utils.AssertionFailedException: SourceClone is not null` in `ManagedDetourState.UpdateEndOfChain()`.
- **Fix:** Gate load-time request hooking via `CanHookLoadTimeRequestMethod` (`!target.ContainsGenericParameters && ShouldJitMethod(...)`).

#### `[x]` PF-24. Switch and `finally`-restore `Effect.CurrentTechnique` in `ShaderWarmupPatch.WarmTechnique` — `[P1 · Missed Shader Warmup]`
- **Gate:** Default-on on cold warmup stamp (`ShaderWarmupPatch`).
- **Files:** `Game/Performance/ShaderWarmupPatch.cs` (`StepWarmup`, `WarmTechnique`), `Tests/Program.cs` (`TestFancyLightingAndWarmupFixes`).
- **Root cause:** `StepWarmup` iterated all `effect.Techniques` and called `pass.Apply()` without setting `effect.CurrentTechnique = technique`, causing FNA to throw `InvalidOperationException: Applied a pass not in the current technique!` on every non-default technique (`94` skipped passes in Report #1).
- **Fix:** Pass `effect` into `WarmTechnique`, check budget before switching, save `prevTechnique = effect.CurrentTechnique`, set `effect.CurrentTechnique = technique` only when different, and always restore `prevTechnique` in a `finally` block so frame-budget yields never leave a live shader on the wrong technique.

---

## 2026-12-23 Preview `0.2.1.44` Regressions (`PF-20` & `PF-21` Follow-Ups)

> Evidence: Xiaomi `2406APNFAG` (`MT6897` / Mali-G615 MC6) game-log comparison (`0.2.0` vs `0.2.1.42-preview`) with `NoxusBoss` v1.2.31 (`Wrath of the Gods`) and `InnoVault` (`TileOverride` + `TileRebuildLoader`).
> **Verification (`0.2.1.44-preview`):** `MobileLauncher.slnx` Release build (`0` warnings / `0` errors), `MobileLauncher.Patches.Tests` (`930/930` checks passed, `+20` new checks), `ModCompatibility` (`2,549/2,549` passed), and `:app:compileDebugKotlin`.

#### `[x]` PF-21a. Allowlist `NoxusBoss.TileDisablingSystem.IgnorePointLights` detour in `BlurAhead` with live bypass — `[P1 · Perf Regression]`
- **Files:** `Game/Performance/PerfFixes/HighFpsFramePatch.cs` (`NoxusIgnorePointLightsSource`, `TryBindNoxusTilesDisabled`, `HasExternalLightingHooks`, `InstallBlurAhead`, `OnStartBlur`, `ResetAll`), `Tests/Program.cs` (`TestFancyLightingAndWarmupFixes`).
- **Root cause:** `PF-21` disabled `BlurAhead` whenever any external detour touched `LightingEngine.ProcessBlur`. `NoxusBoss` hooks `ProcessBlur` with `TileDisablingSystem.IgnorePointLights` even during normal gameplay, forcing synchronous lighting blur on every frame.
- **Fix:** Allowlist only the exact `NoxusBoss:NoxusBoss.Core.World.TileDisabling.TileDisablingSystem.IgnorePointLights` detour on `LightingEngine.ProcessBlur` when static `TileDisablingSystem.TilesAreUninteractable` binds cleanly; settle any in-flight blur and run `orig(self)` synchronously whenever `TilesAreUninteractable` is `true`, and fail closed on missing property, any ILHook, or any coexisting external lighting hook (e.g. `FancyLighting`).

#### `[x]` PF-20a. Make `UniversalInstances` optional for `InnoVault` `TileOverride` fast-reject — `[P1 · Perf Regression]`
- **Files:** `Game/Performance/PerfFixes/ModPackFixes.InnoVault.cs` (`OverrideTypes`, `ApplyTileOverrideLookup`), `Tests/Program.cs` (`TestOverrideDispatch`).
- **Root cause:** `PF-20` required static `UniversalInstances` on all `OverrideTypes.Of(...)` lookups, which broke `TileOverrideLookup` because `InnoVault.GameSystem.TileOverride` expands `TargetID == -2` into `ByID` directly and has no `UniversalInstances` property.
- **Fix:** Add `requireUniversal = true` (passing `false` only for `TileOverride`, still binding `UniversalInstances` if present and failing closed on non-`ICollection` types), and install `TileRebuildLoader.PreDraw` through `IlConflictGuard.TryInstallILHook`.
