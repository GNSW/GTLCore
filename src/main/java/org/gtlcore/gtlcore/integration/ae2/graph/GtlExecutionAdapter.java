package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.patternrelay.PatternRelayPart;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingLink;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.me.service.CraftingService;
import org.cgse.core.*;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Main-thread bridge to registered effective patterns and their real provider slots. */
public final class GtlExecutionAdapter implements GraphJobRuntime.Adapter<AEKey> {

    private final @Nullable GraphCpuController controller;
    private final GraphCpuHost host;
    private final CraftingLink link;
    private final Map<String, IPatternDetails> bindings = new HashMap<>();
    private final Map<String, Integer> rotations = new HashMap<>();
    private final Map<String, ICraftingProvider> lastAccepted = new HashMap<>();
    private final Map<ICraftingProvider, Pool> pools = new IdentityHashMap<>();
    private ICraftingProvider busyProvider;
    private String probedBinding;

    private static final class Pool {

        final String first;
        boolean shared;

        Pool(String first) {
            this.first = first;
        }
    }

    private final BindingProfile profile = Boolean.getBoolean("gtlcore.cgse.profileBindings") ? new BindingProfile() : null;
    private boolean retryOnOutput;
    private boolean singleProvider;
    /** Bindings already searched in this provider generation; the registry scan is a last resort. */
    private final Set<String> scannedBindings = new HashSet<>();
    private long epoch = Long.MIN_VALUE;
    private CraftingService service;
    private IEnergyService energy;
    private ICraftingProvider selectedProvider;
    private IPatternDetails selectedPattern;
    private KeyCounter[] selectedInputs;
    private double selectedPower;
    private long selectedBatch;
    private List<OutputObligations.ReturnChoice<AEKey>> selectedReturns = List.of();
    private String reason = "";
    private String bindingFailure = "";
    private String bindingDetail = "";

    public GtlExecutionAdapter(GraphCpuHost host, CraftingLink link) {
        this(null, host, link);
    }

    public GtlExecutionAdapter(@Nullable GraphCpuController controller, GraphCpuHost host, CraftingLink link) {
        this.controller = controller;
        this.host = host;
        this.link = link;
    }

    public void services(CraftingService service, IEnergyService energy) {
        this.service = service;
        this.energy = energy;
        long version = ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
        if (version != epoch) {
            if (profile != null) profile.evicted += bindings.size();
            bindings.clear();
            lastAccepted.clear();
            pools.clear();
            rotations.clear();
            scannedBindings.clear();
            epoch = version;
        }
    }

    public String reason() {
        return reason;
    }

    void logBindingProfile() {
        if (profile != null) GTLCore.LOGGER.info("[CGSE-BINDING] job={} {}", link.getCraftingID(), profile);
    }

    @Override
    public boolean retryOnOutput() {
        return retryOnOutput;
    }

    /**
     * Optional CGSE 0.5 hint. Only the direct provider's own busy signal
     * covers other bindings. A pattern-specific rejection never does.
     */
    public Object providerPool() {
        if (!singleProvider) return null;
        ICraftingProvider provider = busyProvider != null ? busyProvider : selectedProvider;
        if (provider == null) return null;
        Pool pool = pools.computeIfAbsent(provider, ignored -> new Pool(probedBinding));
        if (!pool.first.equals(probedBinding)) pool.shared = true;
        // Record the token on the first success as well. Its return can
        // release a second binding discovered later in the same epoch.
        if (busyProvider == null) return pool;
        if (!pool.shared) return null;
        retryOnOutput = true;
        return pool;
    }

    public String bindingFailure() {
        return bindingFailure;
    }

    public String bindingDetail() {
        return bindingDetail;
    }

    public String blockedDetails() {
        if (selectedPattern == null || service == null) return reason;
        List<String> details = new ArrayList<>();
        for (var provider : service.getProviders(selectedPattern)) {
            if (details.size() >= 4) break;
            if (provider instanceof GraphDispatchPreflight check)
                details.add(provider.getClass().getSimpleName() + ": " + check.gtlcore$graphBlockDetail(selectedPattern));
        }
        return reason + "; " + details;
    }

    public String waitingDetails(GraphPlan<AEKey> plan, Map<AEKey, Long> expected) {
        List<String> details = new ArrayList<>();
        int checked = 0;
        for (GraphRecipe<AEKey> recipe : plan.recipes().values()) {
            if (++checked > 4096 || details.size() >= 4) break;
            if (recipe.executionOutputs().keySet().stream().noneMatch(expected::containsKey)) continue;
            IPatternDetails pattern = resolve(recipe);
            if (pattern == null) {
                details.add(bindingFailure + ": " + bindingDetail);
                continue;
            }
            int providers = 0;
            for (ICraftingProvider provider : service.getProviders(pattern)) {
                if (++providers > 2 || details.size() >= 4) break;
                details.add(provider instanceof org.gtlcore.gtlcore.common.machine.multiblock.part.ae.MEPatternBufferPartMachine buffer ?
                        buffer.gtlcore$graphDiagnostic(pattern) : provider.getClass().getName() + "; busy=" + provider.isBusy());
            }
            if (providers == 0) details.add("NO_REGISTERED_PROVIDER: " + recipe.id());
        }
        return details.toString();
    }

    public IPatternDetails resolve(GraphRecipe<AEKey> recipe) {
        return resolve(recipe, null);
    }

    public IPatternDetails resolve(GraphRecipe<AEKey> recipe, IPatternDetails captured) {
        bindingFailure = "NO_REGISTERED_PATTERN";
        bindingDetail = "";
        IPatternDetails existing = bindings.get(recipe.binding());
        if (existing != null && matches(existing, recipe, true)) return existing;
        if (existing != null) {
            lastAccepted.remove(recipe.binding());
            if (profile != null) profile.invalidate(bindingFailure);
        }
        bindings.remove(recipe.binding());
        List<IPatternDetails> candidates = new ArrayList<>();
        var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<IPatternDetails, Boolean>());
        for (AEKey key : recipe.executionOutputs().keySet()) {
            for (IPatternDetails pattern : service.getCraftingFor(key)) {
                if (!seen.add(pattern)) continue;
                candidates.add(pattern);
                if (matches(pattern, recipe, false)) {
                    bindings.put(recipe.binding(), pattern);
                    return pattern;
                }
            }
        }
        // A captured secondary-output source can be absent from AE's primary-output
        // index. Check the provider's current handles, never trust an old handle solely
        // because its definition still compares equal in AE's provider map.
        if (captured != null) {
            for (var provider : service.getProviders(captured)) {
                for (var pattern : provider.getAvailablePatterns()) {
                    if (pattern == captured && matches(pattern, recipe, false)) {
                        bindings.put(recipe.binding(), pattern);
                        return pattern;
                    }
                }
            }
        }
        // Encoding identity is stricter than execution identity for ordinary processing
        // patterns (e.g. a re-encoded definition or cosmetic NBT). The complete selected
        // inputs, slot multipliers, remainders and outputs must still match exactly.
        for (var pattern : candidates) {
            if (matches(pattern, recipe, true)) {
                bindings.put(recipe.binding(), pattern);
                return pattern;
            }
        }
        // Last resort: AE only indexes a pattern under its primary output. A provider
        // refresh that did not re-index yet, or a primary-output key that went stale,
        // leaves a still-registered pattern unreachable above; the job would then wait
        // forever for a dispatch that can never happen. Sweep the live registry once per
        // binding and provider generation, pruning by primary output first so the
        // fingerprint comparison only runs for plausible handles.
        if (scannedBindings.add(recipe.binding())) {
            for (var pattern : ((GraphRequestTracker) service).gtlcore$registeredGraphPatterns()) {
                if (pattern == null) continue;
                var primary = pattern.getPrimaryOutput();
                if (primary == null || !recipe.executionOutputs().containsKey(primary.what())) continue;
                if (!fingerprint(pattern).equals(recipe.binding())) continue;
                if (matches(pattern, recipe, false)) {
                    bindings.put(recipe.binding(), pattern);
                    return pattern;
                }
            }
        }
        return null;
    }

    private String fingerprint(IPatternDetails pattern) {
        if (profile != null) profile.fingerprints++;
        return PatternFingerprint.of(pattern);
    }

    private boolean matches(IPatternDetails pattern, GraphRecipe<AEKey> recipe, boolean equivalentProcessing) {
        String fingerprint = fingerprint(pattern);
        if (!fingerprint.equals(recipe.binding())) {
            if (bindingFailure.equals("NO_REGISTERED_PATTERN")) mismatch("PATTERN_FINGERPRINT_CHANGED",
                    "current=" + fingerprint + " pattern=" + pattern.getClass().getName() + " outputs=" + java.util.Arrays.toString(pattern.getOutputs()));
            // Custom patterns may have additional dispatch semantics encoded in NBT.
            if (!equivalentProcessing || pattern.getClass() != AEProcessingPattern.class) return false;
        }
        long[] selectedMultipliers = new long[pattern.getInputs().length];
        Map<AEKey, Long> currentOutputs = new LinkedHashMap<>();
        for (var output : pattern.getOutputs()) currentOutputs.merge(output.what(), output.amount(), CheckedAmounts::add);
        for (int i = 0; i < recipe.slots().size(); i++) {
            var slot = recipe.slots().get(i);
            int inputSlot = slot.inputSlot() < 0 ? i : slot.inputSlot();
            if (inputSlot < 0 || inputSlot >= pattern.getInputs().length) return mismatch("INPUT_SLOT_CHANGED", "slot=" + inputSlot + " current_slots=" + pattern.getInputs().length);
            var input = pattern.getInputs()[inputSlot];
            if (slot.configuration() != (pattern.supportsPushInputsToExternalInventory() && GtlDispatchPolicy.configuration(slot.key()))) return mismatch("INPUT_CONFIGURATION_CHANGED", "slot=" + slot);
            if (slot.reusable() != (pattern.supportsPushInputsToExternalInventory() && GtlDispatchPolicy.reusable(slot.key()))) return mismatch("INPUT_REUSE_CHANGED", "slot=" + slot);
            if (!input.isValid(slot.key(), host.level())) return mismatch("INPUT_NOT_VALID", "slot=" + slot);
            long copies = copies(input, slot);
            if (copies <= 0) return mismatch("INPUT_AMOUNT_CHANGED", "slot=" + slot);
            selectedMultipliers[inputSlot] = CheckedAmounts.add(selectedMultipliers[inputSlot], copies);
            var capturedReturn = GtlStateReturns.capture(pattern, input, slot.key());
            if (!capturedReturn.contract().complete()) return mismatch("UNSUPPORTED_PATTERN_SEMANTICS",
                    "slot=" + inputSlot + " semantics=" + capturedReturn.contract().semantics());
            AEKey returned = capturedReturn.nominal();
            if (returned != null) currentOutputs.merge(returned, copies, CheckedAmounts::add);
        }
        for (int i = 0; i < selectedMultipliers.length; i++) if (selectedMultipliers[i] != pattern.getInputs()[i].getMultiplier())
            return mismatch("INPUT_MULTIPLIER_CHANGED", "slot=" + i + " selected=" + selectedMultipliers[i] + " current=" + pattern.getInputs()[i].getMultiplier());
        if (!currentOutputs.equals(recipe.executionOutputs())) return mismatch("REMAINDER_OR_OUTPUT_CHANGED", "selected=" + recipe.executionOutputs() + " current=" + currentOutputs);
        bindingFailure = "";
        bindingDetail = "";
        return true;
    }

    private boolean mismatch(String failure, String detail) {
        bindingFailure = failure;
        bindingDetail = detail;
        return false;
    }

    @Override
    public long capacity(GraphRecipe<AEKey> recipe, long requested) {
        retryOnOutput = false;
        busyProvider = null;
        probedBinding = recipe.binding();
        selectedProvider = null;
        selectedReturns = List.of();
        if (profile != null) profile.begin();
        selectedPattern = resolve(recipe);
        if (profile != null) profile.end();
        if (selectedPattern == null) {
            reason = "PLAN_STALE_OR_PROVIDER_OFFLINE";
            return 0;
        }
        List<ICraftingProvider> providers = new ArrayList<>();
        service.getProviders(selectedPattern).forEach(providers::add);
        singleProvider = providers.size() == 1 && !(providers.get(0) instanceof PatternRelayPart);
        if (!singleProvider) lastAccepted.remove(recipe.binding());
        if (providers.isEmpty()) {
            reason = "PROVIDER_OFFLINE";
            return 0;
        }
        int start = Math.floorMod(rotations.getOrDefault(recipe.binding(), 0), providers.size());
        for (int offset = 0; offset < Math.min(64, providers.size()); offset++) {
            int index = (start + offset) % providers.size();
            ICraftingProvider provider = providers.get(index);
            rotations.put(recipe.binding(), index + 1);
            if (provider.isBusy()) {
                // A zero capacity alone can mean invalid inputs. Only explicit busy
                // on the same direct provider makes a return worth rechecking.
                retryOnOutput = singleProvider && lastAccepted.get(recipe.binding()) == provider;
                if (singleProvider) busyProvider = provider;
                reason = "PROVIDERS_BUSY";
                continue;
            }
            if (!GraphDispatchContext.call(controller, recipe.inputs(), requested, () -> GraphDispatchContext.allowed(provider, selectedPattern))) {
                reason = provider instanceof GraphDispatchPreflight check ? check.gtlcore$graphBlockReason(selectedPattern) : "PROVIDER_REJECTED";
                continue;
            }
            boolean expanded = GtlDispatchPolicy.expanded(selectedPattern, provider);
            long batch = GraphDispatchContext.call(controller, recipe.inputs(), requested, () -> {
                long offered = GtlDispatchPolicy.capacity(selectedPattern, provider, requested, expanded);
                return GraphDispatchContext.capacity(provider, selectedPattern, offered);
            });
            if (batch == 0) {
                reason = "PROVIDERS_BUSY";
                continue;
            }
            batch = Math.min(requested, batch);
            KeyCounter[] inputs = inputs(recipe, batch, selectedPattern.getInputs().length);
            double power = GtlDispatchPolicy.power(CraftingCpuHelper.calculatePatternPower(inputs), batch, expanded);
            if (!Double.isFinite(power) || power < 0) throw new IllegalStateException("Invalid pattern energy quote");
            if (energy.extractAEPower(power, Actionable.SIMULATE, PowerMultiplier.CONFIG) < power - 0.01) {
                reason = "WAIT_ENERGY";
                continue;
            }
            selectedProvider = provider;
            selectedInputs = inputs;
            selectedPower = power;
            selectedBatch = batch;
            reason = "";
            return batch;
        }
        return 0;
    }

    <<<<<<<HEAD

    // Read every live identity, even within the same generation. A
    // shared AE cursor can rotate the list without changing its order.
    // Materialize the matching prefix only if a member or order changes.
    private static List<ICraftingProvider> rotation(@Nullable Route known, ICraftingProvider first,
                                                    Iterator<? extends ICraftingProvider> live) {
        var order = known == null ? List.<ICraftingProvider>of() : known.ordered;
        if (!live.hasNext()) return order.size() == 1 && order.get(0) == first ? order : List.of(first);
        int start = known == null || known.direct == null ? -1 : known.direct.getOrDefault(first, -1);
        int seen = 0;
        ICraftingProvider next = first;
        while (start >= 0 && seen < order.size() && order.get((start + seen) % order.size()) == next) {
            seen++;
            if (!live.hasNext()) return seen == order.size() ? order : prefix(order, start, seen);
            next = live.next();
        }
        var changed = prefix(order, start, seen);
        changed.add(next);
        while (live.hasNext()) changed.add(live.next());
        return changed;
    }

    private static List<ICraftingProvider> prefix(List<ICraftingProvider> order, int start, int seen) {
        var current = new ArrayList<ICraftingProvider>();
        for (int i = 0; i < seen; i++) current.add(order.get((start + i) % order.size()));
        return current;
    }

    =======>>>>>>>

    parent of 9d 463ac3 (Merge pull request #357 from autumn-2-net/feat/cgse-next-0.4)

    private static long copies(IPatternDetails.IInput input, GraphRecipe.Slot<AEKey> slot) {
        for (var possible : input.getPossibleInputs()) {
            if (possible.amount() > 0 && possible.what().getPrimaryKey().equals(slot.key().getPrimaryKey()) &&
                    slot.amount() % possible.amount() == 0)
                return slot.amount() / possible.amount();
        }
        return 0;
    }

    @Override
    public List<OutputObligations.ReturnChoice<AEKey>> returnChoices(GraphRecipe<AEKey> recipe, long runs) {
        if (selectedPattern == null || selectedBatch != runs) throw new IllegalStateException("Unprepared graph return contract");
        List<OutputObligations.ReturnChoice<AEKey>> choices = new ArrayList<>();
        var inputs = selectedPattern.getInputs();
        for (int at = 0; at < recipe.slots().size(); at++) {
            var slot = recipe.slots().get(at);
            int inputSlot = slot.inputSlot() < 0 ? at : slot.inputSlot();
            if (inputSlot < 0 || inputSlot >= inputs.length) throw new IllegalStateException("Return input slot changed");
            var captured = GtlStateReturns.capture(selectedPattern, inputs[inputSlot], slot.key());
            if (!captured.contract().complete()) throw unsupportedReturn(captured, "incomplete_outcomes");
            if (!captured.uncertain()) continue;
            if (captured.nominal() == null) {
                // The worst legal final use has no return. A surviving bonus
                // returns to normal network storage; it is not promised material.
                if (captured.contract().outcomes().stream().noneMatch(Map::isEmpty))
                    throw unsupportedReturn(captured, "missing_nominal_outcome");
                continue;
            }
            var allowed = new LinkedHashSet<AEKey>();
            for (var outcome : captured.contract().outcomes()) {
                if (outcome.size() != 1) throw unsupportedReturn(captured, "optional_or_multiple_remainder");
                var value = outcome.entrySet().iterator().next();
                if (value.getValue() != 1L) throw unsupportedReturn(captured, "non_unit_remainder");
                allowed.add(value.getKey());
            }
            long copies = copies(inputs[inputSlot], slot);
            if (copies <= 0) throw unsupportedReturn(captured, "input_amount_changed");
            long amount = CheckedAmounts.multiply(copies, slot.configuration() ? 1 : runs);
            int merged = -1;
            for (int index = 0; index < choices.size(); index++) {
                var previous = choices.get(index);
                boolean equivalent = previous.predicted().equals(captured.nominal()) && previous.allowed().equals(allowed);
                if (!equivalent && previous.allowed().stream().anyMatch(allowed::contains))
                    throw unsupportedReturn(captured, "overlapping_state_return_owners");
                if (equivalent && previous.inputSlot() == inputSlot) merged = index;
            }
            if (merged >= 0) amount = CheckedAmounts.add(amount, choices.remove(merged).amount());
            choices.add(new OutputObligations.ReturnChoice<>(inputSlot, captured.nominal(), allowed, amount));
        }
        selectedReturns = List.copyOf(choices);
        return selectedReturns;
    }

    private static PlanningFailure unsupportedReturn(GtlStateReturns.Capture captured, String detail) {
        return new PlanningFailure(GraphPlan.Result.UNSUPPORTED_PATTERN_SEMANTICS,
                detail + "; semantics=" + captured.contract().semantics());
    }

    private static KeyCounter[] inputs(GraphRecipe<AEKey> recipe, long batch, int slots) {
        KeyCounter[] inputs = new KeyCounter[slots];
        for (int i = 0; i < slots; i++) inputs[i] = new KeyCounter();
        for (int i = 0; i < recipe.slots().size(); i++) {
            var slot = recipe.slots().get(i);
            int index = slot.inputSlot() < 0 ? i : slot.inputSlot();
            inputs[index].add(slot.key(), CheckedAmounts.multiply(slot.amount(), slot.configuration() ? 1 : batch));
        }
        return inputs;
    }

    @Override
    public GraphJobRuntime.Outcome push(GraphRecipe<AEKey> recipe, long runs, Map<AEKey, Long> inputs) {
        if (selectedProvider == null || selectedBatch != runs) throw new IllegalStateException("Unprepared graph dispatch");
        var receivable = new LinkedHashSet<>(recipe.executionOutputs().keySet());
        for (var choice : selectedReturns) receivable.addAll(choice.allowed());
        for (AEKey key : receivable) {
            host.requesting(key, true);
            ((GraphRequestTracker) service).gtlcore$expectGraphOutput(key);
        }
        boolean accepted = GraphDispatchContext.call(controller, recipe.inputs(), runs, () -> {
            if (!GraphDispatchContext.allowed(selectedProvider, selectedPattern) ||
                    GraphDispatchContext.capacity(selectedProvider, selectedPattern, runs) < runs)
                return false;
            return selectedProvider.pushPattern(selectedPattern, selectedInputs);
        });
        if (!accepted) {
            // A false return is refundable only under the provider's no-side-effect
            // contract. Detect consumed/mutated slot counters rather than knowingly
            // cloning transferred inputs back into the CPU.
            KeyCounter[] original = inputs(recipe, runs, selectedInputs.length);
            for (int i = 0; i < original.length; i++) {
                for (var entry : original[i]) if (selectedInputs[i].get(entry.getKey()) != entry.getLongValue()) return GraphJobRuntime.Outcome.IN_DOUBT;
                for (var entry : selectedInputs[i]) if (original[i].get(entry.getKey()) != entry.getLongValue()) return GraphJobRuntime.Outcome.IN_DOUBT;
            }
            reason = "PROVIDER_REJECTED";
            return GraphJobRuntime.Outcome.REJECTED;
        }
        double extracted = energy.extractAEPower(selectedPower, Actionable.MODULATE, PowerMultiplier.CONFIG);
        if (extracted < selectedPower - 0.01) return GraphJobRuntime.Outcome.IN_DOUBT;
        if (singleProvider) lastAccepted.put(recipe.binding(), selectedProvider);
        if (profile != null) profile.accepted();
        return GraphJobRuntime.Outcome.ACCEPTED;
    }

    @Override
    public long deliver(AEKey key, long amount) {
        if (host.grid() == null) return 0;
        return link.isStandalone() ? host.grid().getStorageService().getInventory().insert(key, amount, Actionable.MODULATE, host.source()) :
                link.insert(key, amount, Actionable.MODULATE);
    }

    @Override
    public long refund(AEKey key, long amount) {
        if (host.grid() == null) return 0;
        return host.grid().getStorageService().getInventory().insert(key, amount, Actionable.MODULATE, host.source());
    }
}
