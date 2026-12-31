package org.gtlcore.gtlcore.client.bloom;

import com.gregtechceu.gtceu.api.block.ActiveBlock;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.BitSet;

/**
 * One chunk compiler's visible, already lit quads. The worker owns this object until its
 * parent build is published. It never retains the level, slice, model, sprite or GPU data.
 * No dependency on Embeddium here: the same section renderer also runs on vanilla Forge.
 */
public final class TerrainCapture {

    public interface Backend {

        boolean gtlcore$built(int x, int y, int z);
    }

    public interface InFlight {

        boolean gtlcore$compiling();
    }

    public interface Holder {

        TerrainCapture gtlcore$capture();

        void gtlcore$capture(TerrainCapture capture);
    }

    record Block(BlockState state, byte[] vertices) {}

    final long section, serial, revision;
    final BitSet positions = new BitSet();
    final BitSet local = new BitSet();
    private Int2ObjectOpenHashMap<Block> blocks;
    private ByteBuffer scratch;
    private int index = -1;
    private BlockState state;
    private boolean fullBlock;

    TerrainCapture(long section, long serial, long revision) {
        this.section = section;
        this.serial = serial;
        this.revision = revision;
    }

    public void begin(BlockPos pos, BlockState state) {
        int next = ((pos.getY() & 15) << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
        if (next != index) {
            flush();
            index = next;
            // Keep the dormant counterpart of an active casing available for instant switching.
            if (state.getBlock() instanceof ActiveBlock) positions.set(index);
        }
        if (state != this.state) {
            this.state = state;
            fullBlock = BloomRules.fullBlock(state);
        }
    }

    public void requireLocal() {
        positions.set(index);
        local.set(index);
    }

    public ByteBuffer quad(BakedQuad quad) {
        if (local.get(index) || !fullBlock && !BloomMetadata.matches(quad)) return null;
        if (scratch == null) scratch = ByteBuffer.allocate(1024).order(ByteOrder.nativeOrder());
        if (scratch.remaining() < 128) {
            var larger = ByteBuffer.allocate(Math.multiplyExact(scratch.capacity(), 2)).order(ByteOrder.nativeOrder());
            scratch = larger.put(scratch.flip());
        }
        return scratch;
    }

    private void flush() {
        if (scratch == null || scratch.position() == 0) return;
        if (!local.get(index)) {
            if (blocks == null) blocks = new Int2ObjectOpenHashMap<>();
            positions.set(index);
            // Multiple render layers for a block are consecutive in the supported compiler.
            // If a renderer revisits it out of order we cannot replace its earlier layers.
            if (blocks.containsKey(index)) requireLocal();
            else blocks.put(index, new Block(state, Arrays.copyOf(scratch.array(), scratch.position())));
        }
        scratch.clear();
    }

    public void finish() {
        flush();
        scratch = null;
        state = null;
    }

    Block block(int index) {
        return blocks == null ? null : blocks.get(index);
    }
}
