/**
 * File: NetworkLink.java
 * Package: simulation.network.model
 *
 * Purpose: Represents one undirected connection in the approved network topology.
 * Responsibilities: Stores endpoint IDs, link bandwidth, and propagation delay with unit-safe validation.
 * Related components: NetworkNode, NetworkTopologyModel, NetworkValidator, and NetworkTransferCalculator.
 * Important dependencies: Java record and Objects for immutable value validation.
 * Architecture: Network model layer; CloudSim NetworkTopology consumes these parameters in probe runs.
 */
package simulation.network.model;

import java.util.Objects;

/**
 * Immutable undirected network edge.
 *
 * @param sourceId identifier of one endpoint; endpoint order does not change link identity
 * @param destinationId identifier of the other endpoint
 * @param bandwidthMbps positive link rate in megabits per second
 * @param propagationDelayMilliseconds non-negative one-way propagation delay in milliseconds
 */
public record NetworkLink(
        String sourceId,
        String destinationId,
        double bandwidthMbps,
        double propagationDelayMilliseconds) {

    /**
     * Validates endpoints and physical quantities at construction time.
     *
     * @param sourceId first endpoint ID
     * @param destinationId second endpoint ID
     * @param bandwidthMbps link rate in Mbps
     * @param propagationDelayMilliseconds one-way delay in milliseconds
     * @throws NullPointerException if an endpoint is {@code null}
     * @throws IllegalArgumentException if endpoints are invalid or measurements are out of range
     */
    public NetworkLink {
        sourceId = Objects.requireNonNull(sourceId, "sourceId");
        destinationId = Objects.requireNonNull(destinationId, "destinationId");
        if (sourceId.isBlank() || destinationId.isBlank() || sourceId.equals(destinationId)) {
            throw new IllegalArgumentException("A link must connect two different named nodes.");
        }
        if (!Double.isFinite(bandwidthMbps) || bandwidthMbps <= 0.0) {
            throw new IllegalArgumentException("Bandwidth must be a finite positive Mbps value.");
        }
        if (!Double.isFinite(propagationDelayMilliseconds) || propagationDelayMilliseconds < 0.0) {
            throw new IllegalArgumentException("Propagation delay must be a finite non-negative millisecond value.");
        }
    }
}
