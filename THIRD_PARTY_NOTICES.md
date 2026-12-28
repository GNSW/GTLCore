# Third-party notices

## AdvancedAE

Some GTLCore code contains material adapted from [AdvancedAE](https://github.com/pedroksl/AdvancedAE)
by pedroksl and contributors. AdvancedAE is distributed under the
[GNU Lesser General Public License v3.0](https://github.com/pedroksl/AdvancedAE/blob/main/LICENSE.md)
(LGPL-3.0); GTLCore is also distributed under LGPL-3.0 (see `LICENSE`).

This notice records the upstream project, the affected files, and the nature of the GTLCore changes.
The similarity audit compared the upstream `forge/1.20.1` implementations with the local tree
(upstream audit snapshot: `3137d63403dd35211c886744f094886b6a81e76a`).

### Transfinite computation array

The following GTLCore files contain portions adapted from AdvancedAE's Quantum Computer implementation:

- `src/main/java/org/gtlcore/gtlcore/mixin/ae2/service/CraftingServiceMixin.java`
  - Upstream: `net.pedroksl.advanced_ae.mixins.cpu.MixinCraftingService` in `forge/1.20.1`.
  - GTLCore changes: adapted the crafting-service hooks and CPU selection to GTCEu multiblock controllers, interface-part parallelism, and GTLCore's graph routing. The attribution applies to the transfinite scheduling integration, not to unrelated pre-existing logic in the mixin.
- `src/main/java/org/gtlcore/gtlcore/common/machine/multiblock/electric/TransfiniteComputationArrayMachine.java`
  - Upstream: `net.pedroksl.advanced_ae.common.cluster.AdvCraftingCPUCluster` in `forge/1.20.1`.
  - GTLCore changes: adapted the active virtual-CPU set and capacity pseudo-CPU handling to the GTCEu multiblock lifecycle, infinite-capacity model, interface-part parallelism, and graph routing.
- `src/main/java/org/gtlcore/gtlcore/integration/ae2/crafting/transfinite/TransfiniteCraftingCPU.java`
  - Upstream: `net.pedroksl.advanced_ae.common.cluster.AdvCraftingCPU` in `forge/1.20.1`.
  - GTLCore changes: adapted the UUID-backed virtual CPU and capacity-view model for the transfinite computation array.

This attribution is limited to the files listed above. Other classes in the same feature contain
GTLCore-specific implementations and code shared with upstream Applied Energistics 2; they are not
listed here as AdvancedAE adaptations.

### ME throughput monitor

The following GTLCore files contain portions adapted from AdvancedAE's ME Throughput Monitor implementation:

- `src/main/java/org/gtlcore/gtlcore/integration/ae2/throughput/ThroughputCache.java`
  - Upstream: `net.pedroksl.advanced_ae.common.logic.ThroughputCache` in `forge/1.20.1`.
  - GTLCore changes: separated insertion and extraction samples, added explicit window sampling, and extended the cache for per-key and per-source storage-event tracking.
- `src/main/java/org/gtlcore/gtlcore/integration/ae2/throughput/METhroughputMonitorPart.java`
  - Upstream: `net.pedroksl.advanced_ae.common.parts.ThroughputMonitorPart` in `forge/1.20.1`.
  - GTLCore changes: adapted the work routines, sampling, and state handling; added storage-event tracking, per-key statistics, topology refresh, and terminal integration.

The collector, storage tracker, terminal, and wireless integration added around these classes are
GTLCore extensions and are not attributed to AdvancedAE by this notice.

## GregTech-Odyssey (GTO) resource-reload cache fix

The following GTLCore files contain code adapted from [GregTech-Odyssey/GregTech-Modern PR #66](https://github.com/GregTech-Odyssey/GregTech-Modern/pull/66)
("fix: 修复游戏内切换材质包导致材质错乱、紫黑与动画卡住") by
`alcox233` and contributors (`remakefactory`, `xinxinsuried`). GTO's `GregTech-Modern`
repository is distributed under the [GNU Lesser General Public License v3.0](https://github.com/GregTech-Odyssey/GregTech-Modern/blob/gto/LICENSE)
(LGPL-3.0); GTLCore is also distributed under LGPL-3.0 (see `LICENSE`).

- Upstream: <https://github.com/GregTech-Odyssey/GregTech-Modern/pull/66> (merged 2026-10-30)
- GTLCore changes: ported the block-atlas resource epoch and texture/model cache
  invalidation to official GTCEu 1.4.4 and LDLib 1.0.29–1.0.33 using GTLCore mixins.
  The adaptation accounts for official 1.4.4's different `MaterialIconType` cache fields
  and `TextureOverrideRenderer`/`PipeModel` APIs, adds cache invalidation for
  `OverlayTieredMachineRenderer`, and keeps pipe sprite replacement atomic for chunk-build
  threads. No closed-source GTOLib or GTOCore-Main code was copied.
- Affected files:
  - `src/main/java/org/gtlcore/gtlcore/client/fix/ResourceReloadEpoch.java`
  - `src/main/java/org/gtlcore/gtlcore/client/fix/IModelRendererCacheInvalidatable.java`
  - `src/main/java/org/gtlcore/gtlcore/client/fix/MaterialIconTypeCaches.java`
  - `src/main/java/org/gtlcore/gtlcore/client/fix/PipeModelSprites.java`
  - `src/main/java/org/gtlcore/gtlcore/client/fix/PipeModelRestrictors.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/mc/client/MinecraftReloadCacheMixin.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/mc/client/TextureAtlasReloadMixin.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/ldlib/IModelRendererReloadMixin.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/gtm/client/TextureOverrideRendererReloadMixin.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/gtm/client/OverlayTieredMachineRendererReloadMixin.java`
  - `src/main/java/org/gtlcore/gtlcore/mixin/gtm/client/PipeModelReloadMixin.java`

The upstream PR's separate `GTOCore-GTOlib#12` dependency is not part of this adaptation:
the LDLib 1.0.33.b `ResourceHelper.isResourceExist` used here performs an uncached query
against the current resource manager, while GTLCore still invalidates GTCEu 1.4.4's own
`MaterialIconType` cached model and texture paths (all five static tables) before each reload.

## GregTech-Odyssey (GTO) pipe tooltip fix

The following GTLCore file contains code adapted from [GregTech-Odyssey/GregTech-Modern PR #75](https://github.com/GregTech-Odyssey/GregTech-Modern/pull/75)
("fix: 管道工具提示改为按实际调校工具显示") by `alcox233`. GTO's `GregTech-Modern` repository
is distributed under the [GNU Lesser General Public License v3.0](https://github.com/GregTech-Odyssey/GregTech-Modern/blob/gto/LICENSE)
(LGPL-3.0); GTLCore is also distributed under LGPL-3.0 (see `LICENSE`).

- Upstream: <https://github.com/GregTech-Odyssey/GregTech-Modern/pull/75> (merged 2026-11-08)
- GTLCore changes: upstream adds `PipeBlock#getTuneTool()` and makes the block entity
  delegate to it; GTLCore keeps GTCEu 1.4.4 unmodified and selects the tooltip key in a
  client Mixin on `PipeBlockItem`, using the existing cable/laser/optical pipe block types.
  Only the client-side tooltip text changes. GTLCore also includes its own translations
  (en_us/zh_cn): `tooltip.gtlcore.pipe.wire_cutter.laser` / `.optical` because GTCEu
  1.4.4's shared wire-cutter tooltip calls every such connection “电线” (wire), and
  `tooltip.gtlcore.pipe.wrench.blockable` / `.basic` because GTCEu 1.4.4's Chinese wrench
  tooltip does not spell out the resulting one-way behavior at external inventories, and that
  sneak operation is not available on Duct pipes. No GTOLib or GTOCore-Main code was copied.
- Affected files:
  - `src/main/java/org/gtlcore/gtlcore/mixin/gtm/client/PipeBlockItemTooltipMixin.java`
  - `src/main/resources/assets/gtlcore/lang/en_us.json`
  - `src/main/resources/assets/gtlcore/lang/zh_cn.json`

## GregTech-Odyssey (GTO) machine mode recipe cache fix

The following GTLCore file contains code adapted from [GTO commit `a87b27e53f`](https://github.com/GregTech-Odyssey/GregTech-Modern/commit/a87b27e53f)
(“切换模式”) by `nutant233` in GTO's `gto` branch. GTO's `GregTech-Modern` repository
is distributed under the [GNU Lesser General Public License v3.0](https://github.com/GregTech-Odyssey/GregTech-Modern/blob/gto/LICENSE)
(LGPL-3.0); GTLCore is also distributed under LGPL-3.0 (see `LICENSE`).

- Upstream: <https://github.com/GregTech-Odyssey/GregTech-Modern/commit/a87b27e53f> (2025-10-06)
- GTLCore changes: when the active machine mode (recipe type) actually changes, mark the
  cached recipe dirty via `RecipeLogic#markLastRecipeDirty()` before refreshing the tick
  subscription, using a MixinExtras `@WrapMethod` on GTCEu 1.4.4's
  `WorkableMultiblockMachine#setActiveRecipeType`. GTCEu 1.4.4's setter only assigns the
  field, so `RecipeLogic`'s cached-recipe fast path would otherwise keep repeating the
  previous mode's recipe while materials suffice. The mark is only applied when the recipe
  logic uses the base `RecipeLogic#findAndHandleRecipe` fast path; project recipe logics that
  override it do not clear `recipeDirty`, so GTLCore's GTLAdditions side handles mode changes
  in its own recipe logic (`MultiRecipeTypesLogic` checks the active mode before continuing a
  cached recipe). GTCEu 1.4.4 only exposes machine mode switching on multiblock machines.
- Affected files:
  - `src/main/java/org/gtlcore/gtlcore/mixin/gtm/api/machine/WorkableMultiblockMachineMixin.java`
