/**
 * File: PricingConfiguration.java
 * Package: simulation.compute
 *
 * Purpose: Defines explicit educational unit prices for VM resource consumption.
 * Responsibilities: Validates prices and selects data-transfer or reserved-bandwidth pricing.
 * Related components: VmCostCalculator, EconomicComparisonRunner, and CloudletCostAllocator.
 * Important dependencies: Java records and a sealed pricing-model hierarchy.
 * Architecture: Compute economics/configuration layer; values are assumptions, not provider quotations.
 */
package simulation.compute;

/**
 * Immutable price assumptions used by {@link VmCostCalculator}.
 *
 * @param cpuUsdPerVcpuSecond USD per allocated vCPU-second
 * @param memoryUsdPerGibibyteHour USD per GiB-hour of reserved RAM
 * @param storageUsdPerGibibyteHour USD per GiB-hour of reserved storage
 * @param bandwidthPricing selected transfer or reserved-bandwidth charging model
 */
public record PricingConfiguration(
        double cpuUsdPerVcpuSecond,
        double memoryUsdPerGibibyteHour,
        double storageUsdPerGibibyteHour,
        BandwidthPricing bandwidthPricing) {

    /**
     * Validates all price rates and requires an explicit bandwidth model.
     *
     * @param cpuUsdPerVcpuSecond CPU price rate
     * @param memoryUsdPerGibibyteHour RAM price rate
     * @param storageUsdPerGibibyteHour storage price rate
     * @param bandwidthPricing bandwidth charging model
     * @throws IllegalArgumentException if a price is negative/non-finite or the model is absent
     */
    public PricingConfiguration {
        requirePrice(cpuUsdPerVcpuSecond, "CPU");
        requirePrice(memoryUsdPerGibibyteHour, "memory");
        requirePrice(storageUsdPerGibibyteHour, "storage");
        if (bandwidthPricing == null) {
            throw new IllegalArgumentException("Bandwidth pricing must be configured.");
        }
    }

    /**
     * Returns the academic example rates used by the comparison runners.
     *
     * <p>Rates are USD 0.00005/vCPU-second, 0.002/GiB-hour RAM,
     * 0.0001/GiB-hour storage, and 0.01/decimal-GB transferred.</p>
     *
     * @return immutable educational pricing assumptions
     */
    public static PricingConfiguration educationalDefaults() {
        return new PricingConfiguration(
                0.00005,
                0.002,
                0.0001,
                new DataTransferPricing(0.01));
    }

    private static void requirePrice(double price, String component) {
        if (!Double.isFinite(price) || price < 0.0) {
            throw new IllegalArgumentException(component + " price must be finite and non-negative.");
        }
    }

    /**
     * Selects whether bandwidth is charged by measured transfer or reserved capacity.
     *
     * <p>These policies are mutually exclusive: transfer pricing needs a measured decimal-GB
     * volume, while reserved pricing uses provisioned Mbps and VM runtime.</p>
     */
    public sealed interface BandwidthPricing
            permits DataTransferPricing, ReservedBandwidthPricing {
    }

    /**
     * Charges measured transferred decimal gigabytes.
     *
     * @param usdPerGigabyteTransferred USD per decimal GB actually transferred
     */
    public record DataTransferPricing(double usdPerGigabyteTransferred) implements BandwidthPricing {
        /** Rejects a negative or non-finite per-GB rate. */
        public DataTransferPricing {
            requirePrice(usdPerGigabyteTransferred, "data transfer");
        }
    }

    /**
     * Charges provisioned bandwidth for the VM runtime instead of measured data.
     *
     * @param usdPerGbpsHour USD per reserved Gbps-hour
     */
    public record ReservedBandwidthPricing(double usdPerGbpsHour) implements BandwidthPricing {
        /** Rejects a negative or non-finite per-Gbps-hour rate. */
        public ReservedBandwidthPricing {
            requirePrice(usdPerGbpsHour, "reserved bandwidth");
        }
    }
}
