package org.gtlcore.gtlcore.common.machine.virtual;

import com.lowdragmc.lowdraglib.side.fluid.FluidHelper;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Encodes and identifies synthetic {@code AEProcessingPattern} instances for {@code VirtualIngredientSupplyMachine}'s
 * on-demand {@code ICraftingProvider} bridge: {@code 1x item} (or {@code 1000 mB fluid}) {@code -> 1x sealed wrapper}.
 * <p>
 * Using real {@code AEProcessingPattern} instances preserves CGSE's {@code AEProcessingPattern$Input} exact-input fast
 * path and {@code GtlExecutionAdapter}'s equivalent-processing check while working natively in AE2 crafting UIs.
 */
public final class VirtualSupplyPatternHelper {

    public static final String TAG_VIRTUAL_SUPPLY_PATTERN = "gtlcoreVirtualSupply";

    private VirtualSupplyPatternHelper() {}

    public static long requiredInputAmount(AEKey payload) {
        return payload instanceof AEFluidKey ? FluidHelper.getBucket() : 1L;
    }

    /**
     * Returns {@code true} if {@code pattern} is a synthetic bridge pattern published by a
     * VirtualIngredientSupplyMachine.
     */
    public static boolean isVirtualSupplyPattern(@Nullable IPatternDetails pattern) {
        if (pattern == null) return false;
        AEItemKey def = pattern.getDefinition();
        if (def == null) return false;
        CompoundTag tag = def.getTag();
        return tag != null && tag.getBoolean(TAG_VIRTUAL_SUPPLY_PATTERN);
    }

    /** Builds or reuses a cached {@code AEProcessingPattern} for {@code payload -> 1x sealed virtual_ingredient}. */
    @Nullable
    public static IPatternDetails getOrCreatePattern(AEKey payload, Level level, Map<AEKey, IPatternDetails> cache) {
        AEKey canonical = VirtualIngredientRegistry.canonicalPayload(payload);
        if (canonical == null) return null;
        IPatternDetails cached = cache.get(canonical);
        if (cached != null) return cached;

        AEItemKey wrapperKey = VirtualIngredientRegistry.toSealedWrapperKey(canonical);
        if (wrapperKey == null) return null;

        long inAmount = requiredInputAmount(canonical);
        GenericStack[] inputs = new GenericStack[] { new GenericStack(canonical, inAmount) };
        GenericStack[] outputs = new GenericStack[] { new GenericStack(wrapperKey, 1L) };
        try {
            ItemStack encoded = PatternDetailsHelper.encodeProcessingPattern(inputs, outputs);
            encoded.getOrCreateTag().putBoolean(TAG_VIRTUAL_SUPPLY_PATTERN, true);
            IPatternDetails decoded = PatternDetailsHelper.decodePattern(encoded, level);
            if (decoded != null) {
                cache.put(canonical, decoded);
            }
            return decoded;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
