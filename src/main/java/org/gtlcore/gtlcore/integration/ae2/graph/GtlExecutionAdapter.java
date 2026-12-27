package org.gtlcore.gtlcore.integration.ae2.graph;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.patternrelay.PatternRelayPart;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingLink;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.me.service.CraftingService;
import org.cgse.core.*;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Main-thread bridge to registered effective patterns and their real provider slots. */
public final class GtlExecutionAdapter implements GraphJobRuntime.Adapter<AEKey> {

    private final @Nullable GraphCpuController controller;
    private final GraphCpuHost host;
    private final CraftingLink link;
    private final Map<String, IPatternDetails> bindings = new HashMap<>();
    private final Map<String, Cursor> rotations = new WeakHashMap<>();

    private final Map<String, Route> routes = new HashMap<>();
    private final Map<Set<ICraftingProvider>, Pool> pools = new HashMap<>();
    private final Map<ICraftingProvider, Pool> singles = new IdentityHashMap<>();
    private Route probed;

    // The first element of AE's cyclic enumeration is shared across
    // consumers. Count from a stable origin even when another CPU has
    // advanced it, or when an unrelated provider has re-registered.
    // Retain neither the grid nor an old grant. Only the fresh list is
    // allowed to supply a provider.
    private static final class Cursor {

        private WeakReference<ICraftingProvider> origin;
        private int offset;

        int start(List<ICraftingProvider> providers, ICraftingProvider liveFirst) {
            int size = providers.size();
            if (offset >= size) offset %= size;
            var first = origin == null ? null : origin.get();
            if (first != null) {
                for (int i = 0; i < size; i++) if (providers.get(i) == first) return (i + offset) % size;
            }
            origin = new WeakReference<>(liveFirst);
            for (int i = 0; i < size; i++) if (providers.get(i) == liveFirst) return (i + offset) % size;
            throw new IllegalStateException("Missing live provider");
        }
    }

    private static final class Pool {

        int bindings;
    }

    // A provider can implement value equality. Only actual slots on the
    // same objects can share a completion wake. Keep an identity order for
    // fast comparisons and use complete identity sets for shared wakes.
    private static final class Route {

        final List<ICraftingProvider> ordered;
        final @Nullable IdentityHashMap<ICraftingProvider, Integer> direct;
        final Pool pool;
        boolean accepted;
        private long deferred;
        private String recipe;
        private int lap;

        // Only complete direct rotations are indexed. Pool membership and
        // refusal preference both use object identity, even if AE changes
        // the order of the iterator between two requests.
        private long bit(ICraftingProvider provider) {
            Integer index = direct == null ? null : direct.get(provider);
            return index == null ? 0 : 1L << index;
        }

        long deferredFor(String id) {
            return deferred != 0 && id.equals(recipe) ? deferred : 0;
        }

        void refused(String id, ICraftingProvider provider) {
            if (direct == null) return;
            if (deferredFor(id) == 0) {
                recipe = id;
                deferred = 0;
                lap = ordered.size();
            }
            deferred |= bit(provider);
        }

        void confirmed(String id, ICraftingProvider provider) {
            accepted = true;
            if (deferredFor(id) == 0) return;
            deferred &= ~bit(provider);
            if (--lap == 0) deferred = 0;
            if (deferred == 0) recipe = null;
        }

        Route(List<ICraftingProvider> ordered, @Nullable IdentityHashMap<ICraftingProvider, Integer> direct, Pool pool) {
            this.ordered = ordered;
            this.direct = direct;
            this.pool = pool;
        }
    }

    private final BindingProfile profile = Boolean.getBoolean("gtlcore.cgse.profileBindings") ? new BindingProfile() : null;
    private boolean retryOnOutput;
    /** Bindings already searched in this provider generation; the registry scan is a last resort. */
    private final Set<String> scannedBindings = new HashSet<>();
    private long epoch = Long.MIN_VALUE;
    private CraftingService service;
    private IEnergyService energy;
    private ICraftingProvider selectedProvider;
    private IPatternDetails selectedPattern;
    private KeyCounter[] selectedInputs;
    private double selectedPower;
    private double refusedPower;
    private boolean rankRefusals;
    private KeyCounter[] quotedInputs;
    private GraphRecipe<AEKey> quotedRecipe;
    private long quoteBatch;

    private long selectedBatch;
    private List<OutputObligations.ReturnChoice<AEKey>> selectedReturns = List.of();
    private String reason = "";
    private String bindingFailure = "";
    private String bindingDetail = "";
    private GraphRecipe<AEKey> unavailable;

    public GtlExecutionAdapter(GraphCpuHost host, CraftingLink link) {
        this(null, host, link);
    }

    public GtlExecutionAdapter(@Nullable GraphCpuController controller, GraphCpuHost host, CraftingLink link) {
        this.controller = controller;
        this.host = host;
        this.link = link;
    }

    public void services(CraftingService service, IEnergyService energy) {
        services(service, energy, false);
    }

    void services(CraftingService service, IEnergyService energy, boolean rankRefusals) {
        this.rankRefusals = rankRefusals;
        boolean reconnected = this.service != service;
        this.service = service;
        this.energy = energy;
        long version = ((GraphRequestTracker) service).gtlcore$graphProviderGeneration();
        if (reconnected || version != epoch) {
            if (profile != null) profile.evicted += bindings.size();
            bindings.clear();
            routes.clear();
            quotedInputs = null;
            quotedRecipe = null;
            probed = null;
            pools.clear();
            singles.clear();
            if (reconnected) rotations.clear();
            scannedBindings.clear();
            epoch = version;
        }
    }

    // Record a real dispatch miss, not a lookup made by diagnostics or by
    // validation of a speculative replacement. A busy provider is still live.
    GraphRecipe<AEKey> takeUnavailable() {
        var miss = unavailable;
        unavailable = null;
        return miss;
    }

    boolean hasProvider(GraphRecipe<AEKey> recipe) {
        IPatternDetails pattern = resolve(recipe);
        if (pattern == null) return false;
        if (service.getProviders(pattern).iterator().hasNext()) return true;
        return mismatch("NO_REGISTERED_PROVIDER", recipe.id());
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

    /** The optional probe never authorizes a batch or consumes power. */
    public double retryPower() {
        return refusedPower;
    }

    public boolean canSupplyPower(double demand) {
        return energy.extractAEPower(demand, Actionable.SIMULATE, PowerMultiplier.CONFIG) >= demand - 0.01;
    }

    /** Only a completed probe of every direct provider can report a busy pool. */
    public Object providerPool() {
        if (probed == null) return null;
        if (selectedProvider == null) {
            if (probed.pool.bindings < 2) return null;
            retryOnOutput = true;
        }
        return probed.pool;
    }

    private void forget(String binding) {
        Route previous = routes.remove(binding);
        if (previous == null || --previous.pool.bindings != 0) return;
        if (previous.direct == null) singles.remove(previous.ordered.get(0));
        else pools.remove(previous.direct.keySet());
    }

    private Route directRoute(String binding, List<ICraftingProvider> providers, @Nullable Route known) {
        if (known != null && providers == known.ordered) return known;
        IdentityHashMap<ICraftingProvider, Integer> direct = null;
        Pool pool;
        if (providers.size() == 1) {
            var provider = providers.get(0);
            if (provider instanceof PatternRelayPart) {
                forget(binding);
                return null;
            }
            // A singleton has a complete identity key without building a set.
            pool = singles.computeIfAbsent(provider, ignored -> new Pool());
        } else {
            direct = new IdentityHashMap<>(providers.size());
            for (var provider : providers) {
                if (provider instanceof PatternRelayPart || direct.put(provider, direct.size()) != null) {
                    forget(binding);
                    return null;
                }
            }
            pool = pools.computeIfAbsent(direct.keySet(), ignored -> new Pool());
        }
        if (known != null && pool == known.pool) return known;
        pool.bindings++;
        forget(binding);
        var route = new Route(providers, direct, pool);
        routes.put(binding, route);
        return route;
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
            forget(recipe.binding());
            if (profile != null) profile.invalidate(bindingFailure);
        }
        bindings.remove(recipe.binding());
        List<IPatternDetails> candidates = new ArrayList<>();
        Set<IPatternDetails> seen = null;
        for (AEKey key : recipe.executionOutputs().keySet()) {
            var registered = service.getCraftingFor(key);
            for (IPatternDetails pattern : registered) {
                if (seen != null && !seen.add(pattern)) continue;
                // A sole, still-registered ordinary handle can also win the
                // equivalent-processing pass below. With no competing binding
                // to rank, check its live contract directly.
                boolean sole = pattern == captured && pattern.getClass() == AEProcessingPattern.class &&
                        registered.size() == 1 && seen == null && uncontested(recipe, key, pattern);
                if (matches(pattern, recipe, sole)) {
                    bindings.put(recipe.binding(), pattern);
                    return pattern;
                }
                if (seen == null) {
                    seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                    seen.add(pattern);
                }
                candidates.add(pattern);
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
            if (pattern.getClass() == AEProcessingPattern.class && matches(pattern, recipe, true)) {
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
                if (matches(pattern, recipe, false)) {
                    bindings.put(recipe.binding(), pattern);
                    return pattern;
                }
            }
        }
        return null;
    }

    // AE indexes by primary output. A re-encoded alternative may be
    // registered under a different output of the same job. Give every
    // such binding the exact match pass before accepting an equivalent.
    private boolean uncontested(GraphRecipe<AEKey> recipe, AEKey indexed, IPatternDetails captured) {
        if (recipe.executionOutputs().size() == 1) return true;
        for (var output : recipe.executionOutputs().keySet()) {
            if (output.equals(indexed)) continue;
            for (var pattern : service.getCraftingFor(output)) {
                if (pattern != captured) return false;
            }
        }
        return true;
    }

    private String fingerprint(IPatternDetails pattern) {
        if (profile != null) profile.fingerprints++;
        return PatternFingerprint.of(pattern);
    }

    private boolean matches(IPatternDetails pattern, GraphRecipe<AEKey> recipe, boolean equivalentProcessing) {
        // Only exact registration and custom patterns depend on the encoded identity.
        // On a warm ordinary processing route, compare the live execution contract
        // directly. A generation alone never validates mutable inputs or outputs.
        if (!equivalentProcessing || pattern.getClass() != AEProcessingPattern.class) {
            String fingerprint = fingerprint(pattern);
            if (!fingerprint.equals(recipe.binding())) {
                if (bindingFailure.equals("NO_REGISTERED_PATTERN")) mismatch("PATTERN_FINGERPRINT_CHANGED",
                        "current=" + fingerprint + " pattern=" + pattern.getClass().getName() + " outputs=" + java.util.Arrays.toString(pattern.getOutputs()));
                return false;
            }
        }
        long[] selectedMultipliers = new long[pattern.getInputs().length];
        var outputs = pattern.getOutputs();
        Map<AEKey, Long> currentOutputs = recipe.executionOutputs();
        if (pattern.getClass() != AEProcessingPattern.class || !sameOutputs(outputs, currentOutputs)) {
            currentOutputs = new LinkedHashMap<>();
            for (var output : outputs) currentOutputs.merge(output.what(), output.amount(), CheckedAmounts::add);
        }
        for (int i = 0; i < recipe.slots().size(); i++) {
            var slot = recipe.slots().get(i);
            int inputSlot = slot.inputSlot() < 0 ? i : slot.inputSlot();
            if (inputSlot < 0 || inputSlot >= pattern.getInputs().length) return mismatch("INPUT_SLOT_CHANGED", "slot=" + inputSlot + " current_slots=" + pattern.getInputs().length);
            var input = pattern.getInputs()[inputSlot];
            if (slot.configuration() != (pattern.supportsPushInputsToExternalInventory() && GtlDispatchPolicy.configuration(slot.key()))) return mismatch("INPUT_CONFIGURATION_CHANGED", "slot=" + slot);
            // Reuse implies configuration on both sides of the contract.
            if (slot.configuration() && slot.reusable() != GtlDispatchPolicy.reusable(slot.key()))
                return mismatch("INPUT_REUSE_CHANGED", "slot=" + slot);
            if (!input.isValid(slot.key(), host.level())) return mismatch("INPUT_NOT_VALID", "slot=" + slot);
            long copies = copies(input, slot);
            if (copies <= 0) return mismatch("INPUT_AMOUNT_CHANGED", "slot=" + slot);
            selectedMultipliers[inputSlot] = CheckedAmounts.add(selectedMultipliers[inputSlot], copies);
            var capturedReturn = GtlStateReturns.capture(pattern, input, slot.key());
            if (!capturedReturn.contract().complete()) return mismatch("UNSUPPORTED_PATTERN_SEMANTICS",
                    "slot=" + inputSlot + " semantics=" + capturedReturn.contract().semantics());
            AEKey returned = capturedReturn.nominal();
            if (returned != null) {
                if (currentOutputs == recipe.executionOutputs()) currentOutputs = new LinkedHashMap<>(currentOutputs);
                currentOutputs.merge(returned, copies, CheckedAmounts::add);
            }
        }
        for (int i = 0; i < selectedMultipliers.length; i++) if (selectedMultipliers[i] != pattern.getInputs()[i].getMultiplier())
            return mismatch("INPUT_MULTIPLIER_CHANGED", "slot=" + i + " selected=" + selectedMultipliers[i] + " current=" + pattern.getInputs()[i].getMultiplier());
        if (!currentOutputs.equals(recipe.executionOutputs())) return mismatch("REMAINDER_OR_OUTPUT_CHANGED", "selected=" + recipe.executionOutputs() + " current=" + currentOutputs);
        bindingFailure = "";
        bindingDetail = "";
        return true;
    }

    // Compare the live condensed outputs on every probe. Reordering, duplicate
    // keys and extra remainders fall back to the full amount aggregation.
    private static boolean sameOutputs(GenericStack[] outputs, Map<AEKey, Long> expected) {
        if (outputs.length != expected.size()) return false;
        if (outputs.length == 1) {
            Long amount = expected.get(outputs[0].what());
            return amount != null && amount == outputs[0].amount();
        }
        var keys = expected.keySet().iterator();
        for (var output : outputs) {
            var key = keys.next();
            if (!key.equals(output.what()) || expected.get(key) != output.amount()) return false;
        }
        return true;
    }

    private boolean mismatch(String failure, String detail) {
        bindingFailure = failure;
        bindingDetail = detail;
        return false;
    }

    @Override
    public long capacity(GraphRecipe<AEKey> recipe, long requested) {
        refusedPower = 0;
        retryOnOutput = false;
        probed = null;
        selectedProvider = null;
        selectedReturns = List.of();
        if (profile != null) profile.begin();
        selectedPattern = resolve(recipe);
        if (profile != null) profile.end();
        if (selectedPattern == null) {
            unavailable = recipe;
            reason = "PLAN_STALE_OR_PROVIDER_OFFLINE";
            return 0;
        }
        var live = service.getProviders(selectedPattern).iterator();
        if (!live.hasNext()) {
            forget(recipe.binding());
            rotations.remove(recipe.binding());
            bindings.remove(recipe.binding());
            unavailable = recipe;
            reason = "PROVIDER_OFFLINE";
            return 0;
        }
        // Consume the same complete rotation before calling any provider.
        var first = live.next();
        var known = routes.get(recipe.binding());
        var providers = rotation(known, first, live);
        var cursor = providers.size() == 1 ? null : rotations.computeIfAbsent(recipe.binding(), ignored -> new Cursor());
        int limit = Math.min(64, providers.size());
        if (limit < providers.size()) forget(recipe.binding());
        var route = limit == providers.size() ? directRoute(recipe.binding(), providers, known) : null;
        int start = cursor == null ? 0 : cursor.start(providers, first);
        boolean allBusy = route != null;
        // A provider may keep any counters exposed to pushPattern.
        // Only the most recent unpaid quote can cross a scan boundary.
        KeyCounter[] inputs = null;
        long prepared = 0;
        // A clean rejection is local to the binding. Keep the ordinary
        // order within each pass. Probe delayed slots too if no other
        // machine is ready, and forget the preference after one paid lap.
        int origin = cursor == null ? 0 : cursor.offset;
        long deferred = rankRefusals && route != null ? route.deferredFor(recipe.id()) : 0;
        long later = 0;
        for (int i = 0; i < limit || later != 0;) {
            boolean primary = i < limit;
            int offset = primary ? i++ : Long.numberOfTrailingZeros(later);
            int index = (start + offset) % providers.size();
            ICraftingProvider provider = providers.get(index);
            if (!primary) later &= later - 1;
            else if (deferred != 0 && (deferred & route.bit(provider)) != 0) {
                later |= 1L << offset;
                continue;
            }
            if (deferred != 0) cursor.offset = (origin + offset + 1) % providers.size();
            else if (cursor != null && ++cursor.offset == providers.size()) cursor.offset = 0;
            if (provider.isBusy()) {
                reason = "PROVIDERS_BUSY";
                continue;
            }
            allBusy = false;
            if (provider instanceof GraphDispatchPreflight check &&
                    !GraphDispatchContext.call(controller, recipe.inputs(), requested, () -> GraphDispatchContext.allowed(provider, selectedPattern))) {
                reason = check.gtlcore$graphBlockReason(selectedPattern);
                continue;
            }
            boolean expanded = GtlDispatchPolicy.expanded(selectedPattern, provider);
            // Without expansion or preflight this quote has no callbacks.
            // Every push still carries the selected inputs and CPU.
            long batch = !expanded && !(provider instanceof GraphDispatchPreflight) ?
                    GtlDispatchPolicy.capacity(selectedPattern, provider, requested, false) :
                    GraphDispatchContext.call(controller, recipe.inputs(), requested, () -> {
                        long offered = GtlDispatchPolicy.capacity(selectedPattern, provider, requested, expanded);
                        return GraphDispatchContext.capacity(provider, selectedPattern, offered);
                    });
            if (batch == 0) {
                reason = "PROVIDERS_BUSY";
                continue;
            }
            batch = Math.min(requested, batch);
            int slots = selectedPattern.getInputs().length;
            if (inputs == null || prepared != batch || inputs.length != slots) {
                // Only an unpaid power quote may lend counters. Remove
                // it before any callback, including a simulation.
                if (quotedRecipe == recipe && quoteBatch == batch && quotedInputs.length == slots) {
                    inputs = quotedInputs;
                    quotedInputs = null;
                    quotedRecipe = null;
                } else inputs = inputs(recipe, batch, slots);
                prepared = batch;
            }
            double power = GtlDispatchPolicy.power(CraftingCpuHelper.calculatePatternPower(inputs), batch, expanded);
            if (!Double.isFinite(power) || power < 0) throw new IllegalStateException("Invalid pattern energy quote");
            if (!canSupplyPower(power)) {
                if (refusedPower == 0 || power < refusedPower) refusedPower = power;
                reason = "WAIT_ENERGY";
                continue;
            }
            selectedProvider = provider;
            probed = route;
            selectedInputs = inputs;
            refusedPower = 0;
            selectedPower = power;
            selectedBatch = batch;
            reason = "";
            return batch;
        }
        // A complete output may justify rechecking this exact set of busy machines.
        // This does not identify a slot or authorize a transfer across providers.
        if (deferred != 0) cursor.offset = origin;
        if (inputs != null) {
            quotedInputs = inputs;
            quotedRecipe = recipe;
            quoteBatch = prepared;
        }
        if (allBusy) probed = route;
        retryOnOutput = allBusy && route.accepted;
        return 0;
    }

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
        List<OutputObligations.ReturnChoice<AEKey>> choices = List.of();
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
            if (choices.isEmpty()) choices = new ArrayList<>();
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

    private boolean intact(GraphRecipe<AEKey> recipe, long runs) {
        // A one-to-one layout can be checked against its slots directly.
        // Establish the whole layout first: later slots can alias earlier ones.
        if (selectedInputs.length == recipe.slots().size()) {
            for (int i = 0; i < selectedInputs.length; i++) {
                int slot = recipe.slots().get(i).inputSlot();
                if (slot >= 0 && slot != i) return matchesAggregated(recipe, runs);
            }
            for (int i = 0; i < selectedInputs.length; i++) {
                var slot = recipe.slots().get(i);
                var offered = selectedInputs[i];
                long amount = CheckedAmounts.multiply(slot.amount(), slot.configuration() ? 1 : runs);
                if (offered == null || offered.get(slot.key()) != amount) return false;
                for (var entry : offered)
                    if (entry.getLongValue() != 0 && !slot.key().equals(entry.getKey())) return false;
            }
            return true;
        }
        return matchesAggregated(recipe, runs);
    }

    private boolean matchesAggregated(GraphRecipe<AEKey> recipe, long runs) {
        KeyCounter[] original = inputs(recipe, runs, selectedInputs.length);
        for (int i = 0; i < original.length; i++) {
            if (selectedInputs[i] == null) return false;
            for (var entry : original[i]) if (selectedInputs[i].get(entry.getKey()) != entry.getLongValue()) return false;
            for (var entry : selectedInputs[i]) if (original[i].get(entry.getKey()) != entry.getLongValue()) return false;
        }
        return true;
    }

    @Override
    public GraphJobRuntime.Outcome push(GraphRecipe<AEKey> recipe, long runs, Map<AEKey, Long> inputs) {
        if (selectedProvider == null || selectedBatch != runs) throw new IllegalStateException("Unprepared graph dispatch");
        Set<AEKey> receivable = recipe.executionOutputs().keySet();
        if (!selectedReturns.isEmpty()) {
            receivable = new LinkedHashSet<>(receivable);
            for (var choice : selectedReturns) receivable.addAll(choice.allowed());
        }
        for (AEKey key : receivable) {
            host.requesting(key, true);
            ((GraphRequestTracker) service).gtlcore$expectGraphOutput(key);
        }
        boolean accepted = GraphDispatchContext.call(controller, recipe.inputs(), runs, () -> {
            if (!GraphDispatchContext.allowed(selectedProvider, selectedPattern) ||
                    GraphDispatchContext.capacity(selectedProvider, selectedPattern, runs) < runs)
                return false;
            // A request notification or provider callback may have
            // synchronously stopped the CPU before the physical push.
            if (controller != null && (link.isCanceled() || controller.suspended())) return false;
            return selectedProvider.pushPattern(selectedPattern, selectedInputs);
        });
        if (!accepted) {
            // A false return is refundable only under the provider's no-side-effect
            // contract. Detect consumed/mutated slot counters rather than knowingly
            // cloning transferred inputs back into the CPU.
            if (!intact(recipe, runs)) return GraphJobRuntime.Outcome.IN_DOUBT;
            if (rankRefusals && probed != null) probed.refused(recipe.id(), selectedProvider);
            reason = "PROVIDER_REJECTED";
            return GraphJobRuntime.Outcome.REJECTED;
        }
        double extracted = energy.extractAEPower(selectedPower, Actionable.MODULATE, PowerMultiplier.CONFIG);
        if (extracted < selectedPower - 0.01) return GraphJobRuntime.Outcome.IN_DOUBT;
        if (probed != null) probed.confirmed(recipe.id(), selectedProvider);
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
