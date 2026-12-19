package org.gtlcore.gtlcore.common.entity;

import org.gtlcore.gtlcore.common.data.GTLItems;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class AdvancedWheelchairEntity extends WheelchairEntity {

    private boolean ascending;

    public AdvancedWheelchairEntity(EntityType<? extends AdvancedWheelchairEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected Item chairItem() {
        return GTLItems.ADVANCED_WHEELCHAIR.get();
    }

    public void setAscending(boolean ascending) {
        this.ascending = ascending;
    }

    @Override
    public boolean isNoGravity() {
        // 两端均按当前驾驶状态判断，空车读档时不沿用上次飞行的无重力状态。
        return getControllingPassenger() != null;
    }

    @Override
    protected Vec3 unoccupiedMotion() {
        // 空车只保留下落速度。读档时也不继续上次驾驶的水平或上升运动。
        return new Vec3(0, Math.min(0, getDeltaMovement().y), 0);
    }

    @Override
    public boolean canCollideWith(Entity other) {
        // 空车降落时只由方块承托，避免把下方的玩家或生物当作地面。
        if (getControllingPassenger() == null && getDeltaMovement().y < 0) return false;
        return super.canCollideWith(other);
    }

    @Override
    protected Vec3 riddenMotion(Player rider, double speed) {
        if (ascending) {
            // 上升键优先于俯仰角，斜向爬升仍使用同一速度上限。
            return getForward().scale(rider.zza).add(0, 1, 0).normalize().scale(speed);
        }
        return rider.getLookAngle().scale(rider.zza * speed);
    }

    @Override
    protected void removePassenger(Entity passenger) {
        ascending = false;
        setDeltaMovement(Vec3.ZERO);
        super.removePassenger(passenger);
    }
}
