// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.*;

/** Read-only topology of selected recipes. Shared resources have one stable node. */
public final class PlanTopology<K> {

    public record Node<K>(int id, K resource, String recipe) {}

    public record Edge(int from, int to, long perRun) {}

    public record Group(int id, List<Integer> nodes, boolean cyclic) {}

    private final List<Node<K>> nodes;
    private final List<Edge> edges;
    private final List<Group> groups;
    private final int[] groupOf;
    private final boolean recipeProjection;

    public PlanTopology(List<GraphRecipe<K>> selected) {
        this(selected, List.of());
    }

    public PlanTopology(List<GraphRecipe<K>> selected, Collection<K> standalone) {
        recipeProjection = false;
        List<Node<K>> vertices = new ArrayList<>();
        List<Edge> links = new ArrayList<>();
        Map<K, Integer> resources = new LinkedHashMap<>();
        Set<String> identities = new HashSet<>();
        for (var recipe : selected) {
            if (!identities.add(recipe.id())) throw new IllegalArgumentException("Duplicate selected recipe");
            int recipeNode = vertices.size();
            vertices.add(new Node<>(recipeNode, null, recipe.id()));
            recipe.inputs().forEach((key, count) -> links.add(new Edge(resource(vertices, resources, key), recipeNode, count)));
            recipe.outputs().forEach((key, count) -> links.add(new Edge(recipeNode, resource(vertices, resources, key), count)));
        }
        for (K key : standalone) resource(vertices, resources, key);
        nodes = List.copyOf(vertices);
        edges = List.copyOf(links);
        int size = nodes.size();
        int[] degree = new int[size], reverseDegree = new int[size];
        for (var edge : edges) {
            degree[edge.from()]++;
            reverseDegree[edge.to()]++;
        }
        int[][] forward = new int[size][], reverse = new int[size][];
        for (int i = 0; i < size; i++) {
            forward[i] = new int[degree[i]];
            reverse[i] = new int[reverseDegree[i]];
        }
        Arrays.fill(degree, 0);
        Arrays.fill(reverseDegree, 0);
        for (var edge : edges) {
            forward[edge.from()][degree[edge.from()]++] = edge.to();
            reverse[edge.to()][reverseDegree[edge.to()]++] = edge.from();
        }
        boolean[] seen = new boolean[size];
        int[] stack = new int[size], cursors = new int[size], order = new int[size];
        int finished = 0;
        for (int root = 0; root < size; root++) {
            if (seen[root]) continue;
            int top = 0;
            stack[0] = root;
            cursors[0] = 0;
            seen[root] = true;
            while (top >= 0) {
                int node = stack[top];
                if (cursors[top] < forward[node].length) {
                    int next = forward[node][cursors[top]++];
                    if (!seen[next]) {
                        seen[next] = true;
                        stack[++top] = next;
                        cursors[top] = 0;
                    }
                } else {
                    order[finished++] = node;
                    top--;
                }
            }
        }
        groupOf = new int[size];
        Arrays.fill(groupOf, -1);
        List<Group> components = new ArrayList<>();
        for (int i = finished - 1; i >= 0; i--) {
            int root = order[i];
            if (groupOf[root] >= 0) continue;
            int id = components.size(), top = 0;
            List<Integer> members = new ArrayList<>();
            stack[0] = root;
            groupOf[root] = id;
            while (top >= 0) {
                int node = stack[top--];
                members.add(node);
                for (int next : reverse[node]) if (groupOf[next] < 0) {
                    groupOf[next] = id;
                    stack[++top] = next;
                }
            }
            components.add(new Group(id, List.copyOf(members), members.size() > 1));
        }
        groups = List.copyOf(components);
    }

    /**
     * Display-only contraction of producer -> material -> consumer paths.
     * A link denotes a dependency, not a transfer quantity (perRun is zero).
     * Shared high-degree materials become routing junctions instead of a
     * quadratic number of links. A recipe can have a link to itself.
     */
    public PlanTopology<K> recipesOnly() {
        if (recipeProjection) return this;
        List<Node<K>> vertices = new ArrayList<>();
        int[] projected = new int[nodes.size()];
        Arrays.fill(projected, -1);
        Map<Integer, List<Integer>> producers = new LinkedHashMap<>(), consumers = new LinkedHashMap<>();
        for (var node : nodes) if (node.recipe != null) {
            projected[node.id] = vertices.size();
            vertices.add(new Node<>(vertices.size(), null, node.recipe));
        }
        for (var edge : edges) {
            if (nodes.get(edge.from).recipe != null) {
                producers.computeIfAbsent(edge.to, k -> new ArrayList<>()).add(projected[edge.from]);
            } else consumers.computeIfAbsent(edge.from, k -> new ArrayList<>()).add(projected[edge.to]);
        }
        Set<Edge> links = new LinkedHashSet<>();
        for (var item : producers.entrySet()) {
            int resource = item.getKey();
            var from = item.getValue();
            var to = consumers.get(resource);
            if (to == null) continue;
            // Bound expansion by the number of ports in the original graph.
            if ((long) from.size() * to.size() > 4L * (from.size() + (long) to.size())) {
                int junction = vertices.size();
                projected[resource] = junction;
                vertices.add(new Node<>(junction, nodes.get(resource).resource, null));
                for (int source : from) links.add(new Edge(source, junction, 0));
                for (int sink : to) links.add(new Edge(junction, sink, 0));
            } else {
                for (int source : from) for (int sink : to) links.add(new Edge(source, sink, 0));
            }
        }
        // Contraction preserves reachability between recipes, including a
        // one-recipe cycle. Keep the original SCC order for page navigation.
        return new PlanTopology<>(vertices, links, groups, projected);
    }

    private PlanTopology(List<Node<K>> vertices, Set<Edge> links, List<Group> original, int[] projected) {
        recipeProjection = true;
        nodes = List.copyOf(vertices);
        edges = List.copyOf(links);
        groupOf = new int[nodes.size()];
        List<Group> components = new ArrayList<>();
        for (var group : original) {
            List<Integer> members = new ArrayList<>();
            for (int id : group.nodes) if (projected[id] >= 0) {
                groupOf[projected[id]] = components.size();
                members.add(projected[id]);
            }
            if (!members.isEmpty()) components.add(new Group(components.size(), List.copyOf(members), group.cyclic));
        }
        groups = List.copyOf(components);
    }

    private static <K> int resource(List<Node<K>> nodes, Map<K, Integer> ids, K key) {
        Integer old = ids.get(key);
        if (old != null) return old;
        int id = nodes.size();
        ids.put(key, id);
        nodes.add(new Node<>(id, key, null));
        return id;
    }

    public List<Node<K>> nodes() {
        return nodes;
    }

    public List<Edge> edges() {
        return edges;
    }

    public List<Group> groups() {
        return groups;
    }

    public int groupOf(int node) {
        return groupOf[node];
    }
}
