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
