/**
 * File: VmCostCalculator.java
 * Package: simulation.compute
 *
 * Purpose: Calculates VM CPU, RAM, storage, and optional bandwidth costs with explicit unit conversion.
 * Responsibilities: Converts CloudSim durations/capacities into pricing units and reports unavailable totals honestly.
 * Related components: PricingConfiguration, EconomicComparisonRunner, CompanyCloudSimulation, and
 * CloudletCostAllocator.
 * Important dependencies: Java OptionalDouble represents a bandwidth charge that may be unavailable.
 * Architecture: Compute cost-model layer; all rates are educational scenario assumptions.
 */
package simulation.compute;

import java.util.OptionalDouble;

/**
 * Calculates infrastructure charges for one VM from its reserved resources and observed lifetime.
 *
 * <p>CPU = vCPUs × runtimeSeconds × CPUPrice. RAM and storage use
 * {@code MiB / 1024 × runtimeSeconds / 3600 × pricePerGiBHour}. For example, one vCPU,
 * 2 GiB RAM, 50 GiB storage, and one hour at the default rates yield USD 0.180 + 0.004
 * + 0.005 = USD 0.189 before bandwidth. Data transfer is only charged when an actual decimal-GB
 * measurement is supplied; reserved-capacity pricing instead uses provisioned Mbps and runtime.</p>
 */
public final class VmCostCalculator {

    /** CloudSim capacity conversion: 1 GiB = 1,024 MiB. */
    public static final double MEBIBYTES_PER_GIBIBYTE = 1_024.0;
    private static final double BITS_PER_MEGABIT = 1_000_000.0;
    private static final double BYTES_PER_GIGABYTE = 1_000_000_000.0;
    private static final double BITS_PER_BYTE = 8.0;
    private static final double SECONDS_PER_HOUR = 3_600.0;

    /** Creates a stateless calculator; rates and measurements are supplied per calculation. */
    public VmCostCalculator() {
    }

    /**
     * Computes VM resource charges using the selected bandwidth pricing model.
     *
     * @param usage reserved VM resources and observed runtime
     * @param pricing unit prices and bandwidth model
     * @param actualDataTransferredGigabytes optional measured decimal-GB transfer volume
     * @return component costs; total is empty when data-transfer pricing is selected but transfer is unmeasured
     * @throws IllegalArgumentException if an input is missing or a measured volume is invalid
     * @throws IllegalStateException if an unsupported bandwidth model is supplied
     */
    public CostBreakdown calculate(
            VmUsage usage,
            PricingConfiguration pricing,
            OptionalDouble actualDataTransferredGigabytes) {
        if (usage == null || pricing == null || actualDataTransferredGigabytes == null) {
            throw new IllegalArgumentException("VM usage, pricing, and transfer measurement are required.");
        }
        if (actualDataTransferredGigabytes.isPresent()) {
            double transferred = actualDataTransferredGigabytes.getAsDouble();
            if (!Double.isFinite(transferred) || transferred < 0.0) {
                throw new IllegalArgumentException("Measured transferred data must be finite and non-negative.");
            }
        }

        // Keep CPU in vCPU-seconds; convert only RAM, storage, and time to their configured billing units.
        double runtimeHours = usage.runtimeSeconds() / SECONDS_PER_HOUR;
        double cpuVcpuSeconds = usage.vcpuCount() * usage.runtimeSeconds();
        double cpuCost = cpuVcpuSeconds * pricing.cpuUsdPerVcpuSecond();
        double memoryGibibytes = usage.ramMegabytes() / MEBIBYTES_PER_GIBIBYTE;
        double storageGibibytes = usage.storageMegabytes() / MEBIBYTES_PER_GIBIBYTE;
        double memoryCost = memoryGibibytes * runtimeHours * pricing.memoryUsdPerGibibyteHour();
        double storageCost = storageGibibytes * runtimeHours * pricing.storageUsdPerGibibyteHour();

        OptionalDouble bandwidthCost;
        PricingConfiguration.BandwidthPricing bandwidthPricing = pricing.bandwidthPricing();
        if (bandwidthPricing instanceof PricingConfiguration.DataTransferPricing dataTransferPricing) {
            bandwidthCost = actualDataTransferredGigabytes.isPresent()
                    ? OptionalDouble.of(actualDataTransferredGigabytes.getAsDouble()
                            * dataTransferPricing.usdPerGigabyteTransferred())
                    : OptionalDouble.empty();
        } else if (bandwidthPricing instanceof PricingConfiguration.ReservedBandwidthPricing reservedPricing) {
            // Reserved-capacity cost = (Mbps / 1,000) × (runtime seconds / 3,600) × USD per Gbps-hour.
            double reservedGigabitsPerSecond = usage.bandwidthMegabitsPerSecond() / 1_000.0;
            bandwidthCost = OptionalDouble.of(
                    reservedGigabitsPerSecond * runtimeHours * reservedPricing.usdPerGbpsHour());
        } else {
            throw new IllegalStateException("Unsupported bandwidth pricing model: " + bandwidthPricing);
        }

        return new CostBreakdown(cpuCost, memoryCost, storageCost, bandwidthCost);
    }

    /**
     * Converts a measured rate and active duration to decimal gigabytes.
     *
     * <p>Formula: {@code GB = Mbps × 1,000,000 bits/Mbit × seconds / 8 bits/byte /
     * 1,000,000,000 bytes/GB}. For example, 8 Mbps sustained for 3,600 seconds equals
     * 3.6 decimal GB. This helper does not infer a transfer measurement from configured
     * bandwidth alone.</p>
     *
     * @param megabitsPerSecond measured rate in Mbps
     * @param durationSeconds measured active duration in seconds
     * @return decimal gigabytes transferred
     * @throws IllegalArgumentException if either value is negative or non-finite
     */
    public static double convertMbpsDurationToGigabytes(double megabitsPerSecond, double durationSeconds) {
        if (!Double.isFinite(megabitsPerSecond) || megabitsPerSecond < 0.0
                || !Double.isFinite(durationSeconds) || durationSeconds < 0.0) {
            throw new IllegalArgumentException("Rate and duration must be finite and non-negative.");
        }
        double bits = megabitsPerSecond * BITS_PER_MEGABIT * durationSeconds;
        return bits / BITS_PER_BYTE / BYTES_PER_GIGABYTE;
    }

    /**
     * Reserved capacities and runtime used to price one VM.
     *
     * @param vcpuCount number of virtual CPUs
     * @param ramMegabytes RAM in CloudSim MiB
     * @param storageMegabytes storage in CloudSim MiB
     * @param bandwidthMegabitsPerSecond provisioned bandwidth in Mbps
     * @param runtimeSeconds observed VM lifetime in seconds
     */
    public record VmUsage(
            int vcpuCount,
            int ramMegabytes,
            long storageMegabytes,
            long bandwidthMegabitsPerSecond,
            double runtimeSeconds) {

        /**
         * Validates reserved capacities and permits a zero-second lifetime for boundary cases.
         *
         * @param vcpuCount positive virtual CPU count
         * @param ramMegabytes positive RAM capacity in MiB
         * @param storageMegabytes positive storage capacity in MiB
         * @param bandwidthMegabitsPerSecond positive provisioned rate in Mbps
         * @param runtimeSeconds finite, non-negative VM lifetime in seconds
         * @throws IllegalArgumentException if a capacity is non-positive or runtime is invalid
         */
        public VmUsage {
            if (vcpuCount <= 0 || ramMegabytes <= 0 || storageMegabytes <= 0
                    || bandwidthMegabitsPerSecond <= 0
                    || !Double.isFinite(runtimeSeconds) || runtimeSeconds < 0.0) {
                throw new IllegalArgumentException("VM usage values must be positive and runtime finite.");
            }
        }
    }

    /**
     * Componentized VM cost result.
     *
     * @param cpuUsd CPU reservation charge in USD
     * @param memoryUsd RAM reservation charge in USD
     * @param storageUsd storage reservation charge in USD
     * @param bandwidthUsd optional bandwidth/transfer charge in USD
     */
    public record CostBreakdown(
            double cpuUsd,
            double memoryUsd,
            double storageUsd,
            OptionalDouble bandwidthUsd) {

        /**
         * Ensures all calculated components are finite and non-negative.
         *
         * @param cpuUsd CPU charge in USD
         * @param memoryUsd RAM charge in USD
         * @param storageUsd storage charge in USD
         * @param bandwidthUsd optional bandwidth charge in USD
         * @throws IllegalArgumentException if a component is invalid
         */
        public CostBreakdown {
            if (!Double.isFinite(cpuUsd) || cpuUsd < 0.0
                    || !Double.isFinite(memoryUsd) || memoryUsd < 0.0
                    || !Double.isFinite(storageUsd) || storageUsd < 0.0
                    || bandwidthUsd == null
                    || (bandwidthUsd.isPresent()
                            && (!Double.isFinite(bandwidthUsd.getAsDouble())
                                    || bandwidthUsd.getAsDouble() < 0.0))) {
                throw new IllegalArgumentException("Calculated costs must be finite and non-negative.");
            }
        }

        /**
         * Adds the measured CPU, RAM, and storage components.
         *
         * @return measured subtotal in USD, excluding bandwidth
         */
        public double measuredSubtotalUsd() {
            return cpuUsd + memoryUsd + storageUsd;
        }

        /**
         * Returns a full total only when the configured bandwidth component is available.
         *
         * @return total in USD, or empty when the selected bandwidth charge is unavailable
         */
        public OptionalDouble totalUsd() {
            return bandwidthUsd.isPresent()
                    ? OptionalDouble.of(measuredSubtotalUsd() + bandwidthUsd.getAsDouble())
                    : OptionalDouble.empty();
        }
    }
}
