/**
 * File: SchedulingComparisonRunner.java
 * Package: simulation.compute
 *
 * Purpose: Compares six VM-placement/Cloudlet-scheduler combinations using the shared 18-Cloudlet workload.
 * Responsibilities: Tests allocation/release lifecycle, runs First/Best/Worst Fit with TimeShared/SpaceShared,
 * captures actual VM-to-Host mappings, calculates work-derived metrics, checks reproducibility, and probes scheduler semantics.
 * Related components: CompanyCloudSimulation, FitVmAllocationPolicy, CloudletCostAllocator, and CloudSim schedulers.
 * Important dependencies: CloudSim 3.0.3 DatacenterBroker, VmSchedulerTimeShared, CloudletSchedulerTimeShared,
 * and CloudletSchedulerSpaceShared.
 * Architecture: Compute scheduling experiment runner; synthetic conformance probes are distinct from comparison workload.
 */
package simulation.compute;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.nio.file.Path;

import org.cloudbus.cloudsim.Cloudlet;
import org.cloudbus.cloudsim.CloudletScheduler;
import org.cloudbus.cloudsim.CloudletSchedulerSpaceShared;
import org.cloudbus.cloudsim.CloudletSchedulerTimeShared;
import org.cloudbus.cloudsim.Datacenter;
import org.cloudbus.cloudsim.DatacenterBroker;
import org.cloudbus.cloudsim.DatacenterCharacteristics;
import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.Log;
import org.cloudbus.cloudsim.UtilizationModelFull;
import org.cloudbus.cloudsim.Vm;
import org.cloudbus.cloudsim.VmAllocationPolicy;
import org.cloudbus.cloudsim.VmSchedulerTimeShared;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEvent;

import simulation.compute.FitVmAllocationPolicy.Strategy;
import simulation.io.CsvReportWriter;

/**
 * Runs a controlled 3 × 2 experiment over VM placement and Cloudlet scheduling policies.
 *
 * <p>Every comparison reuses the same physical Hosts and Requirement 3 mappings. E1 is repeated
 * to check reproducibility. Separate three-Cloudlet probes distinguish TimeShared from SpaceShared;
 * the main workload itself places at most two one-PE Cloudlets on each two-PE VM.</p>
 */
public final class SchedulingComparisonRunner {

    private static final double METRIC_TOLERANCE = 1.0e-9;
    private static final int SYNTHETIC_PROBE_CLOUDLET_ID = 10_001;

    /** Prevents construction of this executable experiment runner. */
    private SchedulingComparisonRunner() {
    }

    /**
     * Executes lifecycle checks, six controlled experiments, an E1 repeat, and scheduler conformance probes.
     *
     * @param args unused command-line arguments
     * @throws Exception if CloudSim rejects experiment entities
     * @throws IllegalStateException if resource, mapping, metric, or reproducibility assertions fail
     */
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);
        Log.setDisabled(true);
        CompanyCloudSimulation.SimulationConfig config = CompanyCloudSimulation.SimulationConfig.defaults();
        config.validate();

        System.out.println("==================================================");
        System.out.println("AFAQ WAEI SCHEDULING OPTIMIZATION");
        System.out.println("CloudSim Version: 3.0.3");
        System.out.println("VM CPU scheduling: Host VmSchedulerTimeShared");
        System.out.println("VM placement score: " + new FitVmAllocationPolicy(
                CompanyCloudSimulation.createHosts(config), Strategy.BEST_FIT, config.hostStorageMb())
                .scoreDescription());
        System.out.println("Cloudlet mapping and workload: reused from Requirement 3");
        System.out.println("==================================================");

        verifyAllocationPolicyLifecycle(config);

        List<ExperimentSpec> experiments = List.of(
                new ExperimentSpec("E1", Strategy.FIRST_FIT, "TimeShared", CloudletSchedulerTimeShared::new),
                new ExperimentSpec("E2", Strategy.FIRST_FIT, "SpaceShared", CloudletSchedulerSpaceShared::new),
                new ExperimentSpec("E3", Strategy.BEST_FIT, "TimeShared", CloudletSchedulerTimeShared::new),
                new ExperimentSpec("E4", Strategy.BEST_FIT, "SpaceShared", CloudletSchedulerSpaceShared::new),
                new ExperimentSpec("E5", Strategy.WORST_FIT, "TimeShared", CloudletSchedulerTimeShared::new),
                new ExperimentSpec("E6", Strategy.WORST_FIT, "SpaceShared", CloudletSchedulerSpaceShared::new));

        List<ExperimentResult> results = new ArrayList<>();
        for (ExperimentSpec experiment : experiments) {
            ExperimentResult result = runExperiment(config, experiment);
            verifyExpectedPlacement(result);
            printExperiment(result);
            results.add(result);
        }

        ExperimentResult repeatedE1 = runExperiment(config, experiments.get(0));
        requireSameResults(results.get(0), repeatedE1);
        System.out.println("[PASS] Reproducibility: E1 repeated with identical VM placements and Cloudlet metrics.");

        verifyCloudletSchedulerSemantics(config, CloudletSchedulerTimeShared::new, "TimeShared");
        verifyCloudletSchedulerSemantics(config, CloudletSchedulerSpaceShared::new, "SpaceShared");
        exportComparisonCsv(results);
        printComparison(results);
        printMeasurementDefinitions();
    }

    private static void exportComparisonCsv(List<ExperimentResult> results) {
        List<String> header = List.of(
                "Experiment", "VmPlacement", "CloudletScheduler", "Hosts",
                "VMsRequested", "VMsCreated", "CloudletsSubmitted", "CloudletsSuccessful",
                "CloudletsFailedOrUnreturned", "AverageCpuExecutionSeconds", "MaximumCpuExecutionSeconds",
                "TotalCpuExecutionSeconds", "AverageWaitingSeconds", "MaximumWaitingSeconds",
                "MakespanSeconds", "CompletedWorkMI", "DatacenterCpuWorkUtilizationPercent",
                "AverageHostCpuWorkUtilizationPercent", "AverageVmCpuWorkUtilizationPercent",
                "CpuReservationPercent", "RamReservationPercent", "BandwidthReservationPercent",
                "StorageReservationPercent", "SimulationEndSeconds");
        List<List<String>> rows = results.stream()
                .map(result -> {
                    Metrics metrics = result.metrics();
                    return List.of(
                            result.experiment().id(),
                            result.experiment().vmPlacement().name(),
                            result.experiment().cloudletSchedulerName(),
                            Integer.toString(result.hosts().size()),
                            Integer.toString(result.requestedVms()),
                            Integer.toString(result.vmHostIds().size()),
                            Integer.toString(result.submittedCloudlets()),
                            Integer.toString(result.completedCloudlets()),
                            Integer.toString(result.failedCloudlets()),
                            formatNumber(metrics.averageCpuTimeSeconds()),
                            formatNumber(metrics.maximumCpuTimeSeconds()),
                            formatNumber(metrics.totalCpuTimeSeconds()),
                            formatNumber(metrics.averageWaitingSeconds()),
                            formatNumber(metrics.maximumWaitingSeconds()),
                            formatNumber(metrics.makespanSeconds()),
                            Long.toString(metrics.completedWorkMi()),
                            formatNumber(metrics.datacenterCpuUtilizationPercent()),
                            formatNumber(metrics.averageHostCpuUtilizationPercent()),
                            formatNumber(metrics.averageVmCpuUtilizationPercent()),
                            formatNumber(metrics.cpuReservationPercent()),
                            formatNumber(metrics.ramAllocationPercent()),
                            formatNumber(metrics.bandwidthAllocationPercent()),
                            formatNumber(metrics.storageAllocationPercent()),
                            formatNumber(metrics.simulationEndSeconds()));
                })
                .toList();
        try {
            CsvReportWriter.ExportSummary summary = CsvReportWriter.write(
                    CsvReportWriter.OUTPUT_DIRECTORY.resolve("afaq_waei_scheduling_comparison.csv"),
                    header,
                    rows);
            System.out.printf("[CSV PASS] Scheduling comparison: %s (%d experiment rows)%n",
                    summary.outputPath(), summary.exportedRows());
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write the scheduling comparison CSV.", exception);
        }
    }

    private static String formatNumber(double value) {
        return String.format(Locale.US, "%.6f", value);
    }

    /**
     * Runs one placement/scheduler combination and captures immutable post-run evidence.
     *
     * @param config shared Host/VM/Cloudlet configuration
     * @param experiment policy pair and its scheduler factory
     * @return actual VM placements, resource snapshots, Cloudlet records, and aggregate metrics
     * @throws Exception if Datacenter or Broker creation fails
     * @throws IllegalStateException if the VM-to-Host snapshot or workload is incomplete
     */
    private static ExperimentResult runExperiment(
            CompanyCloudSimulation.SimulationConfig config,
            ExperimentSpec experiment) throws Exception {
        initializeCloudSim();
        List<Host> hosts = CompanyCloudSimulation.createHosts(config);
        FitVmAllocationPolicy allocationPolicy = new FitVmAllocationPolicy(
                hosts, experiment.vmPlacement(), config.hostStorageMb());
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86", "Linux", "Xen", hosts, 10.0, 0.01, 0.05, 0.001, 0.0);
        Datacenter datacenter = new Datacenter(
                "CompanyDatacenter-" + experiment.id(),
                characteristics,
                allocationPolicy,
                new ArrayList<>(),
                0.0);
        ExperimentBroker broker = new ExperimentBroker("CompanyBroker-" + experiment.id(), hosts, config);
        require(CloudSim.getEntity(datacenter.getId()) == datacenter,
                experiment.id() + ": Datacenter was not registered.");

        List<Vm> vms = CompanyCloudSimulation.createVms(
                config, broker.getId(), experiment.cloudletSchedulerFactory());
        List<Cloudlet> cloudlets = CompanyCloudSimulation.createCloudlets(config, broker.getId());
        Map<Integer, CompanyCloudSimulation.CloudletAssignment> assignments =
                CompanyCloudSimulation.createCloudletAssignments();
        require(vms.size() == config.vmCount(), experiment.id() + ": unexpected VM count.");
        require(cloudlets.size() == 18, experiment.id() + ": expected the original 18 Cloudlets.");
        require(assignments.size() == cloudlets.size(), experiment.id() + ": incomplete VM mapping.");

        broker.submitVmList(vms);
        broker.submitCloudletList(cloudlets);
        for (Cloudlet cloudlet : cloudlets) {
            CompanyCloudSimulation.CloudletAssignment assignment = assignments.get(cloudlet.getCloudletId());
            require(assignment != null, experiment.id() + ": missing Cloudlet mapping.");
            broker.bindCloudletToVm(cloudlet.getCloudletId(), assignment.vmId());
        }

        System.out.printf("%n[RUN] %s | VM placement: %s | Cloudlet scheduler: %s%n",
                experiment.id(), experiment.vmPlacement(), experiment.cloudletSchedulerName());
        // The Broker snapshots VMs on the final create acknowledgement, before CloudSim shutdown cleanup.
        double simulationEnd = CloudSim.startSimulation();
        CloudSim.stopSimulation();

        List<Cloudlet> received = List.copyOf(broker.getCloudletReceivedList());
        Map<Integer, Vm> createdVms = indexVms(broker.createdVmSnapshot());
        require(broker.vmHostIds().size() == broker.createdVmSnapshot().size(),
                experiment.id() + ": missing actual VM-to-Host allocation records.");
        require(broker.hostSnapshots().size() == hosts.size(),
                experiment.id() + ": missing Host resource snapshots.");

        List<CloudletResult> cloudletResults = collectCloudletResults(
                cloudlets, received, assignments, broker.vmHostIds());
        Metrics metrics = calculateMetrics(cloudletResults, broker.vmHostIds(),
                broker.hostSnapshots(), createdVms, simulationEnd);
        return new ExperimentResult(
                experiment,
                Map.copyOf(broker.vmHostIds()),
                Map.copyOf(broker.hostSnapshots()),
                createdVms.values().stream().collect(
                        java.util.stream.Collectors.toUnmodifiableMap(Vm::getId,
                                vm -> vm.getMips() * vm.getNumberOfPes())),
                List.copyOf(cloudletResults),
                vms.size(),
                cloudlets.size(),
                (int) received.stream().filter(c -> c.getCloudletStatus() == Cloudlet.SUCCESS).count(),
                cloudlets.size() - (int) received.stream()
                        .filter(c -> c.getCloudletStatus() == Cloudlet.SUCCESS)
                        .count(),
                metrics);
    }

    /** Initializes an independent experiment with a fixed simulation calendar for reproducibility. */
    private static void initializeCloudSim() {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(2026, Calendar.JANUARY, 1, 0, 0, 0);
        CloudSim.init(1, calendar, false);
    }

    /**
     * Joins submitted and returned Cloudlets by ID, preserving missing requests as NOT_RETURNED.
     *
     * @param submitted original workload
     * @param received CloudSim broker results
     * @param assignments intended Requirement 3 Cloudlet-to-VM mappings
     * @param vmHostIds actual allocated VM-to-Host mapping
     * @return one result per submitted Cloudlet
     * @throws IllegalStateException if IDs duplicate or a returned Cloudlet has no actual Host record
     */
    private static List<CloudletResult> collectCloudletResults(
            List<Cloudlet> submitted,
            List<Cloudlet> received,
            Map<Integer, CompanyCloudSimulation.CloudletAssignment> assignments,
            Map<Integer, Integer> vmHostIds) {
        Map<Integer, Cloudlet> byId = new HashMap<>();
        for (Cloudlet result : received) {
            if (byId.putIfAbsent(result.getCloudletId(), result) != null) {
                throw new IllegalStateException("Duplicate returned Cloudlet " + result.getCloudletId());
            }
        }

        List<CloudletResult> results = new ArrayList<>();
        for (Cloudlet request : submitted) {
            Cloudlet result = byId.get(request.getCloudletId());
            CompanyCloudSimulation.CloudletAssignment assignment =
                    assignments.get(request.getCloudletId());
            if (result == null) {
                results.add(new CloudletResult(
                        request.getCloudletId(), assignment.teamName(), request.getVmId(),
                        vmHostIds.getOrDefault(request.getVmId(), -1), request.getCloudletLength(),
                        request.getNumberOfPes(), "NOT_RETURNED", -1.0, -1.0, -1.0, -1.0));
                continue;
            }
            Integer hostId = vmHostIds.get(result.getVmId());
            if (hostId == null) {
                throw new IllegalStateException(
                        "Cloudlet " + result.getCloudletId() + " ran on a VM without a recorded Host.");
            }
            results.add(new CloudletResult(
                    result.getCloudletId(),
                    assignment.teamName(),
                    result.getVmId(),
                    hostId,
                    result.getCloudletLength(),
                    result.getNumberOfPes(),
                    result.getCloudletStatusString(),
                    result.getSubmissionTime(),
                    result.getExecStartTime(),
                    result.getFinishTime(),
                    result.getActualCPUTime(),
                    result.getWaitingTime()));
        }
        return results;
    }

    /**
     * Computes successful-work metrics using CloudSim result times and captured capacities.
     *
     * <p>Makespan = max successful finish − min successful resource-submission time, in seconds.
     * Work-derived CPU utilization (%) = Σ(lengthMI × CloudletPEs) /
     * (capacityMIPS × makespanSeconds) × 100. MI/MIPS yields seconds. This is an aggregate
     * capacity ratio, not a sampled utilization trace. RAM, storage, and bandwidth percentages
     * are reservation/capacity ratios rather than dynamic usage measurements.</p>
     *
     * @param cloudlets result records for the experiment
     * @param vmHostIds actual VM-to-Host IDs
     * @param hosts post-allocation Host snapshots
     * @param createdVms VMs CloudSim actually created
     * @param simulationEnd final CloudSim clock in seconds
     * @return aggregate timing, work, utilization, and reservation metrics
     */
    private static Metrics calculateMetrics(
            List<CloudletResult> cloudlets,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, HostSnapshot> hosts,
            Map<Integer, Vm> createdVms,
            double simulationEnd) {
        List<CloudletResult> completed = cloudlets.stream()
                .filter(result -> "Success".equals(result.status()))
                .toList();
        if (completed.isEmpty()) {
            return Metrics.empty(simulationEnd);
        }

        double totalCpuTime = completed.stream().mapToDouble(CloudletResult::cpuTimeSeconds).sum();
        double totalWaiting = completed.stream().mapToDouble(CloudletResult::waitingSeconds).sum();
        double minSubmission = completed.stream().mapToDouble(CloudletResult::submissionTimeSeconds).min()
                .orElseThrow();
        double maxFinish = completed.stream().mapToDouble(CloudletResult::finishTimeSeconds).max()
                .orElseThrow();
        double makespan = maxFinish - minSubmission;
        // A Cloudlet's modeled work is its MI length multiplied by its requested PE count.
        long workMi = completed.stream()
                .mapToLong(result -> result.lengthMi() * result.pes())
                .sum();

        double hostCpuCapacity = hosts.values().stream().mapToDouble(HostSnapshot::cpuTotalMips).sum();
        double vmCpuCapacity = createdVms.values().stream()
                .mapToDouble(vm -> vm.getMips() * vm.getNumberOfPes())
                .sum();
        double totalRam = hosts.values().stream().mapToLong(HostSnapshot::ramTotalMb).sum();
        long allocatedRam = hosts.values().stream().mapToLong(HostSnapshot::ramAllocatedMb).sum();
        long totalStorage = hosts.values().stream().mapToLong(HostSnapshot::storageTotalMb).sum();
        long allocatedStorage = hosts.values().stream().mapToLong(HostSnapshot::storageAllocatedMb).sum();
        long totalBandwidth = hosts.values().stream().mapToLong(HostSnapshot::bandwidthTotalMbps).sum();
        long allocatedBandwidth = hosts.values().stream()
                .mapToLong(HostSnapshot::bandwidthAllocatedMbps).sum();

        Map<Integer, Long> workByVm = new HashMap<>();
        Map<Integer, Long> workByHost = new HashMap<>();
        for (CloudletResult result : completed) {
            long cloudletWorkMi = result.lengthMi() * result.pes();
            workByVm.merge(result.vmId(), cloudletWorkMi, Long::sum);
            workByHost.merge(result.hostId(), cloudletWorkMi, Long::sum);
        }

        Map<Integer, Double> vmCpuUtilization = new LinkedHashMap<>();
        for (Map.Entry<Integer, Integer> entry : vmHostIds.entrySet()) {
            Vm vm = createdVms.get(entry.getKey());
            double capacity = vm.getMips() * vm.getNumberOfPes();
            vmCpuUtilization.put(entry.getKey(),
                    percent(workByVm.getOrDefault(entry.getKey(), 0L), capacity * makespan));
        }
        Map<Integer, Double> hostCpuUtilization = new LinkedHashMap<>();
        for (HostSnapshot host : hosts.values()) {
            hostCpuUtilization.put(host.hostId(),
                    percent(workByHost.getOrDefault(host.hostId(), 0L), host.cpuTotalMips() * makespan));
        }

        return new Metrics(
                totalCpuTime / completed.size(),
                completed.stream().mapToDouble(CloudletResult::cpuTimeSeconds).max().orElse(0.0),
                totalCpuTime,
                totalWaiting / completed.size(),
                completed.stream().mapToDouble(CloudletResult::waitingSeconds).max().orElse(0.0),
                totalWaiting,
                minSubmission,
                maxFinish,
                makespan,
                workMi,
                percent(workMi, hostCpuCapacity * makespan),
                vmCpuCapacity,
                average(vmCpuUtilization),
                vmCpuUtilization,
                average(hostCpuUtilization),
                hostCpuUtilization,
                percent(hosts.values().stream().mapToDouble(HostSnapshot::cpuAllocatedMips).sum(),
                        hostCpuCapacity),
                percent(allocatedRam, totalRam),
                percent(allocatedBandwidth, totalBandwidth),
                percent(allocatedStorage, totalStorage),
                simulationEnd);
    }

    /** Converts a ratio to percent; an unavailable/zero capacity denominator yields zero internally. */
    private static double percent(double numerator, double denominator) {
        return denominator <= 0.0 ? 0.0 : numerator / denominator * 100.0;
    }

    private static double average(Map<Integer, Double> values) {
        return values.values().stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
    }

    private static void printExperiment(ExperimentResult result) {
        ExperimentSpec experiment = result.experiment();
        Metrics metrics = result.metrics();
        System.out.println("VM PLACEMENT (actual CloudSim allocation)");
        result.vmHostIds().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> System.out.printf("VM%02d -> Host%02d%n",
                        entry.getKey(), entry.getValue() + 1));

        System.out.println("CLOUDLET RESULTS");
        System.out.println("ID | Team | VM | Host | Length (MI) | Status | Submitted (s) | Start (s) "
                + "| Finish (s) | CPU time (s) | Waiting (s)");
        for (CloudletResult cloudlet : result.cloudlets()) {
            System.out.printf("%02d | %-49s | %02d | %-4s | %,10d | %-12s | %12.3f | %9.3f "
                            + "| %10.3f | %12.3f | %11.3f%n",
                    cloudlet.cloudletId(),
                    cloudlet.teamName(),
                    cloudlet.vmId(),
                    cloudlet.hostId() < 0 ? "N/A" : String.format("%02d", cloudlet.hostId() + 1),
                    cloudlet.lengthMi(),
                    cloudlet.status(),
                    cloudlet.submissionTimeSeconds(),
                    cloudlet.startTimeSeconds(),
                    cloudlet.finishTimeSeconds(),
                    cloudlet.cpuTimeSeconds(),
                    cloudlet.waitingSeconds());
        }

        System.out.println("VM CPU UTILIZATION (work-derived, not sampled)");
        metrics.vmCpuUtilization().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> System.out.printf(
                        "VM%02d on Host%02d | completed-work CPU utilization: %.3f%%%n",
                        entry.getKey(),
                        result.vmHostIds().get(entry.getKey()) + 1,
                        entry.getValue()));

        System.out.println("HOST CPU AND STATIC RESOURCE ALLOCATION");
        for (HostSnapshot host : result.hosts().values()) {
            System.out.printf(
                    "Host%02d | CPU utilization %.3f%% | CPU reserved %.3f%% | RAM %d/%d MB (%.3f%%) "
                            + "| BW %d/%d Mbps (%.3f%%) | Storage %,d/%,d MB (%.3f%%)%n",
                    host.hostId() + 1,
                    metrics.hostCpuUtilization().get(host.hostId()),
                    percent(host.cpuAllocatedMips(), host.cpuTotalMips()),
                    host.ramAllocatedMb(),
                    host.ramTotalMb(),
                    percent(host.ramAllocatedMb(), host.ramTotalMb()),
                    host.bandwidthAllocatedMbps(),
                    host.bandwidthTotalMbps(),
                    percent(host.bandwidthAllocatedMbps(), host.bandwidthTotalMbps()),
                    host.storageAllocatedMb(),
                    host.storageTotalMb(),
                    percent(host.storageAllocatedMb(), host.storageTotalMb()));
        }

        System.out.printf(
                "PERFORMANCE | avg CPU execution %.3f s | max CPU execution %.3f s | total CPU execution %.3f s "
                        + "| avg waiting %.3f s | max waiting %.3f s | total waiting %.3f s%n",
                metrics.averageCpuTimeSeconds(),
                metrics.maximumCpuTimeSeconds(),
                metrics.totalCpuTimeSeconds(),
                metrics.averageWaitingSeconds(),
                metrics.maximumWaitingSeconds(),
                metrics.totalWaitingSeconds());
        System.out.printf(
                "MAKESPAN | min submission %.3f s | max finish %.3f s | makespan %.3f s "
                        + "| completed work %,d MI | datacenter CPU utilization %.3f%% "
                        + "| average Host CPU utilization %.3f%% | average VM CPU utilization %.3f%%%n",
                metrics.minSubmissionTimeSeconds(),
                metrics.maxFinishTimeSeconds(),
                metrics.makespanSeconds(),
                metrics.completedWorkMi(),
                metrics.datacenterCpuUtilizationPercent(),
                metrics.averageHostCpuUtilizationPercent(),
                metrics.averageVmCpuUtilizationPercent());
        System.out.printf(
                "STATIC RESOURCE RATIOS | CPU reservations %.3f%% | RAM %.3f%% | bandwidth %.3f%% "
                        + "| storage %.3f%%%n",
                metrics.cpuReservationPercent(),
                metrics.ramAllocationPercent(),
                metrics.bandwidthAllocationPercent(),
                metrics.storageAllocationPercent());
        System.out.printf(
                "FINAL | Hosts %d | VMs requested %d, created %d, failed %d | Cloudlets submitted %d, "
                        + "completed %d, failed/unreturned %d | simulation end %.3f s%n",
                result.hosts().size(),
                result.requestedVms(),
                result.vmHostIds().size(),
                Math.max(0, result.requestedVms() - result.vmHostIds().size()),
                result.submittedCloudlets(),
                result.completedCloudlets(),
                result.failedCloudlets(),
                metrics.simulationEndSeconds());
        if (result.failedCloudlets() != 0) {
            System.out.printf("[FAIL] %s has %d failed or unreturned Cloudlets.%n",
                    experiment.id(), result.failedCloudlets());
        }
        System.out.println("--------------------------------------------------");
    }

    private static void printComparison(List<ExperimentResult> results) {
        System.out.println();
        System.out.println("==================================================");
        System.out.println("FINAL EXPERIMENT COMPARISON");
        System.out.println("==================================================");
        System.out.println("Experiment | Placement | Cloudlet scheduler | Avg CPU (s) | Avg wait (s) "
                + "| Max wait (s) | Makespan (s) | DC CPU work utilization | RAM alloc. | BW alloc. | Storage alloc.");
        for (ExperimentResult result : results) {
            Metrics metrics = result.metrics();
            System.out.printf(
                    "%-10s | %-10s | %-18s | %11.3f | %12.3f | %12.3f | %12.3f | %23.3f%% "
                            + "| %10.3f%% | %9.3f%% | %13.3f%%%n",
                    result.experiment().id(),
                    result.experiment().vmPlacement(),
                    result.experiment().cloudletSchedulerName(),
                    metrics.averageCpuTimeSeconds(),
                    metrics.averageWaitingSeconds(),
                    metrics.maximumWaitingSeconds(),
                    metrics.makespanSeconds(),
                    metrics.datacenterCpuUtilizationPercent(),
                    metrics.ramAllocationPercent(),
                    metrics.bandwidthAllocationPercent(),
                    metrics.storageAllocationPercent());
        }
        printBestMetric("Lowest average CPU execution time",
                results, result -> result.metrics().averageCpuTimeSeconds(), false);
        printBestMetric("Lowest average waiting time",
                results, result -> result.metrics().averageWaitingSeconds(), false);
        printBestMetric("Lowest maximum waiting time",
                results, result -> result.metrics().maximumWaitingSeconds(), false);
        printBestMetric("Lowest makespan",
                results, result -> result.metrics().makespanSeconds(), false);
        printBestMetric("Highest work-derived datacenter CPU utilization",
                results, result -> result.metrics().datacenterCpuUtilizationPercent(), true);
        printBestMetric("Lowest peak Host CPU utilization (load distribution only)",
                results,
                result -> result.metrics().hostCpuUtilization().values().stream()
                        .mapToDouble(Double::doubleValue).max().orElse(0.0),
                false);
        System.out.println("RAM, bandwidth, and storage ratios are static reservations; they are not performance "
                + "winners or measured dynamic utilization.");
        System.out.println("==================================================");
    }

    private static void printBestMetric(
            String label,
            List<ExperimentResult> results,
            MetricSelector selector,
            boolean maximize) {
        double best = results.stream().mapToDouble(selector::value)
                .reduce(maximize ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY,
                        maximize ? Math::max : Math::min);
        String winners = results.stream()
                .filter(result -> Math.abs(selector.value(result) - best) <= METRIC_TOLERANCE)
                .map(result -> result.experiment().id())
                .reduce((first, second) -> first + ", " + second)
                .orElse("none");
        System.out.printf("%s: %s (%.3f)%n", label, winners, best);
    }

    /** Prints definitions that distinguish modeled workload ratios from sampled runtime metrics. */
    private static void printMeasurementDefinitions() {
        System.out.println();
        System.out.println("MEASUREMENT DEFINITIONS AND LIMITATIONS");
        System.out.println("- Cloudlet CPU execution time: Cloudlet.getActualCPUTime() = finish - execution start.");
        System.out.println("- Cloudlet waiting time: Cloudlet.getWaitingTime() in CloudSim 3.0.3, "
                + "execution start minus that Cloudlet's latest resource-submission time.");
        System.out.println("- Makespan: maximum successful Cloudlet finish - minimum successful Cloudlet "
                + "resource-submission time; all submitted together in this workload.");
        System.out.println("- CPU utilization is work-derived: completed MI (Cloudlet length x PE count) divided "
                + "by configured capacity MIPS x makespan. It is not a time-sampled utilization trace.");
        System.out.println("- VM and Host CPU values use their own configured CPU capacities and the same makespan.");
        System.out.println("- RAM, bandwidth, and storage ratios are CloudSim VM reservations / configured "
                + "capacity. They do not measure changing RAM use, bytes transferred, or disk I/O.");
        System.out.println("- The unchanged Requirement 3 workload puts at most two one-PE Cloudlets on each "
                + "two-PE VM; therefore it does not create scheduler queueing in the six comparisons.");
        System.out.println("- Scheduler conformance probes below use three Cloudlets on one two-PE VM and are "
                + "separate from the controlled performance comparison.");
    }

    /**
     * Checks deterministic Host IDs expected from each placement strategy and workload completion.
     *
     * @param result completed experiment evidence
     * @throws IllegalStateException if any VM is misplaced or the expected Cloudlets did not succeed
     */
    private static void verifyExpectedPlacement(ExperimentResult result) {
        Strategy strategy = result.experiment().vmPlacement();
        for (int vmId = 1; vmId <= 12; vmId++) {
            int expectedHost;
            if (strategy == Strategy.WORST_FIT) {
                expectedHost = (vmId - 1) % 6;
            } else {
                expectedHost = (vmId - 1) / 5;
            }
            Integer actualHost = result.vmHostIds().get(vmId);
            require(actualHost != null && actualHost == expectedHost,
                    result.experiment().id() + ": " + strategy + " selected Host "
                            + actualHost + " for VM " + vmId + "; expected " + expectedHost + ".");
        }
        require(result.completedCloudlets() == 18 && result.failedCloudlets() == 0,
                result.experiment().id() + ": workload did not complete successfully.");
        System.out.printf("[PASS] %s placement and resource safety: %s; 12 VMs placed, "
                        + "no Host capacity exceeded.%n",
                result.experiment().id(), strategy);
    }

    /**
     * Verifies each strategy allocates and releases a fitting VM and rejects over-capacity VMs.
     *
     * @param config physical capacity configuration
     * @throws Exception if CloudSim entity construction fails
     * @throws IllegalStateException if resource state is not restored or invalid VMs are accepted
     */
    private static void verifyAllocationPolicyLifecycle(
            CompanyCloudSimulation.SimulationConfig config) throws Exception {
        for (Strategy strategy : Strategy.values()) {
            initializeCloudSim();
            List<Host> hosts = CompanyCloudSimulation.createHosts(config);
            FitVmAllocationPolicy policy = new FitVmAllocationPolicy(hosts, strategy, config.hostStorageMb());
            List<Vm> sampleVms = CompanyCloudSimulation.createVms(
                    config, 1, CloudletSchedulerTimeShared::new);
            Vm vm = sampleVms.get(0);

            Map<Integer, HostSnapshot> before = snapshotHosts(hosts, config);
            require(policy.allocateHostForVm(vm), strategy + " failed to allocate a fitting test VM.");
            require(vm.getHost() != null, strategy + " did not allocate the VM through Host.vmCreate.");
            policy.deallocateHostForVm(vm);
            require(vm.getHost() == null && policy.getHost(vm) == null,
                    strategy + " failed to release the VM's Host mapping.");
            require(before.equals(snapshotHosts(hosts, config)),
                    strategy + " did not restore resources when the test VM was destroyed.");

            verifyRejectedAllocations(config, policy, hosts, 1);
            System.out.printf("[PASS] %s allocation/release lifecycle; resource limits reject invalid VMs.%n",
                    strategy);
        }
    }

    /**
     * Proves RAM-, bandwidth-, storage-, and per-PE-MIPS-ineligible VMs leave Host state unchanged.
     *
     * @param config Host limits used to construct boundary-invalid VMs
     * @param policy allocation policy under test
     * @param hosts Host list whose state is compared before and after attempts
     * @param userId CloudSim owner ID for the synthetic VMs
     */
    private static void verifyRejectedAllocations(
            CompanyCloudSimulation.SimulationConfig config,
            FitVmAllocationPolicy policy,
            List<Host> hosts,
            int userId) {
        List<Vm> invalidVms = List.of(
                new Vm(90_001, userId, 2_000, 2, config.hostRamMb() + 1, 1_000,
                        1, "Xen", new CloudletSchedulerTimeShared()),
                new Vm(90_002, userId, 2_000, 2, 4_096, config.hostBandwidthMbps() + 1,
                        1, "Xen", new CloudletSchedulerTimeShared()),
                new Vm(90_003, userId, 2_000, 2, 4_096, 1_000,
                        config.hostStorageMb() + 1, "Xen", new CloudletSchedulerTimeShared()),
                new Vm(90_004, userId, config.hostMips() + 1, 2, 4_096, 1_000,
                        1, "Xen", new CloudletSchedulerTimeShared()));
        Map<Integer, HostSnapshot> before = snapshotHosts(hosts, config);
        for (Vm invalidVm : invalidVms) {
            require(!policy.allocateHostForVm(invalidVm),
                    policy.strategy() + " accepted resource-ineligible VM " + invalidVm.getId());
        }
        require(before.equals(snapshotHosts(hosts, config)),
                policy.strategy() + " changed resources after failed allocations.");
    }

    /** Captures CPU, RAM, storage, and bandwidth reservations for lifecycle comparison. */
    private static Map<Integer, HostSnapshot> snapshotHosts(
            List<Host> hosts,
            CompanyCloudSimulation.SimulationConfig config) {
        Map<Integer, HostSnapshot> snapshots = new LinkedHashMap<>();
        for (Host host : hosts) {
            snapshots.put(host.getId(), new HostSnapshot(
                    host.getId(),
                    host.getTotalMips(),
                    host.getTotalMips() - host.getVmScheduler().getAvailableMips(),
                    host.getRam(),
                    host.getRam() - host.getRamProvisioner().getAvailableRam(),
                    config.hostStorageMb(),
                    config.hostStorageMb() - host.getStorage(),
                    host.getBw(),
                    host.getBw() - host.getBwProvisioner().getAvailableBw()));
        }
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(snapshots));
    }

    /**
     * Uses three one-PE Cloudlets on one two-PE VM to verify scheduler queueing behavior.
     *
     * <p>TimeShared should permit concurrent start times; SpaceShared should delay at least one
     * Cloudlet until a VM PE becomes available. These probes are not part of comparison metrics.</p>
     *
     * @param config common resource/workload configuration
     * @param schedulerFactory scheduler implementation under test
     * @param schedulerName expected label, either TimeShared or SpaceShared
     * @throws Exception if CloudSim entity construction fails
     * @throws IllegalStateException if observed starts/waiting contradict scheduler semantics
     */
    private static void verifyCloudletSchedulerSemantics(
            CompanyCloudSimulation.SimulationConfig config,
            Supplier<? extends CloudletScheduler> schedulerFactory,
            String schedulerName) throws Exception {
        initializeCloudSim();
        List<Host> hosts = CompanyCloudSimulation.createHosts(config);
        FitVmAllocationPolicy policy = new FitVmAllocationPolicy(hosts, Strategy.FIRST_FIT, config.hostStorageMb());
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86", "Linux", "Xen", hosts, 10.0, 0.01, 0.05, 0.001, 0.0);
        new Datacenter("SchedulerConformanceDatacenter", characteristics, policy, new ArrayList<>(), 0.0);
        DatacenterBroker broker = new DatacenterBroker("SchedulerConformanceBroker");
        List<Vm> vms = CompanyCloudSimulation.createVms(config, broker.getId(), schedulerFactory);
        Vm probeVm = vms.get(0);
        List<Cloudlet> probes = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            Cloudlet cloudlet = new Cloudlet(
                    SYNTHETIC_PROBE_CLOUDLET_ID + index,
                    config.lightCloudletLengthMi(),
                    1,
                    config.cloudletFileSizeBytes(),
                    config.cloudletOutputSizeBytes(),
                    new UtilizationModelFull(),
                    new UtilizationModelFull(),
                    new UtilizationModelFull());
            cloudlet.setUserId(broker.getId());
            cloudlet.setVmId(probeVm.getId());
            probes.add(cloudlet);
        }
        broker.submitVmList(List.of(probeVm));
        broker.submitCloudletList(probes);
        for (Cloudlet cloudlet : probes) {
            broker.bindCloudletToVm(cloudlet.getCloudletId(), probeVm.getId());
        }
        CloudSim.startSimulation();
        CloudSim.stopSimulation();

        List<Cloudlet> completed = broker.getCloudletReceivedList();
        require(completed.size() == 3 && completed.stream()
                        .allMatch(cloudlet -> cloudlet.getCloudletStatus() == Cloudlet.SUCCESS),
                schedulerName + " conformance probe did not complete all Cloudlets.");
        // Compare start times at metric tolerance so floating-point noise does not mimic queueing.
        long distinctStartTimes = completed.stream()
                .map(Cloudlet::getExecStartTime)
                .map(time -> Math.round(time / METRIC_TOLERANCE))
                .distinct()
                .count();
        double maximumWaiting = completed.stream().mapToDouble(Cloudlet::getWaitingTime).max().orElse(0.0);
        if ("TimeShared".equals(schedulerName)) {
            require(distinctStartTimes == 1 && maximumWaiting <= METRIC_TOLERANCE,
                    "TimeShared did not start the three one-PE probe Cloudlets concurrently.");
            System.out.printf("[PASS] TimeShared conformance: 3 Cloudlets concurrently started on 2 VM PEs; "
                            + "max waiting %.3f s.%n",
                    maximumWaiting);
        } else {
            require(distinctStartTimes > 1 && maximumWaiting > METRIC_TOLERANCE,
                    "SpaceShared did not queue a Cloudlet when all VM PEs were occupied.");
            System.out.printf("[PASS] SpaceShared conformance: Cloudlet waited for a VM PE; "
                            + "max waiting %.3f s.%n",
                    maximumWaiting);
        }
    }

    /** Requires repeated E1 to match placements, per-Cloudlet outputs, and aggregate metrics exactly. */
    private static void requireSameResults(ExperimentResult expected, ExperimentResult actual) {
        require(expected.vmHostIds().equals(actual.vmHostIds()),
                "Repeated E1 produced different VM placements.");
        require(expected.cloudlets().equals(actual.cloudlets()),
                "Repeated E1 produced different per-Cloudlet simulation results.");
        require(expected.metrics().equals(actual.metrics()),
                "Repeated E1 produced different aggregate metrics.");
    }

    private static Map<Integer, Vm> indexVms(List<Vm> vms) {
        Map<Integer, Vm> byId = new LinkedHashMap<>();
        for (Vm vm : vms) {
            if (byId.putIfAbsent(vm.getId(), vm) != null) {
                throw new IllegalStateException("Duplicate VM ID " + vm.getId());
            }
        }
        return byId;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    /** One experiment cell in the placement-by-scheduler matrix. */
    private record ExperimentSpec(
            String id,
            Strategy vmPlacement,
            String cloudletSchedulerName,
            Supplier<? extends CloudletScheduler> cloudletSchedulerFactory) {
    }

    /**
     * Result fields used in comparison and work-derived utilization calculations.
     *
     * @param cloudletId CloudSim Cloudlet ID
     * @param teamName workload owner
     * @param vmId actual VM ID
     * @param hostId actual Host ID
     * @param lengthMi requested work in MI
     * @param pes Cloudlet PE demand
     * @param status CloudSim status text
     * @param submissionTimeSeconds resource submission time in seconds
     * @param startTimeSeconds execution start in seconds
     * @param finishTimeSeconds finish time in seconds
     * @param cpuTimeSeconds actual CPU time in seconds
     * @param waitingSeconds CloudSim waiting time in seconds
     */
    private record CloudletResult(
            int cloudletId,
            String teamName,
            int vmId,
            int hostId,
            long lengthMi,
            int pes,
            String status,
            double submissionTimeSeconds,
            double startTimeSeconds,
            double finishTimeSeconds,
            double cpuTimeSeconds,
            double waitingSeconds) {
        /** Creates an unavailable-waiting result for internal boundary probes. */
        private CloudletResult(
                int cloudletId,
                String teamName,
                int vmId,
                int hostId,
                long lengthMi,
                int pes,
                String status,
                double submissionTimeSeconds,
                double startTimeSeconds,
                double finishTimeSeconds,
                double cpuTimeSeconds) {
            this(cloudletId, teamName, vmId, hostId, lengthMi, pes, status,
                    submissionTimeSeconds, startTimeSeconds, finishTimeSeconds, cpuTimeSeconds, -1.0);
        }
    }

    /** Actual Host capacity and allocated-reservation values with explicit units. */
    private record HostSnapshot(
            int hostId,
            double cpuTotalMips,
            double cpuAllocatedMips,
            long ramTotalMb,
            long ramAllocatedMb,
            long storageTotalMb,
            long storageAllocatedMb,
            long bandwidthTotalMbps,
            long bandwidthAllocatedMbps) {
    }

    /**
     * Aggregate workload, timing, utilization, and resource-reservation measures.
     *
     * <p>CPU utilization fields are work-derived percentages, not CloudSim time-sampled traces.
     * RAM/bandwidth/storage fields measure provisioned reservation ratios.</p>
     */
    private record Metrics(
            double averageCpuTimeSeconds,
            double maximumCpuTimeSeconds,
            double totalCpuTimeSeconds,
            double averageWaitingSeconds,
            double maximumWaitingSeconds,
            double totalWaitingSeconds,
            double minSubmissionTimeSeconds,
            double maxFinishTimeSeconds,
            double makespanSeconds,
            long completedWorkMi,
            double datacenterCpuUtilizationPercent,
            double vmCpuCapacityMips,
            double averageVmCpuUtilizationPercent,
            Map<Integer, Double> vmCpuUtilization,
            double averageHostCpuUtilizationPercent,
            Map<Integer, Double> hostCpuUtilization,
            double cpuReservationPercent,
            double ramAllocationPercent,
            double bandwidthAllocationPercent,
            double storageAllocationPercent,
            double simulationEndSeconds) {
        /** Returns the internal no-success case without dividing by zero. */
        private static Metrics empty(double simulationEndSeconds) {
            return new Metrics(0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, 0L, 0.0, 0.0, 0.0,
                    Map.of(), 0.0, Map.of(), 0.0, 0.0, 0.0, 0.0, simulationEndSeconds);
        }
    }

    /** Immutable output bundle for one placement/scheduler scenario. */
    private record ExperimentResult(
            ExperimentSpec experiment,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, HostSnapshot> hosts,
            Map<Integer, Double> vmCpuCapacities,
            List<CloudletResult> cloudlets,
            int requestedVms,
            int submittedCloudlets,
            int completedCloudlets,
            int failedCloudlets,
            Metrics metrics) {
    }

    /** Selects one scalar metric from a completed experiment for winner reporting. */
    @FunctionalInterface
    private interface MetricSelector {
        double value(ExperimentResult result);
    }

    /**
     * Captures actual VM/Host and Host-resource state before CloudSim clears broker creation lists.
     */
    private static final class ExperimentBroker extends DatacenterBroker {

        private final List<Host> hosts;
        private final CompanyCloudSimulation.SimulationConfig config;
        private final Map<Integer, Integer> vmHostIds = new LinkedHashMap<>();
        private List<Vm> createdVmSnapshot = List.of();
        private Map<Integer, HostSnapshot> hostSnapshots = Map.of();
        private boolean captured;

        /**
         * Creates a Broker for a single controlled policy experiment.
         *
         * @param name experiment-specific broker name
         * @param hosts physical Host instances to snapshot
         * @param config capacity units used for resource snapshots
         * @throws Exception if CloudSim rejects Broker construction
         */
        private ExperimentBroker(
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
            if (!captured && getVmsRequested() == getVmsAcks()) {
                // Snapshot on the final create acknowledgement; shutdown later clears this CloudSim list.
                createdVmSnapshot = List.copyOf(getVmsCreatedList());
                for (Vm vm : createdVmSnapshot) {
                    if (vm.getHost() != null) {
                        vmHostIds.put(vm.getId(), vm.getHost().getId());
                    }
                }
                hostSnapshots = snapshotHosts(hosts, config);
                captured = true;
            }
        }

        private Map<Integer, Integer> vmHostIds() {
            return Map.copyOf(vmHostIds);
        }

        private Map<Integer, HostSnapshot> hostSnapshots() {
            return hostSnapshots;
        }

        private List<Vm> createdVmSnapshot() {
            return createdVmSnapshot;
        }
    }
}
