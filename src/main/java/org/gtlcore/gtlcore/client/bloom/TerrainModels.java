package org.gtlcore.gtlcore.client.bloom;

import com.gregtechceu.gtceu.api.block.ActiveBlock;

import com.lowdragmc.lowdraglib.client.model.custommodel.LDLMetadataSection;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.client.model.data.ModelData;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.util.IdentityHashMap;
import java.util.Map;

/** Forge model lookups and tessellation scratch, shared by render-thread jobs only. */
final class TerrainModels {

    private static final byte[] EMPTY = new byte[0];
    private final Map<BlockState, Boolean> candidates = new IdentityHashMap<>();
    private final Map<BlockState, BlockState> alternatives = new IdentityHashMap<>();
    private final RandomSource candidateRandom = RandomSource.create(0);
    private EmissionTemplates templates;
    private BufferBuilder workBuffer;
    private PoseStack pose;
    private RandomSource random;
    private long tessellatedBlocks;

    boolean isCandidate(BlockState state) {
        if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) return false;
        if (BloomRules.fullBlock(state)) return true;
        return candidates.computeIfAbsent(state, value -> {
            var model = EmissionTemplates.localModel(Minecraft.getInstance().getBlockRenderer().getBlockModel(value));
            var fixed = EmissionTemplates.retainedModel(model);
            // Exact LDLib CTM over a simple model only selects between each base sprite
            // and its declared connection sprite. Check both without tessellating every
            // unmarked casing/glass/off variant. Unknown dynamic wrappers remain candidates.
            if (fixed.getClass() != SimpleBakedModel.class && !(fixed instanceof FrameOcclusionModels.Model)) return true;
            boolean connected = fixed != model;
            for (Direction side : Direction.values()) {
                for (var quad : fixed.getQuads(value, side, candidateRandom, ModelData.EMPTY, null))
                    if (emits(quad, connected)) return true;
            }
            for (var quad : fixed.getQuads(value, null, candidateRandom, ModelData.EMPTY, null))
                if (emits(quad, connected)) return true;
            return false;
        });
    }

    private static boolean emits(BakedQuad quad, boolean connected) {
        if (BloomMetadata.matches(quad)) return true;
        if (!connected) return false;
        var connection = LDLMetadataSection.getMetadata(quad.getSprite()).connection;
        return connection != null && BloomMetadata.matchesTexture(connection);
    }

    /**
     * Static active casings, including LDLib CTM over static models, keep both states resident.
     * Unlike a shared vertex template, these are still tessellated at their actual position,
     * including connected textures, Forge culling and AO.
     * Unknown wrappers, tint providers, block entities and offsets retain the ordinary path.
     */
    BlockState alternateState(BlockState state) {
        if (alternatives.containsKey(state)) return alternatives.get(state);
        BlockState other = null;
        if (state.getBlock() instanceof ActiveBlock && state.hasProperty(ActiveBlock.ACTIVE) &&
                !state.hasBlockEntity() && !state.hasOffsetFunction() && state.getRenderShape() == RenderShape.MODEL) {
            BlockState candidate = state.cycle(ActiveBlock.ACTIVE);
            if (!candidate.hasBlockEntity() && !candidate.hasOffsetFunction() && candidate.getRenderShape() == RenderShape.MODEL &&
                    canRetainState(state) && canRetainState(candidate)) {
                other = candidate;
                alternatives.put(other, state);
            }
        }
        alternatives.put(state, other);
        return other;
    }

    private boolean canRetainState(BlockState state) {
        var model = EmissionTemplates.retainedModel(Minecraft.getInstance().getBlockRenderer().getBlockModel(state));
        if (model.getClass() != SimpleBakedModel.class) return false;
        boolean full = BloomRules.fullBlock(state);
        // A custom tint provider can read the live state at pos instead of the state passed
        // to it. Never precompute its colour while that state is inactive in the world.
        for (var layer : model.getRenderTypes(state, candidateRandom, ModelData.EMPTY)) {
            for (int side = 0; side <= 6; side++) {
                for (var quad : model.getQuads(state, side == 6 ? null : Direction.from3DDataValue(side),
                        candidateRandom, ModelData.EMPTY, layer))
                    if (quad.isTinted() && (full || BloomMetadata.matches(quad))) return false;
            }
        }
        return true;
    }

    boolean isPotentialCandidate(BlockState state) {
        if (isCandidate(state)) return true;
        BlockState alternate = alternateState(state);
        return alternate != null && isCandidate(alternate);
    }

    byte[] vertices(ClientLevel level, LevelChunk chunk, BlockState state, BlockPos pos, int x, int y, int z) {
        if (!isCandidate(state)) return EMPTY;
        tessellatedBlocks++;
        var renderer = Minecraft.getInstance().getBlockRenderer();
        var original = EmissionTemplates.localModel(renderer.getBlockModel(state));
        if (templates == null) templates = new EmissionTemplates();
        byte[] cached = templates.vertices(state, original, level, pos, x, y, z);
        if (cached != null) return cached;
        ModelData data = level.getModelDataManager().getAt(pos);
        var blockEntity = chunk.getBlockEntity(pos);
        if (blockEntity != null) data = blockEntity.getModelData();
        data = original.getModelData(level, pos, state, data == null ? ModelData.EMPTY : data);
        var model = new EmissionModel(original, BloomRules.fullBlock(state), level, pos, state);
        if (pose == null) {
            pose = new PoseStack();
            random = RandomSource.create();
        }
        long seed = state.getSeed(pos);
        random.setSeed(seed);
        if (workBuffer == null) workBuffer = new BufferBuilder(32 * 1024);
        workBuffer.begin(VertexFormat.Mode.QUADS, EmissionFormat.BLOCK);
        pose.pushPose();
        pose.translate(x, y, z);
        try {
            for (RenderType type : original.getRenderTypes(state, random, data)) {
                random.setSeed(seed);
                renderer.getModelRenderer().tesselateBlock(level, model, state, pos, pose, workBuffer,
                        false, random, seed, OverlayTexture.NO_OVERLAY, data, type);
            }
        } finally {
            pose.popPose();
        }
        var result = workBuffer.endOrDiscardIfEmpty();
        if (result == null) return EMPTY;
        try {
            var vertices = result.vertexBuffer();
            byte[] bytes = new byte[vertices.remaining()];
            vertices.get(bytes);
            return bytes;
        } finally {
            result.release();
        }
    }

    long tessellatedBlocks() {
        return tessellatedBlocks;
    }

    void clear() {
        candidates.clear();
        alternatives.clear();
        if (templates != null) templates.clear();
        tessellatedBlocks = 0;
        discard();
    }

    void discard() {
        // A failed renderer may have left the pose stack unbalanced.
        pose = null;
        random = null;
        if (workBuffer == null) return;
        if (workBuffer.building()) {
            var discarded = workBuffer.endOrDiscardIfEmpty();
            if (discarded != null) discarded.release();
        }
        workBuffer.discard();
    }
}
