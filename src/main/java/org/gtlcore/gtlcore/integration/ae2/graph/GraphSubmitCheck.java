package org.gtlcore.gtlcore.integration.ae2.graph;

import net.minecraft.world.level.Level;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.me.service.CraftingService;
import org.cgse.core.CheckedAmounts;
import org.cgse.core.ExactAmounts;
import org.cgse.core.GraphRecipe;
import org.jetbrains.annotations.Nullable;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Server-thread contract shared by publication, CPU intake and live dispatch. */
final class GraphSubmitCheck {

    private final @Nullable BindingProfile profile;
    String failure = "";
    String detail = "";

    GraphSubmitCheck(@Nullable BindingProfile profile) {
        this.profile = profile;
    }

    // Only a captured AE emitter may promise a future insertion. A saturated
    // generator still has to supply its first physical window. Remaining
    // exact units above that window are accounted for by the job runtime.
    static long requiredStock(CraftingService service, AEKey key, BigInteger initial, BigInteger emitted) {
        return ExactAmounts.capped(requiredStockExact(service, key, initial, emitted));
    }

    static BigInteger requiredStockExact(CraftingService service, AEKey key, BigInteger initial, BigInteger emitted) {
        return emitted.signum() > 0 && service.canEmitFor(key) ? initial.subtract(emitted) : initial;
    }

    static @Nullable IPatternDetails resolve(CraftingService service, Level level, GraphRecipe<AEKey> recipe,
                                            @Nullable IPatternDetails captured) {
        var check = new GraphSubmitCheck(null);
        return check.live(service, level, recipe, captured);
    }

    @Nullable IPatternDetails live(CraftingService service, Level level, GraphRecipe<AEKey> recipe,
                                   @Nullable IPatternDetails captured) {
        reset();
        return find(service, level, recipe, captured, true, null);
    }

    void reset() {
        failure = "NO_REGISTERED_PATTERN";
        detail = "";
    }

    // Dispatch already consumes the current provider iterator for capacity
    // and rotates it once. Only intake and publication require a prior probe.
    @Nullable IPatternDetails find(CraftingService service, Level level, GraphRecipe<AEKey> recipe,
                                   @Nullable IPatternDetails captured, boolean requireProvider,
                                   @Nullable Set<String> scannedBindings) {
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
                        registered.size() == 1 && seen == null && uncontested(service, recipe, key, pattern);
                if (accept(service, level, pattern, recipe, sole, requireProvider)) return pattern;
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
                    if (pattern == captured && matches(level, pattern, recipe, false)) return pattern;
                }
            }
        }
        // Encoding identity is stricter than execution identity for ordinary processing
        // patterns (e.g. a re-encoded definition or cosmetic NBT). The complete selected
        // inputs, slot multipliers, remainders and outputs must still match exactly.
        for (var pattern : candidates) {
            if (pattern.getClass() == AEProcessingPattern.class && accept(service, level, pattern, recipe, true, requireProvider)) return pattern;
        }
        // Last resort: AE only indexes a pattern under its primary output. A provider
        // refresh that did not re-index yet, or a primary-output key that went stale,
        // leaves a still-registered pattern unreachable above; the job would then wait
        // forever for a dispatch that can never happen. Sweep the live registry once per
        // binding and provider generation, pruning by primary output first so the
        // fingerprint comparison only runs for plausible handles.
        if (scannedBindings == null || scannedBindings.add(recipe.binding())) {
            for (var pattern : ((GraphRequestTracker) service).gtlcore$registeredGraphPatterns()) {
                if (pattern == null) continue;
                var primary = pattern.getPrimaryOutput();
                if (primary == null || !recipe.executionOutputs().containsKey(primary.what())) continue;
                if (accept(service, level, pattern, recipe, false, requireProvider)) return pattern;
            }
        }
        return null;
    }

    // AE indexes by primary output. A re-encoded alternative may be
    // registered under a different output of the same job. Give every
    // such binding the exact match pass before accepting an equivalent.
    private static boolean uncontested(CraftingService service, GraphRecipe<AEKey> recipe, AEKey indexed, IPatternDetails captured) {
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

    private boolean accept(CraftingService service, Level level, IPatternDetails pattern, GraphRecipe<AEKey> recipe,
                           boolean equivalentProcessing, boolean requireProvider) {
        if (!matches(level, pattern, recipe, equivalentProcessing)) return false;
        // A provider can be busy. The only requirement here is registration.
        // A stale index hit must not hide a second, live equivalent.
        return !requireProvider || service.getProviders(pattern).iterator().hasNext() ||
                mismatch("NO_REGISTERED_PROVIDER", recipe.id());
    }

    boolean matches(Level level, IPatternDetails pattern, GraphRecipe<AEKey> recipe, boolean equivalentProcessing) {
        // Only exact registration and custom patterns depend on the encoded identity.
        // On a warm ordinary processing route, compare the live execution contract
        // directly. A generation alone never validates mutable inputs or outputs.
        if (!equivalentProcessing || pattern.getClass() != AEProcessingPattern.class) {
            String fingerprint = fingerprint(pattern);
            if (!fingerprint.equals(recipe.binding()) && !PatternFingerprint.matchesLegacy(pattern, recipe.binding())) {
                if (failure.equals("NO_REGISTERED_PATTERN")) mismatch("PATTERN_FINGERPRINT_CHANGED",
                        "current=" + fingerprint + " pattern=" + pattern.getClass().getName() + " outputs=" + java.util.Arrays.toString(pattern.getOutputs()));
                return false;
            }
        }
        var inputs = pattern.getInputs();
        long[] selectedMultipliers = new long[inputs.length];
        var outputs = pattern.getOutputs();
        Map<AEKey, Long> currentOutputs = recipe.executionOutputs();
        if (pattern.getClass() != AEProcessingPattern.class || !sameOutputs(outputs, currentOutputs)) {
            currentOutputs = new LinkedHashMap<>();
            for (var output : outputs) currentOutputs.merge(output.what(), output.amount(), CheckedAmounts::add);
        }
        for (int i = 0; i < recipe.slots().size(); i++) {
            var slot = recipe.slots().get(i);
            int inputSlot = slot.inputSlot() < 0 ? i : slot.inputSlot();
            if (inputSlot < 0 || inputSlot >= inputs.length) return mismatch("INPUT_SLOT_CHANGED", "slot=" + inputSlot + " current_slots=" + inputs.length);
            var input = inputs[inputSlot];
            if (slot.configuration() != (pattern.supportsPushInputsToExternalInventory() && GtlDispatchPolicy.configuration(slot.key()))) return mismatch("INPUT_CONFIGURATION_CHANGED", "slot=" + slot);
            // Reuse implies configuration on both sides of the contract.
            if (slot.configuration() && slot.reusable() != GtlDispatchPolicy.reusable(slot.key()))
                return mismatch("INPUT_REUSE_CHANGED", "slot=" + slot);
            if (!input.isValid(slot.key(), level)) return mismatch("INPUT_NOT_VALID", "slot=" + slot);
            long copies = copies(input, slot);
            if (copies <= 0) return mismatch("INPUT_AMOUNT_CHANGED", "slot=" + slot);
            if (input.getMultiplier() < selectedMultipliers[inputSlot] ||
                    copies > input.getMultiplier() - selectedMultipliers[inputSlot])
                return mismatch("INPUT_MULTIPLIER_CHANGED", "slot=" + inputSlot);
            selectedMultipliers[inputSlot] += copies;
            var capturedReturn = GtlStateReturns.capture(pattern, input, slot.key());
            if (!capturedReturn.contract().complete()) return mismatch("UNSUPPORTED_PATTERN_SEMANTICS",
                    "slot=" + inputSlot + " semantics=" + capturedReturn.contract().semantics());
            AEKey returned = capturedReturn.nominal();
            if (returned != null) {
                if (currentOutputs == recipe.executionOutputs()) currentOutputs = new LinkedHashMap<>(currentOutputs);
                currentOutputs.merge(returned, copies, CheckedAmounts::add);
            }
        }
        for (int i = 0; i < selectedMultipliers.length; i++) if (selectedMultipliers[i] != inputs[i].getMultiplier())
            return mismatch("INPUT_MULTIPLIER_CHANGED", "slot=" + i + " selected=" + selectedMultipliers[i] + " current=" + inputs[i].getMultiplier());
        if (!currentOutputs.equals(recipe.executionOutputs())) return mismatch("REMAINDER_OR_OUTPUT_CHANGED", "selected=" + recipe.executionOutputs() + " current=" + currentOutputs);
        failure = "";
        detail = "";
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

    boolean mismatch(String failure, String detail) {
        this.failure = failure;
        this.detail = detail;
        return false;
    }

    static long copies(IPatternDetails.IInput input, GraphRecipe.Slot<AEKey> slot) {
        // A declared variant owns its unit weight, including for a mixed
        // slot. A fuzzy variant can inherit only an unambiguous family weight.
        long exact = 0, family = 0;
        for (var possible : input.getPossibleInputs()) {
            if (!possible.what().getPrimaryKey().equals(slot.key().getPrimaryKey())) continue;
            long amount = possible.amount();
            if (possible.what().equals(slot.key())) {
                if (amount <= 0 || exact != 0 && exact != amount) return 0;
                exact = amount;
            }
            family = amount > 0 && (family == 0 || family == amount) ? amount : -1;
        }
        long unit = exact != 0 ? exact : family;
        return unit > 0 && slot.amount() % unit == 0 ? slot.amount() / unit : 0;
    }
}
