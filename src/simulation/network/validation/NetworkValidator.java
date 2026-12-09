/**
 * File: NetworkValidator.java
 * Package: simulation.network.validation
 *
 * Purpose: Enforces the approved network inventory and graph invariants before probe simulation.
 * Responsibilities: Checks exact node/link IDs and parameters, rejects duplicates, and verifies connectivity.
 * Related components: NetworkTopologyModel, NetworkNode, NetworkLink, and AfaqWaeiNetworkSimulation.
 * Important dependencies: Java collections and queue-based breadth-first traversal.
 * Architecture: Network validation layer; it does not mutate CloudSim or the topology model.
 */
package simulation.network.validation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import simulation.network.model.NetworkLink;
import simulation.network.model.NetworkNode;
import simulation.network.model.NetworkTopologyModel;

/**
 * Stateless validation for the approved network design.
 *
 * <p>Validation is intentionally strict: the project models a fixed 16-node, 15-link tree.
 * A topology that is merely connected but changes an approved identifier or link parameter is rejected.</p>
 */
public final class NetworkValidator {

    /** Prevents construction of this static validation utility. */
    private NetworkValidator() {
    }

    /**
     * Checks inventory, undirected link uniqueness, approved parameters, and graph connectivity.
     *
     * @param model topology model to validate
     * @throws NullPointerException if {@code model} is {@code null}
     * @throws IllegalStateException if any approved topology invariant is violated
     */
    public static void validate(NetworkTopologyModel model) {
        if (model.nodes().size() != 16) {
            throw new IllegalStateException("Expected exactly 16 topology nodes, found " + model.nodes().size());
        }
        if (model.links().size() != 15) {
            throw new IllegalStateException("Expected exactly 15 topology links, found " + model.links().size());
        }

        Map<String, NetworkNode> nodesById = new LinkedHashMap<>();
        for (NetworkNode node : model.nodes()) {
            if (nodesById.putIfAbsent(node.id(), node) != null) {
                throw new IllegalStateException("Duplicate topology node: " + node.id());
            }
        }

        NetworkTopologyModel approved = NetworkTopologyModel.approved();
        Set<String> approvedNodeIds = new HashSet<>();
        for (NetworkNode node : approved.nodes()) {
            approvedNodeIds.add(node.id());
        }
        if (!nodesById.keySet().equals(approvedNodeIds)) {
            throw new IllegalStateException("Topology node identifiers do not match the approved 16-node design.");
        }

        Map<String, NetworkLink> actualLinks = new HashMap<>();
        Map<String, List<String>> adjacency = new HashMap<>();
        for (String nodeId : nodesById.keySet()) {
            adjacency.put(nodeId, new ArrayList<>());
        }
        for (NetworkLink link : model.links()) {
            if (!nodesById.containsKey(link.sourceId()) || !nodesById.containsKey(link.destinationId())) {
                throw new IllegalStateException("Link references an unknown node: " + link);
            }
            String key = canonicalKey(link.sourceId(), link.destinationId());
            if (actualLinks.putIfAbsent(key, link) != null) {
                throw new IllegalStateException("Duplicate undirected link: " + link.sourceId() + " -- " + link.destinationId());
            }
            adjacency.get(link.sourceId()).add(link.destinationId());
            adjacency.get(link.destinationId()).add(link.sourceId());
        }

        Map<String, NetworkLink> approvedLinks = new HashMap<>();
        for (NetworkLink link : approved.links()) {
            approvedLinks.put(canonicalKey(link.sourceId(), link.destinationId()), link);
        }
        if (!actualLinks.keySet().equals(approvedLinks.keySet())) {
            throw new IllegalStateException("Topology links do not match the approved 15-link design.");
        }
        for (Map.Entry<String, NetworkLink> entry : approvedLinks.entrySet()) {
            NetworkLink actual = actualLinks.get(entry.getKey());
            NetworkLink expected = entry.getValue();
            if (Double.compare(actual.bandwidthMbps(), expected.bandwidthMbps()) != 0
                    || Double.compare(actual.propagationDelayMilliseconds(),
                            expected.propagationDelayMilliseconds()) != 0) {
                throw new IllegalStateException("Incorrect bandwidth or propagation delay for link "
                        + expected.sourceId() + " -- " + expected.destinationId());
            }
        }

        assertConnected(nodesById.keySet(), adjacency);
    }

    private static void assertConnected(Set<String> nodeIds, Map<String, List<String>> adjacency) {
        String start = nodeIds.iterator().next();
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(start);
        // Breadth-first traversal is O(V + E); visiting every vertex proves the graph is connected.
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            if (visited.add(current)) {
                pending.addAll(adjacency.get(current));
            }
        }
        if (visited.size() != nodeIds.size()) {
            Set<String> disconnected = new HashSet<>(nodeIds);
            disconnected.removeAll(visited);
            throw new IllegalStateException("Disconnected topology nodes: " + disconnected);
        }
    }

    private static String canonicalKey(String first, String second) {
        // Sort endpoint names so A--B and B--A represent the same undirected edge.
        return first.compareTo(second) < 0 ? first + "|" + second : second + "|" + first;
    }
}
