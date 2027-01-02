package org.gtlcore.gtlcore.integration.terminal;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.ModList;

import dev.architectury.hooks.level.entity.PlayerHooks;
import dev.ftb.mods.ftbchunks.FTBChunksWorldConfig;
import dev.ftb.mods.ftbchunks.api.ClaimedChunkManager;
import dev.ftb.mods.ftbchunks.api.FTBChunksAPI;
import dev.ftb.mods.ftbchunks.api.FTBChunksProperties;
import dev.ftb.mods.ftbchunks.api.FTBChunksTags;
import dev.ftb.mods.ftbchunks.api.Protection;
import dev.ftb.mods.ftbchunks.integration.PermissionsHelper;
import dev.ftb.mods.ftbchunks.util.DimensionFilter;
import dev.ftb.mods.ftblibrary.math.ChunkDimPos;
import org.jetbrains.annotations.Nullable;

/** Server checks for terminal actions that do not go through a normal block click. */
public final class TerminalAccess {

    private static final boolean HAS_CLAIMS = ModList.get().isLoaded("ftbchunks");

    private TerminalAccess() {}

    public static boolean canInteract(Player player, @Nullable Level level, BlockPos pos) {
        return allowed(player, level, pos, Action.INTERACT);
    }

    public static boolean canEdit(Player player, Level level, BlockPos pos) {
        return allowed(player, level, pos, Action.EDIT);
    }

    public static boolean canEditFluid(Player player, Level level, BlockPos pos) {
        return allowed(player, level, pos, Action.FLUID);
    }

    private enum Action {
        INTERACT,
        EDIT,
        FLUID
    }

    private static boolean allowed(Player player, @Nullable Level level, BlockPos pos, Action action) {
        if (!(player instanceof ServerPlayer sender) || !(level instanceof ServerLevel target) ||
                !sender.isAlive() || sender.isSpectator() || target.isOutsideBuildHeight(pos) ||
                !target.hasChunkAt(pos) || !target.mayInteract(sender, pos))
            return false;
        if (action != Action.INTERACT && (target != sender.serverLevel() || !sender.mayBuild())) return false;
        return !HAS_CLAIMS || Claims.allowed(sender, target, pos, action);
    }

    private static final class Claims {

        private static boolean allowed(ServerPlayer player, ServerLevel level, BlockPos pos, Action action) {
            var api = FTBChunksAPI.api();
            if (!api.isManagerLoaded()) return false;
            var manager = api.getManager();
            if (level != player.serverLevel()) {
                return action == Action.INTERACT && canInteractRemotely(manager, player, level, pos);
            }
            Protection protection = switch (action) {
                case INTERACT -> Protection.INTERACT_BLOCK;
                case EDIT -> Protection.EDIT_BLOCK;
                case FLUID -> Protection.EDIT_FLUID;
            };
            return !manager.shouldPreventInteraction(player, InteractionHand.MAIN_HAND, pos, protection, null);
        }

        // FTB Chunks 2001.3.8 resolves both the claim and the block tag in the player's level.
        // Saved networks and ME hatches may be in another level, so use the target for both.
        private static boolean canInteractRemotely(ClaimedChunkManager manager, ServerPlayer player, ServerLevel level, BlockPos pos) {
            if (FTBChunksWorldConfig.DISABLE_PROTECTION.get()) return true;
            boolean fake = PlayerHooks.isFake(player);
            var policy = FTBChunksWorldConfig.FAKE_PLAYERS.get();
            if (fake && policy.isOverride()) return !policy.shouldPreventInteraction();
            if (!fake && manager.getBypassProtection(player.getUUID())) return true;
            if (level.getBlockState(pos).is(FTBChunksTags.Blocks.INTERACT_WHITELIST_TAG)) return true;
            var claim = manager.getChunk(new ChunkDimPos(level, pos));
            if (claim != null) return claim.getTeamData().canPlayerUse(player, FTBChunksProperties.BLOCK_INTERACT_MODE);
            return !DimensionFilter.isNoWildernessDimension(level.dimension()) &&
                    !PermissionsHelper.getNoWilderness(player, FTBChunksWorldConfig.NO_WILDERNESS.get());
        }
    }
}
