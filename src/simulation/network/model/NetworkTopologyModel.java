/**
 * File: NetworkTopologyModel.java
 * Package: simulation.network.model
 *
 * Purpose: Holds the approved Afaq Waei logical network independently of CloudSim entities.
 * Responsibilities: Provides immutable node/link collections and builds the fixed 16-node, 15-link design.
 * Related components: NetworkNode, NetworkLink, NetworkValidator, NetworkTransferCalculator, and
 * AfaqWaeiNetworkSimulation.
 * Important dependencies: Java collections; CloudSim is used by the simulation layer, not by this model.
 * Architecture: Network domain model layer.
 */
package simulation.network.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of the approved network design.
 *
 * <p>The constructor copies both input lists. Topology correctness (approved IDs, links, values, and
 * connectivity) is checked separately by {@link simulation.network.validation.NetworkValidator}.</p>
 */
public final class NetworkTopologyModel {

    private final List<NetworkNode> nodes;
    private final List<NetworkLink> links;

    /**
     * Creates a topology snapshot without changing the supplied node or link values.
     *
     * @param nodes logical nodes; copied into an immutable list
     * @param links undirected links; copied into an immutable list
     * @throws NullPointerException if either collection is {@code null}
     */
    public NetworkTopologyModel(List<NetworkNode> nodes, List<NetworkLink> links) {
        this.nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes"));
        this.links = List.copyOf(Objects.requireNonNull(links, "links"));
    }

    /**
     * Returns the immutable node inventory.
     *
     * @return nodes in their declared topology order
     */
    public List<NetworkNode> nodes() {
        return nodes;
    }

    /**
     * Returns the immutable link inventory.
     *
     * @return links in their declared topology order
     */
    public List<NetworkLink> links() {
        return links;
    }

    /**
     * Builds the fixed 16-node, 15-link company topology.
     *
     * <p>Access/team links use 1,000 Mbps; the router-to-core link has 2 ms propagation delay,
     * and the remaining links have 1 ms. The two shared-server links use 10,000 Mbps. These are
     * scenario assumptions, not measurements of a deployed network.</p>
     *
     * @return a fresh immutable model of the approved topology
     */
    public static NetworkTopologyModel approved() {
        List<NetworkNode> nodes = new ArrayList<>();
        nodes.add(new NetworkNode("R1", "Router", "External gateway"));
        nodes.add(new NetworkNode("CS1", "Core Switch", "Central backbone"));

        String[] teamNames = {
            "Content & Publishing Operations",
            "Digital Platform & User Services",
            "Sales & Order Management",
            "Knowledge Partnerships & Institutional Relations",
            "Agent Network & Referral Operations",
            "Finance & Revenue Administration"
        };

        // Generate one access switch and one team server per team; these are logical nodes,
        // not separate physical CloudSim Hosts.
        for (int i = 0; i < teamNames.length; i++) {
            int teamNumber = i + 1;
            nodes.add(new NetworkNode("AS" + teamNumber, "Access Switch", teamNames[i]));
        }
        for (int i = 0; i < teamNames.length; i++) {
            int teamNumber = i + 1;
            nodes.add(new NetworkNode("TS" + teamNumber, "Team Server", teamNames[i]));
        }
        nodes.add(new NetworkNode("APP1", "Application Server", "Shared infrastructure"));
        nodes.add(new NetworkNode("DB1", "Database Server", "Shared infrastructure"));

        List<NetworkLink> links = new ArrayList<>();
        addLink(links, "R1", "CS1", 1_000, 2);
        for (int i = 1; i <= 6; i++) {
            addLink(links, "CS1", "AS" + i, 1_000, 1);
        }
        for (int i = 1; i <= 6; i++) {
            addLink(links, "AS" + i, "TS" + i, 1_000, 1);
        }
        addLink(links, "CS1", "APP1", 10_000, 1);
        addLink(links, "CS1", "DB1", 10_000, 1);

        return new NetworkTopologyModel(nodes, links);
    }

    private static void addLink(
            List<NetworkLink> links,
            String sourceId,
            String destinationId,
            double bandwidthMbps,
            double delayMilliseconds) {
        links.add(new NetworkLink(sourceId, destinationId, bandwidthMbps, delayMilliseconds));
    }
}
