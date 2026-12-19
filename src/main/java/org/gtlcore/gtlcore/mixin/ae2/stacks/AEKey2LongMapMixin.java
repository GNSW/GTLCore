package org.gtlcore.gtlcore.mixin.ae2.stacks;

import appeng.api.stacks.AEKey;
import com.google.common.math.LongMath;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = { "appeng.api.stacks.AEKey2LongMap$OpenHashMap", "appeng.api.stacks.AEKey2LongMap$AVLTreeMap" }, remap = false)
public abstract class AEKey2LongMapMixin implements Object2LongMap<AEKey> {

    // Both AE2 implementations specialize this method for AEKey, including damageable keys.
    public long addTo(AEKey key, long incr) {
        long oldValue = getLong(key);
        if (incr != 0) put(key, LongMath.saturatedAdd(oldValue, incr));
        return oldValue;
    }
}
