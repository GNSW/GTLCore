package org.gtlcore.gtlcore.common.entity;

import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.plushie.PlushieItems;
import org.gtlcore.gtlcore.config.ConfigHolder;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;

public class WheelchairEntity extends Entity {

    // wheelchair.json 中 Seat cushion 的上表面。
    public static final float SEAT_HEIGHT = 11 / 16.0F;

    private static final String FISHBIG_TAG = "Fishbig";
    private static final EntityDataAccessor<ItemStack> FISHBIG = SynchedEntityData.defineId(
            WheelchairEntity.class, EntityDataSerializers.ITEM_STACK);

    public WheelchairEntity(EntityType<? extends WheelchairEntity> type, Level level) {
        super(type, level);
        blocksBuilding = true;
        setMaxUpStep(0.5F); // 可越过半砖
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (isRemoved() || isVehicle()) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        ItemStack fishbig = getFishbig();
        // 主手先收到交互，空座时让副手的鱼大优先于入座和回收。
        if (fishbig.isEmpty() && hand == InteractionHand.MAIN_HAND && held.isEmpty() &&
                PlushieItems.isExtendedFishbig(player.getOffhandItem())) {
            return InteractionResult.PASS;
        }
        if (fishbig.isEmpty() && PlushieItems.isExtendedFishbig(held)) {
            if (!player.mayInteract(level(), blockPosition())) return InteractionResult.FAIL;
            if (!level().isClientSide) {
                entityData.set(FISHBIG, held.copyWithCount(1));
                if (!player.getAbilities().instabuild) held.shrink(1);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!fishbig.isEmpty() || player.isSecondaryUseActive()) {
            if (hand != InteractionHand.MAIN_HAND || !held.isEmpty() || !player.mayInteract(level(), blockPosition())) {
                return InteractionResult.PASS;
            }
            if (!level().isClientSide) {
                ItemStack pickedUp = fishbig.isEmpty() ? getPickResult() : fishbig;
                if (!player.getAbilities().instabuild || !player.getInventory().contains(pickedUp)) {
                    player.setItemInHand(hand, pickedUp);
                }
                if (fishbig.isEmpty()) discard();
                else entityData.set(FISHBIG, ItemStack.EMPTY);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (level().isClientSide) return InteractionResult.SUCCESS;
        return player.startRiding(this) ? InteractionResult.CONSUME : InteractionResult.PASS;
    }

    @Override
    public ItemStack getPickResult() {
        ItemStack stack = new ItemStack(chairItem());
        if (hasCustomName()) stack.setHoverName(getCustomName());
        return stack;
    }

    protected Item chairItem() {
        return GTLItems.WHEELCHAIR.get();
    }

    @Override
    @Nullable
    public Player getControllingPassenger() {
        return getFirstPassenger() instanceof Player rider ? rider : null;
    }

    @Override
    public void tick() {
        super.tick();
        Player rider = getControllingPassenger();
        if (rider != null && (getBbHeight() != occupiedHeight(rider) || getBbWidth() != occupiedWidth(rider))) {
            refreshDimensions();
        }
        // 载人时由骑手客户端驱动，空车由服务端模拟。位置同步沿用原版载具协议。
        if (!isControlledByLocalInstance()) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }

        Vec3 motion;
        if (rider == null) {
            motion = onGround() ? Vec3.ZERO : unoccupiedMotion();
        } else {
            setYRot(rider.getYRot());
            motion = riddenMotion(rider, rider.getSpeed() * ConfigHolder.INSTANCE.gameplay.wheelchairSpeedMultiplier);
        }
        if (!isNoGravity()) motion = motion.subtract(0, LivingEntity.DEFAULT_BASE_GRAVITY, 0);
        setDeltaMovement(motion);
        move(MoverType.SELF, motion);
        // 本地驾驶时客户端跳过相对位移包，需用实际移动结果更新下车后解码位移的基准。
        if (level().isClientSide) syncPacketPositionCodec(getX(), getY(), getZ());
    }

    // 座椅落地不把自身下降距离转给乘客，空中下车的玩家由自己的下落结算。
    @Override
    public boolean causeFallDamage(float fallDistance, float multiplier, DamageSource source) {
        return false;
    }

    protected Vec3 unoccupiedMotion() {
        return getDeltaMovement();
    }

    protected Vec3 riddenMotion(Player rider, double speed) {
        return onGround() ? getForward().scale(rider.zza * speed) : getDeltaMovement();
    }

    @Override
    public double getPassengersRidingOffset() {
        Player rider = getControllingPassenger();
        return rider == null ? super.getPassengersRidingOffset() : riderLift(standingHeight(rider)) - rider.getMyRidingOffset();
    }

    private static float standingHeight(Player rider) {
        // 读取缩放后的实际碰撞箱。潜行等姿势会改变身高，此时由体宽推算站立高度。
        if (rider.getPose() == Pose.STANDING) return rider.getBbHeight();
        return Player.STANDING_DIMENSIONS.height * (rider.getBbWidth() / Player.STANDING_DIMENSIONS.width);
    }

    private static float riderLift(float height) {
        // 补偿缩小后减少的髋部高度，普通及更大体型保留原有脚底位置。
        float scale = height / Player.STANDING_DIMENSIONS.height;
        return SEAT_HEIGHT * Math.max(0.0F, 1.0F - scale);
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction move) {
        super.positionRider(passenger, move);
        passenger.setYBodyRot(getYRot());
    }

    private float occupiedWidth(Player rider) {
        return Math.max(getType().getWidth(), rider.getBbWidth());
    }

    private float occupiedHeight(Player rider) {
        float height = standingHeight(rider);
        return Math.max(getType().getHeight(), height + riderLift(height));
    }

    private EntityDimensions occupiedDimensions(Player rider) {
        return EntityDimensions.scalable(occupiedWidth(rider), occupiedHeight(rider));
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return getFishbig().isEmpty() && passenger instanceof Player rider && super.canAddPassenger(passenger) &&
                level().noCollision(this, occupiedDimensions(rider).makeBoundingBox(position()));
    }

    @Override
    public EntityDimensions getDimensions(Pose pose) {
        Player rider = getControllingPassenger();
        return rider == null ? super.getDimensions(pose) : occupiedDimensions(rider);
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        refreshDimensions();
    }

    @Override
    protected void removePassenger(Entity passenger) {
        // 最后一次移动后还可能收到服务端的位置校正，交还控制权前再对齐一次。
        if (passenger instanceof Player player && player.isLocalPlayer()) {
            syncPacketPositionCodec(getX(), getY(), getZ());
        }
        super.removePassenger(passenger);
        refreshDimensions();
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        EntityDimensions standing = passenger.getDimensions(Pose.STANDING);
        for (int[] offset : DismountHelper.offsetsForDirection(getDirection())) {
            BlockPos pos = blockPosition().offset(offset[0], 0, offset[1]);
            Vec3 dest = DismountHelper.findSafeDismountLocation(passenger.getType(), level(), pos, true);
            if (dest != null && level().noCollision(passenger, standing.makeBoundingBox(dest))) return dest;
        }
        Vec3 above = super.getDismountLocationForPassenger(passenger);
        return level().noCollision(passenger, standing.makeBoundingBox(above)) ? above : position();
    }

    @Override
    public boolean isPickable() {
        // 骑手的视线起点在车体碰撞箱内。只从驾驶者的选取范围排除自己的轮椅。
        Player rider = getControllingPassenger();
        return !isRemoved() && (rider == null || !rider.isLocalPlayer());
    }

    @Override
    public boolean canBeCollidedWith() {
        return true;
    }

    @Override
    public boolean canCollideWith(Entity other) {
        return Boat.canVehicleCollide(this, other);
    }

    public ItemStack getFishbig() {
        return entityData.get(FISHBIG);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(FISHBIG, ItemStack.EMPTY);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        ItemStack stack = tag.contains(FISHBIG_TAG) ? ItemStack.of(tag.getCompound(FISHBIG_TAG)) : ItemStack.EMPTY;
        entityData.set(FISHBIG, PlushieItems.isExtendedFishbig(stack) ? stack.copyWithCount(1) : ItemStack.EMPTY);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        ItemStack fishbig = getFishbig();
        if (!fishbig.isEmpty()) tag.put(FISHBIG_TAG, fishbig.save(new CompoundTag()));
    }
}
