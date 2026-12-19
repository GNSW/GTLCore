package org.gtlcore.gtlcore.common.data;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.entity.AdvancedWheelchairEntity;
import org.gtlcore.gtlcore.common.entity.WheelchairEntity;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class GTLEntities {

    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, GTLCore.MOD_ID);

    public static final RegistryObject<EntityType<WheelchairEntity>> WHEELCHAIR = wheelchair("wheelchair", WheelchairEntity::new);
    public static final RegistryObject<EntityType<AdvancedWheelchairEntity>> ADVANCED_WHEELCHAIR = wheelchair("advanced_wheelchair", AdvancedWheelchairEntity::new);

    private GTLEntities() {}

    private static <T extends WheelchairEntity> RegistryObject<EntityType<T>> wheelchair(String name, EntityType.EntityFactory<T> factory) {
        return ENTITIES.register(name, () -> EntityType.Builder.of(factory, MobCategory.MISC)
                .sized(1.0F, 20 / 16.0F) // 轮外宽 16 像素，推把高 20 像素
                .clientTrackingRange(EntityType.BOAT.clientTrackingRange())
                .updateInterval(1)
                .build(GTLCore.id(name).toString()));
    }

    public static void register(IEventBus eventBus) {
        ENTITIES.register(eventBus);
    }
}
