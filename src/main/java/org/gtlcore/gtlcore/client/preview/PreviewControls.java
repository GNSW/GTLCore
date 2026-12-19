package org.gtlcore.gtlcore.client.preview;

import org.gtlcore.gtlcore.api.gui.PatternPreviewWidget;
import org.gtlcore.gtlcore.mixin.ldlib.client.PreviewSceneAccessor;

import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;

import com.lowdragmc.lowdraglib.gui.editor.ColorPattern;
import com.lowdragmc.lowdraglib.gui.editor.Icons;
import com.lowdragmc.lowdraglib.gui.texture.GuiTextureGroup;
import com.lowdragmc.lowdraglib.gui.texture.ItemStackTexture;
import com.lowdragmc.lowdraglib.gui.texture.TextTexture;
import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.DraggableScrollableWidgetGroup;
import com.lowdragmc.lowdraglib.gui.widget.ImageWidget;
import com.lowdragmc.lowdraglib.gui.widget.SceneWidget;
import com.lowdragmc.lowdraglib.gui.widget.SlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.utils.Position;
import com.lowdragmc.lowdraglib.utils.Size;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.mojang.blaze3d.systems.RenderSystem;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class PreviewControls {

    private static final int WINDOW_MARGIN = 8;
    private static final int TOOLBAR_TOP = WINDOW_MARGIN + PreviewMinimap.POPUP_PADDING;
    private static final int BUTTON_SIZE = 14;
    private static final int BUTTON_SPACING = 16;
    private static final int CONTROL_WIDTH = 40;
    private static final int CONTROL_GAP = 2;
    private static final int ORIGIN_AXIS_LENGTH = BUTTON_SIZE;
    private static final int ORIGIN_TEXT_GAP = 2;
    private final PatternPreviewWidget widget;
    private final ButtonWidget layerButton;
    private final ButtonWidget previousLayer;
    private final ButtonWidget nextLayer;
    private final ButtonWidget resetView;
    private final ButtonWidget mapToggle;
    private final PreviewMinimap minimap;
    private final List<Widget> fullscreenWidgets;
    private final float defaultYaw;
    private final float defaultPitch;
    // Use the structure size until the player toggles the map in this fullscreen session.
    @Nullable
    private Boolean mapVisibilityOverride;
    private boolean autoFit;
    private final SceneWidget scene;
    private final IntSupplier height;
    private final Supplier<PreviewHeight> structure;
    private final Supplier<BlockPos> controllerPosition;
    private final ButtonWidget expand;
    private final PreviewCandidatePanel candidatePanel;
    private final PreviewModulePanel modulePanel;
    private boolean showModules;
    private final ButtonWidget candidateToggle;
    private final ButtonWidget locateController;
    private final PreviewPatternPanel patternPanel;
    private final ButtonWidget patternToggle;
    private final ButtonWidget originToggle;
    private final ButtonWidget replaceableToggle;
    private final Supplier<List<List<GenericStack>>> patternInputs;
    private final ImageWidget info;
    private final Component title;
    private final ItemStack titleItem;
    private final Map<Widget, Geometry> original = new IdentityHashMap<>();
    private Position parentPosition;
    private Geometry rootGeometry;
    private Camera camera;
    private boolean sceneDraggable;
    private boolean fullscreen;
    private boolean showCandidates;
    private boolean showPattern;
    private boolean showRotationOrigin = true;
    private boolean highlightReplaceable;
    private int width;
    private int screenHeight;
    private int toolbarLeft;

    public PreviewControls(PatternPreviewWidget widget, SceneWidget scene, ButtonWidget layerButton, MultiblockMachineDefinition definition, IntSupplier height,
                           Supplier<PreviewHeight> structure, Supplier<BlockPos> controllerPosition, Runnable focusController,
                           Supplier<List<List<GenericStack>>> patternInputs, BiConsumer<GenericStack, Boolean> selectMaterial,
                           Consumer<ItemStack> replaceMaterial) {
        this.widget = widget;
        this.scene = scene;
        this.layerButton = layerButton;
        defaultYaw = scene.getRotationYaw();
        defaultPitch = scene.getRotationPitch();
        previousLayer = layerArrow("<", -1, "gui.gtlcore.preview.previous_layer");
        nextLayer = layerArrow(">", 1, "gui.gtlcore.preview.next_layer");
        resetView = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, new ItemStackTexture(Items.COMPASS.getDefaultInstance())),
                click -> resetView());
        resetView.setHoverTooltips(Component.translatable("gui.gtlcore.preview.reset_view"));
        minimap = new PreviewMinimap(this);
        mapToggle = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, new ItemStackTexture(Items.MAP.getDefaultInstance())),
                click -> {
                    mapVisibilityOverride = !minimap.isVisible();
                    layout();
                });
        this.height = height;
        this.structure = structure;
        this.controllerPosition = controllerPosition;
        this.patternInputs = patternInputs;
        title = Component.translatable("gui.gtlcore.preview.title", Component.translatable(definition.getDescriptionId()));
        titleItem = definition.asStack();
        expand = new ButtonWidget(138, 10, 18, 18, PreviewButtonTexture.EXPAND, click -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof FullscreenPreviewScreen screen && screen.controls() == this) {
                screen.onClose();
            } else if (!fullscreen && mc.screen != null) {
                mc.setScreen(new FullscreenPreviewScreen(mc.screen, this));
            }
        });
        expand.setHoverTooltips(Component.translatable("gui.gtlcore.preview.fullscreen"));
        widget.addWidget(expand);
        modulePanel = new PreviewModulePanel(widget, titleItem, this::toggleModules);
        candidatePanel = new PreviewCandidatePanel(this::toggleCandidates, replaceMaterial);
        candidateToggle = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                org.gtlcore.gtlcore.api.gui.GuiTextures.BUTTON_VISIBLE.getSubTexture(0, 0, 1, 0.5),
                click -> toggleCandidates());
        candidateToggle.setHoverTooltips(Component.translatable("gui.gtlcore.preview.candidates"));
        candidateToggle.setVisible(false);
        candidateToggle.setActive(false);
        info = new ImageWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, PreviewButtonTexture.INFO));
        info.setVisible(false);
        info.setActive(false);
        locateController = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, new ItemStackTexture(titleItem)),
                click -> {
                    scene.getRenderer().getWorldUp().set(0, 1, 0);
                    focusController.run();
                    manualView();
                });
        locateController.setHoverTooltips(Component.translatable("gui.gtlcore.preview.locate_controller"));
        locateController.setVisible(false);
        locateController.setActive(false);
        patternPanel = new PreviewPatternPanel(this::togglePattern, selectMaterial);
        patternToggle = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, PreviewButtonTexture.PATTERN_MATERIALS),
                click -> togglePattern());
        patternToggle.setHoverTooltips(Component.translatable("gui.gtlcore.preview.pattern_materials"));
        patternToggle.setVisible(false);
        patternToggle.setActive(false);
        originToggle = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, PreviewButtonTexture.ROTATION_ORIGIN),
                click -> {
                    showRotationOrigin = !showRotationOrigin;
                    updateOriginButton();
                });
        updateOriginButton();
        originToggle.setVisible(false);
        originToggle.setActive(false);
        replaceableToggle = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE,
                new GuiTextureGroup(GuiTextures.BUTTON, Icons.EDIT_OFF),
                click -> {
                    highlightReplaceable = !highlightReplaceable;
                    updateReplaceableButton();
                });
        updateReplaceableButton();
        replaceableToggle.setVisible(false);
        replaceableToggle.setActive(false);
        fullscreenWidgets = List.of(candidatePanel, modulePanel, patternPanel, minimap, candidateToggle, info, locateController,
                patternToggle, originToggle, replaceableToggle, resetView, mapToggle, previousLayer, nextLayer);
    }

    private ButtonWidget layerArrow(String text, int direction, String tooltip) {
        var arrow = new ButtonWidget(0, 0, BUTTON_SIZE, BUTTON_SIZE, new GuiTextureGroup(GuiTextures.BUTTON,
                new TextTexture(text).setColor(ChatFormatting.DARK_GRAY.getColor()).setDropShadow(false)),
                click -> widget.stepLayer(direction));
        arrow.setHoverTooltips(Component.translatable(tooltip));
        return arrow;
    }

    private void resetView() {
        PreviewNavigation.fit(scene, defaultYaw, defaultPitch, WINDOW_MARGIN);
        autoFit = true;
    }

    public void manualView() {
        autoFit = false;
    }

    private void updateReplaceableButton() {
        replaceableToggle.setButtonTexture(GuiTextures.BUTTON, highlightReplaceable ? Icons.EDIT_ON : Icons.EDIT_OFF);
        replaceableToggle.setHoverTooltips(Component.translatable(highlightReplaceable ?
                "gui.gtlcore.preview.hide_replaceable" : "gui.gtlcore.preview.highlight_replaceable"));
    }

    private void updateOriginButton() {
        originToggle.setButtonTexture(GuiTextures.BUTTON, showRotationOrigin ?
                PreviewButtonTexture.ROTATION_ORIGIN : PreviewButtonTexture.ROTATION_ORIGIN_HIDDEN);
        originToggle.setHoverTooltips(Component.translatable(showRotationOrigin ?
                "gui.gtlcore.preview.hide_rotation_origin" : "gui.gtlcore.preview.show_rotation_origin"));
    }

    public PatternPreviewWidget widget() {
        return widget;
    }

    public SceneWidget scene() {
        return scene;
    }

    public ButtonWidget expandButton() {
        return expand;
    }

    public int controllerHeight() {
        return height.getAsInt();
    }

    public PreviewHeight.Dimensions dimensions() {
        return structure.get().dimensions();
    }

    PreviewHeight.Bounds structureBounds() {
        return structure.get().bounds();
    }

    PreviewMinimap minimap() {
        return minimap;
    }

    public boolean fullscreen() {
        return fullscreen;
    }

    public boolean highlightingReplaceable() {
        return fullscreen && highlightReplaceable;
    }

    public void setCandidates(List<PreviewCandidatePanel.Group> groups) {
        candidatePanel.setGroups(groups);
        showCandidates = fullscreen && !groups.isEmpty();
        if (showCandidates) showModules = false;
    }

    public void selectPatternMaterial(AEKey key) {
        patternPanel.selectMaterial(key);
    }

    public void materialReplaced() {
        minimap.invalidate();
        refreshPatternInputs();
    }

    private void refreshPatternInputs() {
        if (showPattern) patternPanel.setRecipe(patternInputs.get(), widget.patternOutputs());
    }

    public void setPatternTransfer(BooleanSupplier available, Runnable transfer) {
        patternPanel.setTransfer(available, transfer);
    }

    public void toggleModules() {
        showModules = !showModules;
        if (showModules) showCandidates = false;
        layout();
    }

    private void toggleCandidates() {
        showModules = false;
        showCandidates = !showCandidates;
        layout();
    }

    private void togglePattern() {
        showPattern = !showPattern;
        if (showPattern) refreshPatternInputs();
        else {
            patternPanel.close();
            widget.clearMaterialView();
        }
        layout();
    }

    public boolean overPanel(double x, double y) {
        return fullscreen && (modulePanel.isVisible() && modulePanel.isMouseOverElement(x, y) ||
                candidatePanel.isVisible() && candidatePanel.isMouseOverElement(x, y) ||
                patternPanel.isVisible() && patternPanel.isMouseOverElement(x, y) ||
                minimap.isVisible() && minimap.isMouseOverElement(x, y));
    }

    public boolean canNavigate(double x, double y) {
        return fullscreen && scene.isMouseOverElement(x, y) && !((PreviewSceneAccessor) scene).gtlcore$dragging();
    }

    public boolean scrollLayer(double x, double y, double delta) {
        if (!Widget.isMouseOver(previousLayer.getPositionX(), previousLayer.getPositionY(),
                nextLayer.getPositionX() + BUTTON_SIZE - previousLayer.getPositionX(), BUTTON_SIZE, x, y))
            return false;
        if (delta != 0) widget.stepLayer(delta > 0 ? 1 : -1);
        return true;
    }

    public void enter(int width, int height) {
        if (!fullscreen) {
            rootGeometry = Geometry.of(widget);
            parentPosition = widget.getParentPosition();
            camera = Camera.of(scene);
            sceneDraggable = ((PreviewSceneAccessor) scene).gtlcore$draggable();
            scene.setDraggable(false);
            fullscreen = true;
            for (var child : fullscreenWidgets) {
                widget.addWidget(child);
                child.setVisible(true);
                child.setActive(true);
            }
            layerButton.setHoverTooltips(Component.translatable("gui.gtlcore.preview.layer_controls"));
            mapVisibilityOverride = null;
            autoFit = true;
            resetInteraction();
            expand.setButtonTexture(GuiTextures.BUTTON, GuiTextures.CLOSE_ICON);
            expand.setHoverTooltips(Component.translatable("gui.gtlcore.preview.restore"));
        }
        this.width = width;
        screenHeight = height;
        layout();
        if (autoFit) resetView();
    }

    public void sceneChanged(boolean reset, boolean filtered) {
        if (!fullscreen) return;
        if (!filtered) {
            // Keep the compact view's orientation independent of fullscreen orbit and pan.
            camera = new Camera(new Vector3f(scene.getCenter()), camera.up, scene.getZoom(), camera.yaw, camera.pitch, camera.ortho);
        }
        if (reset) {
            minimap.invalidate();
            refreshPatternInputs();
            resetView();
        }
        layout();
    }

    public void layout() {
        if (!fullscreen) return;
        // Save only live children. Page/module changes replace the material strip.
        original.keySet().removeIf(child -> !widget.widgets.contains(child));
        for (var child : widget.widgets) {
            if (!fullscreenOnly(child)) original.computeIfAbsent(child, Geometry::of);
        }
        widget.setParentPosition(Position.ORIGIN);
        widget.setSelfPosition(0, 0);
        widget.setSize(width, screenHeight);
        int left = TOOLBAR_TOP;
        int buttonX = width - left - BUTTON_SIZE;
        var tools = List.<Widget>of(candidateToggle, info, locateController, patternToggle, originToggle, replaceableToggle, resetView, mapToggle);
        int toolsLeft = buttonX - tools.size() * BUTTON_SPACING;
        int controlWidth = 0;
        int layerWidth = Math.max(CONTROL_WIDTH, Minecraft.getInstance().font.width(widget.layerCount() + "/" + widget.layerCount()) + CONTROL_GAP * 2);
        for (var child : widget.widgets) {
            if (child instanceof ButtonWidget && child != expand && !fullscreenOnly(child) && original.get(child).visible) {
                controlWidth += (child == layerButton ? layerWidth + 2 * BUTTON_SPACING : CONTROL_WIDTH) + CONTROL_GAP;
            }
        }
        boolean twoRows = toolsLeft - controlWidth < WINDOW_MARGIN + 24 + CONTROL_WIDTH;
        toolbarLeft = twoRows ? toolsLeft : toolsLeft - controlWidth;
        int controlX = twoRows ? left : toolbarLeft;
        int controlY = twoRows ? TOOLBAR_TOP + BUTTON_SPACING : TOOLBAR_TOP;
        int top = controlY + BUTTON_SIZE + 2 * CONTROL_GAP;
        int panelInset = WINDOW_MARGIN + PreviewMinimap.POPUP_PADDING + CONTROL_GAP;
        int availableHeight = screenHeight - top - panelInset;
        int rightWidth = patternPanel.getSizeWidth();
        var size = dimensions();
        boolean mapAvailable = size.known();
        mapToggle.setActive(mapAvailable);
        boolean showMap = mapVisibilityOverride != null ? mapVisibilityOverride : PreviewMinimap.openByDefault(size);
        int mapSize = showMap && mapAvailable ? Math.min(PreviewMinimap.SIZE,
                availableHeight - (showPattern ? patternPanel.getSizeHeight() + CONTROL_GAP : 0)) : 0;
        boolean mapVisible = mapSize >= BUTTON_SIZE;
        minimap.setVisible(mapVisible);
        minimap.setActive(mapVisible);
        if (mapVisible) {
            minimap.setSize(mapSize, mapSize);
            minimap.setSelfPosition(width - panelInset - mapSize, top);
        }
        mapToggle.setHoverTooltips(Component.translatable(mapVisible ? "gui.gtlcore.preview.hide_map" : "gui.gtlcore.preview.show_map"));
        patternPanel.setSelfPosition(width - panelInset - rightWidth, top + (mapVisible ? mapSize + CONTROL_GAP : 0));
        patternPanel.setVisible(showPattern);
        patternPanel.setActive(showPattern);
        candidatePanel.setVisible(showCandidates);
        candidatePanel.setActive(showCandidates);
        candidatePanel.setSelfPosition(panelInset, top);
        int occupiedWidth = Math.max(showPattern ? rightWidth : 0, mapVisible ? mapSize : 0);
        int freeWidth = width - panelInset * 2 - (occupiedWidth > 0 ? occupiedWidth + WINDOW_MARGIN : 0);
        // Keep the orbit center accessible even when both panels are open.
        int panelLimit = width / 2 - panelInset - WINDOW_MARGIN;
        int leftWidth = Math.min(PreviewCandidatePanel.preferredWidth(), Math.min(freeWidth, panelLimit));
        candidatePanel.layout(leftWidth, Math.max(1, availableHeight));
        modulePanel.setVisible(showModules);
        modulePanel.setActive(showModules);
        if (showModules) {
            modulePanel.setSelfPosition(panelInset, top);
            modulePanel.layout(leftWidth, availableHeight, widget.previewPage());
        }
        candidateToggle.setButtonTexture(org.gtlcore.gtlcore.api.gui.GuiTextures.BUTTON_VISIBLE
                .getSubTexture(0, showCandidates ? 0 : 0.5, 1, 0.5));
        candidateToggle.setHoverTooltips(Component.translatable(showCandidates ? "gui.gtlcore.preview.hide_candidates" : "gui.gtlcore.preview.candidates"));
        info.setHoverTooltips(title, dimensionsText(), heightText(), Component.translatable("gui.gtlcore.preview.controls"));
        patternToggle.setHoverTooltips(Component.translatable(showPattern ?
                "gui.gtlcore.preview.hide_pattern_materials" : "gui.gtlcore.preview.pattern_materials"));
        for (int i = 0; i < tools.size(); i++) tools.get(i).setSelfPosition(buttonX - BUTTON_SPACING * (i + 1), TOOLBAR_TOP);
        for (var child : widget.widgets) {
            if (fullscreenOnly(child)) continue;
            if (child == scene) {
                child.setSelfPosition(left, top);
                child.setSize(Math.max(1, width - 2 * left), Math.max(1, screenHeight - top - left));
            } else if (child == expand) {
                child.setSelfPosition(buttonX, TOOLBAR_TOP);
                child.setSize(BUTTON_SIZE, BUTTON_SIZE);
            } else if (child instanceof ButtonWidget && original.get(child).visible) {
                if (child == layerButton) {
                    previousLayer.setSelfPosition(controlX, controlY);
                    controlX += BUTTON_SPACING;
                    nextLayer.setSelfPosition(controlX + layerWidth + CONTROL_GAP, controlY);
                }
                child.setSelfPosition(controlX, controlY);
                child.setSize(child == layerButton ? layerWidth : CONTROL_WIDTH, BUTTON_SIZE);
                child.setVisible(true);
                child.setActive(original.get(child).active);
                controlX += child.getSizeWidth() + CONTROL_GAP + (child == layerButton ? BUTTON_SPACING : 0);
            } else if (child instanceof ButtonWidget || child instanceof DraggableScrollableWidgetGroup || child instanceof SlotWidget ||
                    child instanceof ImageWidget image && image.getImage() instanceof TextTexture) {
                        child.setVisible(false);
                        child.setActive(false);
                    }
        }
    }

    private boolean fullscreenOnly(Widget child) {
        return fullscreenWidgets.contains(child);
    }

    public void exit() {
        if (!fullscreen) return;
        widget.clearMaterialView();
        fullscreen = false;
        showCandidates = false;
        showModules = false;
        minimap.invalidate();
        layerButton.setHoverTooltips(List.of());
        resetInteraction();
        candidatePanel.close();
        patternPanel.close();
        showPattern = false;
        highlightReplaceable = false;
        updateReplaceableButton();
        for (var child : fullscreenWidgets) widget.removeWidget(child);
        rootGeometry.restore(widget);
        widget.setParentPosition(parentPosition);
        for (var child : widget.widgets) {
            var saved = original.get(child);
            if (saved != null) saved.restore(child);
        }
        original.clear();
        camera.restore(scene);
        scene.setDraggable(sceneDraggable);
        expand.setButtonTexture(PreviewButtonTexture.EXPAND);
        expand.setHoverTooltips(Component.translatable("gui.gtlcore.preview.fullscreen"));
    }

    private void resetInteraction() {
        var access = (PreviewSceneAccessor) scene;
        access.gtlcore$dragging(false);
        access.gtlcore$clickPosFace(null);
        var gui = widget.getGui().getModularUIGui();
        if (gui.lastFocus != null) gui.lastFocus.setFocus(false);
        gui.focused = false;
    }

    private Component heightText() {
        int distance = controllerHeight();
        return distance < 0 ? Component.translatable("gui.gtlcore.preview.height_unknown") : Component.translatable("gui.gtlcore.preview.height", distance);
    }

    private Component dimensionsText() {
        var size = dimensions();
        return size.known() ? Component.translatable("gui.gtlcore.preview.dimensions",
                size.width(), size.depth(), size.height()) : Component.translatable("gui.gtlcore.preview.dimensions_unknown");
    }

    public void drawRotationOrigin(GuiGraphics graphics) {
        if (!fullscreen || !showRotationOrigin) return;
        // Navigation orbits around lookAt, which projects to the viewport center in both projections.
        var renderer = scene.getRenderer();
        var origin = renderer.getLookAt();
        var relativeOrigin = new Vec3(origin).subtract(Vec3.atCenterOf(controllerPosition.get()));
        float x = scene.getPositionX() + scene.getSizeWidth() / 2f;
        float y = scene.getPositionY() + scene.getSizeHeight() / 2f;
        var font = Minecraft.getInstance().font;
        graphics.flush();
        graphics.enableScissor(scene.getPositionX(), scene.getPositionY(),
                scene.getPositionX() + scene.getSizeWidth(), scene.getPositionY() + scene.getSizeHeight());
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            var modelView = RenderSystem.getModelViewStack();
            modelView.pushPose();
            try {
                modelView.mulPoseMatrix(graphics.pose().last().pose());
                modelView.translate(x, y, 0);
                // Use the preview's full view basis, including orbiting past the poles, in GUI Y-down coordinates.
                modelView.scale(1, -1, 1);
                modelView.mulPoseMatrix(new Matrix4f().lookAlong(new Vector3f(origin).sub(renderer.getEyePos()), renderer.getWorldUp()));
                RenderSystem.applyModelViewMatrix();
                // The vanilla F3 marker includes black outlines for all three colored axes.
                RenderSystem.renderCrosshair(ORIGIN_AXIS_LENGTH);
            } finally {
                modelView.popPose();
                RenderSystem.applyModelViewMatrix();
                // Vanilla restores depth writes after drawing its axes; keep this overlay read-only.
                RenderSystem.depthMask(false);
            }
            int textY = Math.round(y + ORIGIN_AXIS_LENGTH) + ORIGIN_TEXT_GAP;
            graphics.drawCenteredString(font, Component.translatable("gui.gtlcore.preview.rotation_origin"),
                    Math.round(x), textY, ColorPattern.YELLOW.color);
            var coordinates = Component.translatable("gui.gtlcore.preview.rotation_origin_coordinates",
                    String.format(Locale.ROOT, "%.2f", relativeOrigin.x()), String.format(Locale.ROOT, "%.2f", relativeOrigin.y()),
                    String.format(Locale.ROOT, "%.2f", relativeOrigin.z()));
            graphics.drawCenteredString(font, coordinates, Math.round(x), textY + font.lineHeight + ORIGIN_TEXT_GAP,
                    ColorPattern.WHITE.color);
        } finally {
            graphics.flush();
            graphics.disableScissor();
        }
    }

    public void drawInfo(GuiGraphics graphics) {
        var font = Minecraft.getInstance().font;
        if (fullscreen) {
            graphics.renderItem(titleItem, WINDOW_MARGIN + 5, TOOLBAR_TOP - 1);
            int textX = WINDOW_MARGIN + 24;
            var titleLine = title.getString() + "  " + dimensionsText().getString();
            graphics.drawString(font, font.plainSubstrByWidth(titleLine, Math.max(0, toolbarLeft - textX - 4)),
                    textX, TOOLBAR_TOP + (BUTTON_SIZE - font.lineHeight) / 2, ChatFormatting.DARK_GRAY.getColor(), false);
            return;
        }
        int available = widget.getSizeWidth();
        var text = heightText();
        var lines = new java.util.ArrayList<>(font.split(text, available));
        lines.addAll(font.split(dimensionsText(), available));
        int y = widget.getPositionY() - 5 - lines.size() * font.lineHeight;
        int center = widget.getPositionX() + widget.getSizeWidth() / 2;
        if (Minecraft.getInstance().screen instanceof PreviewHeaderBounds header) {
            float screenY = graphics.pose().last().pose().transformPosition(0, y, 0, new Vector3f()).y;
            if (screenY < header.gtlcore$headerBottom() + 5) {
                lines = new java.util.ArrayList<>(font.split(text, Math.max(20, available - 28)));
                y = widget.getPositionY() + 16;
                center -= 12;
            }
        }
        for (var line : lines) {
            graphics.drawString(font, line, center - font.width(line) / 2, y, 0xFFE4E4E4, true);
            y += font.lineHeight;
        }
    }

    private record Geometry(Position position, Size size, boolean visible, boolean active) {

        static Geometry of(Widget widget) {
            return new Geometry(widget.getSelfPosition(), widget.getSize(), widget.isVisible(), widget.isActive());
        }

        void restore(Widget widget) {
            widget.setSelfPosition(position);
            widget.setSize(size);
            widget.setVisible(visible);
            widget.setActive(active);
        }
    }

    private record Camera(Vector3f center, Vector3f up, float zoom, float yaw, float pitch, boolean ortho) {

        static Camera of(SceneWidget scene) {
            return new Camera(new Vector3f(scene.getCenter()), new Vector3f(scene.getRenderer().getWorldUp()),
                    scene.getZoom(), scene.getRotationYaw(), scene.getRotationPitch(),
                    ((PreviewSceneAccessor) scene).gtlcore$ortho());
        }

        void restore(SceneWidget scene) {
            scene.getRenderer().getWorldUp().set(up);
            scene.useOrtho(ortho);
            scene.setCenter(center);
            scene.setZoom(zoom);
            scene.setCameraYawAndPitch(yaw, pitch);
        }
    }
}
