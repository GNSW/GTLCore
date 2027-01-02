package org.gtlcore.gtlcore.common.item;

import org.gtlcore.gtlcore.client.terminal.GtlTerminalClient;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class GtlTerminalItem extends Item {

    public GtlTerminalItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide && Boolean.TRUE.equals(DistExecutor.unsafeCallWhenOn(Dist.CLIENT,
                () -> GtlTerminalClient::openInAir))) {
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.pass(stack);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (context.getHand() != InteractionHand.MAIN_HAND || player == null || !player.isShiftKeyDown() ||
                !player.isAlive() || player.isSpectator())
            return InteractionResult.PASS;
        var config = GtlTerminalConfig.get(player);
        if (!config.buildActive()) return InteractionResult.PASS;
        if (context.getLevel().isClientSide) return InteractionResult.SUCCESS;
        return TerminalBuildBehavior.useOnServer(context, player, config.buildSettings());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("gtlcore.terminal.item_hint").withStyle(ChatFormatting.GRAY));
    }
}
