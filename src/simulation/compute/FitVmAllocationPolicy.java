/**
 * File: FitVmAllocationPolicy.java
 * Package: simulation.compute
 *
 * Purpose: Adds deterministic First Fit, Best Fit, and Worst Fit VM placement to CloudSim 3.0.3.
 * Responsibilities: Filters physically eligible Hosts, ranks candidates, and delegates actual allocation/release
 * to VmAllocationPolicySimple.
 * Related components: CompanyCloudSimulation, SchedulingComparisonRunner, Host, and Vm.
 * Important dependencies: CloudSim Host.isSuitableForVm and VmAllocationPolicySimple allocation lifecycle.
 * Architecture: Compute resource-placement layer.
 */
package simulation.compute;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.Vm;
import org.cloudbus.cloudsim.VmAllocationPolicySimple;

/**
 * Deterministic VM placement strategies over the configured Host list.
 *
 * <p>First Fit tries eligible Hosts by ascending Host ID. Best/Worst Fit rank each candidate by the
 * arithmetic mean of four post-allocation remaining-capacity fractions (CPU, RAM, storage, bandwidth),
 * each weighted {@code 0.25}. Best Fit chooses the smallest score; Worst Fit chooses the largest.
 * Equal scores are broken by the lowest Host ID. CloudSim performs the final resource reservation.</p>
 */
public final class FitVmAllocationPolicy extends VmAllocationPolicySimple {

    /** Candidate selection policy used after filtering out Hosts that cannot fit a VM. */
    public enum Strategy {
        /** Select the first eligible Host in ascending Host ID order. */
        FIRST_FIT,
        /** Select the eligible Host with the smallest post-allocation residual score. */
        BEST_FIT,
        /** Select the eligible Host with the largest post-allocation residual score. */
        WORST_FIT
    }

    private static final double RESOURCE_WEIGHT = 0.25;

    private final Strategy strategy;
    private final long hostStorageCapacityMb;

    /**
     * Creates a strategy over the supplied Host inventory.
     *
     * @param hosts CloudSim Hosts whose current resources are considered for placement
     * @param strategy First Fit, Best Fit, or Worst Fit
     * @param hostStorageCapacityMb configured total storage per Host in MiB, used to normalize residual storage
     * @throws IllegalArgumentException if strategy is null or storage capacity is not positive
     */
    public FitVmAllocationPolicy(List<? extends Host> hosts, Strategy strategy, long hostStorageCapacityMb) {
        super(hosts);
        if (strategy == null) {
            throw new IllegalArgumentException("VM placement strategy must not be null.");
        }
        if (hostStorageCapacityMb <= 0) {
            throw new IllegalArgumentException("Host storage capacity must be positive.");
        }
        this.strategy = strategy;
        this.hostStorageCapacityMb = hostStorageCapacityMb;
    }

    /**
     * Attempts allocation through CloudSim after deterministic candidate ordering.
     *
     * @param vm VM to place
     * @return true only if a Host accepted the VM and CloudSim recorded the allocation
     */
    @Override
    public boolean allocateHostForVm(Vm vm) {
        List<Host> candidates = eligibleHosts(vm);
        if (strategy != Strategy.FIRST_FIT) {
            Comparator<Host> comparator = Comparator.comparingDouble(host -> fitScore(host, vm));
            if (strategy == Strategy.WORST_FIT) {
                comparator = comparator.reversed();
            }
            candidates.sort(comparator.thenComparingInt(Host::getId));
        }

        for (Host host : candidates) {
            if (super.allocateHostForVm(vm, host)) {
                return true;
            }
        }
        return false;
    }

    private List<Host> eligibleHosts(Vm vm) {
        List<Host> candidates = new ArrayList<>();
        for (Host host : getHostList()) {
            // Check physical PE shape and storage explicitly, then ask CloudSim about RAM, bandwidth,
            // MIPS, and any additional Host-level constraints.
            boolean hasPeCapacity = vm.getNumberOfPes() <= host.getNumberOfPes()
                    && vm.getCurrentRequestedMaxMips() <= host.getVmScheduler().getPeCapacity();
            boolean hasStorage = host.getStorage() >= vm.getSize();
            if (hasPeCapacity && hasStorage && host.isSuitableForVm(vm)) {
                candidates.add(host);
            }
        }
        candidates.sort(Comparator.comparingInt(Host::getId));
        return candidates;
    }

    double fitScore(Host host, Vm vm) {
        // Normalize each residual resource to its Host capacity so different units can be averaged.
        // The score is a placement heuristic, not a utilization or performance prediction.
        double remainingCpu = (host.getAvailableMips() - vm.getCurrentRequestedTotalMips())
                / host.getTotalMips();
        double remainingRam = (host.getRamProvisioner().getAvailableRam() - vm.getCurrentRequestedRam())
                / (double) host.getRam();
        double remainingStorage = (host.getStorage() - vm.getSize())
                / (double) hostStorageCapacityMb;
        double remainingBandwidth = (host.getBwProvisioner().getAvailableBw() - vm.getCurrentRequestedBw())
                / (double) host.getBw();
        return RESOURCE_WEIGHT * (remainingCpu + remainingRam + remainingStorage + remainingBandwidth);
    }

    /**
     * Returns the configured candidate ordering strategy.
     *
     * @return the policy strategy
     */
    public Strategy strategy() {
        return strategy;
    }

    /**
     * Describes the exact normalized score and deterministic tie-breaker used for fit strategies.
     *
     * @return human-readable policy definition for experiment output
     */
    public String scoreDescription() {
        return "mean of post-allocation remaining CPU, RAM, storage, and bandwidth fractions "
                + "(each weight 0.25); lower is Best Fit, higher is Worst Fit; ties use lowest Host ID";
    }
}
