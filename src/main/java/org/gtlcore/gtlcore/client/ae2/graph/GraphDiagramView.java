package org.gtlcore.gtlcore.client.ae2.graph;

import appeng.api.stacks.AEKey;
import org.cgse.core.PlanGraphLayout;
import org.cgse.core.PlanTopology;

import java.util.*;

/** Display geometry and indices. All selection and filtering still use the original plan. */
final class GraphDiagramView {

    final PlanTopology<AEKey> topology;
    final PlanGraphLayout<AEKey> layout;
    final int[][] incident;
    final int[] incoming;
    final int[] original;
    final List<PlanTopology.Node<AEKey>> searchKeys;

    GraphDiagramView(PlanTopology<AEKey> source, boolean folded) {
        topology = folded ? source.recipesOnly() : source;
        layout = new PlanGraphLayout<>(topology);
        incoming = new int[topology.nodes().size()];
        incident = incident(topology, incoming);
        if (!folded) {
            original = null;
            searchKeys = source.nodes();
            return;
        }
        // Never identify a recipe by its icon: different producers can have
        // the same primary output, and a single recipe can have coproducts.
        original = new int[topology.nodes().size()];
        Map<String, Integer> recipes = new HashMap<>();
        Map<AEKey, Integer> materials = new HashMap<>();
        for (var node : source.nodes()) {
            if (node.recipe() != null) recipes.put(node.recipe(), node.id());
            else materials.put(node.resource(), node.id());
        }
        int[] display = new int[source.nodes().size()];
        for (var node : topology.nodes()) {
            int id = node.recipe() != null ? recipes.get(node.recipe()) : materials.get(node.resource());
            original[node.id()] = id;
            display[id] = node.id();
        }
        // Search products first and expose raw ingredients through the recipes
        // using them. This index doesn't query any client names off-thread.
        var keys = new ArrayList<PlanTopology.Node<AEKey>>();
        BitSet produced = new BitSet();
        for (var edge : source.edges()) {
            var key = source.nodes().get(edge.to()).resource();
            if (key != null) {
                produced.set(edge.to());
                keys.add(new PlanTopology.Node<>(display[edge.from()], key, null));
            }
        }
        for (var edge : source.edges()) {
            var key = source.nodes().get(edge.from()).resource();
            if (key != null && !produced.get(edge.from())) keys.add(new PlanTopology.Node<>(display[edge.to()], key, null));
        }
        searchKeys = List.copyOf(keys);
    }

    int originalId(int node) {
        return original == null ? node : original[node];
    }

    private static int[][] incident(PlanTopology<AEKey> topology, int[] incoming) {
        int[] degree = new int[topology.nodes().size()];
        for (var edge : topology.edges()) {
            incoming[edge.to()]++;
            degree[edge.from()]++;
            if (edge.from() != edge.to()) degree[edge.to()]++;
        }
        int[][] incident = new int[degree.length][];
        for (int i = 0; i < degree.length; i++) incident[i] = new int[degree[i]];
        Arrays.fill(degree, 0);
        for (int i = 0; i < topology.edges().size(); i++) {
            var edge = topology.edges().get(i);
            incident[edge.from()][degree[edge.from()]++] = i;
            if (edge.from() != edge.to()) incident[edge.to()][degree[edge.to()]++] = i;
        }
        return incident;
    }
}
