package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import appeng.api.stacks.AEKeyType;
import appeng.blockentity.storage.SkyStoneTankBlockEntity;
import appeng.me.storage.ExternalStorageFacade;

import java.util.List;

/** Registers the AE2 sky stone tank as one physical source across all of its accessible sides. */
public final class Ae2SkyStoneTankIdentity {

    private Ae2SkyStoneTankIdentity() {}

    public static boolean register(ServerLevel level, BlockPos pos, Object handler, ExternalStorageFacade facade) {
        if (level == null || pos == null || handler == null || facade == null ||
                facade.getKeyType() != AEKeyType.fluids()) {
            return false;
        }
        if (!(level.getBlockEntity(pos) instanceof SkyStoneTankBlockEntity tank) ||
                handler != tank.getStorage()) {
            return false;
        }
        long ownerId = ExternalIdentityKeyRegistry.intern(tank);
        if (ownerId == 0L) {
            return false;
        }
        long identity = ExternalIdentityKeyRegistry.internView(ownerId, facade.getKeyType(), List.of());
        if (identity == 0L) {
            return false;
        }
        ExternalInventoryIdentity.put(facade, identity);
        return true;
    }
}
