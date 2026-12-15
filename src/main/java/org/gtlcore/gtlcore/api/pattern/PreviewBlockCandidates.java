package org.gtlcore.gtlcore.api.pattern;

import com.gregtechceu.gtceu.api.pattern.predicates.PredicateBlocks;
import com.gregtechceu.gtceu.api.pattern.predicates.SimplePredicate;

import com.lowdragmc.lowdraglib.utils.BlockInfo;

import java.util.function.Supplier;

/**
 * The preview places only the first candidate. Other callers still get the
 * complete ordered array. Each placement owns its mutable BlockInfo.
 */
public final class PreviewBlockCandidates implements Supplier<BlockInfo[]> {

    private final PredicateBlocks predicate;

    public PreviewBlockCandidates(PredicateBlocks predicate) {
        this.predicate = predicate;
    }

    @Override
    public BlockInfo[] get() {
        var blocks = predicate.blocks;
        var result = new BlockInfo[blocks.length];
        for (int i = 0; i < blocks.length; i++) result[i] = BlockInfo.fromBlock(blocks[i]);
        return result;
    }

    public static BlockInfo first(SimplePredicate selected) {
        var supplier = selected.candidates;
        if (supplier instanceof PreviewBlockCandidates plain) {
            var blocks = plain.predicate.blocks;
            return blocks.length == 0 ? BlockInfo.EMPTY : BlockInfo.fromBlock(blocks[0]);
        }
        var result = supplier == null ? null : supplier.get();
        return result == null || result.length == 0 ? BlockInfo.EMPTY : result[0];
    }
}
