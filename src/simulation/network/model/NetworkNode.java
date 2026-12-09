/**
 * File: NetworkNode.java
 * Package: simulation.network.model
 *
 * Purpose: Defines an immutable named vertex in Afaq Waei's logical network model.
 * Responsibilities: Stores the node identifier, node type, and associated team or segment.
 * Related components: NetworkLink, NetworkTopologyModel, NetworkValidator, and AfaqWaeiNetworkSimulation.
 * Important dependencies: Java record and Objects for immutable value validation.
 * Architecture: Network model layer; this is project code, not a CloudSim entity.
 */
package simulation.network.model;

import java.util.Objects;

/**
 * Immutable value describing one logical network node.
 *
 * @param id stable topology identifier, such as {@code CS1}
 * @param type human-readable device role
 * @param teamName team or shared-infrastructure segment associated with the node
 */
public record NetworkNode(String id, String type, String teamName) {

    /**
     * Validates required node identity fields before the value can enter a topology.
     *
     * @param id stable, non-blank node identifier
     * @param type non-blank node role
     * @param teamName non-null team or segment label
     * @throws NullPointerException if a required component is {@code null}
     * @throws IllegalArgumentException if the identifier or type is blank
     */
    public NetworkNode {
        id = Objects.requireNonNull(id, "id");
        type = Objects.requireNonNull(type, "type");
        teamName = Objects.requireNonNull(teamName, "teamName");
        if (id.isBlank() || type.isBlank()) {
            throw new IllegalArgumentException("Node id and type must not be blank.");
        }
    }
}
