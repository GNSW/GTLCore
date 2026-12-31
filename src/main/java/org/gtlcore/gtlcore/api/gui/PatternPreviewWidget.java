package org.gtlcore.gtlcore.api.gui;

import org.gtlcore.gtlcore.api.gui.preview.PreviewBuildTiming;
import org.gtlcore.gtlcore.api.machine.multiblock.IModularMachineHost;
import org.gtlcore.gtlcore.api.pattern.PreviewMachineIndex;
import org.gtlcore.gtlcore.api.pattern.PreviewMatcherTiming;
import org.gtlcore.gtlcore.client.preview.PreviewCandidatePanel;
import org.gtlcore.gtlcore.client.preview.PreviewControls;
import org.gtlcore.gtlcore.client.preview.PreviewHeight;
import org.gtlcore.gtlcore.client.preview.PreviewPicking;
import org.gtlcore.gtlcore.client.preview.PreviewRendererAccess;
import org.gtlcore.gtlcore.client.preview.PreviewScenes;
import org.gtlcore.gtlcore.client.preview.PreviewSettings;
import org.gtlcore.gtlcore.client.preview.PreviewShapeCache;
import org.gtlcore.gtlcore.client.preview.SparsePreviewShape;
import org.gtlcore.gtlcore.integration.ae2.pattern.MultiblockPatternEncoding;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.utils.datastructure.ModuleRenderInfo;

import com.gregtechceu.gtceu.GTCEu;
import com.gregtechceu.gtceu.api.block.IMachineBlock;
import com.gregtechceu.gtceu.api.block.MetaMachineBlock;
import com.gregtechceu.gtceu.api.data.RotationState;
import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.multiblock.MultiblockControllerMachine;
import com.gregtechceu.gtceu.api.pattern.BlockPattern;
import com.gregtechceu.gtceu.api.pattern.MultiblockShapeInfo;
import com.gregtechceu.gtceu.api.pattern.TraceabilityPredicate;
import com.gregtechceu.gtceu.api.pattern.predicates.SimplePredicate;
import com.gregtechceu.gtceu.config.ConfigHolder;

import com.lowdragmc.lowdraglib.client.scene.WorldSceneRenderer;
import com.lowdragmc.lowdraglib.client.utils.RenderUtils;
import com.lowdragmc.lowdraglib.gui.editor.ColorPattern;
import com.lowdragmc.lowdraglib.gui.texture.*;
import com.lowdragmc.lowdraglib.gui.util.ClickData;
import com.lowdragmc.lowdraglib.gui.widget.*;
import com.lowdragmc.lowdraglib.jei.IngredientIO;
import com.lowdragmc.lowdraglib.utils.*;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.longs.*;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 部分代码参考自GTM
 * &#064;line <a href="https://github.com/GregTechCEu/GregTech-Modern">...</a>
 */
@SuppressWarnings("deprecation")
@OnlyIn(Dist.CLIENT)
public class PatternPreviewWidget extends WidgetGroup {

    private static TrackedDummyWorld LEVEL;
    private static TrackedDummyWorld indexLevel;
    private static final int REGION_SIZE = 512;
    private static final float HIGHLIGHT_SCALE = 1.03f;
    private static final float HIGHLIGHT_INTENSITY = 0.6f;
    // Frame the controller at a quarter of the shorter viewport dimension.
    private static final float CONTROLLER_VIEW_FRACTION = 0.25f;
    private static int LAST_OFFSET_INDEX = 0;
    private static final Map<MultiblockMachineDefinition, MBPattern[]> CACHE = new Object2ObjectOpenHashMap<>();
    private SceneWidget sceneWidget;
    private DraggableScrollableWidgetGroup scrollableWidgetGroup;
    private final MultiblockMachineDefinition controllerDefinition;
    private MBPattern[] patterns;
    private int index;
    private int layer;
    private final List<SlotWidget> slotWidgets;
    private final List<SlotWidget> candidates;
    // Page data is shared by JEI widgets. Each widget owns its selection.
    private MBPattern activePattern;
    private boolean includeHost = true;
    private final BitSet selectedModules = new BitSet();
    private PreviewControls previewControls;
    private final Map<BlockState, BlockInfo> plainBlocks = new IdentityHashMap<>();
    private final Map<BlockPos, AEItemKey> materialReplacements = new HashMap<>();
    private BlockPos selectedMaterialPos;
    private AEKey highlightedMaterial;
    private AEKey isolatedMaterial;
    private List<BlockPos> highlightedPositions = List.of();
    private List<BlockPos> replaceablePositions = List.of();
    private boolean replaceablePositionsDirty = true;

    protected PatternPreviewWidget(MultiblockMachineDefinition controllerDefinition) {
        this(controllerDefinition, false);
    }

    private PatternPreviewWidget(MultiblockMachineDefinition controllerDefinition, boolean deferred) {
        super(0, 0, 160, 160);
        setClientSideWidget();
        this.controllerDefinition = controllerDefinition;
        layer = -1;
        slotWidgets = new ObjectArrayList<>();
        candidates = new ObjectArrayList<>();
        if (!deferred) ensurePreview();
    }

    public void ensurePreview() {
        if (sceneWidget != null) return;
        try {
            ensureLevel();
            addWidget(sceneWidget = new SceneWidget(3, 3, 150, 150, LEVEL) {

                @Override
                public boolean isMouseOverElement(double x, double y) {
                    return super.isMouseOverElement(x, y) && (previewControls == null || !previewControls.overPanel(x, y));
                }

                @Override
                public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
                    currentMouseX = mouseX;
                    currentMouseY = mouseY;
                    // GUI and scene rendering share buffers but use different projection matrices.
                    graphics.flush();
                    super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
                    if (previewControls != null) previewControls.drawRotationOrigin(graphics);
                }

                @Override
                public void renderBlockOverLay(WorldSceneRenderer renderer) {
                    PoseStack poseStack = new PoseStack();
                    if (selectedPosFace != null && !core.contains(selectedPosFace.pos)) selectedPosFace = null;
                    hoverPosFace = null;
                    hoverItem = null;
                    if (isMouseOverElement(currentMouseX, currentMouseY)) {
                        BlockHitResult hit = renderer.getLastTraceResult();
                        if (hit != null) {
                            if (core.contains(hit.getBlockPos())) {
                                hoverPosFace = new BlockPosFace(hit.getBlockPos(), hit.getDirection());
                            } else if (!useOrtho) {
                                Vector3f hitPos = hit.getLocation().toVector3f();
                                Level world = renderer.world;
                                Vec3 eyePos = new Vec3(renderer.getEyePos());
                                hitPos.mul(2); // Double view range to ensure pos can be seen.
                                Vec3 endPos = new Vec3((hitPos.x - eyePos.x), (hitPos.y - eyePos.y), (hitPos.z - eyePos.z));
                                double min = Float.MAX_VALUE;
                                for (var positions = PreviewPicking.candidates(renderer, core); positions.hasNext();) {
                                    BlockPos pos = positions.next();
                                    BlockState blockState = world.getBlockState(pos);
                                    if (blockState.getBlock() == Blocks.AIR) {
                                        continue;
                                    }
                                    hit = world.clipWithInteractionOverride(eyePos, endPos, pos,
                                            blockState.getShape(world, pos), blockState);
                                    if (hit != null && hit.getType() != HitResult.Type.MISS) {
                                        double dist = eyePos.distanceToSqr(hit.getLocation());
                                        if (dist < min) {
                                            min = dist;
                                            hoverPosFace = new BlockPosFace(hit.getBlockPos(), hit.getDirection());
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (hoverPosFace != null) {
                        var state = getDummyWorld().getBlockState(hoverPosFace.pos);
                        hoverItem = PreviewMachineIndex.pick(getDummyWorld(), hoverPosFace.pos, state);
                    }
                    BlockPosFace tmp = dragging ? clickPosFace : hoverPosFace;
                    if (selectedPosFace != null || tmp != null) {
                        if (selectedPosFace != null && renderFacing) {
                            drawFacingBorder(poseStack, selectedPosFace, 0xff00ff00);
                        }
                        if (tmp != null && !tmp.equals(selectedPosFace) && renderFacing) {
                            drawFacingBorder(poseStack, tmp, 0xffffffff);
                        }
                    }
                    var materialPos = selectedMaterialPos;
                    if (previewControls != null && previewControls.highlightingReplaceable()) {
                        renderReplaceableHighlights(poseStack, renderSelect ? materialPos : null);
                    }
                    if (!highlightedPositions.isEmpty()) {
                        renderHighlights(poseStack, highlightedPositions, materialPos, HIGHLIGHT_INTENSITY);
                    }
                    if (materialPos != null && renderSelect) {
                        RenderUtils.renderBlockOverLay(poseStack, materialPos, HIGHLIGHT_INTENSITY, 0, 0, HIGHLIGHT_SCALE);
                    }

                    if (this.afterWorldRender != null) {
                        this.afterWorldRender.accept(this);
                    }
                }
            }
                    .setOnSelected(this::onPosSelected)
                    .setRenderFacing(false));

            refreshScrollableWidget();

            if (ConfigHolder.INSTANCE.client.useVBO) {
                if (!RenderSystem.isOnRenderThread()) {
                    RenderSystem.recordRenderCall(sceneWidget::useCacheBuffer);
                } else {
                    sceneWidget.useCacheBuffer();
                }
            }

            addWidget(new ImageWidget(3, 3, 160, 10,
                    new TextTexture(controllerDefinition.getDescriptionId(), -1)
                            .setType(TextTexture.TextType.ROLL)
                            .setWidth(170)
                            .setDropShadow(true)));

            this.patterns = CACHE.computeIfAbsent(controllerDefinition,
                    definition -> definition.getMatchingShapes().stream()
                            .map(this::initializePattern)
                            .filter(Objects::nonNull)
                            .toArray(MBPattern[]::new));

            addWidget(new ButtonWidget(138, 30, 18, 18, controlTexture(() -> "P:" + index),
                    (x) -> setPage((index + 1 >= patterns.length) ? 0 : index + 1, x))
                    .setHoverBorderTexture(1, -1));

            var layerButton = new ButtonWidget(138, 50, 18, 18, controlTexture(this::layerLabel), this::updateLayer);
            addWidget(layerButton.setHoverBorderTexture(1, -1));

            if (Arrays.stream(patterns).anyMatch(page -> !page.modules.isEmpty())) {
                addWidget(new ButtonWidget(138, 70, 18, 18, controlTexture(this::moduleLabel),
                        (x) -> toggleModules())
                        .setHoverBorderTexture(1, -1)
                        .setHoverTooltips(Component.translatable("gui.gtlcore.preview.module_hint")));
            }
            setPage(0, null);
            previewControls = new PreviewControls(this, sceneWidget, layerButton, controllerDefinition, this::controllerHeight, this::previewHeight,
                    () -> activePattern.controllerBase.self().getPos(), this::focusController, this::patternInputs,
                    this::selectPatternMaterial, this::replacePatternMaterial);
        } catch (Exception e) {
            throw new IllegalStateException("The jei preview creation for the Multi Block Machine [" + controllerDefinition.getId().toString() + "] failed! ", e);
        }
    }

    public PreviewControls getPreviewControls() {
        return previewControls;
    }

    private void renderReplaceableHighlights(PoseStack poseStack, @Nullable BlockPos selectedPos) {
        if (index < 0 || index >= patterns.length) return;
        if (replaceablePositionsDirty) {
            var pattern = activePattern;
            var candidatesByPredicate = new IdentityHashMap<TraceabilityPredicate, Set<AEItemKey>>();
            replaceablePositions = sceneWidget.getCore().stream().filter(pos -> {
                var predicate = pattern.predicateMap.get(pos);
                if (predicate == null) return false;
                var material = patternMaterial(pos);
                // Some positions have a pick-block stack but no material entry.
                if (material == null) {
                    var state = LEVEL.getBlockState(pos);
                    material = AEItemKey.of(PreviewMachineIndex.pick(LEVEL, pos, state));
                }
                if (material == null) return false;
                var alternatives = candidatesByPredicate.computeIfAbsent(predicate, key -> Stream.concat(key.common.stream(), key.limited.stream())
                        .filter(simple -> simple != null && simple.candidates != null)
                        .flatMap(simple -> simple.getCandidates().stream())
                        .filter(stack -> !stack.isEmpty())
                        .map(AEItemKey::of)
                        .collect(Collectors.toSet()));
                return !alternatives.isEmpty() && (alternatives.size() > 1 || !alternatives.contains(material));
            }).toList();
            replaceablePositionsDirty = false;
        }
        renderHighlights(poseStack, replaceablePositions, selectedPos, 0);
    }

    private static void renderHighlights(PoseStack poseStack, List<BlockPos> positions, @Nullable BlockPos selectedPos, float blue) {
        if (positions.isEmpty()) return;
        // Batch green replaceable blocks and cyan material matches separately.
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var tessellator = Tesselator.getInstance();
        BufferBuilder buffer = tessellator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (var pos : positions) {
            if (pos.equals(selectedPos)) continue;
            poseStack.pushPose();
            poseStack.translate(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            poseStack.scale(HIGHLIGHT_SCALE, HIGHLIGHT_SCALE, HIGHLIGHT_SCALE);
            RenderUtils.renderCubeFace(poseStack, buffer, -0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f,
                    0, HIGHLIGHT_INTENSITY, blue, 1);
            poseStack.popPose();
        }
        tessellator.end();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    private IGuiTexture controlTexture(Supplier<String> label) {
        var small = new GuiTextureGroup(ColorPattern.T_GRAY.rectTexture(), new TextTexture(label));
        var fullscreen = new GuiTextureGroup(GuiTextures.BUTTON,
                new TextTexture(label).setColor(ChatFormatting.DARK_GRAY.getColor()).setDropShadow(false));
        return (graphics, mouseX, mouseY, x, y, width, height) -> (previewControls != null && previewControls.fullscreen() ? fullscreen : small)
                .draw(graphics, mouseX, mouseY, x, y, width, height);
    }

    private int controllerHeight() {
        if (index < 0 || index >= patterns.length) return -1;
        return activePattern.bounds.aboveBottom(activePattern.controllerBase.self().getPos().getY());
    }

    private PreviewHeight previewHeight() {
        return activePattern == null ? new PreviewHeight() : activePattern.bounds;
    }

    /** SceneWidget's render filter hides other layers. Model data and tints need the unfiltered level. */
    public BlockAndTintGetter previewLevel() {
        return LEVEL;
    }

    public void forEachPreviewPosition(Consumer<BlockPos> visitor) {
        activePattern.blockMap.forEach((pos, info) -> {
            if (!info.getBlockState().isAir()) visitor.accept(pos);
        });
    }

    public BlockState previewBlockState(BlockPos pos) {
        var info = activePattern.blockMap.get(pos);
        if (info == null || info.getBlockState().isAir()) return Blocks.AIR.defaultBlockState();
        var replacement = materialReplacements.get(pos);
        return replacement != null && replacement.getItem() instanceof BlockItem block ?
                block.getBlock().defaultBlockState() : info.getBlockState();
    }

    public List<List<GenericStack>> patternInputs() {
        ensurePreview();
        return patternIngredients(true);
    }

    private List<List<GenericStack>> patternIngredients() {
        return patternIngredients(false);
    }

    private List<List<GenericStack>> patternIngredients(boolean filterDefaults) {
        if (index < 0 || index >= patterns.length) return List.of();
        var pattern = activePattern;
        var inputs = pattern.parts.stream()
                .map(options -> options.stream().map(GenericStack::fromItemStack).toList())
                .toList();
        if (materialReplacements.isEmpty()) return filterDefaults ? MultiblockPatternEncoding.inputs(inputs) : inputs;
        var amounts = new LinkedHashMap<AEItemKey, Long>();
        for (var options : inputs) {
            var stack = options.get(0);
            amounts.merge((AEItemKey) stack.what(), stack.amount(), Long::sum);
        }
        for (var pos : materialReplacements.keySet()) {
            var original = pattern.materials.get(pos);
            if (original != null) amounts.merge(original, -1L, Long::sum);
        }
        if (filterDefaults) {
            var remaining = amounts.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(entry -> List.of(new GenericStack(entry.getKey(), entry.getValue())))
                    .toList();
            amounts.clear();
            for (var options : MultiblockPatternEncoding.inputs(remaining)) {
                var stack = options.get(0);
                amounts.put((AEItemKey) stack.what(), stack.amount());
            }
        }
        // The hatch filter applies to the default bill; explicit choices are always inputs.
        materialReplacements.forEach((pos, replacement) -> {
            if (pattern.materials.containsKey(pos)) amounts.merge(replacement, 1L, Long::sum);
        });
        return amounts.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> List.of(new GenericStack(entry.getKey(), entry.getValue())))
                .toList();
    }

    private AEItemKey patternMaterial(BlockPos pos) {
        return materialReplacements.getOrDefault(pos, activePattern.materials.get(pos));
    }

    private void selectPatternMaterial(GenericStack stack, boolean isolate) {
        var key = stack.what();
        if (isolate && key.equals(isolatedMaterial)) {
            clearMaterialView();
            return;
        }
        // The bill covers the whole machine. Restore all layers when the requested material is elsewhere.
        if (isolatedMaterial != null && !key.equals(isolatedMaterial)) clearMaterialView();
        if (layer >= 0 && sceneWidget.getCore().stream().noneMatch(pos -> key.equals(patternMaterial(pos)))) {
            changeLayer(-1);
        }
        highlightedMaterial = key;
        if (isolate) {
            isolatedMaterial = key;
            setupScene(activePattern, true);
        } else {
            updateHighlights();
        }
        if (selectedMaterialPos == null || !key.equals(patternMaterial(selectedMaterialPos)) || !sceneWidget.getCore().contains(selectedMaterialPos)) {
            selectedMaterialPos = highlightedPositions.isEmpty() ? null : highlightedPositions.get(0);
        }
        if (selectedMaterialPos != null) onPosSelected(selectedMaterialPos, Direction.UP);
        else {
            clearCandidates();
            previewControls.selectPatternMaterial(null);
            previewControls.layout();
        }
    }

    private void updateHighlights() {
        highlightedPositions = highlightedMaterial == null ? List.of() : sceneWidget.getCore().stream()
                .filter(pos -> highlightedMaterial.equals(patternMaterial(pos))).toList();
    }

    public void clearMaterialView() {
        highlightedMaterial = null;
        highlightedPositions = List.of();
        if (isolatedMaterial != null) {
            isolatedMaterial = null;
            setupScene(activePattern, true);
        }
    }

    private void replacePatternMaterial(ItemStack replacement) {
        var key = AEItemKey.of(replacement);
        if (selectedMaterialPos == null || key == null || !activePattern.materials.containsKey(selectedMaterialPos)) return;
        materialReplacements.put(selectedMaterialPos, key);
        if (highlightedMaterial != null) highlightedMaterial = key;
        if (isolatedMaterial != null) {
            isolatedMaterial = key;
            setupScene(activePattern, true);
        } else {
            updateHighlights();
        }
        replaceablePositionsDirty = true;
        refreshMaterialSlots();
        previewControls.materialReplaced();
        previewControls.selectPatternMaterial(key);
    }

    private void focusController() {
        if (index < 0 || index >= patterns.length) return;
        clearMaterialView();
        var pattern = activePattern;
        if (layer != -1) {
            onFormedSwitch(true);
            setupScene(pattern);
        }
        var controller = pattern.controllerBase.self();
        var front = controller.getFrontFacing();
        var renderer = sceneWidget.getRenderer();
        double halfFov = Math.toRadians(((PreviewRendererAccess) renderer).gtlcore$fov()) / 2;
        double aspect = (double) sceneWidget.getSizeWidth() / sceneWidget.getSizeHeight();
        // Measure from the front face, then add half a block to orbit around the block center.
        float distance = (float) (0.5 + 0.5 / (CONTROLLER_VIEW_FRACTION * Math.tan(halfFov) * Math.min(1, aspect)));
        sceneWidget.useOrtho(false);
        sceneWidget.setCenter(Vec3.atCenterOf(controller.getPos()).toVector3f());
        sceneWidget.setZoom(distance);
        // Match SceneWidget's elevation limit to keep its look and up vectors independent.
        float elevation = Mth.clamp(front.getStepY() * 90.0f, -89.9f, 89.9f);
        float azimuth = (float) Math.toDegrees(Math.atan2(front.getStepZ(), front.getStepX()));
        sceneWidget.setCameraYawAndPitch(elevation, azimuth);
    }

    public static void clearSharedPreviewState() {
        CACHE.clear();
        LEVEL = null;
        indexLevel = null;
        LAST_OFFSET_INDEX = 0;
    }

    public int layerCount() {
        return (int) previewHeight().dimensions().height();
    }

    private String layerLabel() {
        if (previewControls == null || !previewControls.fullscreen()) return layer >= 0 ? "L:" + layer : "ALL";
        return layer < 0 ? Component.translatable("gui.gtlcore.preview.all_layers").getString() :
                (layer + 1) + "/" + layerCount();
    }

    private void updateLayer(ClickData cd) {
        if (cd.isShiftClick || previewControls != null && previewControls.fullscreen()) changeLayer(-1);
        else stepLayer(1);
    }

    public void stepLayer(int direction) {
        changeLayer(Math.floorMod(layer + 1 + direction, layerCount() + 1) - 1);
    }

    private void changeLayer(int next) {
        if (next == layer || patterns.length == 0) return;
        var pattern = activePattern;
        isolatedMaterial = null;
        layer = next;
        if (pattern.controllerBase.isFormed() != (layer == -1)) onFormedSwitch(layer == -1);
        setupScene(pattern, true);
    }

    private void setupScene(MBPattern pattern) {
        setupScene(pattern, false);
    }

    private void setupScene(MBPattern pattern, boolean preserveView) {
        boolean keepCamera = preserveView && previewControls != null && previewControls.fullscreen();
        var previousCenter = keepCamera ? sceneWidget.getCenter() : null;
        float previousZoom = sceneWidget.getZoom();
        // Custom module sets, like filtered materials, must never populate the complete scene cache.
        boolean partial = !selectedModules.isEmpty() && !allModulesSelected();
        PreviewScenes.configure(sceneWidget, controllerDefinition, index, layer, !selectedModules.isEmpty(), partial || isolatedMaterial != null);
        int bottom = pattern.bounds.bottom();
        var stream = pattern.blockMap.keySet().stream().filter(pos -> layer == -1 || layer + bottom == pos.getY());
        // A formed machine may normally hide the internal blocks the player wants to inspect.
        if (isolatedMaterial == null && pattern.controllerBase.isFormed()) {
            LongSet modelDisabled = pattern.controllerBase.getMultiblockState().getMatchContext().getOrDefault(
                    "renderMask",
                    LongSets.EMPTY_SET);
            if (!modelDisabled.isEmpty()) {
                stream = stream.filter(pos -> !modelDisabled.contains(pos.asLong()));
            }
        }
        if (isolatedMaterial != null) stream = stream.filter(pos -> isolatedMaterial.equals(patternMaterial(pos)));
        sceneWidget.setRenderedCore(stream.toList(), null);
        if (selectedMaterialPos != null && !sceneWidget.getCore().contains(selectedMaterialPos)) {
            selectedMaterialPos = null;
            clearCandidates();
            previewControls.selectPatternMaterial(null);
        }
        updateHighlights();
        replaceablePositionsDirty = true;
        if (previewControls != null) previewControls.sceneChanged(!preserveView, isolatedMaterial != null);
        if (keepCamera) {
            sceneWidget.setCenter(previousCenter);
            sceneWidget.setZoom(previousZoom);
        }
    }

    private static void ensureLevel() {
        if (LEVEL == null) {
            if (Minecraft.getInstance().level == null) {
                GTCEu.LOGGER.error("Try to init pattern previews before level load");
                throw new IllegalStateException();
            }
            LEVEL = new TrackedDummyWorld();
        }
    }

    public static PatternPreviewWidget getPatternWidget(MultiblockMachineDefinition controllerDefinition) {
        return new PatternPreviewWidget(controllerDefinition);
    }

    public static PatternPreviewWidget forJei(MultiblockMachineDefinition definition) {
        return new PatternPreviewWidget(definition, PreviewSettings.enabled());
    }

    /**
     * JEI indexes only page zero. Read the host's pick-block stacks in a scratch world without
     * forming controllers, building module scenes or attaching widgets. The real preview gathers
     * its own materials again after formation, including explicit replacements for transfers.
     */
    public List<List<ItemStack>> indexMaterials() {
        var cached = CACHE.get(controllerDefinition);
        if (cached != null) return cached.length == 0 ? List.of() : cached[0].parts;
        var pages = indexPages();
        var result = indexFirstController(pages);
        if (result != null) return result;
        // An unusual first page without a controller may still have a valid later page.
        if (pages.size() == 1 && pages.get(0) != null) {
            result = indexFirstController(controllerDefinition.getMatchingShapes());
        }
        return result == null ? List.of() : result;
    }

    private List<MultiblockShapeInfo> indexPages() {
        if (!C2Pack.ENABLED || controllerDefinition.getClass() != MultiblockMachineDefinition.class) {
            return controllerDefinition.getMatchingShapes();
        }
        if (PreviewSettings.enabled()) {
            var cached = PreviewShapeCache.get(controllerDefinition);
            if (cached != null) return cached;
        }
        var supplied = controllerDefinition.getShapes().get();
        if (!supplied.isEmpty()) return supplied;

        // GT enumerates repetition counts in ascending order. JEI needs only the first
        // page. Do not cache a partial list where the interactive preview expects all pages.
        var pattern = controllerDefinition.getPatternFactory().get();
        int[] counts = new int[pattern.aisleRepetitions.length];
        for (int i = 0; i < counts.length; i++) {
            int[] range = pattern.aisleRepetitions[i];
            if (range[0] > range[1]) return List.of();
            counts[i] = range[0];
        }
        return List.of(new MultiblockShapeInfo(pattern.getPreview(counts)));
    }

    private List<List<ItemStack>> indexFirstController(List<MultiblockShapeInfo> pages) {
        for (var shape : pages) {
            if (shape == null) continue;
            if (indexLevel == null) indexLevel = new TrackedDummyWorld();
            try {
                // This page is consumed once. Build the complete pick-block world in
                // the same XYZ order without copying the page into sparse arrays first.
                boolean controller = false;
                var blocks = shape.getBlocks();
                for (int x = 0; x < blocks.length; x++) {
                    for (int y = 0; y < blocks[x].length; y++) {
                        var row = blocks[x][y];
                        for (int z = 0; z < row.length; z++) {
                            var info = row[z];
                            if (info == null || info.getBlockState().isAir()) continue;
                            var state = info.getBlockState();
                            if (state.getBlock() instanceof IMachineBlock machine && machine.getDefinition() == controllerDefinition)
                                controller = true;
                            indexLevel.addBlock(new BlockPos(x, y + 50, z), reusableBlockInfo(state));
                        }
                    }
                }
                if (controller) return sortedParts(gatherBlockDrops(indexLevel, indexLevel.renderedBlocks, null));
            } finally {
                indexLevel.clear();
                plainBlocks.clear();
            }
        }
        return null;
    }

    public void setPage(int index, ClickData x) {
        if (x != null) {
            if (x.isShiftClick) index = 0;
            else if (x.isCtrlClick) index = patterns.length - 1;
        }
        if (index >= patterns.length || index < 0) return;
        if (layer >= 0) onFormedSwitch(true);
        clearCandidates();
        if (this.index != index) {
            materialReplacements.clear();
            includeHost = true;
            selectedModules.clear();
        }
        selectedMaterialPos = null;
        if (previewControls != null) previewControls.selectPatternMaterial(null);
        this.index = index;
        this.layer = -1;
        isolatedMaterial = null;
        highlightedMaterial = null;
        activePattern = selectedModules.isEmpty() ? patterns[index] : composeSelection(patterns[index]);
        setupScene(activePattern);

        refreshMaterialSlots();
    }

    private void refreshMaterialSlots() {
        refreshScrollableWidget();
        slotWidgets.clear();
        var materials = patternIngredients().stream()
                .map(options -> options.stream().map(stack -> ((AEItemKey) stack.what()).toStack(Math.toIntExact(stack.amount()))).toList())
                .toList();
        var itemHandler = new CycleItemStackHandler(materials);
        for (int i = 0; i < materials.size(); i++) {
            final var itemStack = materials.get(i).get(0);
            final var widget = new SlotWidget(itemHandler, i, 4 + i * 18, 0, false, false)
                    .setBackgroundTexture(ColorPattern.T_GRAY.rectTexture())
                    .setIngredientIO(IngredientIO.INPUT)
                    .setOnAddedTooltips((w, tips) -> tips.add(Component.translatable("gtceu.machine.quantum_chest.items_stored")
                            .withStyle(ChatFormatting.DARK_AQUA)
                            .append(Component.literal(String.valueOf(itemStack.getCount())))));
            slotWidgets.add(widget);
            scrollableWidgetGroup.addWidget(widget);
        }
        if (previewControls != null) previewControls.layout();
    }

    private void refreshScrollableWidget() {
        if (scrollableWidgetGroup != null) removeWidget(scrollableWidgetGroup);
        var result = new DraggableScrollableWidgetGroup(3, 132, 154, 22)
                .setXScrollBarHeight(4)
                .setXBarStyle(GuiTextures.SLIDER_BACKGROUND, GuiTextures.BUTTON)
                .setScrollable(true)
                .setDraggable(true);
        result.setScrollWheelDirection(DraggableScrollableWidgetGroup.ScrollWheelDirection.HORIZONTAL);
        result.setScrollYOffset(0);
        scrollableWidgetGroup = result;
        addWidget(scrollableWidgetGroup);
    }

    private String moduleLabel() {
        if (previewControls != null && previewControls.fullscreen()) {
            return "M:" + selectedModules.cardinality() + "/" + moduleCount();
        }
        return selectedModules.isEmpty() ? "M:OFF" : "M:ON";
    }

    private void toggleModules() {
        if (previewControls != null && previewControls.fullscreen()) previewControls.toggleModules();
        else selectAllModules();
    }

    public int previewPage() {
        return index;
    }

    public boolean allModulesSelected() {
        return includeHost && selectedModules.cardinality() == moduleCount();
    }

    public int moduleCount() {
        return activePattern == null ? 0 : activePattern.modules.size();
    }

    public boolean hostIncluded() {
        return includeHost;
    }

    public boolean moduleSelected(int slot) {
        return selectedModules.get(slot);
    }

    public MultiblockMachineDefinition moduleDefinition(int slot) {
        return activePattern.modules.get(slot).definition;
    }

    public BlockPos moduleOffset(int slot) {
        return activePattern.modules.get(slot).controller.self().getPos().subtract(patterns[index].controllerBase.self().getPos());
    }

    public void selectAllModules() {
        boolean all = allModulesSelected();
        includeHost = true;
        selectedModules.set(0, moduleCount(), !all);
        setPage(index, null);
    }

    public void toggleHost(boolean solo) {
        if (solo) selectedModules.clear();
        includeHost = selectedModules.isEmpty() || !includeHost;
        setPage(index, null);
    }

    public void toggleModule(int slot, boolean solo) {
        if (solo) {
            selectedModules.clear();
            selectedModules.set(slot);
            includeHost = false;
        } else {
            selectedModules.flip(slot);
            if (selectedModules.isEmpty()) includeHost = true;
        }
        setPage(index, null);
    }

    public List<GenericStack> patternOutputs() {
        return MultiblockPatternEncoding.outputs(controllerDefinition, includeHost, selectedModules);
    }

    private MBPattern composeSelection(MBPattern host) {
        Map<BlockPos, BlockInfo> blocks = new Object2ObjectOpenHashMap<>();
        Map<BlockPos, TraceabilityPredicate> predicates = new Object2ObjectOpenHashMap<>();
        if (includeHost) {
            blocks.putAll(host.blockMap);
            host.predicateMap.forEach((pos, predicate) -> {
                if (host.blockMap.containsKey(pos)) predicates.put(pos, predicate);
            });
        }
        // Count a shared connector once, with the host taking precedence when included.
        for (int slot = selectedModules.nextSetBit(0); slot >= 0; slot = selectedModules.nextSetBit(slot + 1)) {
            var module = host.modules.get(slot);
            module.blocks.forEach(blocks::putIfAbsent);
            module.predicates.forEach((pos, predicate) -> {
                if (module.blocks.containsKey(pos)) predicates.putIfAbsent(pos, predicate);
            });
        }
        var controller = includeHost ? host.controllerBase : host.modules.get(selectedModules.nextSetBit(0)).controller;
        return new MBPattern(blocks, predicates, controller, host.modules);
    }

    private void onFormedSwitch(boolean isFormed) {
        var pattern = activePattern;
        var controllerBase = pattern.controllerBase;
        if (isFormed) {
            this.layer = -1;
            if (controllerBase == patterns[index].controllerBase) loadControllerFormed(pattern.blockMap.keySet(), controllerBase);
            else loadModuleFormed(controllerBase);
        } else {
            sceneWidget.setRenderedCore(pattern.blockMap.keySet(), null);
            controllerBase.onStructureInvalid();
        }
    }

    private void onPosSelected(BlockPos pos, Direction facing) {
        if (index >= patterns.length || index < 0) return;

        clearCandidates();
        var pattern = activePattern;
        selectedMaterialPos = pos.immutable();
        if (highlightedMaterial != null && !highlightedMaterial.equals(patternMaterial(pos))) {
            highlightedMaterial = null;
            highlightedPositions = List.of();
        }
        if (previewControls != null) {
            previewControls.selectPatternMaterial(patternMaterial(pos));
        }
        var predicate = pattern.predicateMap.get(pos);

        if (predicate != null) {
            var predicates = new LinkedHashSet<SimplePredicate>();
            predicates.addAll(predicate.common);
            predicates.addAll(predicate.limited);
            predicates.remove(null);
            predicates.removeIf(p -> p.candidates == null);

            List<List<ItemStack>> candidateStacks = new ObjectArrayList<>();
            List<List<Component>> predicateTips = new ObjectArrayList<>();
            List<PreviewCandidatePanel.Group> groups = new ObjectArrayList<>();
            for (var simplePredicate : predicates) {
                var group = PreviewCandidatePanel.Group.of(simplePredicate, predicate);
                if (!group.stacks().isEmpty()) {
                    groups.add(group);
                    candidateStacks.add(group.stacks());
                    predicateTips.add(group.tooltips());
                }
            }
            if (previewControls != null) previewControls.setCandidates(groups);

            CycleItemStackHandler itemHandler = new CycleItemStackHandler(candidateStacks);
            int maxCol = (160 - (((slotWidgets.size() - 1) / 9 + 1) * 18) - 35) % 18;
            for (int i = 0; i < candidateStacks.size(); i++) {
                int finalI = i;
                final var widget = new SlotWidget(itemHandler, i, 3 + (i / maxCol) * 18, 3 + (i % maxCol) * 18, false,
                        false)
                        .setIngredientIO(IngredientIO.INPUT)
                        .setBackgroundTexture(new ColorRectTexture(0x4fffffff))
                        .setOnAddedTooltips((slot, list) -> list.addAll(predicateTips.get(finalI)));
                candidates.add(widget);
                addWidget(widget);
            }
        }
        if (previewControls != null) previewControls.layout();
    }

    private void clearCandidates() {
        for (var candidate : candidates) removeWidget(candidate);
        candidates.clear();
        if (previewControls != null) previewControls.setCandidates(List.of());
    }

    public static BlockPos locateNextRegion() {
        int currentIndex = LAST_OFFSET_INDEX++;

        // Origin coordinates scaled back to the offset value, from global
        int x = 0, z = 0;
        if (currentIndex > 0) {
            int v = (int) (Mth.sqrt(currentIndex + 0.25f) - 0.5f);
            int nextV = v + 1;
            int spiralBaseIndex = v * nextV;
            // this is 1 or -1 depending on if v is odd or even
            int flipFlop = (v & 1) * 2 - 1;

            int offset = flipFlop * nextV / 2;
            x += offset;
            z += offset;

            int cornerIndex = spiralBaseIndex + nextV;
            if (currentIndex < cornerIndex) {
                x -= flipFlop * (currentIndex - spiralBaseIndex + 1);
            } else {
                x -= flipFlop * nextV;
                z -= flipFlop * (currentIndex - cornerIndex + 1);
            }
        }
        return new BlockPos(x * REGION_SIZE, 50, z * REGION_SIZE);
    }

    @Override
    public void drawInBackground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        RenderSystem.enableBlend();
        super.drawInBackground(graphics, mouseX, mouseY, partialTicks);
        if (previewControls != null) previewControls.drawInfo(graphics);
    }

    private BlockInfo reusableBlockInfo(BlockState state) {
        if (!PreviewSettings.enabled() || state.getBlock() instanceof EntityBlock) {
            return BlockInfo.fromBlockState(state);
        }
        return plainBlocks.computeIfAbsent(state, BlockInfo::fromBlockState);
    }

    private static BlockEntity previewController(BlockInfo info, BlockPos pos) {
        if (!PreviewSettings.enabled()) return info.getBlockEntity(pos);
        // Discovery retains controllers only; the dummy world creates parts when needed.
        if (info.getBlockState().getBlock() instanceof IMachineBlock machine &&
                !(machine.getDefinition() instanceof MultiblockMachineDefinition))
            return null;
        return info.hasBlockEntity() ? SparsePreviewShape.copy(info).getBlockEntity(pos) : info.getBlockEntity(pos);
    }

    private MBPattern initializePattern(MultiblockShapeInfo shapeInfo) {
        if (shapeInfo == null) return null;

        Map<BlockPos, BlockInfo> blockMap = new Object2ObjectOpenHashMap<>();
        List<Module> modules = List.of();
        IMultiController controllerBase = null;
        BlockPos controllerPosInShape = null;
        var multiPos = locateNextRegion();

        var blocks = shapeInfo.getBlocks();
        for (int x = 0; x < blocks.length; x++) {
            var aisle = blocks[x];
            for (int y = 0; y < aisle.length; y++) {
                var column = aisle[y];
                for (int z = 0; z < column.length; z++) {
                    var block = column[z];
                    if (block == null) continue;

                    var blockState = block.getBlockState();
                    var pos = multiPos.offset(x, y, z);
                    if (previewController(block, pos) instanceof IMachineBlockEntity holder &&
                            holder.getMetaMachine() instanceof IMultiController controller &&
                            this.controllerDefinition == controller.self().getDefinition()) {
                        holder.getSelf().setLevel(LEVEL);
                        controllerBase = controller;
                        controllerPosInShape = new BlockPos(x, y, z);
                    }
                    blockMap.put(pos, reusableBlockInfo(blockState));
                }
            }
        }

        LEVEL.addBlocks(blockMap);

        BlockPos controllerWorldPos = multiPos;
        Map<BlockPos, TraceabilityPredicate> predicateMap = new Object2ObjectOpenHashMap<>();

        if (controllerBase != null) {
            LEVEL.setInnerBlockEntity(controllerBase.self().holder.getSelf());
            if (controllerPosInShape != null) {
                controllerWorldPos = multiPos.offset(controllerPosInShape);
            }

            // Form the host pattern FIRST
            loadControllerFormed(blockMap.keySet(), controllerBase);
            Map<BlockPos, TraceabilityPredicate> hostPredicates = controllerBase
                    .getMultiblockState()
                    .getMatchContext()
                    .get("predicates");
            if (hostPredicates != null) {
                predicateMap = new Object2ObjectOpenHashMap<>(hostPredicates);
            }

            if (controllerBase instanceof IModularMachineHost<?> host) {
                blockMap.values().removeIf(info -> info.getBlockState().isAir());
                modules = initializeModules(host, controllerWorldPos);
                var controllers = new HashSet<BlockPos>();
                for (var module : modules) controllers.add(module.controller.self().getPos());
                blockMap.forEach((pos, block) -> {
                    if (!controllers.contains(pos) && LEVEL.renderedBlocks.get(pos) != block) LEVEL.addBlock(pos, block);
                });
            }
        }

        return controllerBase == null ? null : new MBPattern(blockMap, predicateMap, controllerBase, modules);
    }

    private static List<List<ItemStack>> sortedParts(Map<ItemStackKey, PartInfo> partsMap) {
        return partsMap.values().stream()
                .sorted((one, two) -> {
                    if (one.isController != two.isController) return one.isController ? -1 : 1;
                    if (one.isTile && !two.isTile) return -1;
                    if (two.isTile && !one.isTile) return +1;
                    if (one.blockId != two.blockId) return two.blockId - one.blockId;
                    return two.amount - one.amount;
                })
                .map(PartInfo::getItemStack)
                .filter(list -> !list.isEmpty())
                .collect(Collectors.toList());
    }

    private void loadControllerFormed(Collection<BlockPos> positions, IMultiController controllerBase) {
        try (var operation = PreviewBuildTiming.begin(false)) {
            BlockPattern pattern = controllerBase.getPattern();
            if (pattern != null) {
                boolean matched;
                var state = controllerBase.getMultiblockState();
                var timing = PreviewMatcherTiming.begin(PreviewBuildTiming.identity(controllerBase, false), state);
                try (timing) {
                    matched = pattern.checkPatternAt(state, true);
                    timing.result(matched);
                } finally {
                    PreviewBuildTiming.recordMatcher(timing.elapsedNanos());
                }
                if (matched) PreviewBuildTiming.formController(controllerBase);
            }

            if (controllerBase.isFormed()) {
                LongSet modelDisabled = controllerBase.getMultiblockState().getMatchContext().getOrDefault("renderMask",
                        LongSets.EMPTY_SET);
                if (!modelDisabled.isEmpty()) {
                    positions = new HashSet<>(positions);
                    positions.removeIf(pos -> modelDisabled.contains(pos.asLong()));
                }
                sceneWidget.setRenderedCore(positions, null);
            }
        }
    }

    private static void loadModuleFormed(IMultiController moduleController) {
        try (var operation = PreviewBuildTiming.begin(true)) {
            BlockPattern modulePattern = moduleController.getPattern();
            BlockState controllerState = LEVEL.getBlockState(moduleController.self().getPos());
            Direction controllerFacing = Direction.NORTH;
            Direction controllerUp = Direction.UP;
            if (controllerState.getBlock() instanceof MetaMachineBlock machineBlock) {
                controllerFacing = machineBlock.getFrontFacing(controllerState);
                if (controllerState.hasProperty(IMachineBlock.UPWARDS_FACING_PROPERTY)) {
                    controllerUp = controllerState.getValue(IMachineBlock.UPWARDS_FACING_PROPERTY);
                }
            }

            if (modulePattern != null) {
                boolean matched;
                var state = moduleController.getMultiblockState();
                var timing = PreviewMatcherTiming.begin(PreviewBuildTiming.identity(moduleController, true), state);
                try (timing) {
                    matched = modulePattern.checkPatternAt(state,
                            moduleController.self().getPos(), controllerFacing, controllerUp, false, true);
                    timing.result(matched);
                } finally {
                    PreviewBuildTiming.recordMatcher(timing.elapsedNanos());
                }
                if (matched) PreviewBuildTiming.formController(moduleController);
            }
        }
    }

    private record Module(MultiblockMachineDefinition definition, IMultiController controller, Map<BlockPos, BlockInfo> blocks,
                          Map<BlockPos, TraceabilityPredicate> predicates) {}

    private static List<Module> initializeModules(IModularMachineHost<?> host, BlockPos hostControllerPos) {
        List<ModuleRenderInfo> modules = host.getModulesForRendering();
        if (modules.isEmpty()) return List.of();

        List<Module> moduleControllers = new ObjectArrayList<>();

        // Get host's current facing from world
        Direction hostFront = Direction.NORTH;
        Direction hostUp = Direction.UP;

        if (LEVEL.getBlockEntity(hostControllerPos) instanceof IMachineBlockEntity IMBE && IMBE.getMetaMachine() instanceof MultiblockControllerMachine controllerMachine) {
            hostFront = controllerMachine.getFrontFacing();
            hostUp = controllerMachine.getUpwardsFacing();
        }

        for (ModuleRenderInfo moduleInfo : modules) {
            try {
                MultiblockMachineDefinition moduleDef = moduleInfo.moduleDefinition();
                List<MultiblockShapeInfo> moduleShapes = moduleDef.getMatchingShapes();
                if (moduleShapes.isEmpty()) continue;

                MultiblockShapeInfo moduleShapeInfo = moduleShapes.get(0);

                BlockPos moduleOffset = moduleInfo.calculateModuleOffset(hostFront, hostUp);
                BlockPos moduleWorldPos = hostControllerPos.offset(moduleOffset);

                Direction moduleFront = moduleInfo.calculateModuleFront(hostFront, hostUp);
                Direction moduleUp = moduleInfo.calculateModuleUp(hostFront, hostUp);

                var result = initializeModule(moduleDef, moduleShapeInfo, moduleWorldPos,
                        moduleFront, moduleUp, moduleInfo.flipped());

                if (result != null) {
                    moduleControllers.add(result);
                }

            } catch (Exception e) {
                GTCEu.LOGGER.warn("Failed to render module in pattern preview", e);
            }
        }

        return moduleControllers;
    }

    private static @Nullable Module initializeModule(MultiblockMachineDefinition moduleDefinition,
                                                     MultiblockShapeInfo moduleShapeInfo,
                                                     BlockPos moduleControllerWorldPos,
                                                     Direction moduleFront,
                                                     Direction moduleUp,
                                                     boolean flipped) {
        var blocks = moduleShapeInfo.getBlocks();
        BlockPos moduleControllerPosInShape = null;
        List<Pair<BlockPos, BlockInfo>> pairs = new ObjectArrayList<>();

        for (int x = 0; x < blocks.length; x++) {
            BlockInfo[][] aisle = blocks[x];
            for (int y = 0; y < aisle.length; y++) {
                BlockInfo[] column = aisle[y];
                for (int z = 0; z < column.length; z++) {
                    var info = column[z];
                    if (info == null || info.getBlockState().isAir()) continue;

                    BlockPos localPos = new BlockPos(x, y, z);
                    pairs.add(Pair.of(localPos, info));

                    if (info.getBlockState().getBlock() instanceof MetaMachineBlock machineBlock &&
                            machineBlock.definition == moduleDefinition) {
                        moduleControllerPosInShape = new BlockPos(x, y, z);
                    }
                }
            }
        }

        if (moduleControllerPosInShape == null) return null;

        IMultiController moduleController = null;
        Map<BlockPos, BlockInfo> moduleBlockMap = new Object2ObjectOpenHashMap<>();

        for (Pair<BlockPos, BlockInfo> pair : pairs) {
            BlockPos localPos = pair.left();
            BlockInfo info = pair.right();
            BlockState blockState = info.getBlockState();

            BlockPos offsetLocal = localPos.subtract(moduleControllerPosInShape);
            BlockPos offsetRotated = ModuleRenderInfo.applyGTTransform(offsetLocal, moduleFront, moduleUp, flipped);
            BlockPos worldPos = moduleControllerWorldPos.offset(offsetRotated);

            if (blockState.getBlock() instanceof MetaMachineBlock machineBlock) {
                var rotationState = machineBlock.getRotationState();
                if (rotationState != RotationState.NONE) {
                    var originalFace = blockState.getValue(rotationState.property);
                    Direction newFace;

                    if (localPos.equals(moduleControllerPosInShape)) {
                        newFace = moduleFront;
                    } else {
                        newFace = ModuleRenderInfo.calculateBlockFacing(originalFace, moduleFront, moduleUp, flipped);
                    }

                    if (rotationState.test(newFace)) {
                        blockState = blockState.setValue(rotationState.property, newFace);
                    }
                }
            }

            // 翻转的模块在实机上是"扳手点正面两下"，也就是 upwardsFacing 取反；
            // 预览的 checkPatternAt 直接读方块状态的这个属性，所以这里必须跟着改，否则模块不会成型。
            // 正面朝上/朝下的模块，该属性存的是模块局部 +Y 指向的水平方向（moduleUp），
            // 不写它时模块 pattern 会按默认 NORTH 做滚转，朝下的模块不会成型。
            if (moduleFront.getAxis() == Direction.Axis.Y && moduleUp.getAxis() != Direction.Axis.Y &&
                    blockState.hasProperty(IMachineBlock.UPWARDS_FACING_PROPERTY)) {
                blockState = blockState.setValue(IMachineBlock.UPWARDS_FACING_PROPERTY, moduleUp);
            } else if (flipped && blockState.hasProperty(IMachineBlock.UPWARDS_FACING_PROPERTY)) {
                blockState = blockState.setValue(IMachineBlock.UPWARDS_FACING_PROPERTY,
                        blockState.getValue(IMachineBlock.UPWARDS_FACING_PROPERTY).getOpposite());
            }

            if (previewController(info, worldPos) instanceof IMachineBlockEntity holder) {
                holder.getSelf().setLevel(LEVEL);
                if (localPos.equals(moduleControllerPosInShape) &&
                        holder.getMetaMachine() instanceof IMultiController controller)
                    moduleController = controller;
            }

            moduleBlockMap.put(worldPos, BlockInfo.fromBlockState(blockState));
        }

        if (moduleController == null) return null;
        LEVEL.addBlocks(moduleBlockMap);
        LEVEL.setInnerBlockEntity(moduleController.self().holder.getSelf());
        loadModuleFormed(moduleController);
        Map<BlockPos, TraceabilityPredicate> predicates = moduleController.getMultiblockState().getMatchContext().get("predicates");
        return new Module(moduleDefinition, moduleController, moduleBlockMap,
                predicates == null ? Map.of() : new Object2ObjectOpenHashMap<>(predicates));
    }

    private static Map<ItemStackKey, PartInfo> gatherBlockDrops(TrackedDummyWorld world,
                                                                Map<BlockPos, BlockInfo> blocks,
                                                                @Nullable Map<BlockPos, AEItemKey> materials) {
        Map<ItemStackKey, PartInfo> partsMap = new Object2ObjectOpenHashMap<>();
        // Most positions in a large shape repeat the same casings. LDLib copies the
        // stack and builds two streams per key. Reuse a match within this page only.
        var lastPart = new IdentityHashMap<Item, PartInfo>();
        // LDLib uses a fastutil map. Consume its reusable entry before advancing.
        Iterator<? extends Map.Entry<BlockPos, BlockInfo>> entries = blocks instanceof Object2ObjectMap<BlockPos, BlockInfo> fast ?
                Object2ObjectMaps.fastIterator(fast) : blocks.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            BlockPos pos = entry.getKey();
            BlockState blockState = materials == null ? world.getBlockState(pos) : entry.getValue().getBlockState();
            ItemStack itemStack = PreviewMachineIndex.pick(world, pos, blockState);

            if (itemStack.isEmpty() && !blockState.getFluidState().isEmpty()) {
                Fluid fluid = blockState.getFluidState().getType();
                itemStack = fluid.getBucket().getDefaultInstance();
            }

            if (materials != null && !itemStack.isEmpty()) materials.put(pos, AEItemKey.of(itemStack));
            var part = lastPart.get(itemStack.getItem());
            if (part == null || !ItemStack.matches(part.itemStackKey.getItemStack()[0], itemStack)) {
                var key = new ItemStackKey(itemStack);
                part = partsMap.get(key);
                if (part == null) {
                    part = new PartInfo(key, entry.getValue());
                    partsMap.put(key, part);
                }
                lastPart.put(itemStack.getItem(), part);
            }
            part.amount++;
        }
        return partsMap;
    }

    private static class PartInfo {

        final ItemStackKey itemStackKey;
        boolean isController = false;
        boolean isTile;
        final int blockId;
        int amount = 0;

        PartInfo(final ItemStackKey itemStackKey, final BlockInfo blockInfo) {
            this.itemStackKey = itemStackKey;
            this.blockId = Block.getId(blockInfo.getBlockState());
            this.isTile = blockInfo.hasBlockEntity();

            if (blockInfo.getBlockState().getBlock() instanceof MetaMachineBlock block) {
                if (block.definition instanceof MultiblockMachineDefinition)
                    this.isController = true;
            }
        }

        public List<ItemStack> getItemStack() {
            return Arrays.stream(itemStackKey.getItemStack())
                    .map(itemStack -> {
                        var item = itemStack.copy();
                        item.setCount(amount);
                        return item;
                    }).filter(item -> !item.isEmpty()).toList();
        }
    }

    private static final class MBPattern {

        final List<List<ItemStack>> parts;
        final Map<BlockPos, AEItemKey> materials = new Object2ObjectOpenHashMap<>();
        final Map<BlockPos, TraceabilityPredicate> predicateMap;
        final Map<BlockPos, BlockInfo> blockMap;
        final IMultiController controllerBase;
        final List<Module> modules;
        final PreviewHeight bounds = new PreviewHeight();

        MBPattern(Map<BlockPos, BlockInfo> blockMap, Map<BlockPos, TraceabilityPredicate> predicateMap,
                  IMultiController controllerBase, List<Module> modules) {
            this.blockMap = blockMap;
            this.predicateMap = predicateMap;
            this.controllerBase = controllerBase;
            this.modules = modules;
            parts = sortedParts(gatherBlockDrops(LEVEL, blockMap, materials));
            blockMap.forEach((pos, info) -> {
                if (!info.getBlockState().isAir()) bounds.include(pos.getX(), pos.getY(), pos.getZ());
            });
        }
    }
}
