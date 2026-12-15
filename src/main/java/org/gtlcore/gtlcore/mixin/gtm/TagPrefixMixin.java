package org.gtlcore.gtlcore.mixin.gtm;

import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.api.data.tag.TagType;

import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Arrays;
import java.util.List;

@Mixin(value = TagPrefix.class, remap = false)
public abstract class TagPrefixMixin {

    @Shadow
    @Final
    protected List<TagType> tags;

    /**
     * @author GTLCore
     * @reason Avoid stream pipelines for every material and prefix during recipe generation.
     */
    @Overwrite
    @SuppressWarnings("unchecked")
    public TagKey<Item>[] getItemTags(Material material) {
        var result = (TagKey<Item>[]) new TagKey<?>[tags.size()];
        int size = 0;
        for (var type : tags) {
            if (type.isParentTag()) continue;
            var tag = type.getTag((TagPrefix) (Object) this, material);
            if (tag != null) result[size++] = tag;
        }
        return size == result.length ? result : Arrays.copyOf(result, size);
    }
}
