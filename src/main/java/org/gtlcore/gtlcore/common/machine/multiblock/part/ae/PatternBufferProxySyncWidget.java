package org.gtlcore.gtlcore.common.machine.multiblock.part.ae;

import com.lowdragmc.lowdraglib.gui.widget.Widget;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.BitSet;

/**
 * Copies the server buffer's recipe cache flags to a virtual client buffer that has no block entity sync.
 */
final class PatternBufferProxySyncWidget extends Widget {

    private final MEPatternBufferPartMachine machine;
    private final boolean[] cacheRecipe;
    private final BitSet sent = new BitSet();

    PatternBufferProxySyncWidget(MEPatternBufferPartMachine machine) {
        super(0, 0, 0, 0);
        this.machine = machine;
        this.cacheRecipe = machine.cacheRecipe;
    }

    @Override
    public void writeInitialData(FriendlyByteBuf buffer) {
        for (int slot = 0; slot < cacheRecipe.length; slot++) {
            sent.set(slot, cacheRecipe[slot]);
        }
        buffer.writeBitSet(sent);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readInitialData(FriendlyByteBuf buffer) {
        BitSet cached = buffer.readBitSet();
        if (isTracked()) {
            return;
        }
        for (int slot = 0; slot < cacheRecipe.length; slot++) {
            cacheRecipe[slot] = cached.get(slot);
        }
    }

    @Override
    public void detectAndSendChanges() {
        for (int slot = 0; slot < cacheRecipe.length; slot++) {
            boolean cached = cacheRecipe[slot];
            if (sent.get(slot) == cached) {
                continue;
            }
            sent.set(slot, cached);
            writeUpdateInfo(slot, buffer -> buffer.writeBoolean(cached));
        }
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void readUpdateInfo(int id, FriendlyByteBuf buffer) {
        boolean cached = buffer.readBoolean();
        if (!isTracked()) {
            cacheRecipe[id] = cached;
        }
    }

    private boolean isTracked() {
        return PatternBufferProxyUIFactory.getClientBuffer(machine.getLevel(), machine.getPos()) == machine;
    }
}
