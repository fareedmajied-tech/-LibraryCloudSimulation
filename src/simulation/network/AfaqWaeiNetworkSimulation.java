/**
 * File: AfaqWaeiNetworkSimulation.java
 * Package: simulation.network
 *
 * Purpose: Runs isolated CloudSim 3.0.3 delay probes over the approved logical topology.
 * Responsibilities: Validates the network, maps topology nodes to SimEntity objects, configures
 * NetworkTopology links, sends four 1-Mbit probes, and verifies calculated versus simulated delays.
 * Related components: NetworkTopologyModel, NetworkValidator, NetworkTransferCalculator, and NetworkTest01.
 * Important dependencies: CloudSim NetworkTopology and SimEntity; project code supplies route calculations.
 * Architecture: Independent network-test path; it is not connected to the compute Cloudlets.
 */
package simulation.network;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.nio.file.Path;

import org.cloudbus.cloudsim.Log;
import org.cloudbus.cloudsim.NetworkTopology;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEntity;
import org.cloudbus.cloudsim.core.SimEvent;

import simulation.io.CsvReportWriter;
import simulation.network.model.NetworkLink;
import simulation.network.model.NetworkNode;
import simulation.network.model.NetworkTopologyModel;
import simulation.network.model.NetworkTransferCalculator;
import simulation.network.validation.NetworkValidator;

/**
 * Runs one-packet delay probes through CloudSim's event and propagation-delay mechanisms.
 *
 * <p>Serialization is estimated by {@link NetworkTransferCalculator}; CloudSim
 * {@link NetworkTopology} supplies path propagation delay. The probes do not create NetworkDatacenter
 * switch entities and do not model queues, packet processing, or bandwidth contention.</p>
 */
public final class AfaqWaeiNetworkSimulation {

    private static final int NETWORK_PROBE_TAG = 90_301;
    private static final double MILLISECONDS_PER_SECOND = 1_000.0;
    private static final double DELAY_TOLERANCE_MILLISECONDS = 0.001;
    private static final double PROBE_PACKET_SIZE_MEGABITS = 1.0;

    /** Prevents construction of this executable utility class. */
    private AfaqWaeiNetworkSimulation() {
    }

    /**
     * Validates the fixed topology, schedules four probes, runs CloudSim once, and checks their delays.
     *
     * @param args unused command-line arguments
     * @throws IllegalStateException if topology, expected delays, entity delivery, or measurement checks fail
     */
    public static void main(String[] args) {
        NetworkTopologyModel topology = NetworkTopologyModel.approved();
        NetworkValidator.validate(topology);

        Log.setDisabled(false);
        CloudSim.init(1, Calendar.getInstance(), false);

        Map<String, NetworkNodeEntity> entities = new LinkedHashMap<>();
        ProbeResults results = new ProbeResults();
        for (NetworkNode node : topology.nodes()) {
            entities.put(node.id(), new NetworkNodeEntity(node.id(), results));
        }

        // CloudSim expects propagation delay in seconds; the model and report use milliseconds.
        for (NetworkLink link : topology.links()) {
            NetworkNodeEntity source = entities.get(link.sourceId());
            NetworkNodeEntity destination = entities.get(link.destinationId());
            NetworkTopology.addLink(
                    source.getId(),
                    destination.getId(),
                    link.bandwidthMbps(),
                    link.propagationDelayMilliseconds() / MILLISECONDS_PER_SECOND);
        }
        if (!NetworkTopology.isNetworkEnabled()) {
            throw new IllegalStateException("CloudSim 3.0.3 NetworkTopology did not become enabled.");
        }

        NetworkTransferCalculator transferCalculator = new NetworkTransferCalculator(topology);
        // Each probe uses the same 1-Mbit payload; departure times separate events, not workload traffic.
        List<ProbeSpec> specifications = List.of(
                new ProbeSpec("TS1 -> APP1", "TS1", "APP1", 1.0, 3.0, 2.1),
                new ProbeSpec("TS6 -> DB1", "TS6", "DB1", 2.0, 3.0, 2.1),
                new ProbeSpec("TS1 -> TS6", "TS1", "TS6", 3.0, 4.0, 4.0),
                new ProbeSpec("R1 -> TS1", "R1", "TS1", 4.0, 4.0, 3.0));
        List<Probe> probes = new ArrayList<>();

        for (ProbeSpec specification : specifications) {
            NetworkNodeEntity source = entities.get(specification.sourceId());
            NetworkNodeEntity destination = entities.get(specification.destinationId());
            NetworkTransferCalculator.PathTransfer pathTransfer = transferCalculator.calculate(
                    specification.sourceId(),
                    specification.destinationId(),
                    PROBE_PACKET_SIZE_MEGABITS);
            assertDelay(specification.label() + " calculated propagation",
                    specification.expectedPropagationDelayMilliseconds(),
                    pathTransfer.propagationDelayMilliseconds());
            assertDelay(specification.label() + " calculated serialization",
                    specification.expectedSerializationDelayMilliseconds(),
                    pathTransfer.serializationDelayMilliseconds());
            double topologyDelayMilliseconds = NetworkTopology.getDelay(source.getId(), destination.getId())
                    * MILLISECONDS_PER_SECOND;
            assertDelay(specification.label() + " CloudSim topology path",
                    pathTransfer.propagationDelayMilliseconds(), topologyDelayMilliseconds);
            Probe probe = new Probe(
                    specification.label(),
                    specification.sourceId(),
                    specification.destinationId(),
                    specification.departureTimeSeconds(),
                    PROBE_PACKET_SIZE_MEGABITS,
                    pathTransfer);
            probes.add(probe);
            source.addProbe(probe, destination.getId());
        }

        printTopology(topology);
        System.out.printf("Probe packet size: %.3f Mbit (serialization delay enabled; no contention model)%n",
                PROBE_PACKET_SIZE_MEGABITS);
        System.out.println("CloudSim 3.0.3 NetworkTopology enabled: " + NetworkTopology.isNetworkEnabled());
        CloudSim.startSimulation();
        CloudSim.stopSimulation();
        results.verify(probes);
        exportProbeResults(results.csvRows(probes));
    }

    private static void exportProbeResults(List<List<String>> rows) {
        List<String> header = List.of(
                "Probe", "Source", "Destination", "PacketSizeMbit", "PathNodes",
                "PropagationDelayMs", "SerializationDelayMs", "ExpectedTotalDelayMs",
                "MeasuredTotalDelayMs", "AbsoluteErrorMs", "Status");
        try {
            CsvReportWriter.ExportSummary summary = CsvReportWriter.write(
                    CsvReportWriter.OUTPUT_DIRECTORY.resolve("afaq_waei_network_probes.csv"),
                    header,
                    rows);
            System.out.printf("[CSV PASS] Network probes: %s (%d probe rows)%n",
                    summary.outputPath(), summary.exportedRows());
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write the network probe CSV.", exception);
        }
    }

    /**
     * Prints the validated node/link assumptions used by this probe run.
     *
     * @param topology validated logical network
     */
    private static void printTopology(NetworkTopologyModel topology) {
        System.out.println("Validated topology: " + topology.nodes().size() + " nodes / "
                + topology.links().size() + " links");
        for (NetworkNode node : topology.nodes()) {
            System.out.printf("NODE %-5s | %-19s | %s%n", node.id(), node.type(), node.teamName());
        }
        for (NetworkLink link : topology.links()) {
            System.out.printf("LINK %-4s -- %-4s | %,.0f Mbps | %,.0f ms%n",
                    link.sourceId(),
                    link.destinationId(),
                    link.bandwidthMbps(),
                    link.propagationDelayMilliseconds());
        }
    }

    /**
     * Fails fast when a calculated or simulated delay differs beyond the documented tolerance.
     *
     * @param label measurement being checked
     * @param expectedMilliseconds expected value in milliseconds
     * @param actualMilliseconds observed value in milliseconds
     * @throws IllegalStateException if absolute error exceeds 0.001 ms
     */
    private static void assertDelay(String label, double expectedMilliseconds, double actualMilliseconds) {
        if (Math.abs(expectedMilliseconds - actualMilliseconds) > DELAY_TOLERANCE_MILLISECONDS) {
            throw new IllegalStateException(String.format(
                    "%s: expected %.3f ms but got %.6f ms",
                    label, expectedMilliseconds, actualMilliseconds));
        }
    }

    /** Fixed test definition; expected component delays are in milliseconds. */
    private record ProbeSpec(
            String label,
            String sourceId,
            String destinationId,
            double departureTimeSeconds,
            double expectedPropagationDelayMilliseconds,
            double expectedSerializationDelayMilliseconds) {
    }

    /** Probe event payload and its independently calculated path estimate. */
    private record Probe(
            String label,
            String sourceId,
            String destinationId,
            double departureTimeSeconds,
            double packetSizeMegabits,
            NetworkTransferCalculator.PathTransfer pathTransfer) {
    }

    /** A probe and its measured end-to-end CloudSim clock interval in milliseconds. */
    private record ProbeResult(Probe probe, double actualDelayMilliseconds) {
    }

    /** Associates an outgoing probe with the destination CloudSim entity ID. */
    private record ScheduledProbe(Probe probe, int destinationEntityId) {
    }

    /** Collects unique arrivals and compares every received probe with its expected path delay. */
    private static final class ProbeResults {

        private final Map<String, ProbeResult> received = new LinkedHashMap<>();

        /**
         * Records arrival delay after converting CloudSim seconds to milliseconds.
         *
         * @param probe probe that reached its destination
         * @param receivedAtSeconds CloudSim clock at arrival, in seconds
         */
        private void record(Probe probe, double receivedAtSeconds) {
            // The departure timestamp is also in seconds; multiply the elapsed time by 1,000 for ms.
            double actualDelayMilliseconds =
                    (receivedAtSeconds - probe.departureTimeSeconds()) * MILLISECONDS_PER_SECOND;
            if (received.putIfAbsent(probe.label(), new ProbeResult(probe, actualDelayMilliseconds)) != null) {
                throw new IllegalStateException("Duplicate received probe: " + probe.label());
            }
        }

        /**
         * Requires one arrival for every scheduled probe and checks its measured total delay.
         *
         * @param expectedProbes complete probe set scheduled by the simulation
         * @throws IllegalStateException if a probe is missing or outside delay tolerance
         */
        private void verify(List<Probe> expectedProbes) {
            if (received.size() != expectedProbes.size()) {
                throw new IllegalStateException("Expected " + expectedProbes.size()
                        + " received probes but found " + received.size());
            }
            for (Probe probe : expectedProbes) {
                ProbeResult result = received.get(probe.label());
                if (result == null) {
                    throw new IllegalStateException("Probe was not received: " + probe.label());
                }
                assertDelay(probe.label(), probe.pathTransfer().totalDelayMilliseconds(),
                        result.actualDelayMilliseconds());
                System.out.printf(
                        "[PASS] %-12s size=%.3f Mbit path=%s propagation=%.3f ms serialization=%.3f ms "
                                + "total=%.3f ms measured=%.6f ms%n",
                        probe.label(),
                        probe.packetSizeMegabits(),
                        probe.pathTransfer().nodeIds(),
                        probe.pathTransfer().propagationDelayMilliseconds(),
                        probe.pathTransfer().serializationDelayMilliseconds(),
                        probe.pathTransfer().totalDelayMilliseconds(),
                        result.actualDelayMilliseconds());
            }
        }

        private List<List<String>> csvRows(List<Probe> expectedProbes) {
            List<List<String>> rows = new ArrayList<>(expectedProbes.size());
            for (Probe probe : expectedProbes) {
                ProbeResult result = received.get(probe.label());
                if (result == null) {
                    throw new IllegalStateException("Cannot export missing probe result: " + probe.label());
                }
                double expected = probe.pathTransfer().totalDelayMilliseconds();
                double measured = result.actualDelayMilliseconds();
                rows.add(List.of(
                        probe.label(),
                        probe.sourceId(),
                        probe.destinationId(),
                        formatNumber(probe.packetSizeMegabits()),
                        String.join(" -> ", probe.pathTransfer().nodeIds()),
                        formatNumber(probe.pathTransfer().propagationDelayMilliseconds()),
                        formatNumber(probe.pathTransfer().serializationDelayMilliseconds()),
                        formatNumber(expected),
                        formatNumber(measured),
                        formatNumber(Math.abs(measured - expected)),
                        "PASS"));
            }
            return List.copyOf(rows);
        }

        private static String formatNumber(double value) {
            return String.format(Locale.US, "%.6f", value);
        }
    }

    /**
     * CloudSim entity representing one topology node for event delivery.
     *
     * <p>It is a probe endpoint only, not a physical router, switch, Host, or network queue.</p>
     */
    private static final class NetworkNodeEntity extends SimEntity {

        private final String nodeId;
        private final ProbeResults results;
        private final List<ScheduledProbe> outgoingProbes = new ArrayList<>();

        /**
         * Registers a named probe endpoint and shared result collector.
         *
         * @param nodeId topology node name used as the CloudSim entity name
         * @param results collector shared by all probe entities
         */
        private NetworkNodeEntity(String nodeId, ProbeResults results) {
            super(nodeId);
            this.nodeId = nodeId;
            this.results = results;
        }

        /**
         * Adds a probe only when this entity is its declared source.
         *
         * @param probe outgoing probe payload
         * @param destinationEntityId CloudSim entity ID for the destination
         * @throws IllegalArgumentException if this entity is not the probe source
         */
        private void addProbe(Probe probe, int destinationEntityId) {
            if (!nodeId.equals(probe.sourceId())) {
                throw new IllegalArgumentException("Probe source does not match CloudSim entity " + nodeId);
            }
            outgoingProbes.add(new ScheduledProbe(probe, destinationEntityId));
        }

        /**
         * Schedules each probe after its serialization interval.
         *
         * <p>{@link SimEntity#send(int, double, int, Object)} applies the configured
         * NetworkTopology propagation delay to the event; adding serialization here avoids
         * double-counting that component.</p>
         */
        @Override
        public void startEntity() {
            for (ScheduledProbe scheduledProbe : outgoingProbes) {
                Probe probe = scheduledProbe.probe();
                double serializationDelaySeconds =
                        probe.pathTransfer().serializationDelayMilliseconds() / MILLISECONDS_PER_SECOND;
                // SimEntity.send adds NetworkTopology propagation delay; only serialization is added here.
                send(scheduledProbe.destinationEntityId(),
                        probe.departureTimeSeconds() + serializationDelaySeconds,
                        NETWORK_PROBE_TAG, scheduledProbe.probe());
            }
        }

        /**
         * Validates the event payload/destination and records its arrival time.
         *
         * @param event CloudSim event delivered to this endpoint
         * @throws IllegalStateException if the event tag, payload, or destination is unexpected
         */
        @Override
        public void processEvent(SimEvent event) {
            if (event.getTag() != NETWORK_PROBE_TAG || !(event.getData() instanceof Probe probe)) {
                throw new IllegalStateException("Unexpected event received by network node " + nodeId);
            }
            if (!nodeId.equals(probe.destinationId())) {
                throw new IllegalStateException("Probe " + probe.label() + " reached the wrong node " + nodeId);
            }
            results.record(probe, CloudSim.clock());
        }

        /** No additional CloudSim resources are owned by a probe endpoint. */
        @Override
        public void shutdownEntity() {
        }
    }
}
