package org.gtlcore.gtlcore.common.event;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.data.GTLMachines;

import com.gregtechceu.gtceu.api.item.tool.GTToolItem;
import com.gregtechceu.gtceu.api.item.tool.GTToolType;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import appeng.items.storage.BasicStorageCell;
import appeng.items.tools.powered.PortableCellItem;

import java.util.List;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ModifiedItemTooltipHandler {

    private static final String ADD_KEY = "gtlcore.registry.add";
    private static final String MODIFY_KEY = "gtlcore.registry.modify";
    private static volatile Markers cachedMarkers;

    private record Markers(Language language, String added, String modified) {}

    private ModifiedItemTooltipHandler() {}

    private static Markers markers() {
        // Minecraft replaces the language instance when language packs reload.
        Language language = Language.getInstance();
        Markers markers = cachedMarkers;
        if (markers == null || markers.language() != language) {
            markers = new Markers(language, Component.translatable(ADD_KEY).getString(),
                    Component.translatable(MODIFY_KEY).getString());
            cachedMarkers = markers;
        }
        return markers;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onItemTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) return;
        List<Component> lines = event.getToolTip();
        Markers markers = markers();
        boolean hasAddition = false;
        boolean hasModification = false;
        var text = new TooltipLine();
        for (Component line : lines) {
            String key = line.getContents() instanceof TranslatableContents contents ? contents.getKey() : null;
            text.read(line);
            hasAddition |= ADD_KEY.equals(key) || text.matches(markers.added());
            hasModification |= MODIFY_KEY.equals(key) || text.matches(markers.modified());
            if (hasAddition && hasModification) break;
        }
        // Additions take precedence, including items registered under an external mod namespace.
        if (hasAddition) {
            if (hasModification) lines.removeIf(line -> isModification(line, markers));
            return;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        boolean cell = stack.getItem() instanceof BasicStorageCell || stack.getItem() instanceof PortableCellItem;
        if (cell && id.getNamespace().equals(GTLCore.MOD_ID)) {
            if (hasModification) lines.removeIf(line -> isModification(line, markers));
            GTLMachines.GTL_ADD.accept(stack, lines);
            return;
        }
        if (hasModification) return;
        // M027-M028 also affect addon cells using these same inventories. Spatial/view cells are excluded.
        boolean modified = cell || ModifiedItemTooltipRules.isModified(id.getNamespace(), id.getPath());
        // M057-M058: use the tool type, so material variants work without matching tool heads.
        if (stack.getItem() instanceof GTToolItem tool) {
            modified |= tool.getToolType() == GTToolType.SOFT_MALLET || tool.getToolType() == GTToolType.WIRE_CUTTER;
        }
        if (modified) GTLMachines.GTL_MODIFY.accept(stack, lines);
    }

    private static boolean isModification(Component line, Markers markers) {
        return line.getContents() instanceof TranslatableContents contents && MODIFY_KEY.equals(contents.getKey()) ||
                markers.modified().equals(line.getString());
    }
}
