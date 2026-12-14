package org.gtlcore.gtlcore.mixin.ae2.gui;

import org.gtlcore.gtlcore.api.crafting.IAutoExpandMenu;
import org.gtlcore.gtlcore.api.crafting.IAutoExpandSettings;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternProviderBindings;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.menu.AEBaseMenu;
import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.PatternProviderMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

@Mixin(PatternProviderMenu.class)
public abstract class PatternProviderMenuMixin extends AEBaseMenu implements IAutoExpandMenu, PatternProviderBindings.Menu {

    @Unique
    @GuiSync(PatternProviderBindings.Menu.SYNC_BINDINGS)
    public String gtlcore$bindingData = "";

    @Override
    public String gtlcore$bindingData() {
        return gtlcore$bindingData;
    }

    @Override
    public void gtlcore$saveBindings(String data) {
        if (isClientSide()) {
            sendClientAction(PatternProviderBindings.KEY, data);
            return;
        }
        var types = PatternProviderBindings.decode(data);
        if (!PatternProviderBindings.encode(types).equals(data) || !PatternProviderBindings.availableTypes().containsAll(types)) return;
        ((PatternProviderBindings) logic).gtlcore$setBindings(types);
        gtlcore$bindingData = data;
    }

    @Unique
    private Set<ResourceLocation> gtlcore$lastBindings;

    @Shadow(remap = false)
    @Final
    protected PatternProviderLogic logic;

    @Unique
    @GuiSync(IAutoExpandMenu.GUI_SYNC_AUTO_EXPAND)
    public boolean gtlcore$autoExpand;

    protected PatternProviderMenuMixin(MenuType<?> menuType, int id, Inventory playerInventory, Object host) {
        super(menuType, id, playerInventory, host);
    }

    @Inject(method = "<init>(Lnet/minecraft/world/inventory/MenuType;ILnet/minecraft/world/entity/player/Inventory;Lappeng/helpers/patternprovider/PatternProviderLogicHost;)V",
            at = @At("TAIL"),
            remap = false)
    private void gtlcore$registerAutoExpandAction(MenuType<?> menuType, int id, Inventory playerInventory,
                                                  PatternProviderLogicHost host, CallbackInfo ci) {
        registerClientAction(PatternProviderBindings.KEY, String.class, this::gtlcore$saveBindings);
        this.registerClientAction(IAutoExpandMenu.ACTION_TOGGLE_AUTO_EXPAND, this::gtlcore$toggleAutoExpand);
    }

    @Inject(method = "broadcastChanges",
            at = @At(value = "INVOKE",
                     target = "Lappeng/menu/AEBaseMenu;broadcastChanges()V"))
    private void gtlcore$syncAutoExpand(CallbackInfo ci) {
        if (isServerSide()) {
            var types = ((PatternProviderBindings) logic).gtlcore$bindings();
            if (types != gtlcore$lastBindings) {
                gtlcore$bindingData = PatternProviderBindings.encode(types);
                gtlcore$lastBindings = types;
            }
            this.gtlcore$autoExpand = ((IAutoExpandSettings) this.logic).isPatternAutoExpand();
        }
    }

    @Override
    public boolean gtlcore$isAutoExpand() {
        return this.gtlcore$autoExpand;
    }

    @Override
    public void gtlcore$toggleAutoExpand() {
        if (isClientSide()) {
            sendClientAction(IAutoExpandMenu.ACTION_TOGGLE_AUTO_EXPAND);
            return;
        }

        IAutoExpandSettings settings = (IAutoExpandSettings) this.logic;
        settings.setPatternAutoExpand(!settings.isPatternAutoExpand());
        this.logic.saveChanges();
        this.gtlcore$autoExpand = settings.isPatternAutoExpand();
    }
}
