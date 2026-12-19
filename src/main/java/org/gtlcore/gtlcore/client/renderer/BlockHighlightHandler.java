package org.gtlcore.gtlcore.client.renderer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 结构检测和终端定位用的方块高亮数据。
 * <p>
 * 不再写 Glodium 的优先队列：ObjectHeapPriorityQueue 的 enqueue 先自增 size 再写数组，一次越界后 size 会永久大于底层数组长度，
 * 之后每次高亮都抛 AIOOBE。这里换成普通 List，渲染由 {@link org.gtlcore.gtlcore.client.fix.ShaderHighlightOverlay} 负责。
 * <p>
 * 与 {@link org.gtlcore.gtlcore.client.fix.ShaderHighlightOverlay} 一起搬自 GTLAdditions 的 {@code ClientCloudHighlighter}。
 */
public final class BlockHighlightHandler {

    private static final List<Entry> ENTRIES = new ArrayList<>();

    public static void highlight(BlockPos pos, ResourceKey<Level> dim, long time) {
        highlight(pos, null, dim, time, new AABB(pos));
    }

    public static void highlight(BlockPos pos, @Nullable Direction face, ResourceKey<Level> dim, long time, AABB box) {
        ENTRIES.removeIf(entry -> entry.pos().equals(pos) && entry.dim().equals(dim) && entry.face() == face);
        ENTRIES.add(new Entry(pos, dim, face, box, time));
    }

    public static void removeExpired(long now) {
        ENTRIES.removeIf(entry -> now > entry.expireTime());
    }

    public static List<Entry> entries() {
        return ENTRIES;
    }

    public static boolean blink() {
        return ((System.currentTimeMillis() / 500) & 1) != 0;
    }

    public record Entry(BlockPos pos, ResourceKey<Level> dim, @Nullable Direction face, AABB box, long expireTime) {}
}
