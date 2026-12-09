/**
 * File: NetworkTransferCalculator.java
 * Package: simulation.network.model
 *
 * Purpose: Computes shortest-propagation routes and one-packet serialization delay.
 * Responsibilities: Builds an undirected adjacency map, runs Dijkstra's algorithm, and returns delay components.
 * Related components: NetworkTopologyModel, NetworkLink, AfaqWaeiNetworkSimulation, and CloudSim NetworkTopology.
 * Important dependencies: Java PriorityQueue for Dijkstra's frontier.
 * Architecture: Network calculation layer; it does not model queues, packet processing, or contention.
 */
package simulation.network.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Calculates route propagation and serialization estimates for an isolated packet.
 *
 * <p>Dijkstra's edge weight is propagation delay in milliseconds. After selecting that route,
 * serialization is summed per link using {@code packetMbit / bandwidthMbps * 1000}. For example,
 * a 1-Mbit packet on a 1,000-Mbps link requires 1 ms of serialization. Serialization does not
 * influence route selection, and no queueing, contention, or processing delay is modeled.</p>
 */
public final class NetworkTransferCalculator {

    private final Map<String, List<NetworkLink>> adjacency = new HashMap<>();

    /**
     * Indexes each undirected link at both of its endpoints for route traversal.
     *
     * @param topology validated or otherwise structurally consistent network model
     * @throws NullPointerException if {@code topology} is {@code null}
     * @throws IllegalArgumentException if a link references a node absent from the model
     */
    public NetworkTransferCalculator(NetworkTopologyModel topology) {
        for (NetworkNode node : topology.nodes()) {
            adjacency.put(node.id(), new ArrayList<>());
        }
        for (NetworkLink link : topology.links()) {
            List<NetworkLink> sourceLinks = adjacency.get(link.sourceId());
            List<NetworkLink> destinationLinks = adjacency.get(link.destinationId());
            if (sourceLinks == null || destinationLinks == null) {
                throw new IllegalArgumentException("Link references a node absent from the topology: " + link);
            }
            sourceLinks.add(link);
            destinationLinks.add(link);
        }
    }

    /**
     * Finds a minimum-propagation-delay path and estimates serialization over its links.
     *
     * <p>For a link, serialization milliseconds are
     * {@code packetSizeMegabits / bandwidthMbps * 1000}; the path value is the sum over links.
     * The selected route minimizes propagation delay only, matching the CloudSim topology
     * latency matrix used by the probe implementation.</p>
     *
     * @param sourceId existing source node ID
     * @param destinationId existing destination node ID
     * @param packetSizeMegabits positive packet size in decimal megabits
     * @return ordered route and propagation/serialization components, both in milliseconds
     * @throws IllegalArgumentException if an endpoint is unknown or packet size is invalid
     * @throws IllegalStateException if no route connects the endpoints
     */
    public PathTransfer calculate(String sourceId, String destinationId, double packetSizeMegabits) {
        if (!adjacency.containsKey(sourceId) || !adjacency.containsKey(destinationId)) {
            throw new IllegalArgumentException("Both path endpoints must exist in the topology.");
        }
        if (!Double.isFinite(packetSizeMegabits) || packetSizeMegabits <= 0.0) {
            throw new IllegalArgumentException("Packet size must be a finite positive value in megabits.");
        }

        Map<String, Double> distances = new HashMap<>();
        Map<String, String> previousNodes = new HashMap<>();
        Map<String, NetworkLink> previousLinks = new HashMap<>();
        for (String nodeId : adjacency.keySet()) {
            distances.put(nodeId, Double.POSITIVE_INFINITY);
        }
        distances.put(sourceId, 0.0);

        PriorityQueue<NodeDistance> pending =
                new PriorityQueue<>(Comparator.comparingDouble(NodeDistance::distanceMilliseconds));
        pending.add(new NodeDistance(sourceId, 0.0));

        while (!pending.isEmpty()) {
            NodeDistance current = pending.remove();
            if (current.distanceMilliseconds() > distances.get(current.nodeId())) {
                continue;
            }
            if (current.nodeId().equals(destinationId)) {
                break;
            }
            for (NetworkLink link : adjacency.get(current.nodeId())) {
                String neighbor = otherEnd(link, current.nodeId());
                // Relax the edge using propagation delay only; bandwidth is applied after route selection.
                double candidateDistance = current.distanceMilliseconds()
                        + link.propagationDelayMilliseconds();
                if (candidateDistance < distances.get(neighbor)) {
                    distances.put(neighbor, candidateDistance);
                    previousNodes.put(neighbor, current.nodeId());
                    previousLinks.put(neighbor, link);
                    pending.add(new NodeDistance(neighbor, candidateDistance));
                }
            }
        }

        if (!sourceId.equals(destinationId) && !previousLinks.containsKey(destinationId)) {
            throw new IllegalStateException("No route exists from " + sourceId + " to " + destinationId);
        }

        List<NetworkLink> pathLinks = new ArrayList<>();
        String current = destinationId;
        while (!current.equals(sourceId)) {
            NetworkLink link = previousLinks.get(current);
            pathLinks.add(link);
            current = previousNodes.get(current);
        }
        Collections.reverse(pathLinks);

        List<String> pathNodes = new ArrayList<>();
        pathNodes.add(sourceId);
        double propagationDelayMilliseconds = 0.0;
        double serializationDelayMilliseconds = 0.0;
        current = sourceId;
        for (NetworkLink link : pathLinks) {
            current = otherEnd(link, current);
            pathNodes.add(current);
            propagationDelayMilliseconds += link.propagationDelayMilliseconds();
            serializationDelayMilliseconds += packetSizeMegabits / link.bandwidthMbps()
                    * 1_000.0;
        }

        return new PathTransfer(pathNodes, propagationDelayMilliseconds, serializationDelayMilliseconds);
    }

    private static String otherEnd(NetworkLink link, String nodeId) {
        if (link.sourceId().equals(nodeId)) {
            return link.destinationId();
        }
        if (link.destinationId().equals(nodeId)) {
            return link.sourceId();
        }
        throw new IllegalArgumentException("Node is not an endpoint of link " + link);
    }

    /** A Dijkstra frontier entry whose distance is measured in propagation milliseconds. */
    private record NodeDistance(String nodeId, double distanceMilliseconds) {
    }

    /**
     * Route and one-packet delay components.
     *
     * @param nodeIds ordered node IDs from source to destination
     * @param propagationDelayMilliseconds sum of propagation delays along the route
     * @param serializationDelayMilliseconds sum of packet serialization delays along the route
     */
    public record PathTransfer(
            List<String> nodeIds,
            double propagationDelayMilliseconds,
            double serializationDelayMilliseconds) {

        /**
         * Copies the route so callers cannot mutate a calculated result.
         *
         * @param nodeIds ordered route vertices
         * @param propagationDelayMilliseconds propagation component in milliseconds
         * @param serializationDelayMilliseconds serialization component in milliseconds
         */
        public PathTransfer {
            nodeIds = List.copyOf(nodeIds);
        }

        /**
         * Adds the modeled propagation and serialization components.
         *
         * @return total one-packet delay in milliseconds; excludes queueing and processing
         */
        public double totalDelayMilliseconds() {
            return propagationDelayMilliseconds + serializationDelayMilliseconds;
        }
    }
}
