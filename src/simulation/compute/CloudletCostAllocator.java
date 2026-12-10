/**
 * File: CloudletCostAllocator.java
 * Package: simulation.compute
 *
 * Purpose: Allocates each VM's CPU reservation cost among its executed Cloudlets.
 * Responsibilities: Aggregates actual CPU seconds per VM and proportionally distributes the VM CPU charge.
 * Related components: VmCostCalculator, CompanyCloudSimulation, EconomicComparisonRunner, and CloudletCsvExporter.
 * Important dependencies: Java OptionalDouble preserves unavailable allocations without inventing zero costs.
 * Architecture: Compute cost-allocation layer; RAM and storage remain at VM/experiment level.
 */
package simulation.compute;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * Allocates VM CPU cost using CloudSim-reported Cloudlet CPU execution seconds.
 *
 * <p>For Cloudlet {@code i} on VM {@code v}, allocation is
 * {@code VM_CPU_Cost(v) × CPU_Time(i) / Σ CPU_Time(j)} for all Cloudlets {@code j} on {@code v}.
 * The final positive-time Cloudlet receives the remaining fractional precision so floating-point
 * rounding cannot leave a small unreconciled VM balance. Missing measurements or a zero-time
 * denominator produce an unavailable value.</p>
 */
public final class CloudletCostAllocator {

    /** Prevents construction of this stateless allocation utility. */
    private CloudletCostAllocator() {
    }

    /**
     * Distributes each VM's CPU charge across its Cloudlets in proportion to actual CPU time.
     *
     * @param cloudlets unique Cloudlet ID, executing VM ID, and CPU seconds; negative time marks unavailable
     * @param cpuCostByVmUsd VM ID to non-negative CPU cost in USD
     * @return Cloudlet ID to allocated USD amount, or empty when cost/time cannot be allocated
     * @throws IllegalArgumentException if an input is null, IDs repeat, or VM cost is invalid
     */
    public static Map<Integer, OptionalDouble> allocateCpuCosts(
            List<CloudletCpuUsage> cloudlets,
            Map<Integer, Double> cpuCostByVmUsd) {
        if (cloudlets == null || cpuCostByVmUsd == null) {
            throw new IllegalArgumentException("Cloudlet usage and VM CPU costs are required.");
        }

        // Build a VM-scoped denominator so Cloudlets on different VMs cannot share a cost pool.
        Map<Integer, Double> cpuTimeByVm = new LinkedHashMap<>();
        Map<Integer, Boolean> cloudletIds = new LinkedHashMap<>();
        for (CloudletCpuUsage cloudlet : cloudlets) {
            if (cloudlet == null || cloudletIds.putIfAbsent(cloudlet.cloudletId(), Boolean.TRUE) != null) {
                throw new IllegalArgumentException("Cloudlet usage records must be non-null with unique IDs.");
            }
            if (cloudlet.actualCpuTimeSeconds() >= 0.0) {
                cpuTimeByVm.merge(cloudlet.vmId(), cloudlet.actualCpuTimeSeconds(), Double::sum);
            }
        }
        for (Map.Entry<Integer, Double> entry : cpuCostByVmUsd.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null
                    || !Double.isFinite(entry.getValue()) || entry.getValue() < 0.0) {
                throw new IllegalArgumentException("VM CPU costs must be finite and non-negative.");
            }
        }

        Map<Integer, OptionalDouble> allocations = new LinkedHashMap<>();
        Map<Integer, List<CloudletCpuUsage>> cloudletsByVm = new LinkedHashMap<>();
        for (CloudletCpuUsage cloudlet : cloudlets) {
            cloudletsByVm.computeIfAbsent(cloudlet.vmId(), ignored -> new ArrayList<>()).add(cloudlet);
        }

        for (Map.Entry<Integer, List<CloudletCpuUsage>> entry : cloudletsByVm.entrySet()) {
            int vmId = entry.getKey();
            Double vmCpuCost = cpuCostByVmUsd.get(vmId);
            double vmCpuTime = cpuTimeByVm.getOrDefault(vmId, 0.0);
            List<CloudletCpuUsage> vmCloudlets = entry.getValue();
            int lastPositiveTimeIndex = -1;
            for (int index = 0; index < vmCloudlets.size(); index++) {
                if (vmCloudlets.get(index).actualCpuTimeSeconds() > 0.0) {
                    lastPositiveTimeIndex = index;
                }
            }

            double allocatedSoFar = 0.0;
            for (int index = 0; index < vmCloudlets.size(); index++) {
                CloudletCpuUsage cloudlet = vmCloudlets.get(index);
                double cpuTime = cloudlet.actualCpuTimeSeconds();
                if (vmCpuCost == null || cpuTime < 0.0 || vmCpuTime <= 0.0) {
                    allocations.put(cloudlet.cloudletId(), OptionalDouble.empty());
                } else if (cpuTime == 0.0) {
                    allocations.put(cloudlet.cloudletId(), OptionalDouble.of(0.0));
                } else {
                    // Bound each proportional share by the remaining cost; assign the residual last.
                    double remainingCost = Math.max(0.0, vmCpuCost - allocatedSoFar);
                    double share = index == lastPositiveTimeIndex
                            ? remainingCost
                            : Math.min(remainingCost, vmCpuCost * (cpuTime / vmCpuTime));
                    allocations.put(cloudlet.cloudletId(), OptionalDouble.of(share));
                    allocatedSoFar += share;
                }
            }
        }
        return Map.copyOf(allocations);
    }

    /**
     * Minimal CPU evidence needed for proportional allocation.
     *
     * @param cloudletId Cloudlet identifier
     * @param vmId actual VM identifier, or -1 when unavailable
     * @param actualCpuTimeSeconds actual execution CPU seconds, or -1 when unavailable
     */
    public record CloudletCpuUsage(int cloudletId, int vmId, double actualCpuTimeSeconds) {
        /**
         * Validates IDs and the explicit unavailable sentinel.
         *
         * @param cloudletId non-negative Cloudlet ID
         * @param vmId actual VM ID or -1 when unavailable
         * @param actualCpuTimeSeconds finite CPU seconds or -1 when unavailable
         * @throws IllegalArgumentException if a value falls outside the supported range
         */
        public CloudletCpuUsage {
            if (cloudletId < 0 || vmId < -1 || !Double.isFinite(actualCpuTimeSeconds)
                    || actualCpuTimeSeconds < -1.0) {
                throw new IllegalArgumentException("Cloudlet CPU usage values are invalid.");
            }
        }
    }
}
