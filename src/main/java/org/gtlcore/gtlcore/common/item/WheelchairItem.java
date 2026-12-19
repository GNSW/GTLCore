package org.gtlcore.gtlcore.common.item;

import org.gtlcore.gtlcore.common.entity.WheelchairEntity;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraftforge.registries.RegistryObject;

import org.jetbrains.annotations.Nullable;

import java.util.List;

public class WheelchairItem extends Item {

    private final RegistryObject<? extends EntityType<? extends WheelchairEntity>> type;

    public WheelchairItem(Properties properties, RegistryObject<? extends EntityType<? extends WheelchairEntity>> type) {
        super(properties);
        this.type = type;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null || context.getClickedFace() != Direction.UP) return InteractionResult.PASS;

        Level level = context.getLevel();
        BlockPos ground = context.getClickedPos();
        ItemStack stack = context.getItemInHand();
        if (!player.mayUseItemAt(ground.above(), Direction.UP, stack)) return InteractionResult.FAIL;

        WheelchairEntity chair = type.get().create(level);
        if (chair == null) return InteractionResult.FAIL;
        chair.moveTo(ground.getX() + 0.5, context.getClickLocation().y, ground.getZ() + 0.5, player.getYRot(), 0);
        if (!level.noCollision(chair)) return InteractionResult.FAIL;

        if (!level.isClientSide) {
            if (stack.hasCustomHoverName()) chair.setCustomName(stack.getHoverName());
            if (!level.addFreshEntity(chair)) return InteractionResult.FAIL;
            if (!player.getAbilities().instabuild) stack.shrink(1);
            level.gameEvent(player, GameEvent.ENTITY_PLACE, chair.position());
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(Util.makeDescriptionId("tooltip", type.getId()) + ".ride").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.gtlcore.wheelchair.fishbig").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.gtlcore.wheelchair.pickup").withStyle(ChatFormatting.GRAY));
    }
}
