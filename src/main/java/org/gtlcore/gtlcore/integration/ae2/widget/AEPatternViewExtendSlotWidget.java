package org.gtlcore.gtlcore.integration.ae2.widget;

import com.gregtechceu.gtceu.integration.ae2.gui.widget.slot.AEPatternViewSlotWidget;

import com.lowdragmc.lowdraglib.LDLib;
import com.lowdragmc.lowdraglib.gui.modular.ModularUIGuiContainer;
import com.lowdragmc.lowdraglib.jei.ClickableIngredient;
import com.lowdragmc.lowdraglib.jei.JEIPlugin;
import com.lowdragmc.lowdraglib.side.item.IItemTransfer;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.GenericStack;
import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.forge.ForgeTypes;
import org.jetbrains.annotations.Nullable;

public class AEPatternViewExtendSlotWidget extends AEPatternViewSlotWidget {

    public AEPatternViewExtendSlotWidget(IItemTransfer inventory, int slotIndex, int xPosition, int yPosition) {
        super(inventory, slotIndex, xPosition, yPosition);
    }

    @Nullable
    private Runnable onMiddleClick;
    @Nullable
    private Runnable onPatternSlotChanged;

    public AEPatternViewExtendSlotWidget setOnMiddleClick(@Nullable Runnable runnable) {
        this.onMiddleClick = runnable;
        return this;
    }

    public AEPatternViewExtendSlotWidget setOnPatternSlotChanged(@Nullable Runnable runnable) {
        this.onPatternSlotChanged = runnable;
        return this;
    }

    @Override
    protected Slot createSlot(IItemTransfer itemHandler, int index) {
        return new ExtendWidgetSlotItemTransfer(itemHandler, index, 0, 0);
    }

    @Override
    public Object getXEIIngredientOverMouse(double mouseX, double mouseY) {
        // 流体主输出的样板在槽里显示成 AE2 的 WrappedGenericStack 包装物，JEI 悬停到的是它、查不到配方，
        // 这里解包成真实流体再交给 JEI。
        if (LDLib.isJeiLoaded() && JEIPlugin.jeiHelpers != null && getHandler() != null &&
                isMouseOverElement(mouseX, mouseY)) {
            ItemStack shown = getRealStack(getHandler().getItem());
            GenericStack unwrapped = GenericStack.unwrapItemStack(shown);
            if (unwrapped != null && unwrapped.what() instanceof AEFluidKey fluidKey) {
                Object ingredient = JEIPlugin.jeiHelpers.getIngredientManager()
                        .createTypedIngredient(ForgeTypes.FLUID_STACK, new FluidStack(fluidKey.getFluid(), 1))
                        .map(typed -> new ClickableIngredient<>(typed,
                                getPosition().x, getPosition().y, getSize().width, getSize().height))
                        .orElse(null);
                if (ingredient != null) {
                    return ingredient;
                }
            }
        }
        return super.getXEIIngredientOverMouse(mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (slotReference != null && isMouseOverElement(mouseX, mouseY) && gui != null) {
            if (button == 2 && onMiddleClick != null) {
                writeClientAction(10, writer -> writer.writeBoolean(true));
                onMiddleClick.run();
                return true;
            }

            var stack = slotReference.getItem();
            if (canPutItems && stack.isEmpty() || canTakeItems && !stack.isEmpty()) {
                ModularUIGuiContainer modularUIGui = gui.getModularUIGui();
                boolean last = modularUIGui.getQuickCrafting();
                InputConstants.Key mouseKey = InputConstants.Type.MOUSE.getOrCreate(button);
                HOVER_SLOT = slotReference;
                gui.getModularUIGui().superMouseClicked(mouseX, mouseY, button);
                HOVER_SLOT = null;
                if (last != modularUIGui.getQuickCrafting()) {
                    modularUIGui.dragSplittingButton = button;
                    if (button == 0) {
                        modularUIGui.dragSplittingLimit = 0;
                    } else if (button == 1) {
                        modularUIGui.dragSplittingLimit = 1;
                    } else if (Minecraft.getInstance().options.keyPickItem.matchesMouse(mouseKey.getValue())) {
                        modularUIGui.dragSplittingLimit = 2;
                    }
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public void handleClientAction(int id, FriendlyByteBuf buffer) {
        super.handleClientAction(id, buffer);
        if (id == 10) {
            if (onMiddleClick != null) {
                onMiddleClick.run();
            }
        }
    }

    protected class ExtendWidgetSlotItemTransfer extends WidgetSlotItemTransfer {

        public ExtendWidgetSlotItemTransfer(IItemTransfer itemHandler, int index, int xPosition, int yPosition) {
            super(itemHandler, index, xPosition, yPosition);
        }

        @Override
        public void setChanged() {
            super.setChanged();
            // Taking a stack or editing its contents can notify the slot without
            // calling set(). Refresh the advertised pattern for those edits too.
            if (onPatternSlotChanged != null) {
                onPatternSlotChanged.run();
            }
        }
    }
}
