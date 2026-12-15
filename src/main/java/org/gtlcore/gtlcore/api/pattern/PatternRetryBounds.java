package org.gtlcore.gtlcore.api.pattern;

import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.pattern.BlockPattern;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.function.Predicate;

/** Conservative bounds of every candidate layout, including cells not reached by a failed match. */
final class PatternRetryBounds {

    private PatternRetryBounds() {}

    // GT transforms offsets by a signed permutation. Its inverse is its transpose.
    // Project one changed block into pattern space instead of materializing every
    // possible world position for each controller as its chunk loads.
    private record Axes(BlockPos x, BlockPos y, BlockPos z) {

        private static int dot(BlockPos axis, int x, int y, int z) {
            return axis.getX() * x + axis.getY() * y + axis.getZ() * z;
        }

        private static int dot(BlockPos a, BlockPos b) {
            return dot(a, b.getX(), b.getY(), b.getZ());
        }

        boolean orthonormal() {
            return dot(x, x) == 1 && dot(y, y) == 1 && dot(z, z) == 1 &&
                    dot(x, y) == 0 && dot(x, z) == 0 && dot(y, z) == 0;
        }
    }

    @Nullable
    static Predicate<BlockPos> fixedPositions(IMultiController controller, BlockPattern pattern) {
        if (pattern == null) return null;
        int[] repetitions = FixedPatternLayout.repetitions(pattern.aisleRepetitions);
        if (repetitions == null) return null;
        var accessor = (BlockPatternAccessor) pattern;
        var cells = accessor.gtlcore$blockMatches();
        int[] offset = accessor.gtlcore$centerOffset();
        if (repetitions.length != cells.length) return null;
        var groups = accessor.gtlcore$groups();
        if (groups == null || groups.aisleCount() != cells.length) groups = PatternGroups.identity(pattern.aisleRepetitions);
        int[] counts = groups.fixedFromAisles(repetitions);
        if (counts == null) return null;
        int depth = 0;
        for (int n : repetitions) depth += n;
        int[] layers = new int[depth];
        FixedPatternLayout.match(groups, counts, 0, (aisle, z) -> {
            layers[z] = aisle;
            return true;
        });

        BlockPos origin = controller.self().getPos().immutable();
        var up = controller.self().getUpwardsFacing();
        var axes = new ArrayList<Axes>();
        Iterable<Direction> facings = controller.hasFrontFacing() ?
                java.util.List.of(controller.self().getFrontFacing()) : Direction.Plane.HORIZONTAL;
        for (Direction facing : facings) {
            for (int mirror = 0; mirror <= (controller.self().allowFlip() ? 1 : 0); mirror++) {
                var basis = new Axes(accessor.gtlcore$setActualRelativeOffset(1, 0, 0, facing, up, mirror != 0),
                        accessor.gtlcore$setActualRelativeOffset(0, 1, 0, facing, up, mirror != 0),
                        accessor.gtlcore$setActualRelativeOffset(0, 0, 1, facing, up, mirror != 0));
                if (!basis.orthonormal()) return null;
                axes.add(basis);
            }
        }
        return pos -> {
            int dx = pos.getX() - origin.getX();
            int dy = pos.getY() - origin.getY();
            int dz = pos.getZ() - origin.getZ();
            if ((dx | dy | dz) == 0) return true;
            for (int i = 0; i < axes.size(); i++) {
                var basis = axes.get(i);
                int x = Axes.dot(basis.x, dx, dy, dz) + offset[0];
                int y = Axes.dot(basis.y, dx, dy, dz) + offset[1];
                int z = Axes.dot(basis.z, dx, dy, dz);
                if (x < 0 || y < 0) continue;
                int last = Math.min(layers.length - 1, z + offset[4]);
                for (int layer = Math.max(0, z + offset[3]); layer <= last; layer++) {
                    var slice = cells[layers[layer]];
                    if (y < slice.length && x < slice[y].length && !slice[y][x].isAny()) return true;
                }
            }
            return false;
        };
    }

    static BoundingBox create(IMultiController controller, BlockPattern pattern) {
        BlockPos origin = controller.self().getPos();
        BoundingBox bounds = new BoundingBox(origin);
        // A controller may temporarily have no pattern while its mode/contents are being selected.
        if (pattern == null) return bounds;
        BlockPatternAccessor accessor = (BlockPatternAccessor) pattern;
        var cells = accessor.gtlcore$blockMatches();
        int[] offset = accessor.gtlcore$centerOffset();
        int maxDepth = 0;
        for (int[] repetition : pattern.aisleRepetitions) maxDepth += repetition[1];
        if (cells.length == 0 || cells[0].length == 0 || cells[0][0].length == 0 || maxDepth == 0) return bounds;
        int[] xs = { -offset[0], cells[0][0].length - 1 - offset[0] };
        int[] ys = { -offset[1], cells[0].length - 1 - offset[1] };
        int[] zs = { -offset[4], -offset[3] + maxDepth - 1 };
        Iterable<Direction> facings = controller.hasFrontFacing() ?
                java.util.List.of(controller.self().getFrontFacing()) : Direction.Plane.HORIZONTAL;
        for (Direction facing : facings) {
            for (int mirror = 0; mirror <= (controller.self().allowFlip() ? 1 : 0); mirror++) {
                for (int x : xs) {
                    for (int y : ys) {
                        for (int z : zs) {
                            bounds.encapsulate(origin.offset(accessor.gtlcore$setActualRelativeOffset(
                                    x, y, z, facing, controller.self().getUpwardsFacing(), mirror != 0)));
                        }
                    }
                }
            }
        }
        return bounds;
    }
}
