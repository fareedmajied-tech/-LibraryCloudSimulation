/**
 * File: EconomicComparisonRunner.java
 * Package: simulation.compute
 *
 * Purpose: Compares Economy, Balanced, and Performance VM profiles on the same physical infrastructure/workload.
 * Responsibilities: Initializes a fresh simulation per profile, verifies resource compatibility, records actual
 * VM lifetimes, computes educational cost components, reconciles Cloudlet CPU allocations, and compares outcomes.
 * Related components: CompanyCloudSimulation, PricingConfiguration, VmCostCalculator, and CloudletCostAllocator.
 * Important dependencies: CloudSim 3.0.3 Datacenter/Broker/Host/VM/Cloudlet APIs and Java OptionalDouble.
 * Architecture: Compute economics experiment runner; it reuses rather than duplicates the baseline workload.
 */
package simulation.compute;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.nio.file.Path;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import org.cloudbus.cloudsim.Cloudlet;
import org.cloudbus.cloudsim.CloudletSchedulerTimeShared;
import org.cloudbus.cloudsim.Datacenter;
import org.cloudbus.cloudsim.DatacenterBroker;
import org.cloudbus.cloudsim.DatacenterCharacteristics;
import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.Log;
import org.cloudbus.cloudsim.Vm;
import org.cloudbus.cloudsim.VmAllocationPolicySimple;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEvent;

import simulation.io.CsvReportWriter;
/**
 * Runs three controlled cost experiments while holding Hosts, workload, mappings, and schedulers constant.
 *
 * <p>Only the VM resource profile changes. The selected bandwidth model prices reserved capacity
 * using an explicitly derived educational rate; it does not claim to measure transferred bytes.</p>
 */
public final class EconomicComparisonRunner {

    private static final double COMPARISON_TOLERANCE = 1.0e-9;
    private static final String VMM = "Xen";

    /** Prevents construction of this executable experiment runner. */
    private EconomicComparisonRunner() {
    }

    /**
     * Executes the three VM-profile scenarios and verifies pricing, capacity, and cost reconciliation.
     *
     * @param args unused command-line arguments
     * @throws Exception if CloudSim rejects experiment Datacenter or Broker creation
     * @throws IllegalStateException if a workload, resource, metric, or cost invariant fails
     */
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);
        Log.setDisabled(true);

        CompanyCloudSimulation.SimulationConfig physicalConfig =
                CompanyCloudSimulation.SimulationConfig.defaults();
        physicalConfig.validate();
        PricingConfiguration pricing = PricingConfiguration.educationalReservedBandwidthDefaults();
        List<VmScenario> scenarios = List.of(
                new VmScenario("Economy", new VmProfile("Economy", 1, 2_000.0, 2, 50, 500)),
                new VmScenario("Balanced", new VmProfile("Balanced", 2, 2_500.0, 4, 100, 1_000)),
                new VmScenario("Performance", new VmProfile("Performance", 4, 2_500.0, 8, 200, 2_000)));

        printHeader(physicalConfig, pricing);
        verifyPricingFormulas(pricing);
        List<ScenarioResult> results = new ArrayList<>();
        List<WorkloadEntry> referenceWorkload = null;
        for (VmScenario scenario : scenarios) {
            CompatibilityReport compatibility = checkCompatibility(physicalConfig, scenario.profile());
            printCompatibility(scenario, compatibility);
            ScenarioResult result = runScenario(physicalConfig, scenario, pricing);
            if (referenceWorkload == null) {
                referenceWorkload = result.workload();
            } else {
                require(referenceWorkload.equals(result.workload()),
                        "Scenario workload differs from the first experiment.");
            }
            require(result.pricing().equals(pricing),
                    "A scenario did not use the shared pricing configuration.");
            verifyResourceSafety(result, physicalConfig);
            verifyCostReconciliation(result);
            printScenario(result, physicalConfig);
            results.add(result);
        }

        exportScenarioCsv(results);
        printEconomicComparison(results);
        printLimitations();
    }

    private static void exportScenarioCsv(List<ScenarioResult> results) {
        List<String> header = List.of(
                "Scenario", "VMsRequested", "VMsCreated", "CloudletsSubmitted",
                "CloudletsSuccessful", "CloudletsFailed", "AverageExecutionSeconds",
                "AverageWaitingSeconds", "MakespanSeconds", "CpuCostUSD", "RamCostUSD",
                "StorageCostUSD", "ReservedBandwidthEstimateUSD", "MeasuredSubtotalUSD",
                "ModeledTotalEstimateUSD");
        List<List<String>> rows = results.stream()
                .map(result -> List.of(
                        result.scenario().name(),
                        Integer.toString(result.requestedVms()),
                        Integer.toString(result.createdVms()),
                        Integer.toString(result.submittedCloudlets()),
                        Integer.toString(result.completedCloudlets()),
                        Integer.toString(result.failedCloudlets()),
                        formatOptional(result.metrics().averageExecutionSeconds()),
                        formatOptional(result.metrics().averageWaitingSeconds()),
                        formatOptional(result.metrics().makespanSeconds()),
                        money(result.aggregateCost().cpuUsd()),
                        money(result.aggregateCost().memoryUsd()),
                        money(result.aggregateCost().storageUsd()),
                        formatOptional(result.aggregateCost().bandwidthUsd()),
                        money(result.aggregateCost().measuredSubtotalUsd()),
                        formatOptional(result.aggregateCost().fullTotalUsd())))
                .toList();
        try {
            CsvReportWriter.ExportSummary summary = CsvReportWriter.write(
                    CsvReportWriter.OUTPUT_DIRECTORY.resolve("afaq_waei_economic_comparison.csv"),
                    header,
                    rows);
            System.out.printf("[CSV PASS] Economic comparison: %s (%d scenario rows)%n",
                    summary.outputPath(), summary.exportedRows());
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write the economic comparison CSV.", exception);
        }
    }

    private static void printHeader(
            CompanyCloudSimulation.SimulationConfig physicalConfig,
            PricingConfiguration pricing) {
        System.out.println("==================================================");
        System.out.println("AFAQ WAEI CLOUD COST ANALYSIS");
        System.out.println("CloudSim Version: 3.0.3");
        System.out.println("==================================================");
        System.out.println("DEPENDENCY AUDIT");
        System.out.println("- Requirement 3 Host, VM, Cloudlet, and workload factories are present and reused.");
        System.out.println("- Requirement 4 placement and scheduling source is present; its separate runtime suite "
                + "has not been verified by this cost run.");
        System.out.println("- Physical Host configuration and the existing network topology are unchanged.");
        System.out.println();
        System.out.println("EXPERIMENT CONTROLS");
        System.out.printf("Hosts: %d | PEs/Host: %d | MIPS/Host: %.0f | MIPS/PE: %.0f%n",
                physicalConfig.hostCount(),
                physicalConfig.hostPes(),
                physicalConfig.hostMips(),
                physicalConfig.hostMips() / physicalConfig.hostPes());
        System.out.printf("Host RAM: %,d MiB | Storage: %,d MiB | Bandwidth: %,d Mbps%n",
                physicalConfig.hostRamMb(),
                physicalConfig.hostStorageMb(),
                physicalConfig.hostBandwidthMbps());
        System.out.printf("Workload: %d VMs | %d Cloudlets | Cloudlet PE demand: %d | "
                        + "lengths: %,d / %,d / %,d MI%n",
                physicalConfig.vmCount(),
                CompanyCloudSimulation.TEAM_NAMES.length * 3,
                physicalConfig.cloudletPes(),
                physicalConfig.lightCloudletLengthMi(),
                physicalConfig.mediumCloudletLengthMi(),
                physicalConfig.heavyCloudletLengthMi());
        System.out.println("VM placement: First Fit | Cloudlet scheduler: TimeShared");
        System.out.println("Only VM profile changes between scenarios; each run initializes CloudSim afresh.");
        System.out.println();
        System.out.println("PRICING ASSUMPTIONS (HYPOTHETICAL EDUCATIONAL PRICES; NOT MARKET QUOTATIONS)");
        System.out.printf("CPU: $%.8f / vCPU-second | RAM: $%.6f / GiB-hour | "
                        + "Storage: $%.6f / GiB-hour%n",
                pricing.cpuUsdPerVcpuSecond(),
                pricing.memoryUsdPerGibibyteHour(),
                pricing.storageUsdPerGibibyteHour());
        if (pricing.bandwidthPricing() instanceof PricingConfiguration.DataTransferPricing transfer) {
            System.out.printf("Data transfer: $%.6f / decimal GB transferred; actual transfer is not measured.%n",
                    transfer.usdPerGigabyteTransferred());
        } else if (pricing.bandwidthPricing()
                instanceof PricingConfiguration.ReservedBandwidthPricing reserved) {
            double transferRate = reserved.usdPerGbpsHour()
                    / PricingConfiguration.DECIMAL_GIGABYTES_PER_GIGABPS_HOUR;
            System.out.printf("Reserved bandwidth: $%.6f / Gbps-hour, derived from $%.6f / decimal GB "
                            + "x %.0f GB per Gbps-hour at full utilization.%n",
                    reserved.usdPerGbpsHour(),
                    transferRate,
                    PricingConfiguration.DECIMAL_GIGABYTES_PER_GIGABPS_HOUR);
        }
        System.out.println("RAM/storage: CloudSim MiB -> GiB using 1,024 MiB/GiB.");
        System.out.println("Network transfer GB, if measured: decimal GB using 1,000,000,000 bytes/GB.");
        System.out.println("Reserved-capacity charges price provisioned Mbps for VM lifetime; they are not measured traffic.");
        System.out.println();
    }

    /**
     * Checks unit conversions and cost equations against a one-hour illustrative VM.
     *
     * <p>At defaults, one vCPU, 2 GiB RAM, 50 GiB storage, and one hour cost
     * 0.18 + 0.004 + 0.005 = USD 0.189 before transfer. Two measured decimal GB add
     * USD 0.02. These assertions are examples, not experiment output.</p>
     *
     * @param pricing rates being verified
     * @throws IllegalStateException if a formula or unit conversion differs from the expected example
     */
    private static void verifyPricingFormulas(PricingConfiguration pricing) {
        VmCostCalculator calculator = new VmCostCalculator();
        VmCostCalculator.VmUsage oneHourUsage =
                new VmCostCalculator.VmUsage(1, 2_048, 51_200, 500, 3_600.0);
        PricingConfiguration transferPricing = PricingConfiguration.educationalDefaults();
        VmCostCalculator.CostBreakdown measured = calculator.calculate(
                oneHourUsage, transferPricing, OptionalDouble.empty());
        assertNear("Known CPU cost", 0.18, measured.cpuUsd());
        assertNear("Known memory cost", 0.004, measured.memoryUsd());
        assertNear("Known storage cost", 0.005, measured.storageUsd());
        assertNear("Known subtotal", 0.189, measured.measuredSubtotalUsd());
        require(measured.bandwidthUsd().isEmpty() && measured.totalUsd().isEmpty(),
                "Unmeasured data transfer must not become a zero-valued full cost.");

        VmCostCalculator.CostBreakdown transferExample = calculator.calculate(
                oneHourUsage, transferPricing, OptionalDouble.of(2.0));
        assertNear("Known data-transfer cost", 0.02, transferExample.bandwidthUsd().orElseThrow());
        assertNear("Known full cost", 0.209, transferExample.totalUsd().orElseThrow());
        VmCostCalculator.CostBreakdown reservedExample = calculator.calculate(
                oneHourUsage, pricing, OptionalDouble.empty());
        PricingConfiguration.ReservedBandwidthPricing reservedPricing =
                (PricingConfiguration.ReservedBandwidthPricing) pricing.bandwidthPricing();
        assertNear("Derived reserved-bandwidth rate", 4.50, reservedPricing.usdPerGbpsHour());
        assertNear("Known reserved-bandwidth cost", 2.25, reservedExample.bandwidthUsd().orElseThrow());
        assertNear("Known reserved-capacity total", 2.439, reservedExample.totalUsd().orElseThrow());
        assertNear("Decimal GB per Gbps-hour", 450.0,
                PricingConfiguration.DECIMAL_GIGABYTES_PER_GIGABPS_HOUR);
        assertNear("MiB to GiB conversion", 50.0,
                oneHourUsage.storageMegabytes() / VmCostCalculator.MEBIBYTES_PER_GIBIBYTE);
        assertNear("Seconds to hours conversion", 1.0, oneHourUsage.runtimeSeconds() / 3_600.0);
        assertNear("vCPU-seconds conversion", 3_600.0,
                oneHourUsage.vcpuCount() * oneHourUsage.runtimeSeconds());
        assertNear("Mbps-duration to decimal-GB conversion", 3.6,
                VmCostCalculator.convertMbpsDurationToGigabytes(8.0, 3_600.0));
        System.out.println("[PASS] Formula and unit-conversion examples: CPU, RAM, storage, measured transfer, "
                + "reserved bandwidth, MiB/GiB, seconds/hours, vCPU-seconds, Mbps/GB.");
        System.out.println("[PASS] Formula test values are illustrative only; they are not experiment results.");
    }

    /**
     * Checks per-VM and aggregate CPU/PE, RAM, storage, and bandwidth demand against Host capacity.
     *
     * <p>This is a resource-sum compatibility screen; the allocation policy subsequently performs
     * actual per-Host placement checks.</p>
     *
     * @param config unchanged physical Host configuration
     * @param profile VM resource profile under test
     * @return compatibility result with a diagnostic for each exceeded limit
     */
    private static CompatibilityReport checkCompatibility(
            CompanyCloudSimulation.SimulationConfig config,
            VmProfile profile) {
        List<String> failures = new ArrayList<>();
        // Check a VM against one Host, then compare aggregate demand against the full Host pool.
        double hostMipsPerPe = config.hostMips() / config.hostPes();
        long vmCpuMips = Math.round(profile.vcpus() * profile.mipsPerVcpu());
        long vmRamMb = profile.ramMegabytes();
        long vmStorageMb = profile.storageMegabytes();

        checkLimit(failures, "vCPU count per VM", profile.vcpus(), config.hostPes());
        checkLimit(failures, "MIPS per VM PE", profile.mipsPerVcpu(), hostMipsPerPe);
        checkLimit(failures, "total MIPS per VM", vmCpuMips, config.hostMips());
        checkLimit(failures, "RAM per VM (MiB)", vmRamMb, config.hostRamMb());
        checkLimit(failures, "Storage per VM (MiB)", vmStorageMb, config.hostStorageMb());
        checkLimit(failures, "Bandwidth per VM (Mbps)",
                profile.bandwidthMbps(), config.hostBandwidthMbps());

        int vmCount = config.vmCount();
        checkLimit(failures, "total vCPUs", (long) profile.vcpus() * vmCount,
                (long) config.hostPes() * config.hostCount());
        checkLimit(failures, "total CPU MIPS", vmCpuMips * vmCount,
                Math.round(config.hostMips() * config.hostCount()));
        checkLimit(failures, "total RAM (MiB)", vmRamMb * vmCount,
                (long) config.hostRamMb() * config.hostCount());
        checkLimit(failures, "total storage (MiB)", vmStorageMb * vmCount,
                config.hostStorageMb() * config.hostCount());
        checkLimit(failures, "total bandwidth (Mbps)",
                profile.bandwidthMbps() * vmCount,
                config.hostBandwidthMbps() * config.hostCount());
        return new CompatibilityReport(failures.isEmpty(), List.copyOf(failures));
    }

    private static void checkLimit(List<String> failures, String label, double requested, double capacity) {
        if (requested > capacity) {
            failures.add(String.format(Locale.US, "%s requires %.3f; capacity is %.3f",
                    label, requested, capacity));
        }
    }

    private static void printCompatibility(VmScenario scenario, CompatibilityReport report) {
        System.out.printf("%nSCENARIO: %s | CONFIGURATION COMPATIBILITY%n", scenario.name());
        System.out.printf("vCPU: %d x %.0f MIPS | RAM: %d GiB | Storage: %d GiB | Bandwidth: %d Mbps%n",
                scenario.profile().vcpus(),
                scenario.profile().mipsPerVcpu(),
                scenario.profile().ramGibibytes(),
                scenario.profile().storageGibibytes(),
                scenario.profile().bandwidthMbps());
        if (report.compatible()) {
            System.out.println("[PASS] Per-VM and aggregate CPU, RAM, storage, and bandwidth fit the "
                    + "unchanged Host capacities.");
        } else {
            System.out.println("[FAIL] Profile is not compatible with the configured infrastructure:");
            report.failures().forEach(failure -> System.out.println("  - " + failure));
        }
    }

    /**
     * Runs exactly one fresh CloudSim simulation for a single VM profile.
     *
     * <p>Reuses the baseline Cloudlet factory and explicit bindings, then captures actual broker
     * results and VM lifecycle data before calculating costs and metrics.</p>
     *
     * @param physicalConfig unchanged physical Host and workload settings
     * @param scenario VM profile and display name
     * @param pricing shared educational pricing assumptions
     * @return immutable result and evidence for this scenario
     * @throws Exception if CloudSim rejects Datacenter or Broker initialization
     * @throws IllegalStateException if expected workload/VM mapping checks fail
     */
    private static ScenarioResult runScenario(
            CompanyCloudSimulation.SimulationConfig physicalConfig,
            VmScenario scenario,
            PricingConfiguration pricing) throws Exception {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(2026, Calendar.JANUARY, 1, 0, 0, 0);
        CloudSim.init(1, calendar, false);

        List<Host> hosts = CompanyCloudSimulation.createHosts(physicalConfig);
        EconomicFirstFitAllocationPolicy allocationPolicy =
                new EconomicFirstFitAllocationPolicy(hosts, physicalConfig.hostStorageMb());
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86", "Linux", VMM, hosts, 10.0, 0.01, 0.05, 0.001, 0.0);
        LifecycleDatacenter datacenter = new LifecycleDatacenter(
                "EconomicDatacenter-" + scenario.name(),
                characteristics,
                allocationPolicy,
                new ArrayList<>(),
                0.0);
        EconomicBroker broker = new EconomicBroker("EconomicBroker-" + scenario.name(), hosts, physicalConfig);

        List<Vm> requestedVms = createScenarioVms(physicalConfig, scenario.profile(), broker.getId());
        List<Cloudlet> cloudlets = CompanyCloudSimulation.createCloudlets(physicalConfig, broker.getId());
        Map<Integer, CompanyCloudSimulation.CloudletAssignment> assignments =
                CompanyCloudSimulation.createCloudletAssignments();
        List<WorkloadEntry> workload = cloudlets.stream()
                .map(cloudlet -> new WorkloadEntry(
                        cloudlet.getCloudletId(),
                        cloudlet.getCloudletLength(),
                        cloudlet.getNumberOfPes(),
                        cloudlet.getCloudletFileSize(),
                        cloudlet.getCloudletOutputSize(),
                        cloudlet.getVmId()))
                .toList();
        require(cloudlets.size() == CompanyCloudSimulation.TEAM_NAMES.length * 3,
                "Unexpected Cloudlet count in the shared workload.");
        require(assignments.size() == cloudlets.size(),
                "The shared Cloudlet-to-VM assignment set is incomplete.");
        for (Cloudlet cloudlet : cloudlets) {
            CompanyCloudSimulation.CloudletAssignment assignment =
                    assignments.get(cloudlet.getCloudletId());
            require(assignment != null && assignment.vmId() == cloudlet.getVmId(),
                    "A shared Cloudlet mapping changed.");
        }

        broker.submitVmList(requestedVms);
        broker.submitCloudletList(cloudlets);
        for (Cloudlet cloudlet : cloudlets) {
            broker.bindCloudletToVm(
                    cloudlet.getCloudletId(),
                    assignments.get(cloudlet.getCloudletId()).vmId());
        }

        System.out.printf("%n[RUN] %s | fresh CloudSim initialization | First Fit | TimeShared%n",
                scenario.name());
        double simulationEndSeconds = CloudSim.startSimulation();
        CloudSim.stopSimulation();

        List<Vm> createdVms = broker.createdVmSnapshot();
        List<Cloudlet> receivedCloudlets = List.copyOf(broker.getCloudletReceivedList());
        Map<Integer, Integer> vmHostIds = broker.vmHostIds();
        Map<Integer, HostSnapshot> hostSnapshots = broker.hostSnapshots();
        List<CloudletResult> cloudletResults = collectCloudletResults(cloudlets, receivedCloudlets);
        List<VmCostRecord> vmCosts = calculateVmCosts(
                requestedVms,
                createdVms,
                vmHostIds,
                datacenter.vmCreationTimes(),
                datacenter.vmDestructionTimes(),
                pricing);
        Metrics metrics = calculateMetrics(cloudletResults, simulationEndSeconds);
        AggregateCost aggregateCost = aggregateCosts(vmCosts, requestedVms.size(), createdVms.size());

        return new ScenarioResult(
                scenario,
                pricing,
                workload,
                Map.copyOf(vmHostIds),
                Map.copyOf(hostSnapshots),
                List.copyOf(vmCosts),
                List.copyOf(cloudletResults),
                requestedVms.size(),
                cloudlets.size(),
                (int) receivedCloudlets.stream()
                        .filter(cloudlet -> cloudlet.getCloudletStatus() == Cloudlet.SUCCESS)
                        .count(),
                cloudlets.size() - (int) receivedCloudlets.stream()
                        .filter(cloudlet -> cloudlet.getCloudletStatus() == Cloudlet.SUCCESS)
                        .count(),
                createdVms.size(),
                metrics,
                aggregateCost);
    }

    /**
     * Builds the scenario's VMs using the profile's per-vCPU MIPS and resource reservations.
     *
     * @param physicalConfig shared VM count and IDs
     * @param profile CPU/RAM/storage/bandwidth profile
     * @param brokerId CloudSim owner ID
     * @return VMs using CloudletSchedulerTimeShared
     */
    private static List<Vm> createScenarioVms(
            CompanyCloudSimulation.SimulationConfig physicalConfig,
            VmProfile profile,
            int brokerId) {
        List<Vm> vms = new ArrayList<>();
        for (int vmId = 1; vmId <= physicalConfig.vmCount(); vmId++) {
            vms.add(new Vm(
                    vmId,
                    brokerId,
                    profile.mipsPerVcpu(),
                    profile.vcpus(),
                    profile.ramMegabytes(),
                    profile.bandwidthMbps(),
                    profile.storageMegabytes(),
                    VMM,
                    new CloudletSchedulerTimeShared()));
        }
        return vms;
    }

    private static List<CloudletResult> collectCloudletResults(
            List<Cloudlet> submitted,
            List<Cloudlet> received) {
        Map<Integer, Cloudlet> byId = new HashMap<>();
        for (Cloudlet cloudlet : received) {
            require(byId.putIfAbsent(cloudlet.getCloudletId(), cloudlet) == null,
                    "Duplicate Cloudlet result: " + cloudlet.getCloudletId());
        }

        List<CloudletResult> results = new ArrayList<>();
        for (Cloudlet request : submitted) {
            Cloudlet result = byId.get(request.getCloudletId());
            if (result == null) {
                results.add(new CloudletResult(
                        request.getCloudletId(),
                        request.getVmId(),
                        "NOT_RETURNED",
                        -1.0,
                        -1.0,
                        -1.0,
                        -1.0,
                        -1.0));
            } else {
                results.add(new CloudletResult(
                        result.getCloudletId(),
                        result.getVmId(),
                        result.getCloudletStatusString(),
                        result.getSubmissionTime(),
                        result.getExecStartTime(),
                        result.getFinishTime(),
                        result.getActualCPUTime(),
                        result.getWaitingTime()));
            }
        }
        return results;
    }

    /**
     * Computes per-VM costs from actual create/destroy event timestamps.
     *
     * @param requestedVms submitted VM definitions
     * @param createdVms VMs CloudSim actually created
     * @param vmHostIds actual VM-to-Host mapping
     * @param creationTimes VM creation times in seconds
     * @param destructionTimes VM destruction times in seconds
     * @param pricing unit prices
     * @return VM-level cost records; invalid lifecycle data yields unavailable costs
     */
    private static List<VmCostRecord> calculateVmCosts(
            List<Vm> requestedVms,
            List<Vm> createdVms,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, Double> creationTimes,
            Map<Integer, Double> destructionTimes,
            PricingConfiguration pricing) {
        Map<Integer, Vm> requestedById = requestedVms.stream()
                .collect(Collectors.toMap(Vm::getId, vm -> vm));
        List<VmCostRecord> costs = new ArrayList<>();
        VmCostCalculator calculator = new VmCostCalculator();
        for (Vm vm : createdVms) {
            Double createdAt = creationTimes.get(vm.getId());
            Double destroyedAt = destructionTimes.get(vm.getId());
            if (createdAt == null || destroyedAt == null || destroyedAt < createdAt) {
                costs.add(new VmCostRecord(
                        vm.getId(),
                        vmHostIds.getOrDefault(vm.getId(), -1),
                        vm.getNumberOfPes(),
                        vm.getMips(),
                        vm.getRam(),
                        vm.getSize(),
                        vm.getBw(),
                        OptionalDouble.empty(),
                        null));
                continue;
            }
            VmCostCalculator.VmUsage usage = new VmCostCalculator.VmUsage(
                    vm.getNumberOfPes(),
                    vm.getRam(),
                    vm.getSize(),
                    vm.getBw(),
                    destroyedAt - createdAt);
            VmCostCalculator.CostBreakdown breakdown = calculator.calculate(
                    usage, pricing, OptionalDouble.empty());
            costs.add(new VmCostRecord(
                    vm.getId(),
                    vmHostIds.getOrDefault(vm.getId(), -1),
                    vm.getNumberOfPes(),
                    vm.getMips(),
                    vm.getRam(),
                    vm.getSize(),
                    vm.getBw(),
                    OptionalDouble.of(destroyedAt - createdAt),
                    breakdown));
        }
        require(createdVms.stream().allMatch(vm -> requestedById.containsKey(vm.getId())),
                "CloudSim reported a created VM that was not requested.");
        return costs;
    }

    /**
     * Calculates metrics from successful Cloudlets only.
     *
     * <p>Average execution/waiting are arithmetic means in seconds. Makespan is
     * {@code max(finishTime) - min(resourceSubmissionTime)}. Empty completion sets produce
     * unavailable metrics rather than fabricated zeros.</p>
     *
     * @param cloudlets collected result records
     * @param simulationEndSeconds CloudSim end clock in seconds
     * @return aggregate timing metrics
     */
    private static Metrics calculateMetrics(
            List<CloudletResult> cloudlets,
            double simulationEndSeconds) {
        List<CloudletResult> completed = cloudlets.stream()
                .filter(cloudlet -> "Success".equals(cloudlet.status()))
                .toList();
        if (completed.isEmpty()) {
            return new Metrics(
                    OptionalDouble.empty(),
                    OptionalDouble.empty(),
                    OptionalDouble.empty(),
                    simulationEndSeconds);
        }
        double averageExecution = completed.stream()
                .mapToDouble(CloudletResult::cpuTimeSeconds)
                .average()
                .orElseThrow();
        double averageWaiting = completed.stream()
                .mapToDouble(CloudletResult::waitingSeconds)
                .average()
                .orElseThrow();
        double minSubmission = completed.stream()
                .mapToDouble(CloudletResult::submissionTimeSeconds)
                .min()
                .orElseThrow();
        double maxFinish = completed.stream()
                .mapToDouble(CloudletResult::finishTimeSeconds)
                .max()
                .orElseThrow();
        return new Metrics(
                OptionalDouble.of(averageExecution),
                OptionalDouble.of(averageWaiting),
                OptionalDouble.of(maxFinish - minSubmission),
                simulationEndSeconds);
    }

    /**
     * Aggregates measured components and exposes a full total only when coverage is complete.
     *
     * @param vmCosts per-created-VM cost records
     * @param requestedVmCount requested VM count
     * @param createdVmCount actual created VM count
     * @return component subtotal and optional total including the selected bandwidth model
     */
    private static AggregateCost aggregateCosts(
            List<VmCostRecord> vmCosts,
            int requestedVmCount,
            int createdVmCount) {
        List<VmCostCalculator.CostBreakdown> completeBreakdowns = vmCosts.stream()
                .map(VmCostRecord::breakdown)
                .filter(java.util.Objects::nonNull)
                .toList();
        double cpu = completeBreakdowns.stream().mapToDouble(VmCostCalculator.CostBreakdown::cpuUsd).sum();
        double memory = completeBreakdowns.stream().mapToDouble(VmCostCalculator.CostBreakdown::memoryUsd).sum();
        double storage = completeBreakdowns.stream().mapToDouble(VmCostCalculator.CostBreakdown::storageUsd).sum();
        boolean runtimeCoverageComplete = completeBreakdowns.size() == createdVmCount;
        boolean allocationComplete = createdVmCount == requestedVmCount;
        boolean bandwidthComplete = runtimeCoverageComplete
                && completeBreakdowns.stream().allMatch(cost -> cost.bandwidthUsd().isPresent());
        double bandwidth = bandwidthComplete
                ? completeBreakdowns.stream()
                        .mapToDouble(cost -> cost.bandwidthUsd().orElseThrow())
                        .sum()
                : 0.0;
        OptionalDouble total = allocationComplete && runtimeCoverageComplete && bandwidthComplete
                ? OptionalDouble.of(cpu + memory + storage + bandwidth)
                : OptionalDouble.empty();
        return new AggregateCost(
                cpu,
                memory,
                storage,
                bandwidthComplete ? OptionalDouble.of(bandwidth) : OptionalDouble.empty(),
                cpu + memory + storage,
                vmCosts.stream().filter(cost -> cost.breakdown() != null).count(),
                total);
    }

    private static void verifyResourceSafety(
            ScenarioResult result,
            CompanyCloudSimulation.SimulationConfig config) {
        for (HostSnapshot host : result.hosts().values()) {
            require(host.cpuAllocatedMips() >= -COMPARISON_TOLERANCE
                            && host.cpuAllocatedMips() <= host.cpuCapacityMips() + COMPARISON_TOLERANCE,
                    result.scenario().name() + " exceeded Host CPU capacity on Host " + host.hostId());
            require(host.ramAllocatedMb() >= 0 && host.ramAllocatedMb() <= host.ramCapacityMb(),
                    result.scenario().name() + " exceeded Host RAM capacity on Host " + host.hostId());
            require(host.storageAllocatedMb() >= 0
                            && host.storageAllocatedMb() <= host.storageCapacityMb(),
                    result.scenario().name() + " exceeded Host storage on Host " + host.hostId());
            require(host.bandwidthAllocatedMbps() >= 0
                            && host.bandwidthAllocatedMbps() <= host.bandwidthCapacityMbps(),
                    result.scenario().name() + " exceeded Host bandwidth on Host " + host.hostId());
            require(host.vcpusAllocated() >= 0 && host.vcpusAllocated() <= host.vcpuCapacity(),
                    result.scenario().name() + " exceeded Host PE count on Host " + host.hostId());
        }
        require(result.hosts().size() == config.hostCount(),
                result.scenario().name() + " did not report all physical Hosts.");
        System.out.printf("[PASS] %s Host allocations remain within CPU, RAM, storage, and bandwidth capacity.%n",
                result.scenario().name());
    }

    /**
     * Verifies VM component subtotals and ensures allocated Cloudlet CPU charges do not exceed VM CPU cost.
     *
     * @param result scenario evidence to check
     * @throws IllegalStateException if component or allocation totals disagree
     */
    private static void verifyCostReconciliation(ScenarioResult result) {
        AggregateCost aggregate = result.aggregateCost();
        assertNear(
                result.scenario().name() + " component subtotal reconciliation",
                aggregate.cpuUsd() + aggregate.memoryUsd() + aggregate.storageUsd(),
                aggregate.measuredSubtotalUsd());
        if (aggregate.bandwidthUsd().isPresent()) {
            double vmBandwidthCost = result.vmCosts().stream()
                    .map(VmCostRecord::breakdown)
                    .filter(java.util.Objects::nonNull)
                    .mapToDouble(cost -> cost.bandwidthUsd().orElseThrow())
                    .sum();
            assertNear(result.scenario().name() + " VM bandwidth reconciliation",
                    vmBandwidthCost, aggregate.bandwidthUsd().getAsDouble());
        }
        if (aggregate.fullTotalUsd().isPresent()) {
            assertNear(result.scenario().name() + " full total reconciliation",
                    aggregate.measuredSubtotalUsd() + aggregate.bandwidthUsd().orElseThrow(),
                    aggregate.fullTotalUsd().getAsDouble());
        }

        for (VmCostRecord vm : result.vmCosts()) {
            if (vm.breakdown() == null) {
                continue;
            }
            assertNear(vm.vmId() + " VM subtotal reconciliation",
                    vm.breakdown().cpuUsd() + vm.breakdown().memoryUsd() + vm.breakdown().storageUsd(),
                    vm.breakdown().measuredSubtotalUsd());
            if (vm.breakdown().bandwidthUsd().isPresent()) {
                assertNear(vm.vmId() + " VM total reconciliation",
                        vm.breakdown().measuredSubtotalUsd() + vm.breakdown().bandwidthUsd().orElseThrow(),
                        vm.breakdown().totalUsd().orElseThrow());
            }
        }
        double allocatedCloudletCpuCost = allocateCpuCost(result).stream()
                .mapToDouble(allocation -> allocation.cpuUsd().orElse(0.0))
                .sum();
        require(allocatedCloudletCpuCost <= aggregate.cpuUsd() + COMPARISON_TOLERANCE,
                result.scenario().name() + " Cloudlet CPU cost allocation exceeds VM CPU cost.");
        System.out.printf("[PASS] %s VM and experiment cost components reconcile; Cloudlet CPU "
                        + "allocations do not exceed VM CPU costs.%n",
                result.scenario().name());
    }

    /**
     * Applies the shared proportional CPU-cost policy to a scenario's Cloudlets.
     *
     * @param result scenario with per-VM CPU costs and actual Cloudlet CPU seconds
     * @return per-Cloudlet CPU allocations, possibly unavailable
     */
    private static List<CloudletCostAllocation> allocateCpuCost(ScenarioResult result) {
        Map<Integer, Double> vmCpuCosts = result.vmCosts().stream()
                .filter(cost -> cost.breakdown() != null)
                .collect(Collectors.toMap(
                        VmCostRecord::vmId,
                        cost -> cost.breakdown().cpuUsd()));
        List<CloudletCostAllocator.CloudletCpuUsage> cpuUsage = result.cloudlets().stream()
                .map(cloudlet -> new CloudletCostAllocator.CloudletCpuUsage(
                        cloudlet.cloudletId(),
                        cloudlet.vmId(),
                        cloudlet.cpuTimeSeconds()))
                .toList();
        Map<Integer, OptionalDouble> allocatedCosts =
                CloudletCostAllocator.allocateCpuCosts(cpuUsage, vmCpuCosts);
        return result.cloudlets().stream()
                .map(cloudlet -> new CloudletCostAllocation(
                        cloudlet.cloudletId(),
                        cloudlet.vmId(),
                        allocatedCosts.get(cloudlet.cloudletId())))
                .toList();
    }

    private static void printScenario(
            ScenarioResult result,
            CompanyCloudSimulation.SimulationConfig physicalConfig) {
        VmProfile profile = result.scenario().profile();
        System.out.printf("%n==================================================%n");
        System.out.printf("SCENARIO: %s VM%n", result.scenario().name().toUpperCase(Locale.ROOT));
        System.out.println("VM CONFIGURATION");
        System.out.printf("vCPU: %d x %.0f MIPS/PE | RAM: %d GiB | Storage: %d GiB | Bandwidth: %d Mbps%n",
                profile.vcpus(),
                profile.mipsPerVcpu(),
                profile.ramGibibytes(),
                profile.storageGibibytes(),
                profile.bandwidthMbps());
        System.out.printf("Physical Hosts unchanged: %d x %d PEs, %.0f MIPS/Host, %d MiB RAM, "
                        + "%d MiB storage, %d Mbps bandwidth%n",
                physicalConfig.hostCount(),
                physicalConfig.hostPes(),
                physicalConfig.hostMips(),
                physicalConfig.hostRamMb(),
                physicalConfig.hostStorageMb(),
                physicalConfig.hostBandwidthMbps());

        System.out.println("VM ALLOCATION RESULTS");
        System.out.printf("VMs requested: %d | created: %d | failed allocation: %d%n",
                result.requestedVms(),
                result.createdVms(),
                result.requestedVms() - result.createdVms());
        result.vmHostIds().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> System.out.printf("VM%02d -> Host%02d%n",
                        entry.getKey(), entry.getValue() + 1));
        if (result.createdVms() < result.requestedVms()) {
            List<Integer> failedIds = java.util.stream.IntStream.rangeClosed(1, result.requestedVms())
                    .filter(vmId -> !result.vmHostIds().containsKey(vmId))
                    .boxed()
                    .toList();
            System.out.println("VM allocation failures: " + failedIds);
        }
        printHostResourceAllocations(result.hosts());

        System.out.println("SIMULATION RESULTS");
        long failedCloudlets = result.failedCloudlets();
        System.out.printf("Cloudlets submitted: %d | completed: %d | failed/unreturned: %d%n",
                result.submittedCloudlets(), result.completedCloudlets(), failedCloudlets);
        printOptionalMetric("Average Cloudlet execution time",
                result.metrics().averageExecutionSeconds(), "s");
        printOptionalMetric("Average Cloudlet waiting time",
                result.metrics().averageWaitingSeconds(), "s");
        printOptionalMetric("Makespan", result.metrics().makespanSeconds(), "s");
        System.out.printf("CloudSim simulation end time: %.6f s%n",
                result.metrics().simulationEndSeconds());

        System.out.println("COST BREAKDOWN PER CREATED VM");
        System.out.println("VM | Host | vCPU | RAM MiB | Storage MiB | BW Mbps | Runtime s | "
                + "CPU USD | RAM USD | Storage USD | Bandwidth USD | Modeled total USD");
        for (VmCostRecord vm : result.vmCosts().stream()
                .sorted(java.util.Comparator.comparingInt(VmCostRecord::vmId))
                .toList()) {
            String runtime = formatOptional(vm.runtimeSeconds());
            String cpu = vm.breakdown() == null ? "N/A" : money(vm.breakdown().cpuUsd());
            String memory = vm.breakdown() == null ? "N/A" : money(vm.breakdown().memoryUsd());
            String storage = vm.breakdown() == null ? "N/A" : money(vm.breakdown().storageUsd());
            String bandwidth = vm.breakdown() == null
                    ? "N/A"
                    : formatOptional(vm.breakdown().bandwidthUsd());
            String total = vm.breakdown() == null
                    ? "N/A"
                    : formatOptional(vm.breakdown().totalUsd());
            System.out.printf("VM%02d | %4s | %4d | %7d | %11d | %7d | %9s | %8s | %8s | "
                            + "%11s | %12s | %13s%n",
                    vm.vmId(),
                    vm.hostId() < 0 ? "N/A" : String.format("%02d", vm.hostId() + 1),
                    vm.vcpuCount(),
                    vm.ramMegabytes(),
                    vm.storageMegabytes(),
                    vm.bandwidthMbps(),
                    runtime,
                    cpu,
                    memory,
                    storage,
                    bandwidth,
                    total);
        }
        System.out.println("VM runtime is measured from CloudSim VM allocation to its VM-destroy event.");
        System.out.printf("CPU subtotal: %s | Memory subtotal: %s | Storage subtotal: %s%n",
                money(result.aggregateCost().cpuUsd()),
                money(result.aggregateCost().memoryUsd()),
                money(result.aggregateCost().storageUsd()));
        System.out.printf("CPU + RAM + storage subtotal (bandwidth excluded): %s%n",
                money(result.aggregateCost().measuredSubtotalUsd()));
        System.out.printf("Selected bandwidth-model cost: %s%n",
                formatOptional(result.aggregateCost().bandwidthUsd()));
        System.out.printf("Total cost including all components: %s%n",
                formatOptional(result.aggregateCost().fullTotalUsd()));
        System.out.println("The selected modeled total includes reserved bandwidth capacity, not measured transfer.");

        System.out.println("CLOUDLET CPU COST ALLOCATION");
        System.out.println("ID | VM | Status | CPU execution s | Allocated CPU USD | RAM/Storage/BW allocation");
        Map<Integer, CloudletCostAllocation> allocationByCloudlet = allocateCpuCost(result).stream()
                .collect(Collectors.toMap(CloudletCostAllocation::cloudletId, allocation -> allocation));
        Map<Integer, CloudletResult> cloudletsById = result.cloudlets().stream()
                .collect(Collectors.toMap(CloudletResult::cloudletId, cloudlet -> cloudlet));
        result.cloudlets().stream()
                .sorted(java.util.Comparator.comparingInt(CloudletResult::cloudletId))
                .forEach(cloudlet -> {
                    CloudletCostAllocation allocation = allocationByCloudlet.get(cloudlet.cloudletId());
                    System.out.printf("%02d | %02d | %-12s | %16.3f | %17s | VM-level / VM-level / N/A%n",
                            cloudlet.cloudletId(),
                            cloudlet.vmId(),
                            cloudlet.status(),
                            cloudlet.cpuTimeSeconds(),
                            formatOptional(allocation.cpuUsd()));
                });
        double vmCpuCost = result.aggregateCost().cpuUsd();
        double cloudletCpuCost = allocationByCloudlet.values().stream()
                .mapToDouble(allocation -> allocation.cpuUsd().orElse(0.0))
                .sum();
        System.out.printf("Cloudlet CPU allocations: %s of VM CPU cost %s; RAM/storage remain at VM level "
                        + "because CloudSim does not model Cloudlet-specific allocations.%n",
                money(cloudletCpuCost), money(vmCpuCost));
        System.out.println("The reserved-bandwidth charge stays at VM/experiment level; no measured traffic "
                + "is allocated to individual Cloudlets.");

        if (result.completedCloudlets() > 0) {
            System.out.printf("CPU + RAM + storage cost per completed Cloudlet (bandwidth excluded): %s%n",
                    money(result.aggregateCost().measuredSubtotalUsd() / result.completedCloudlets()));
            System.out.printf("Partial cost efficiency (completed Cloudlets / subtotal): %.6f "
                            + "Cloudlets/USD-subtotal%n",
                    result.completedCloudlets() / result.aggregateCost().measuredSubtotalUsd());
            if (result.aggregateCost().fullTotalUsd().isPresent()) {
                double fullTotal = result.aggregateCost().fullTotalUsd().getAsDouble();
                System.out.printf("Modeled total per completed Cloudlet (reserved bandwidth): %s%n",
                        money(fullTotal / result.completedCloudlets()));
                System.out.printf("Modeled cost efficiency (completed Cloudlets / total): %.6f "
                                + "Cloudlets/USD-total%n",
                        result.completedCloudlets() / fullTotal);
            }
        } else {
            System.out.println("Cost per completed Cloudlet: N/A (no successful Cloudlets).");
            System.out.println("Cost efficiency: N/A (no successful Cloudlets).");
        }
        require(cloudletsById.size() == result.submittedCloudlets(),
                "Cloudlet report omitted a submitted Cloudlet.");
        System.out.println("==================================================");
    }

    private static void printHostResourceAllocations(Map<Integer, HostSnapshot> hosts) {
        System.out.println("ACTUAL HOST RESOURCE ALLOCATION AFTER VM CREATION");
        System.out.println("Host | PEs allocated/capacity | CPU allocated/capacity MIPS | RAM allocated/capacity MiB | "
                + "Storage allocated/capacity MiB | BW allocated/capacity Mbps");
        hosts.values().stream()
                .sorted(java.util.Comparator.comparingInt(HostSnapshot::hostId))
                .forEach(host -> System.out.printf(
                        "%02d | %d/%d | %.0f/%.0f | %d/%d | %d/%d | %d/%d%n",
                        host.hostId() + 1,
                        host.vcpusAllocated(),
                        host.vcpuCapacity(),
                        host.cpuAllocatedMips(),
                        host.cpuCapacityMips(),
                        host.ramAllocatedMb(),
                        host.ramCapacityMb(),
                        host.storageAllocatedMb(),
                        host.storageCapacityMb(),
                        host.bandwidthAllocatedMbps(),
                        host.bandwidthCapacityMbps()));
    }

    private static void printEconomicComparison(List<ScenarioResult> results) {
        System.out.println();
        System.out.println("==================================================");
        System.out.println("SCENARIO COMPARISON");
        System.out.println("Scenario | VMs | Cloudlets done/failed | Measured subtotal USD | "
                + "Reserved BW USD | Modeled total USD | Avg exec s | Avg wait s | Makespan s");
        for (ScenarioResult result : results) {
            System.out.printf("%-11s | %3d | %3d/%-6d | %20s | %14s | %17s | %10s | %10s | %10s%n",
                    result.scenario().name(),
                    result.createdVms(),
                    result.completedCloudlets(),
                    result.failedCloudlets(),
                    money(result.aggregateCost().measuredSubtotalUsd()),
                    formatOptional(result.aggregateCost().bandwidthUsd()),
                    formatOptional(result.aggregateCost().fullTotalUsd()),
                    formatOptional(result.metrics().averageExecutionSeconds()),
                    formatOptional(result.metrics().averageWaitingSeconds()),
                    formatOptional(result.metrics().makespanSeconds()));
        }
        System.out.println("Modeled total includes a reserved-capacity charge under the selected educational rate.");

        List<ScenarioResult> completeRuns = results.stream()
                .filter(result -> result.createdVms() == result.requestedVms()
                        && result.completedCloudlets() == result.submittedCloudlets()
                        && result.failedCloudlets() == 0
                        && result.aggregateCost().vmRuntimeCoverage() == result.requestedVms()
                        && result.aggregateCost().fullTotalUsd().isPresent())
                .toList();
        if (!completeRuns.isEmpty()) {
            printWinner("Lowest modeled total (CPU + RAM + storage + reserved bandwidth)",
                    completeRuns, result -> result.aggregateCost().fullTotalUsd().orElseThrow(), false);
            printWinner("Lowest modeled cost per completed Cloudlet",
                    completeRuns,
                    result -> result.aggregateCost().fullTotalUsd().orElseThrow() / result.completedCloudlets(),
                    false);
            printWinner("Best performance by makespan",
                    completeRuns,
                    result -> result.metrics().makespanSeconds().orElse(Double.POSITIVE_INFINITY),
                    false);
        } else {
            System.out.println("No fully successful scenario is eligible for comparative cost/performance ranking.");
        }
        System.out.println("No universal cost-performance recommendation is selected because no performance "
                + "target was specified. The bandwidth component is a reserved-capacity estimate, not traffic.");
        System.out.println("==================================================");
    }

    private static void printWinner(
            String label,
            List<ScenarioResult> results,
            ToDoubleFunction<ScenarioResult> selector,
            boolean maximize) {
        double best = results.stream().mapToDouble(selector)
                .reduce(maximize ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY,
                        maximize ? Math::max : Math::min);
        String winners = results.stream()
                .filter(result -> Math.abs(selector.applyAsDouble(result) - best) <= COMPARISON_TOLERANCE)
                .map(result -> result.scenario().name())
                .collect(Collectors.joining(", "));
        System.out.printf("%s: %s (%.8f)%n", label, winners, best);
    }

    private static void printLimitations() {
        System.out.println();
        System.out.println("LIMITATIONS AND DEFINITIONS");
        System.out.println("- RAM/storage costs use VM reservations multiplied by each VM's actual CloudSim lifetime.");
        System.out.println("- CPU cost uses allocated vCPU-seconds, not sampled CPU utilization or consumed MI.");
        System.out.println("- VM lifetime is recorded from successful VM-create to VM-destroy events in CloudSim.");
        System.out.println("- Cloudlet execution is Cloudlet.getActualCPUTime(); waiting is Cloudlet.getWaitingTime().");
        System.out.println("- Makespan is the latest successful finish time minus the earliest successful submission time.");
        System.out.println("- Cloudlet file/output sizes are configured workload metadata, not measured network transfers.");
        System.out.println("- Existing network probes model isolated packets only and are not linked to these Cloudlets.");
        System.out.println("- Reserved bandwidth is priced from provisioned Mbps and VM lifetime; it does not measure "
                + "transferred bytes or network contention.");
        System.out.println("- Data-transfer pricing remains N/A unless actual decimal-GB traffic is measured.");
        System.out.println("- Any total using the derived reserved-bandwidth rate is an educational estimate, not a "
                + "provider quotation.");
        System.out.println("- CPU reservation cost can be allocated to Cloudlets by actual CPU time. "
                + "RAM/storage are reported at VM/experiment level because per-Cloudlet shares are not modeled.");
        System.out.println("- Transfer formula unit test does not estimate scenario traffic and is not included in costs.");
    }

    private static void printOptionalMetric(String label, OptionalDouble value, String unit) {
        System.out.printf("%s: %s%s%n", label, formatOptional(value), value.isPresent() ? " " + unit : "");
    }

    private static String formatOptional(OptionalDouble value) {
        return value.isPresent() ? String.format(Locale.US, "%.8f", value.getAsDouble()) : "N/A";
    }

    private static String money(double value) {
        return String.format(Locale.US, "$%.8f", value);
    }

    private static void assertNear(String label, double expected, double actual) {
        if (Math.abs(expected - actual) > COMPARISON_TOLERANCE) {
            throw new IllegalStateException(label + ": expected " + expected + " but was " + actual);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    /** Captures actual successful VM creation and destruction events for billing duration. */
    private static final class LifecycleDatacenter extends Datacenter {

        private final Map<Integer, Double> vmCreationTimes = new LinkedHashMap<>();
        private final Map<Integer, Double> vmDestructionTimes = new LinkedHashMap<>();

        /**
         * Creates a Datacenter that retains CloudSim behavior while recording lifecycle timestamps.
         *
         * @param name entity name
         * @param characteristics hardware and software characteristics
         * @param allocationPolicy VM allocation policy for this scenario
         * @param storageList Datacenter storage devices
         * @param schedulingInterval periodic scheduling interval in seconds
         * @throws Exception if CloudSim rejects Datacenter creation
         */
        private LifecycleDatacenter(
                String name,
                DatacenterCharacteristics characteristics,
                EconomicFirstFitAllocationPolicy allocationPolicy,
                List<org.cloudbus.cloudsim.Storage> storageList,
                double schedulingInterval) throws Exception {
            super(name, characteristics, allocationPolicy, storageList, schedulingInterval);
        }

        @Override
        protected void processVmCreate(SimEvent event, boolean acknowledge) {
            Vm vm = (Vm) event.getData();
            super.processVmCreate(event, acknowledge);
            if (vm.getHost() != null) {
                // A failed VM create has no billable allocated lifetime in this experiment.
                vmCreationTimes.put(vm.getId(), CloudSim.clock());
            }
        }

        @Override
        protected void processVmDestroy(SimEvent event, boolean acknowledge) {
            Vm vm = (Vm) event.getData();
            double destructionTime = CloudSim.clock();
            super.processVmDestroy(event, acknowledge);
            vmDestructionTimes.put(vm.getId(), destructionTime);
        }

        private Map<Integer, Double> vmCreationTimes() {
            return Map.copyOf(vmCreationTimes);
        }

        private Map<Integer, Double> vmDestructionTimes() {
            return Map.copyOf(vmDestructionTimes);
        }
    }

    /**
     * First Fit policy that rejects VMs exceeding physical PE count before CloudSim allocation.
     *
     * <p>Hosts are considered in their configured order. In addition to PE count, the policy
     * verifies per-PE MIPS and storage, then delegates remaining CPU/RAM/bandwidth suitability
     * and actual resource reservation to CloudSim.</p>
     */
    private static final class EconomicFirstFitAllocationPolicy extends VmAllocationPolicySimple {

        private final long hostStorageCapacityMb;

        /**
         * Creates the physical-capacity-aware First Fit policy.
         *
         * @param hosts ordered physical Host list
         * @param hostStorageCapacityMb storage capacity per Host in MiB
         */
        private EconomicFirstFitAllocationPolicy(List<? extends Host> hosts, long hostStorageCapacityMb) {
            super(hosts);
            this.hostStorageCapacityMb = hostStorageCapacityMb;
        }

        /**
         * Tries Hosts in order after enforcing PE-count, per-PE MIPS, storage, and CloudSim suitability.
         *
         * @param vm VM to place
         * @return true only after CloudSim reserves the VM on a Host
         */
        @Override
        public boolean allocateHostForVm(Vm vm) {
            for (Host host : getHostList()) {
                int allocatedVcpus = host.getVmList().stream()
                        .mapToInt(Vm::getNumberOfPes)
                        .sum();
                // MIPS alone is insufficient: preserve the physical PE-count limit as a separate constraint.
                boolean enoughPhysicalPes = allocatedVcpus + vm.getNumberOfPes() <= host.getNumberOfPes();
                boolean enoughPerPeMips = vm.getCurrentRequestedMaxMips()
                        <= host.getVmScheduler().getPeCapacity();
                boolean enoughStorage = host.getStorage() >= vm.getSize()
                        && vm.getSize() <= hostStorageCapacityMb;
                if (enoughPhysicalPes
                        && enoughPerPeMips
                        && enoughStorage
                        && host.isSuitableForVm(vm)
                        && super.allocateHostForVm(vm, host)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Broker that snapshots final allocations before CloudSim shutdown cleanup mutates its lists. */
    private static final class EconomicBroker extends DatacenterBroker {

        private final List<Host> hosts;
        private final CompanyCloudSimulation.SimulationConfig config;
        private Map<Integer, Integer> vmHostIds = Map.of();
        private Map<Integer, HostSnapshot> hostSnapshots = Map.of();
        private List<Vm> createdVmSnapshot = List.of();
        private boolean allocationCaptured;

        /**
         * Creates a result-tracking broker for one economic scenario.
         *
         * @param name broker entity name
         * @param hosts Host list whose allocations are captured
         * @param config physical capacity configuration used for the snapshots
         * @throws Exception if CloudSim rejects Broker creation
         */
        private EconomicBroker(
                String name,
                List<Host> hosts,
                CompanyCloudSimulation.SimulationConfig config) throws Exception {
            super(name);
            this.hosts = hosts;
            this.config = config;
        }

        @Override
        protected void processVmCreate(SimEvent event) {
            super.processVmCreate(event);
            if (!allocationCaptured && getVmsAcks() >= getVmsRequested()) {
                // Capture before the shutdown path clears getVmsCreatedList().
                createdVmSnapshot = List.copyOf(getVmsCreatedList());
                Map<Integer, Integer> hostIds = new LinkedHashMap<>();
                for (Vm vm : createdVmSnapshot) {
                    if (vm.getHost() != null) {
                        hostIds.put(vm.getId(), vm.getHost().getId());
                    }
                }
                vmHostIds = Map.copyOf(hostIds);
                hostSnapshots = captureHostSnapshots(hosts, config);
                allocationCaptured = true;
            }
        }

        private List<Vm> createdVmSnapshot() {
            return createdVmSnapshot;
        }

        private Map<Integer, Integer> vmHostIds() {
            return vmHostIds;
        }

        private Map<Integer, HostSnapshot> hostSnapshots() {
            return hostSnapshots;
        }
    }

    /** Captures allocated resources and physical capacities for every Host. */
    private static Map<Integer, HostSnapshot> captureHostSnapshots(
            List<Host> hosts,
            CompanyCloudSimulation.SimulationConfig config) {
        Map<Integer, HostSnapshot> snapshots = new LinkedHashMap<>();
        for (Host host : hosts) {
            snapshots.put(host.getId(), new HostSnapshot(
                    host.getId(),
                    host.getVmList().stream().mapToInt(Vm::getNumberOfPes).sum(),
                    host.getNumberOfPes(),
                    host.getTotalMips(),
                    host.getTotalMips() - host.getVmScheduler().getAvailableMips(),
                    host.getRam(),
                    host.getRamProvisioner().getUsedRam(),
                    config.hostStorageMb(),
                    config.hostStorageMb() - host.getStorage(),
                    host.getBw(),
                    host.getBwProvisioner().getUsedBw()));
        }
        return Map.copyOf(snapshots);
    }

    /**
     * VM resource profile shared across every VM in one economic scenario.
     *
     * @param name display name
     * @param vcpus number of vPEs
     * @param mipsPerVcpu MIPS capacity per vPE
     * @param ramGibibytes RAM in GiB
     * @param storageGibibytes storage in GiB
     * @param bandwidthMbps provisioned bandwidth in Mbps
     */
    private record VmProfile(
            String name,
            int vcpus,
            double mipsPerVcpu,
            int ramGibibytes,
            int storageGibibytes,
            long bandwidthMbps) {
        /** Validates the profile and rejects ambiguous or non-positive capacities. */
        private VmProfile {
            if (name == null || name.isBlank() || vcpus <= 0
                    || !Double.isFinite(mipsPerVcpu) || mipsPerVcpu <= 0.0
                    || ramGibibytes <= 0 || storageGibibytes <= 0 || bandwidthMbps <= 0) {
                throw new IllegalArgumentException("VM profile values must be positive and named.");
            }
        }

        /** Converts RAM from GiB to CloudSim MiB using 1,024 MiB per GiB. */
        private int ramMegabytes() {
            return Math.multiplyExact(ramGibibytes, 1_024);
        }

        /** Converts storage from GiB to CloudSim MiB using 1,024 MiB per GiB. */
        private long storageMegabytes() {
            return Math.multiplyExact((long) storageGibibytes, 1_024L);
        }
    }

    /** Named economic experiment input. */
    private record VmScenario(String name, VmProfile profile) {
    }

    /** Compatibility outcome plus diagnostics for one VM profile. */
    private record CompatibilityReport(boolean compatible, List<String> failures) {
    }

    /** Stable workload fingerprint used to prove each scenario ran the same request set. */
    private record WorkloadEntry(
            int cloudletId,
            long lengthMi,
            int pes,
            long inputBytes,
            long outputBytes,
            int vmId) {
    }

    /** Actual Cloudlet result fields used by timing and cost analysis. */
    private record CloudletResult(
            int cloudletId,
            int vmId,
            String status,
            double submissionTimeSeconds,
            double startTimeSeconds,
            double finishTimeSeconds,
            double cpuTimeSeconds,
            double waitingSeconds) {
    }

    /** Host capacity/reservation snapshot captured immediately after VM creation acknowledgements. */
    private record HostSnapshot(
            int hostId,
            int vcpusAllocated,
            int vcpuCapacity,
            double cpuCapacityMips,
            double cpuAllocatedMips,
            long ramCapacityMb,
            long ramAllocatedMb,
            long storageCapacityMb,
            long storageAllocatedMb,
            long bandwidthCapacityMbps,
            long bandwidthAllocatedMbps) {
    }

    /** One VM's resource, actual lifetime, and componentized charge. */
    private record VmCostRecord(
            int vmId,
            int hostId,
            int vcpuCount,
            double mipsPerVcpu,
            int ramMegabytes,
            long storageMegabytes,
            long bandwidthMbps,
            OptionalDouble runtimeSeconds,
            VmCostCalculator.CostBreakdown breakdown) {
    }

    /** One Cloudlet's VM-scoped allocated CPU charge. */
    private record CloudletCostAllocation(
            int cloudletId,
            int vmId,
            OptionalDouble cpuUsd) {
    }

    /** Optional completion metrics in seconds plus the final simulation clock. */
    private record Metrics(
            OptionalDouble averageExecutionSeconds,
            OptionalDouble averageWaitingSeconds,
            OptionalDouble makespanSeconds,
            double simulationEndSeconds) {
    }

    /** Experiment-wide measured subtotal and completeness-qualified optional total. */
    private record AggregateCost(
            double cpuUsd,
            double memoryUsd,
            double storageUsd,
            OptionalDouble bandwidthUsd,
            double measuredSubtotalUsd,
            long vmRuntimeCoverage,
            OptionalDouble fullTotalUsd) {
    }

    /** Immutable evidence bundle for one VM-profile experiment. */
    private record ScenarioResult(
            VmScenario scenario,
            PricingConfiguration pricing,
            List<WorkloadEntry> workload,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, HostSnapshot> hosts,
            List<VmCostRecord> vmCosts,
            List<CloudletResult> cloudlets,
            int requestedVms,
            int submittedCloudlets,
            int completedCloudlets,
            int failedCloudlets,
            int createdVms,
            Metrics metrics,
            AggregateCost aggregateCost) {
    }
}
