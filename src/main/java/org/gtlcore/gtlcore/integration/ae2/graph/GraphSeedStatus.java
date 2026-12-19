package org.gtlcore.gtlcore.integration.ae2.graph;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import org.cgse.core.GraphPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Display proof scope without presenting an incumbent as a certified optimum. */
public final class GraphSeedStatus {

    private GraphSeedStatus() {}

    public static void write(FriendlyByteBuf buffer, GraphPlan.SeedOptimality proof) {
        buffer.writeBoolean(proof != null);
        if (proof == null) return;
        buffer.writeVarInt(proof.lowerTypeBound());
        buffer.writeVarInt(proof.types());
        buffer.writeBoolean(proof.cardinalityProven());
        buffer.writeBoolean(proof.quantitiesParetoProven());
        buffer.writeByte((proof.fundedPreview() ? 1 : 0) | (proof.baseMaterialTradeoff() ? 2 : 0));
    }

    public static GraphPlan.SeedOptimality read(FriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        int lower = buffer.readVarInt(), types = buffer.readVarInt();
        if (types < 0 || types > 100_000) throw new IllegalArgumentException("Invalid seed type count");
        boolean cardinality = buffer.readBoolean(), quantities = buffer.readBoolean();
        int scope = buffer.readUnsignedByte();
        if (scope > 3) throw new IllegalArgumentException("Invalid seed proof scope");
        return new GraphPlan.SeedOptimality(lower, types, cardinality, quantities, (scope & 1) != 0, (scope & 2) != 0);
    }

    /** Final inventory and the total refill bill cannot establish a startup deficit. */
    public static List<Component> retentionTooltip(long retained, boolean fluid, boolean needsRefill) {
        if (retained <= 0) return List.of();
        String amount = String.format(Locale.ROOT, "%,d", retained);
        Component reserve = Component.translatable(fluid ? "gtlcore.ae.graph.preserved_fluid" : "gtlcore.ae.graph.preserved_seed",
                amount).withStyle(ChatFormatting.AQUA);
        return needsRefill ? List.of(reserve, Component.translatable("gtlcore.ae.graph.refill_includes_reserve").withStyle(ChatFormatting.GRAY)) :
                List.of(reserve);
    }

    public static List<Component> tooltip(GraphPlan.SeedOptimality proof) {
        if (proof == null) return List.of();
        List<Component> lines = new ArrayList<>();
        lines.add(proof.cardinalityProven() ? Component.translatable("gtlcore.ae.graph.seed_types_proven", proof.types()) :
                proof.lowerTypeBound() > 0 ? Component.translatable("gtlcore.ae.graph.seed_types_bound", proof.types(), proof.lowerTypeBound()) :
                        Component.translatable("gtlcore.ae.graph.seed_types_unproven", proof.types()));
        if (proof.quantitiesParetoProven()) lines.add(Component.translatable("gtlcore.ae.graph.seed_quantities_proven"));
        if (proof.baseMaterialTradeoff()) {
            lines.add(Component.translatable("gtlcore.ae.graph.seed_scope_material_tradeoff"));
        } else if (proof.lowerTypeBound() > 0 || proof.cardinalityProven() || proof.quantitiesParetoProven()) {
            lines.add(Component.translatable(proof.fundedPreview() ? "gtlcore.ae.graph.seed_scope_refill" : "gtlcore.ae.graph.seed_scope_stock"));
        }
        return lines;
    }
}
