package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;

import com.lowdragmc.lowdraglib.LDLib;
import com.lowdragmc.lowdraglib.gui.ingredient.IGhostIngredientTarget;
import com.lowdragmc.lowdraglib.gui.ingredient.IIngredientSlot;
import com.lowdragmc.lowdraglib.gui.texture.TextTexture;
import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.SearchComponentWidget;
import com.lowdragmc.lowdraglib.gui.widget.SearchComponentWidget.IWidgetSearch;
import com.lowdragmc.lowdraglib.gui.widget.TankWidget.JEICallWrapper;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.utils.Position;
import com.lowdragmc.lowdraglib.utils.Size;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;

import java.lang.reflect.Method;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 机器过滤 ME 库存输入总成的界面：库存分页与供料名单分页共用一块区域。
 */
final class AssemblyWidget extends WidgetGroup {

    private static final int PAGE_SIZE = 24;
    private static final int COLUMNS = 8;
    private static final String TEXT = FilteredAssemblyPartMachine.LANG_PREFIX;

    AssemblyWidget(FilteredAssemblyPartMachine machine) {
        super(0, 0, 162, 102);
        final CandidatePage inventory = new CandidatePage(machine);
        this.addWidget(inventory);
        this.addWidget(new ButtonWidget(4, 66, 16, 15, GuiTextures.BUTTON_LEFT, click -> {
            if (!click.isRemote) {
                inventory.changePage(-1);
            }
        }));
        this.addWidget(new ButtonWidget(24, 66, 16, 15, GuiTextures.BUTTON_RIGHT, click -> {
            if (!click.isRemote) {
                inventory.changePage(1);
            }
        }));
        this.addWidget(new ButtonWidget(82, 65, 33, 15, click -> {
            if (!click.isRemote) {
                inventory.toggleList();
            }
        })
                .setButtonTexture(GuiTextures.BUTTON, new TextTexture(inventory::tabLabel))
                .setHoverTooltips(Component.translatable(TEXT + "filter_tab_tip")));

        Widget automatic = new ButtonWidget(117, 65, 41, 15, click -> {
            if (!click.isRemote) {
                machine.select("");
            }
        })
                .setButtonTexture(GuiTextures.BUTTON, new TextTexture(TEXT + "auto_short"))
                .setHoverTooltips(Component.translatable(TEXT + "auto"));
        this.addWidget(automatic);

        Widget mode = new ButtonWidget(117, 65, 41, 15, click -> {
            if (!click.isRemote && inventory.listOpen) {
                machine.cycleFilterMode();
            }
        })
                .setButtonTexture(GuiTextures.BUTTON, new TextTexture(inventory::modeLabel))
                .setHoverTooltips(Component.translatable(TEXT + "filter_mode_tip"));
        this.addWidget(mode);

        FilterAddBox add = new FilterAddBox(inventory);
        this.addWidget(add);
        inventory.bindControls(automatic, mode, add);

        if (machine.isRemote()) {
            final Locale locale = Locale.forLanguageTag(Minecraft.getInstance().getLanguageManager().getSelected()
                    .replace('_', '-'));
            SearchComponentWidget<Target> search = new SearchComponentWidget<>(4, 84, 154, 15, new IWidgetSearch<>() {

                @Override
                public void search(String text, Consumer<Target> result) {
                    targets(text.trim().toLowerCase(Locale.ROOT), locale).forEach(result);
                }

                @Override
                public String resultDisplay(Target target) {
                    return target.label;
                }

                @Override
                public void selectResult(Target target) {
                    inventory.select(target.id.toString());
                }
            });
            search.setShowUp(true);
            search.setCapacity(5);
            search.textFieldWidget.setHoverTooltips(Component.translatable(TEXT + "search"));
            this.addWidget(search);
            inventory.bindSearch(search);
        }
    }

    private static String recipeTypeName(Language language, ResourceLocation id) {
        String key = id.toLanguageKey();
        String name = language.getOrDefault(key, "");
        if (!name.isBlank() && !name.equals(key) && !name.equals(id.toString())) {
            return name;
        }
        return language.getOrDefault(TEXT + "recipe_type." + key, "");
    }

    private static String unnamedTypeName(ResourceLocation id) {
        return Component.translatable(TEXT + "unnamed_type", id.toString()).getString();
    }

    private static List<Target> targets(String query, Locale locale) {
        Language language = Language.getInstance();
        ArrayList<Target> targets = new ArrayList<>();
        for (GTRecipeType type : GTRegistries.RECIPE_TYPES) {
            if (type == GTRecipeTypes.DUMMY_RECIPES) {
                continue;
            }
            ResourceLocation id = type.registryName;
            String fullId = id.toString();
            boolean exactId = fullId.equals(query);
            String name = recipeTypeName(language, id);
            if (name.isBlank()) {
                if (exactId) {
                    targets.add(new Target(id, unnamedTypeName(id), 0));
                }
                continue;
            }
            String normalized = name.toLowerCase(Locale.ROOT);
            if (exactId || normalized.equals(query) || id.getPath().equals(query)) {
                targets.add(new Target(id, name, 0));
            } else if (normalized.startsWith(query)) {
                targets.add(new Target(id, name, 1));
            } else if (normalized.contains(query) || fullId.contains(query)) {
                targets.add(new Target(id, name, 2));
            }
        }
        targets.sort(Comparator.comparingInt(Target::matchRank)
                .thenComparing(Target::label, Collator.getInstance(locale))
                .thenComparing(Target::id));
        return targets.stream().limit(150L).toList();
    }

    private static AEKey keyFrom(Object ingredient) {
        if (ingredient instanceof ItemStack stack && !stack.isEmpty()) {
            GenericStack wrapped = GenericStack.unwrapItemStack(stack);
            return wrapped == null ? AEItemKey.of(stack) : wrapped.what();
        }
        if (ingredient instanceof FluidStack stack && !stack.isEmpty()) {
            return AEFluidKey.of(stack);
        }
        return null;
    }

    private static final class CandidatePage extends Widget implements IIngredientSlot {

        private static final int GRID_X = 5;
        private static final int GRID_Y = 11;
        private static final int SLOT_SIZE = 18;

        private final FilteredAssemblyPartMachine machine;
        private boolean listOpen;
        private int stockPage;
        private int listPage;
        private View view;
        private int viewRevision;
        private Widget autoButton;
        private Widget modeButton;
        private Widget addBox;
        private SearchComponentWidget<?> search;

        CandidatePage(FilteredAssemblyPartMachine machine) {
            super(4, 0, 154, 81);
            this.machine = machine;
        }

        void bindControls(Widget autoButton, Widget modeButton, Widget addBox) {
            this.autoButton = autoButton;
            this.modeButton = modeButton;
            this.addBox = addBox;
            this.updateControls();
        }

        void bindSearch(SearchComponentWidget<?> search) {
            this.search = search;
            this.updateControls();
        }

        private void updateControls() {
            this.autoButton.setVisible(!this.listOpen).setActive(!this.listOpen);
            this.modeButton.setVisible(this.listOpen).setActive(this.listOpen);
            this.addBox.setVisible(this.listOpen).setActive(this.listOpen);
            if (this.search != null) {
                if (this.listOpen) {
                    this.search.textFieldWidget.setFocus(false);
                    this.search.setShow(false);
                }
                this.search.setVisible(!this.listOpen).setActive(!this.listOpen);
            }
        }

        String tabLabel() {
            return TEXT + (this.listOpen ? "filter_stock_tab" : "filter_list_tab");
        }

        String modeLabel() {
            return (this.view == null ? AssemblyFilter.Mode.OFF : this.view.mode).label;
        }

        void toggleList() {
            this.listOpen = !this.listOpen;
            this.updateControls();
        }

        void changePage(int delta) {
            if (this.listOpen) {
                this.listPage += delta;
            } else {
                this.stockPage += delta;
            }
        }

        void select(String id) {
            this.writeClientAction(1, buf -> buf.writeUtf(id, 256));
        }

        void addCarried() {
            this.writeClientAction(3, buf -> {});
        }

        void addGhost(AEKey key) {
            this.writeClientAction(4, buf -> buf.writeNbt(key.toTagGeneric()));
        }

        private void selectVisibleEntry(int action, int slot) {
            this.writeClientAction(action, buf -> {
                buf.writeVarInt(this.viewRevision);
                buf.writeVarInt(slot);
            });
        }

        private void changeVisibleEntry(int id, FriendlyByteBuf buf) {
            int revision = buf.readVarInt();
            int slot = buf.readVarInt();
            if (this.view != null && this.view.listOpen == this.listOpen && this.listOpen == (id == 5) &&
                    this.viewRevision == revision && slot >= 0 && slot < this.view.stacks.size()) {
                AEKey key = this.view.stacks.get(slot).what();
                if (this.listOpen) {
                    this.machine.removeFilterEntry(key);
                } else {
                    this.machine.addFilterEntry(key);
                }
            }
        }

        private void append(AEKey key) {
            if (this.machine.addFilterEntry(key)) {
                this.listPage = (this.machine.filter().size() - 1) / PAGE_SIZE;
            }
        }

        @Override
        public void handleClientAction(int id, FriendlyByteBuf buf) {
            switch (id) {
                case 1 -> {
                    String target = buf.readUtf(256);
                    if (!this.listOpen) {
                        this.machine.select(target);
                        this.stockPage = 0;
                    }
                }
                case 2, 5 -> this.changeVisibleEntry(id, buf);
                case 3 -> {
                    if (this.listOpen) {
                        this.append(keyFrom(this.gui.getModularUIContainer().getCarried()));
                    }
                }
                case 4 -> {
                    CompoundTag tag = buf.readNbt();
                    if (this.listOpen && tag != null) {
                        this.append(AEKey.fromTagGeneric(tag));
                    }
                }
                default -> super.handleClientAction(id, buf);
            }
        }

        private View snapshot() {
            AssemblyFilter filter = this.machine.filter();
            if (!this.listOpen) {
                List<GenericStack> stacks = this.machine.candidates();
                int pages = pagesFor(stacks.size());
                this.stockPage = Math.max(0, Math.min(this.stockPage, pages - 1));
                int start = this.stockPage * PAGE_SIZE;
                GTRecipeType target = this.machine.targetType();
                return new View(this.machine.status(), target == null ? "" : target.registryName.toString(),
                        this.machine.destination().isEmpty(), false, filter.mode(), filter.size(), this.stockPage, pages,
                        stacks.subList(start, start + Math.min(PAGE_SIZE, stacks.size() - start)));
            }
            int pages = pagesFor(filter.size());
            this.listPage = Math.max(0, Math.min(this.listPage, pages - 1));
            int start = this.listPage * PAGE_SIZE;
            ArrayList<GenericStack> entries = new ArrayList<>();
            for (int i = 0; i < Math.min(PAGE_SIZE, filter.size() - start); i++) {
                entries.add(new GenericStack(filter.get(start + i), 1L));
            }
            return new View("", "", false, true, filter.mode(), filter.size(), this.listPage, pages, entries);
        }

        private static int pagesFor(int entries) {
            return entries == 0 ? 1 : 1 + (entries - 1) / PAGE_SIZE;
        }

        private void applyView(View current) {
            this.view = current;
            if (this.listOpen != this.view.listOpen) {
                this.listOpen = this.view.listOpen;
                this.updateControls();
            }
        }

        @Override
        public void writeInitialData(FriendlyByteBuf buf) {
            super.writeInitialData(buf);
            this.view = this.snapshot();
            this.writeView(buf);
        }

        @Override
        public void readInitialData(FriendlyByteBuf buf) {
            super.readInitialData(buf);
            this.readView(buf);
        }

        @Override
        public void detectAndSendChanges() {
            super.detectAndSendChanges();
            View current = this.snapshot();
            if (!current.equals(this.view)) {
                this.view = current;
                this.viewRevision++;
                this.writeUpdateInfo(1, this::writeView);
            }
        }

        @Override
        public void readUpdateInfo(int id, FriendlyByteBuf buf) {
            if (id == 1) {
                this.readView(buf);
            } else {
                super.readUpdateInfo(id, buf);
            }
        }

        private void writeView(FriendlyByteBuf buf) {
            buf.writeVarInt(this.viewRevision);
            this.view.write(buf);
        }

        private void readView(FriendlyByteBuf buf) {
            this.viewRevision = buf.readVarInt();
            this.applyView(View.read(buf));
        }

        private int slotAt(double mouseX, double mouseY) {
            double x = mouseX - this.getPositionX() - GRID_X;
            double y = mouseY - this.getPositionY() - GRID_Y;
            if (x < 0.0 || x >= COLUMNS * SLOT_SIZE || y < 0.0 || y >= 3 * SLOT_SIZE) {
                return -1;
            }
            return (int) y / SLOT_SIZE * COLUMNS + (int) x / SLOT_SIZE;
        }

        private int slotX(int slot) {
            return GRID_X + slot % COLUMNS * SLOT_SIZE;
        }

        private int slotY(int slot) {
            return GRID_Y + slot / COLUMNS * SLOT_SIZE;
        }

        @Override
        public Object getXEIIngredientOverMouse(double mouseX, double mouseY) {
            int slot = this.slotAt(mouseX, mouseY);
            if (this.view == null || slot < 0 || slot >= this.view.stacks.size() || !LDLib.isJeiLoaded()) {
                return null;
            }
            if (this.search != null && this.search.isVisible() && this.search.popUp.isVisible() &&
                    this.search.popUp.isMouseOverElement(mouseX, mouseY)) {
                return null;
            }
            AEKey key = this.view.stacks.get(slot).what();
            int x = this.getPositionX() + this.slotX(slot);
            int y = this.getPositionY() + this.slotY(slot);
            if (key instanceof AEItemKey item) {
                return JeiIngredient.itemUnderMouse(item.toStack(), x, y, SLOT_SIZE);
            }
            if (key instanceof AEFluidKey fluid) {
                com.lowdragmc.lowdraglib.side.fluid.FluidStack stack = com.lowdragmc.lowdraglib.side.fluid.FluidStack
                        .create(fluid.getFluid(), 1000L, fluid.copyTag());
                return JEICallWrapper.getPlatformFluidTypeForJEIClickable(stack, new Position(x, y),
                        new Size(SLOT_SIZE, SLOT_SIZE));
            }
            return null;
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int slot = this.slotAt(mouseX, mouseY);
            if (this.view == null || slot < 0 || slot >= this.view.stacks.size()) {
                return false;
            }
            if (this.view.listOpen && button == 1) {
                this.selectVisibleEntry(5, slot);
                return true;
            }
            if (!this.view.listOpen && button == 0 && isShiftDown()) {
                this.selectVisibleEntry(2, slot);
                return true;
            }
            return false;
        }

        @Override
        public void drawInBackground(GuiGraphics gui, int mouseX, int mouseY, float partial) {
            if (this.view == null) {
                return;
            }
            int x = this.getPosition().x;
            int y = this.getPosition().y;
            Minecraft mc = Minecraft.getInstance();
            String header;
            if (this.view.listOpen) {
                header = Component.translatable(TEXT + "filter_count", this.view.entries).getString();
            } else {
                String status = Component.translatable(this.view.status).getString();
                header = status;
                if (!this.view.target.isEmpty()) {
                    ResourceLocation id = ResourceLocation.tryParse(this.view.target);
                    String target = id == null ? "" : recipeTypeName(Language.getInstance(), id);
                    if (target.isBlank()) {
                        target = id == null ? status : unnamedTypeName(id);
                    }
                    header = Component.translatable(TEXT + (this.view.automatic ? "auto_target" : "manual_target"), target)
                            .getString();
                    if (!this.view.status.equals(TEXT + "ready")) {
                        header = status + " · " + header;
                    }
                }
            }
            gui.drawString(mc.font, mc.font.plainSubstrByWidth(header, 154), x, y + 1, 4276545, false);

            for (int i = 0; i < PAGE_SIZE; i++) {
                int sx = x + this.slotX(i);
                int sy = y + this.slotY(i);
                GuiTextures.SLOT.draw(gui, mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
                if (i >= this.view.stacks.size()) {
                    continue;
                }
                GenericStack stack = this.view.stacks.get(i);
                AEKeyRendering.drawInGui(mc, gui, sx + 1, sy + 1, stack.what());
                if (!this.view.listOpen) {
                    String count = stack.what().formatAmount(stack.amount(), AmountFormat.SLOT);
                    gui.pose().pushPose();
                    gui.pose().translate(sx + 17, sy + 12, 220.0F);
                    gui.pose().scale(0.65F, 0.65F, 1.0F);
                    gui.drawString(mc.font, count, -mc.font.width(count), 0, 16777215, true);
                    gui.pose().popPose();
                }
            }

            String pageNumber = this.view.page + 1 + "/" + this.view.pages;
            gui.drawString(mc.font, mc.font.plainSubstrByWidth(pageNumber, 34), x + 39, y + 70, 4276545, false);
        }

        @Override
        public void drawInForeground(GuiGraphics gui, int mouseX, int mouseY, float partial) {
            super.drawInForeground(gui, mouseX, mouseY, partial);
            if (this.view == null) {
                return;
            }
            int slot = this.slotAt(mouseX, mouseY);
            if (slot < 0 || slot >= this.view.stacks.size()) {
                return;
            }
            GenericStack stack = this.view.stacks.get(slot);
            ArrayList<Component> tooltip = new ArrayList<>(AEKeyRendering.getTooltip(stack.what()));
            if (this.view.listOpen) {
                tooltip.add(Component.translatable(TEXT + "filter_remove"));
            } else {
                tooltip.add(Component.translatable(TEXT + "stock",
                        stack.what().formatAmount(stack.amount(), AmountFormat.FULL)));
                tooltip.add(Component.translatable(TEXT + "filter_add_stock"));
            }
            gui.renderTooltip(Minecraft.getInstance().font, tooltip, java.util.Optional.empty(), mouseX, mouseY);
        }
    }

    private static final class FilterAddBox extends Widget implements IGhostIngredientTarget {

        private final CandidatePage page;

        FilterAddBox(CandidatePage page) {
            super(4, 84, 154, 15);
            this.page = page;
            this.setBackground(GuiTextures.BUTTON, new TextTexture(TEXT + "filter_add"));
            this.setHoverTooltips(Component.translatable(TEXT + "filter_add_tip"));
        }

        @Override
        public boolean mouseClicked(double x, double y, int button) {
            if (button == 0 && this.isMouseOverElement(x, y) && !this.gui.getModularUIContainer().getCarried().isEmpty()) {
                this.page.addCarried();
                return true;
            }
            return false;
        }

        @Override
        public List<com.lowdragmc.lowdraglib.gui.ingredient.Target> getPhantomTargets(Object ingredient) {
            Object unwrapped = LDLib.isJeiLoaded() ? JeiIngredient.unwrap(ingredient) : ingredient;
            final AEKey key = keyFrom(unwrapped);
            if (!this.page.listOpen || !(key instanceof AEItemKey || key instanceof AEFluidKey)) {
                return List.of();
            }
            return List.of(new com.lowdragmc.lowdraglib.gui.ingredient.Target() {

                @Override
                public Rect2i getArea() {
                    return FilterAddBox.this.toRectangleBox();
                }

                @Override
                public void accept(Object ignored) {
                    FilterAddBox.this.page.addGhost(key);
                }
            });
        }
    }

    private static final class JeiIngredient {

        private static final Method GET_INGREDIENT = findMethod("mezz.jei.api.ingredients.ITypedIngredient", "getIngredient");
        private static final Method ITEM_UNDER_MOUSE = findMethod("com.lowdragmc.lowdraglib.jei.JEIPlugin",
                "getItemIngredient", ItemStack.class, int.class, int.class, int.class, int.class);

        private JeiIngredient() {}

        private static Method findMethod(String owner, String name, Class<?>... params) {
            try {
                return Class.forName(owner, false, JeiIngredient.class.getClassLoader()).getMethod(name, params);
            } catch (LinkageError | ReflectiveOperationException e) {
                return null;
            }
        }

        static Object unwrap(Object ingredient) {
            if (GET_INGREDIENT != null && GET_INGREDIENT.getDeclaringClass().isInstance(ingredient)) {
                try {
                    return GET_INGREDIENT.invoke(ingredient);
                } catch (ReflectiveOperationException e) {
                    return null;
                }
            }
            return ingredient;
        }

        static Object itemUnderMouse(ItemStack stack, int x, int y, int size) {
            if (ITEM_UNDER_MOUSE == null || stack.isEmpty()) {
                return null;
            }
            try {
                return ITEM_UNDER_MOUSE.invoke(null, stack, x, y, size, size);
            } catch (LinkageError | ReflectiveOperationException e) {
                return null;
            }
        }
    }

    private record Target(ResourceLocation id, String label, int matchRank) {}

    private record View(String status, String target, boolean automatic, boolean listOpen, AssemblyFilter.Mode mode,
                        int entries, int page, int pages, List<GenericStack> stacks) {

        void write(FriendlyByteBuf buf) {
            buf.writeUtf(this.status);
            buf.writeUtf(this.target);
            buf.writeBoolean(this.automatic);
            buf.writeBoolean(this.listOpen);
            buf.writeByte(this.mode.ordinal());
            buf.writeVarInt(this.entries);
            buf.writeVarInt(this.page);
            buf.writeVarInt(this.pages);
            buf.writeVarInt(this.stacks.size());
            for (GenericStack stack : this.stacks) {
                GenericStack.writeBuffer(stack, buf);
            }
        }

        static View read(FriendlyByteBuf buf) {
            String status = buf.readUtf(128);
            String target = buf.readUtf(256);
            boolean automatic = buf.readBoolean();
            boolean listOpen = buf.readBoolean();
            AssemblyFilter.Mode mode = AssemblyFilter.Mode.fromId(buf.readUnsignedByte());
            int entries = buf.readVarInt();
            int page = buf.readVarInt();
            int pages = buf.readVarInt();
            int size = buf.readVarInt();
            if (size < 0 || size > PAGE_SIZE) {
                throw new IllegalArgumentException("Invalid assembly page size");
            }
            ArrayList<GenericStack> stacks = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                stacks.add(GenericStack.readBuffer(buf));
            }
            return new View(status, target, automatic, listOpen, mode, entries, page, pages, stacks);
        }
    }
}
