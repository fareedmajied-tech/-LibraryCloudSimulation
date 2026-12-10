/**
 * File: CompanyCloudSimulation.java
 * Package: simulation.compute
 *
 * Purpose: Runs the primary Afaq Waei CloudSim compute experiment and exports actual Cloudlet results.
 * Responsibilities: Creates Hosts, VMs, Cloudlets, Datacenter/Broker, validates mappings/resources,
 * records VM lifecycle and VM-to-Host placement, allocates CPU costs, and invokes CSV export after completion.
 * Related components: CloudletCsvExporter, CloudletCostAllocator, VmCostCalculator, PricingConfiguration,
 * SchedulingComparisonRunner, and EconomicComparisonRunner.
 * Important dependencies: CloudSim 3.0.3 Datacenter, Host, Vm, Cloudlet, Broker, provisioners, and schedulers.
 * Architecture: Primary compute simulation entry point; network probes intentionally run separately.
 */
package simulation.compute;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.cloudbus.cloudsim.Cloudlet;
import org.cloudbus.cloudsim.CloudletScheduler;
import org.cloudbus.cloudsim.CloudletSchedulerTimeShared;
import org.cloudbus.cloudsim.Datacenter;
import org.cloudbus.cloudsim.DatacenterBroker;
import org.cloudbus.cloudsim.DatacenterCharacteristics;
import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.Log;
import org.cloudbus.cloudsim.Pe;
import org.cloudbus.cloudsim.UtilizationModelFull;
import org.cloudbus.cloudsim.Vm;
import org.cloudbus.cloudsim.VmAllocationPolicySimple;
import org.cloudbus.cloudsim.VmSchedulerTimeShared;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEvent;
import org.cloudbus.cloudsim.provisioners.BwProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.PeProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.RamProvisionerSimple;

/**
 * Runs one controlled compute simulation using standard CloudSim 3.0.3 entities.
 *
 * <p>The default topology has six Hosts with eight PEs each. Twelve VMs and eighteen one-PE
 * Cloudlets are explicitly mapped before the simulation starts. Results are collected only after
 * {@link CloudSim#startSimulation()} returns; CSV export does not start a second simulation.</p>
 *
 * <p>Network packet probes belong to {@link simulation.network.AfaqWaeiNetworkSimulation} and
 * are deliberately not coupled to these Cloudlets.</p>
 */
public final class CompanyCloudSimulation {

    static final String[] TEAM_NAMES = {
        "Content & Publishing Operations",
        "Digital Platform & User Services",
        "Sales & Order Management",
        "Knowledge Partnerships & Institutional Relations",
        "Agent Network & Referral Operations",
        "Finance & Revenue Administration"
    };

    private static final String[] SHARED_VM_OWNERS = {
        "Shared application processing",
        "Database-related workloads",
        "Shared user services",
        "Shared order services",
        "Shared referral services",
        "Shared finance services"
    };

    /** Prevents construction of this executable entry-point class. */
    private CompanyCloudSimulation() {
    }

    /**
     * Runs the primary simulation with the documented default resource/workload configuration.
     *
     * @param args unused command-line arguments
     */
    public static void main(String[] args) {
        run(SimulationConfig.defaults());
    }

    /**
     * Builds, runs, validates, prices, and exports one simulation using the supplied configuration.
     *
     * <p>CloudSim is initialized once. After completion, broker results and actual VM-to-Host IDs
     * are captured, VM CPU cost is allocated to Cloudlets, and
     * {@code results/csv/afaq_waei_cloudlet_results.csv} is overwritten and validated.</p>
     *
     * @param config physical Host, VM, Cloudlet, and placement settings
     * @throws NullPointerException if {@code config} is null
     * @throws IllegalStateException if configuration, resource, mapping, result, or cost invariants fail
     * @throws UncheckedIOException if CSV output cannot be written
     */
    public static void run(SimulationConfig config) {
        config.validate();
        Locale.setDefault(Locale.US);
        Log.setDisabled(true);
        CloudSim.init(1, Calendar.getInstance(), false);

        List<Host> hosts = createHosts(config);
        verifyHosts(config, hosts);

        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86",
                "Linux",
                "Xen",
                hosts,
                10.0,
                0.01,
                0.05,
                0.001,
                0.0);
        BalancedVmAllocationPolicy allocationPolicy =
                new BalancedVmAllocationPolicy(hosts, config.maxVmsPerHost());
        LifecycleCompanyDatacenter datacenter;
        TrackingDatacenterBroker broker;
        try {
            datacenter = new LifecycleCompanyDatacenter(
                    "CompanyDatacenter",
                    characteristics,
                    allocationPolicy,
                    new ArrayList<>(),
                    0.0);
            broker = new TrackingDatacenterBroker(
                    "CompanyBroker", config, hosts, allocationPolicy, config.vmCount());
        } catch (Exception exception) {
            throw new IllegalStateException("Could not initialize the CloudSim datacenter or broker.", exception);
        }
        verifyDatacenterRegistration(datacenter);

        List<Vm> requestedVms = createVms(config, broker.getId(), CloudletSchedulerTimeShared::new);
        Map<Integer, String> vmOwners = createVmOwners(config);
        List<Cloudlet> cloudlets = createCloudlets(config, broker.getId());
        Map<Integer, CloudletAssignment> assignments = createCloudletAssignments();
        verifyCloudletRequests(config, broker.getId(), cloudlets, assignments);

        broker.submitVmList(requestedVms);
        broker.submitCloudletList(cloudlets);
        for (Cloudlet cloudlet : cloudlets) {
            broker.bindCloudletToVm(cloudlet.getCloudletId(), assignments.get(cloudlet.getCloudletId()).vmId());
        }

        System.out.println("DATACENTER INFORMATION");
        System.out.printf("Datacenter ID: %d | Architecture: x86 | OS: Linux | VMM: %s%n",
                datacenter.getId(),
                characteristics.getVmm());
        System.out.printf("Allocation policy: %s (balanced first-fit, maximum %d VMs per Host)%n",
                allocationPolicy.getClass().getSimpleName(),
                config.maxVmsPerHost());
        System.out.println("Host VM scheduler: VmSchedulerTimeShared");
        System.out.println("VM Cloudlet scheduler: CloudletSchedulerTimeShared");
        System.out.printf("Datacenter registered in CloudSim: %s%n%n",
                CloudSim.getEntity(datacenter.getId()) == datacenter ? "yes" : "no");

        printHostConfiguration(config, hosts);
        System.out.printf("Broker ID: %d | Datacenter registered: %s%n%n",
                broker.getId(), CloudSim.getEntity(datacenter.getId()) == datacenter);

        // Defer all result collection and export until CloudSim has completed this single run.
        double simulationTime = CloudSim.startSimulation();
        CloudSim.stopSimulation();

        List<Vm> createdVms = broker.createdVmsSnapshot();
        List<Cloudlet> receivedCloudlets = broker.getCloudletReceivedList();
        Map<Integer, Integer> vmHostIds = broker.vmHostIds();
        Map<Integer, HostResourceSnapshot> hostSnapshots = broker.hostResourceSnapshots();

        require(!hostSnapshots.isEmpty(), "Broker did not capture Host resources after VM creation.");
        verifyCloudletResults(cloudlets, receivedCloudlets, assignments, vmHostIds);
        Map<Integer, Double> vmCpuCosts = calculateVmCpuCosts(
                createdVms,
                vmHostIds,
                datacenter.vmCreationTimes(),
                datacenter.vmDestructionTimes(),
                PricingConfiguration.educationalDefaults());
        Map<Integer, OptionalDouble> cloudletCpuCosts = allocateCloudletCpuCosts(
                receivedCloudlets, vmCpuCosts);
        verifyCloudletCostReconciliation(createdVms, vmCpuCosts, cloudletCpuCosts, receivedCloudlets);
        List<CloudletCsvExporter.CloudletCsvRecord> csvRecords =
                new CloudletCsvExporter().collectRecords(
                        cloudlets, receivedCloudlets, vmHostIds, cloudletCpuCosts);
        CloudletCsvExporter.ExportSummary csvSummary;
        try {
            csvSummary = new CloudletCsvExporter().export(
                    Path.of("results", "csv", "afaq_waei_cloudlet_results.csv"),
                    csvRecords);
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write the Cloudlet results CSV.", exception);
        }

        printVmResults(requestedVms, createdVms, vmOwners, vmHostIds);
        printCloudletResults(cloudlets, receivedCloudlets, assignments, vmHostIds);
        printResourceSummary(hostSnapshots);
        printFinalSummary(config, requestedVms, createdVms, cloudlets, receivedCloudlets, simulationTime,
                hostSnapshots.size());
        printCsvExportSummary(csvSummary, cloudlets.size());
    }

    /**
     * Creates physical Hosts with one provisioner and PE list per Host.
     *
     * <p>Host MIPS is divided evenly across PEs. At defaults, 20,000 MIPS / 8 PEs =
     * 2,500 MIPS per PE; the Host uses {@link VmSchedulerTimeShared} for CPU sharing.
     * RAM is MiB, storage is MiB, and bandwidth is Mbps.</p>
     *
     * @param config validated simulation configuration
     * @return Hosts in stable ascending ID order
     */
    static List<Host> createHosts(SimulationConfig config) {
        List<Host> hosts = new ArrayList<>();
        double mipsPerPe = config.hostMips() / config.hostPes();
        for (int hostId = 0; hostId < config.hostCount(); hostId++) {
            List<Pe> processingElements = new ArrayList<>();
            for (int peId = 0; peId < config.hostPes(); peId++) {
                processingElements.add(new Pe(peId, new PeProvisionerSimple(mipsPerPe)));
            }
            hosts.add(new Host(
                    hostId,
                    new RamProvisionerSimple(config.hostRamMb()),
                    new BwProvisionerSimple(config.hostBandwidthMbps()),
                    config.hostStorageMb(),
                    processingElements,
                    new VmSchedulerTimeShared(processingElements)));
        }
        return hosts;
    }

    /**
     * Creates sequentially numbered VMs with the requested Cloudlet scheduler.
     *
     * <p>{@code vmCpuMips} is aggregate MIPS across all vPEs. CloudSim's {@link Vm}
     * constructor receives per-vPE MIPS, so the value is divided by {@code vmPes}.
     * At defaults, each VM has two vPEs at 2,000 MIPS each (4,000 aggregate MIPS).</p>
     *
     * @param config validated resource configuration
     * @param brokerId CloudSim user ID that owns the VMs
     * @param schedulerFactory creates one Cloudlet scheduler per VM
     * @return VM list with IDs from 1 through {@code vmCount}
     */
    static List<Vm> createVms(
            SimulationConfig config,
            int brokerId,
            Supplier<? extends CloudletScheduler> schedulerFactory) {
        List<Vm> vms = new ArrayList<>();
        double mipsPerVirtualPe = config.vmCpuMips() / config.vmPes();
        for (int vmId = 1; vmId <= config.vmCount(); vmId++) {
            vms.add(new Vm(
                    vmId,
                    brokerId,
                    mipsPerVirtualPe,
                    config.vmPes(),
                    config.vmRamMb(),
                    config.vmBandwidthMbps(),
                    config.vmStorageMb(),
                    "Xen",
                    schedulerFactory.get()));
        }
        return vms;
    }

    /**
     * Builds three one-PE workload classes for each of the six teams.
     *
     * <p>Cloudlet lengths are in MI; file/output sizes are bytes and are metadata, not measured
     * network traffic. The medium Cloudlet is assigned to the team's shared-services VM while
     * light/heavy Cloudlets use its team VM.</p>
     *
     * @param config validated workload sizes and PE requirements
     * @param brokerId CloudSim user ID that owns the Cloudlets
     * @return eighteen Cloudlets at the default six-team configuration
     */
    static List<Cloudlet> createCloudlets(SimulationConfig config, int brokerId) {
        long[] lengths = {
            config.lightCloudletLengthMi(),
            config.mediumCloudletLengthMi(),
            config.heavyCloudletLengthMi()
        };
        List<Cloudlet> cloudlets = new ArrayList<>();
        for (int teamIndex = 0; teamIndex < TEAM_NAMES.length; teamIndex++) {
            for (int workloadIndex = 0; workloadIndex < lengths.length; workloadIndex++) {
                int cloudletId = teamIndex * lengths.length + workloadIndex + 1;
                int teamVmId = teamIndex + 1;
                int sharedVmId = teamIndex + TEAM_NAMES.length + 1;
                int vmId = workloadIndex == 1 ? sharedVmId : teamVmId;
                Cloudlet cloudlet = new Cloudlet(
                        cloudletId,
                        lengths[workloadIndex],
                        config.cloudletPes(),
                        config.cloudletFileSizeBytes(),
                        config.cloudletOutputSizeBytes(),
                        new UtilizationModelFull(),
                        new UtilizationModelFull(),
                        new UtilizationModelFull());
                cloudlet.setUserId(brokerId);
                cloudlet.setVmId(vmId);
                cloudlets.add(cloudlet);
            }
        }
        return cloudlets;
    }

    private static Map<Integer, String> createVmOwners(SimulationConfig config) {
        Map<Integer, String> owners = new LinkedHashMap<>();
        for (int vmId = 1; vmId <= config.vmCount(); vmId++) {
            if (vmId <= TEAM_NAMES.length) {
                owners.put(vmId, "Team " + formatId(vmId) + " - " + TEAM_NAMES[vmId - 1]);
            } else if (vmId <= TEAM_NAMES.length * 2) {
                owners.put(vmId, SHARED_VM_OWNERS[vmId - TEAM_NAMES.length - 1]);
            } else {
                owners.put(vmId, "Additional shared capacity");
            }
        }
        return owners;
    }

    /**
     * Creates the Requirement 3 team-to-VM mapping for Cloudlet IDs 1 through 18.
     *
     * @return Cloudlet ID to owning team and intended VM ID
     */
    static Map<Integer, CloudletAssignment> createCloudletAssignments() {
        Map<Integer, CloudletAssignment> assignments = new LinkedHashMap<>();
        for (int teamIndex = 0; teamIndex < TEAM_NAMES.length; teamIndex++) {
            int firstCloudletId = teamIndex * 3 + 1;
            int teamVmId = teamIndex + 1;
            int sharedVmId = teamIndex + TEAM_NAMES.length + 1;
            // Each team uses its dedicated VM for light/heavy work and its shared VM for medium work.
            assignments.put(firstCloudletId,
                    new CloudletAssignment(TEAM_NAMES[teamIndex], teamVmId));
            assignments.put(firstCloudletId + 1,
                    new CloudletAssignment(TEAM_NAMES[teamIndex], sharedVmId));
            assignments.put(firstCloudletId + 2,
                    new CloudletAssignment(TEAM_NAMES[teamIndex], teamVmId));
        }
        return assignments;
    }

    /** Checks Host count, unique IDs, PE/MIPS relationships, and configured capacities. */
    private static void verifyHosts(SimulationConfig config, List<Host> hosts) {
        require(hosts.size() == config.hostCount(),
                "Expected " + config.hostCount() + " Hosts but created " + hosts.size());
        Set<Integer> hostIds = new HashSet<>();
        double expectedMipsPerPe = config.hostMips() / config.hostPes();
        for (Host host : hosts) {
            require(hostIds.add(host.getId()), "Duplicate Host ID: " + host.getId());
            require(host.getNumberOfPes() == config.hostPes(),
                    "Incorrect PE count on Host " + host.getId());
            require(host.getTotalMips() == config.hostMips(),
                    "Incorrect CPU capacity on Host " + host.getId());
            require(host.getVmScheduler().getPeCapacity() == expectedMipsPerPe,
                    "Incorrect per-PE MIPS on Host " + host.getId());
            require(host.getRam() == config.hostRamMb(),
                    "Incorrect RAM on Host " + host.getId());
            require(host.getStorage() == config.hostStorageMb(),
                    "Incorrect storage on Host " + host.getId());
            require(host.getBw() == config.hostBandwidthMbps(),
                    "Incorrect bandwidth on Host " + host.getId());
        }
        System.out.printf("[PASS] Host configuration: %d Hosts, %d PEs each, %.0f MIPS per PE%n",
                hosts.size(), config.hostPes(), expectedMipsPerPe);
    }

    /** Confirms the created Datacenter is registered exactly once with the current CloudSim run. */
    private static void verifyDatacenterRegistration(Datacenter datacenter) {
        require(CloudSim.getEntity(datacenter.getId()) == datacenter,
                "Datacenter was not registered with CloudSim.");
        long datacenterCount = CloudSim.getEntityList().stream()
                .filter(Datacenter.class::isInstance)
                .count();
        require(datacenterCount == 1, "Expected exactly one registered Datacenter.");
        System.out.printf("[PASS] Datacenter initialization and registration (ID %d)%n",
                datacenter.getId());
    }

    /**
     * Checks the full submitted workload, explicit VM bindings, work sizes, and utilization models.
     *
     * @param config workload and Cloudlet resource settings
     * @param brokerId CloudSim owner ID
     * @param cloudlets generated Cloudlet requests
     * @param assignments intended Cloudlet-to-VM mappings
     * @throws IllegalStateException if IDs, mappings, units, or utilization models differ from the configuration
     */
    private static void verifyCloudletRequests(
            SimulationConfig config,
            int brokerId,
            List<Cloudlet> cloudlets,
            Map<Integer, CloudletAssignment> assignments) {
        require(cloudlets.size() == TEAM_NAMES.length * 3,
                "Expected exactly 18 Cloudlets but created " + cloudlets.size());
        require(assignments.size() == cloudlets.size(), "Missing Cloudlet-to-VM assignments.");
        long[] lengths = {
            config.lightCloudletLengthMi(),
            config.mediumCloudletLengthMi(),
            config.heavyCloudletLengthMi()
        };
        Set<Integer> ids = new HashSet<>();
        for (Cloudlet cloudlet : cloudlets) {
            CloudletAssignment assignment = assignments.get(cloudlet.getCloudletId());
            require(assignment != null, "Missing assignment for Cloudlet " + cloudlet.getCloudletId());
            require(ids.add(cloudlet.getCloudletId()),
                    "Duplicate Cloudlet ID: " + cloudlet.getCloudletId());
            require(cloudlet.getUserId() == brokerId,
                    "Incorrect user ID for Cloudlet " + cloudlet.getCloudletId());
            require(cloudlet.getVmId() == assignment.vmId(),
                    "Incorrect intended VM for Cloudlet " + cloudlet.getCloudletId());
            int workloadIndex = (cloudlet.getCloudletId() - 1) % lengths.length;
            require(cloudlet.getCloudletLength() == lengths[workloadIndex],
                    "Incorrect workload length for Cloudlet " + cloudlet.getCloudletId());
            require(cloudlet.getNumberOfPes() == config.cloudletPes(),
                    "Incorrect PE count for Cloudlet " + cloudlet.getCloudletId());
            require(cloudlet.getCloudletFileSize() == config.cloudletFileSizeBytes()
                    && cloudlet.getCloudletOutputSize() == config.cloudletOutputSizeBytes(),
                    "Incorrect file or output size for Cloudlet " + cloudlet.getCloudletId());
            require(cloudlet.getUtilizationModelCpu() instanceof UtilizationModelFull
                    && cloudlet.getUtilizationModelRam() instanceof UtilizationModelFull
                    && cloudlet.getUtilizationModelBw() instanceof UtilizationModelFull,
                    "Unexpected utilization model for Cloudlet " + cloudlet.getCloudletId());
        }
        System.out.printf("[PASS] Cloudlet submission plan: %d Cloudlets, 3 workloads per team, explicit VM bindings%n",
                cloudlets.size());
        System.out.printf("Cloudlet user ID: broker %d | PEs per Cloudlet: %d | File/output: %d/%d bytes | "
                + "CPU/RAM/BW utilization models: full (1.0)%n",
                brokerId,
                config.cloudletPes(),
                config.cloudletFileSizeBytes(),
                config.cloudletOutputSizeBytes());
    }

    /**
     * Verifies actual VM placement and that CPU, RAM, storage, and bandwidth remain within Host limits.
     *
     * @param config expected VM and Host capacities
     * @param requestedVms submitted VM definitions
     * @param createdVms VMs actually allocated by CloudSim
     * @param hosts physical Host instances
     * @param allocationPolicy policy whose recorded Host must match each VM
     * @throws IllegalStateException if placement or resource accounting is inconsistent
     */
    private static void verifyVmAllocations(
            SimulationConfig config,
            List<Vm> requestedVms,
            List<Vm> createdVms,
            List<Host> hosts,
            BalancedVmAllocationPolicy allocationPolicy) {
        require(requestedVms.size() == config.vmCount(),
                "Expected " + config.vmCount() + " requested VMs.");
        require(createdVms.size() == requestedVms.size(),
                "Only " + createdVms.size() + " of " + requestedVms.size() + " VMs were created.");
        Map<Integer, Vm> actualVms = indexVms(createdVms);
        require(actualVms.size() == createdVms.size(), "Duplicate created VM IDs.");

        double expectedVmMips = config.vmCpuMips();
        for (Vm requestedVm : requestedVms) {
            Vm createdVm = actualVms.get(requestedVm.getId());
            require(createdVm != null, "VM " + requestedVm.getId() + " was not created.");
            Host host = createdVm.getHost();
            require(host != null, "VM " + createdVm.getId() + " has no Host allocation.");
            require(host.getVmList().contains(createdVm),
                    "VM " + createdVm.getId() + " is missing from its Host allocation list.");
            require(allocationPolicy.getHost(createdVm) == host,
                    "Allocation policy and VM Host assignment disagree for VM " + createdVm.getId());
            require(createdVm.getRam() == config.vmRamMb()
                    && createdVm.getBw() == config.vmBandwidthMbps()
                    && createdVm.getSize() == config.vmStorageMb(),
                    "VM resource configuration changed for VM " + createdVm.getId());
            require(Math.abs(createdVm.getMips() * createdVm.getNumberOfPes() - expectedVmMips) < 0.0001,
                    "VM total CPU configuration changed for VM " + createdVm.getId());
            require(Math.abs(host.getVmScheduler().getTotalAllocatedMipsForVm(createdVm) - expectedVmMips)
                    < 0.0001,
                    "Incorrect allocated MIPS for VM " + createdVm.getId());
        }

        for (Host host : hosts) {
            require(host.getVmList().size() <= config.maxVmsPerHost(),
                    "Host " + host.getId() + " exceeded its VM placement limit.");
            require(host.getVmScheduler().getAvailableMips() >= 0.0,
                    "Host " + host.getId() + " has negative available CPU.");
            require(host.getRamProvisioner().getAvailableRam() >= 0,
                    "Host " + host.getId() + " has negative available RAM.");
            require(host.getBwProvisioner().getAvailableBw() >= 0,
                    "Host " + host.getId() + " has negative available bandwidth.");
            require(host.getStorage() >= 0,
                    "Host " + host.getId() + " has negative available storage.");
            int allocatedVmCount = host.getVmList().size();
            require(Math.abs(host.getTotalMips() - host.getVmScheduler().getAvailableMips()
                    - allocatedVmCount * config.vmCpuMips()) < 0.0001,
                    "Host " + host.getId() + " CPU availability does not match its VM allocations.");
            require(host.getRamProvisioner().getUsedRam() == allocatedVmCount * config.vmRamMb(),
                    "Host " + host.getId() + " RAM availability does not match its VM allocations.");
            require(config.hostStorageMb() - host.getStorage()
                    == allocatedVmCount * config.vmStorageMb(),
                    "Host " + host.getId() + " storage availability does not match its VM allocations.");
            require(host.getBwProvisioner().getUsedBw()
                    == allocatedVmCount * config.vmBandwidthMbps(),
                    "Host " + host.getId() + " bandwidth availability does not match its VM allocations.");
        }
        System.out.printf("[PASS] VM allocation: %d/%d VMs created and mapped to Hosts; no resource over-allocation%n",
                createdVms.size(), requestedVms.size());
        System.out.println("[PASS] Host CPU, RAM, storage, and bandwidth availability matches VM reservations");
    }

    /**
     * Exercises a rejected allocation and proves failed placement leaves resource state unchanged.
     *
     * @param config Host capacity configuration
     * @param brokerId CloudSim owner ID for the probe VM
     * @param allocationPolicy allocation policy under test
     * @param host Host used for the over-capacity request
     */
    private static void verifyInsufficientResourceAllocation(
            SimulationConfig config,
            int brokerId,
            BalancedVmAllocationPolicy allocationPolicy,
            Host host) {
        int availableRamBefore = host.getRamProvisioner().getAvailableRam();
        long availableBwBefore = host.getBwProvisioner().getAvailableBw();
        double availableMipsBefore = host.getVmScheduler().getAvailableMips();
        long availableStorageBefore = host.getStorage();
        int vmCountBefore = host.getVmList().size();

        Vm oversizedVm = new Vm(
                99_999,
                brokerId,
                config.vmCpuMips() / config.vmPes(),
                config.vmPes(),
                availableRamBefore + 1,
                config.vmBandwidthMbps(),
                1L,
                "Xen",
                new CloudletSchedulerTimeShared());
        boolean allocated = allocationPolicy.allocateHostForVm(oversizedVm, host);
        require(!allocated, "An undersized Host incorrectly accepted a VM requiring excess RAM.");
        require(host.getRamProvisioner().getAvailableRam() == availableRamBefore
                && host.getBwProvisioner().getAvailableBw() == availableBwBefore
                && Math.abs(host.getVmScheduler().getAvailableMips() - availableMipsBefore) < 0.0001
                && host.getStorage() == availableStorageBefore
                && host.getVmList().size() == vmCountBefore,
                "Failed VM allocation changed Host resources.");
        System.out.printf("[PASS] Insufficient-resource allocation rejected (VM RAM %d MB > available %d MB); "
                + "resource availability unchanged%n",
                oversizedVm.getRam(), availableRamBefore);
    }

    /**
     * Prices each successfully created VM's CPU reservation over its observed lifecycle.
     *
     * @param createdVms VMs actually allocated by CloudSim
     * @param vmHostIds verified VM-to-Host IDs used for diagnostics
     * @param creationTimes VM creation times in CloudSim seconds
     * @param destructionTimes VM destruction times in CloudSim seconds
     * @param pricing educational unit prices
     * @return VM ID to CPU reservation cost in USD; VMs without valid lifecycle data are omitted
     */
    private static Map<Integer, Double> calculateVmCpuCosts(
            List<Vm> createdVms,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, Double> creationTimes,
            Map<Integer, Double> destructionTimes,
            PricingConfiguration pricing) {
        Map<Integer, Double> cpuCosts = new LinkedHashMap<>();
        VmCostCalculator calculator = new VmCostCalculator();
        for (Vm vm : createdVms) {
            Double createdAt = creationTimes.get(vm.getId());
            Double destroyedAt = destructionTimes.get(vm.getId());
            if (createdAt == null || destroyedAt == null || destroyedAt < createdAt) {
                System.out.printf("[WARN] VM %d on Host %s has no valid lifecycle duration; "
                                + "its Cloudlet CPU cost will be N/A.%n",
                        vm.getId(), vmHostIds.getOrDefault(vm.getId(), -1));
                continue;
            }
            // Charge the VM only for the interval between actual CloudSim create/destroy events.
            VmCostCalculator.VmUsage usage = new VmCostCalculator.VmUsage(
                    vm.getNumberOfPes(),
                    vm.getRam(),
                    vm.getSize(),
                    vm.getBw(),
                    destroyedAt - createdAt);
            VmCostCalculator.CostBreakdown breakdown =
                    calculator.calculate(usage, pricing, OptionalDouble.empty());
            cpuCosts.put(vm.getId(), breakdown.cpuUsd());
        }
        return Map.copyOf(cpuCosts);
    }

    /**
     * Distributes VM CPU reservation costs over the returned Cloudlets using actual CPU seconds.
     *
     * @param returnedCloudlets broker results after simulation
     * @param vmCpuCosts VM CPU reservation costs in USD
     * @return Cloudlet ID to allocated USD amount, or empty when allocation evidence is missing
     */
    private static Map<Integer, OptionalDouble> allocateCloudletCpuCosts(
            List<Cloudlet> returnedCloudlets,
            Map<Integer, Double> vmCpuCosts) {
        List<CloudletCostAllocator.CloudletCpuUsage> cpuUsage = returnedCloudlets.stream()
                .map(cloudlet -> new CloudletCostAllocator.CloudletCpuUsage(
                        cloudlet.getCloudletId(),
                        cloudlet.getVmId(),
                        cloudlet.getActualCPUTime()))
                .toList();
        return CloudletCostAllocator.allocateCpuCosts(cpuUsage, vmCpuCosts);
    }

    private static void verifyCloudletCostReconciliation(
            List<Vm> createdVms,
            Map<Integer, Double> vmCpuCosts,
            Map<Integer, OptionalDouble> cloudletCpuCosts,
            List<Cloudlet> returnedCloudlets) {
        for (Vm vm : createdVms) {
            Double vmCpuCost = vmCpuCosts.get(vm.getId());
            if (vmCpuCost == null) {
                continue;
            }
            double allocatedCost = returnedCloudlets.stream()
                    .filter(cloudlet -> cloudlet.getVmId() == vm.getId())
                    .map(cloudlet -> cloudletCpuCosts.get(cloudlet.getCloudletId()))
                    .filter(cost -> cost != null && cost.isPresent())
                    .mapToDouble(OptionalDouble::getAsDouble)
                    .sum();
            double totalCpuTime = returnedCloudlets.stream()
                    .filter(cloudlet -> cloudlet.getVmId() == vm.getId())
                    .mapToDouble(Cloudlet::getActualCPUTime)
                    .filter(cpuTime -> Double.isFinite(cpuTime) && cpuTime >= 0.0)
                    .sum();
            if (totalCpuTime > 0.0) {
                long allocatedCloudletCount = returnedCloudlets.stream()
                        .filter(cloudlet -> cloudlet.getVmId() == vm.getId())
                        .map(cloudlet -> cloudletCpuCosts.get(cloudlet.getCloudletId()))
                        .filter(cost -> cost != null && cost.isPresent())
                        .count();
                long measuredCloudletCount = returnedCloudlets.stream()
                        .filter(cloudlet -> cloudlet.getVmId() == vm.getId())
                        .filter(cloudlet -> Double.isFinite(cloudlet.getActualCPUTime())
                                && cloudlet.getActualCPUTime() >= 0.0)
                        .count();
                require(allocatedCloudletCount == measuredCloudletCount,
                        "Cloudlet CPU cost allocation is incomplete for VM " + vm.getId()
                                + ": expected " + measuredCloudletCount
                                + " measured Cloudlets but found " + allocatedCloudletCount + ".");
                if (Math.abs(allocatedCost - vmCpuCost)
                        > Math.max(1.0e-12, Math.abs(vmCpuCost) * 1.0e-9)) {
                    String allocationEvidence = returnedCloudlets.stream()
                            .filter(cloudlet -> cloudlet.getVmId() == vm.getId())
                            .map(cloudlet -> {
                                OptionalDouble cost = cloudletCpuCosts.get(cloudlet.getCloudletId());
                                String allocated = cost == null || cost.isEmpty()
                                        ? "N/A"
                                        : String.format(Locale.US, "%.15g", cost.getAsDouble());
                                return String.format(Locale.US,
                                        "Cloudlet %d: vm=%d, cpu=%.9f s, allocated=$%s",
                                        cloudlet.getCloudletId(), cloudlet.getVmId(),
                                        cloudlet.getActualCPUTime(), allocated);
                            })
                            .collect(Collectors.joining("; "));
                    String allocatorClass = String.valueOf(
                            CloudletCostAllocator.class.getResource("CloudletCostAllocator.class"));
                    throw new IllegalStateException(String.format(Locale.US,
                            "Cloudlet CPU costs do not reconcile to VM %d: allocated $%.15g, "
                                    + "VM CPU cost $%.15g, total Cloudlet CPU time %.9f s. "
                                    + "Allocator class: %s. Cloudlet allocations: [%s].",
                            vm.getId(), allocatedCost, vmCpuCost, totalCpuTime,
                            allocatorClass, allocationEvidence));
                }
            }
        }
    }

    private static void printCsvExportSummary(
            CloudletCsvExporter.ExportSummary summary,
            int totalCloudlets) {
        System.out.println("==================================================");
        System.out.println("AFAQ WAEI CLOUDLET CSV EXPORT");
        System.out.println("==================================================");
        System.out.println("Output File:");
        System.out.println("results/csv/afaq_waei_cloudlet_results.csv");
        System.out.printf("Resolved Output File: %s%n", summary.outputPath());
        System.out.println("Required Columns:");
        System.out.println(String.join(", ", CloudletCsvExporter.REQUIRED_HEADER));
        System.out.printf("Total Cloudlets: %d%n", totalCloudlets);
        System.out.printf("Exported Records: %d%n", summary.exportedRecords());
        System.out.printf("Successful Cloudlets: %d%n", summary.successfulCloudlets());
        System.out.printf("Failed Cloudlets: %d%n", summary.failedCloudlets());
        System.out.printf("Other statuses: %d%n", summary.otherStatuses());
        System.out.println("ExecutionTime uses Cloudlet.getActualCPUTime(); it is not necessarily FinishTime - StartTime.");
        System.out.println("Cost allocation: VM CPU reservation cost distributed by each Cloudlet's actual CPU time; "
                + "RAM/storage are not duplicated and unmeasured data transfer is excluded.");
        System.out.println("Unavailable values are written as N/A.");
        System.out.printf("CSV Validation: %s%n", summary.validationPassed() ? "PASS" : "FAIL");
        System.out.println("==================================================");
    }

    /**
     * Confirms every returned Cloudlet was submitted and successful results match actual mappings/times.
     *
     * @param submitted original Cloudlet requests
     * @param received broker results returned by CloudSim
     * @param assignments intended VM bindings
     * @param vmHostIds actual allocated VM-to-Host IDs
     * @throws IllegalStateException if result IDs/status, mappings, times, or host records are inconsistent
     */
    private static void verifyCloudletResults(
            List<Cloudlet> submitted,
            List<Cloudlet> received,
            Map<Integer, CloudletAssignment> assignments,
            Map<Integer, Integer> vmHostIds) {
        Set<Integer> submittedIds = new HashSet<>();
        for (Cloudlet cloudlet : submitted) {
            require(submittedIds.add(cloudlet.getCloudletId()),
                    "Duplicate submitted Cloudlet " + cloudlet.getCloudletId());
        }
        Set<Integer> returnedIds = new HashSet<>();
        int successful = 0;
        int failed = 0;
        for (Cloudlet cloudlet : received) {
            require(returnedIds.add(cloudlet.getCloudletId()),
                    "Duplicate returned Cloudlet " + cloudlet.getCloudletId());
            require(submittedIds.contains(cloudlet.getCloudletId()),
                    "Broker returned an unsubmitted Cloudlet " + cloudlet.getCloudletId());
            CloudletCsvExporter.statusLabel(cloudlet.getCloudletStatus());
            if (cloudlet.getCloudletStatus() == Cloudlet.SUCCESS) {
                successful++;
                CloudletAssignment assignment = assignments.get(cloudlet.getCloudletId());
                require(assignment != null && cloudlet.getVmId() == assignment.vmId(),
                        "Cloudlet " + cloudlet.getCloudletId() + " ran on an unintended VM.");
                require(vmHostIds.containsKey(cloudlet.getVmId()),
                        "Cloudlet " + cloudlet.getCloudletId() + " ran on a VM without a Host.");
                require(Double.isFinite(cloudlet.getExecStartTime())
                                && cloudlet.getExecStartTime() >= 0.0
                                && Double.isFinite(cloudlet.getFinishTime())
                                && cloudlet.getFinishTime() >= cloudlet.getExecStartTime()
                                && Double.isFinite(cloudlet.getActualCPUTime())
                                && cloudlet.getActualCPUTime() >= 0.0,
                        "Cloudlet " + cloudlet.getCloudletId() + " has invalid execution timings.");
            } else {
                failed++;
            }
        }
        int unreturned = submitted.size() - returnedIds.size();
        System.out.printf("[RESULT] Cloudlet execution: %d submitted, %d successful, %d failed, %d unreturned%n",
                submitted.size(), successful, failed, unreturned);
    }

    private static void printHostConfiguration(SimulationConfig config, List<Host> hosts) {
        System.out.printf("HOST INFORMATION (%d total; capacities are configured values)%n", hosts.size());
        for (Host host : hosts) {
            System.out.printf(
                    "Host %02d | PEs: %d x %.0f MIPS | CPU: %,.0f MIPS | RAM: %,d MB | Storage: %,d MB | BW: %,d Mbps%n",
                    host.getId() + 1,
                    host.getNumberOfPes(),
                    host.getVmScheduler().getPeCapacity(),
                    (double) host.getTotalMips(),
                    host.getRam(),
                    host.getStorage(),
                    host.getBw());
        }
        System.out.printf("VM configuration: %d VMs | CPU: %,.0f MIPS total (%d PEs x %.0f MIPS/PE) | "
                + "RAM: %,d MB | Storage: %,d MB | BW: %,d Mbps | VMM: Xen%n%n",
                config.vmCount(),
                config.vmCpuMips(),
                config.vmPes(),
                config.vmCpuMips() / config.vmPes(),
                config.vmRamMb(),
                config.vmStorageMb(),
                config.vmBandwidthMbps());
    }

    private static void printVmResults(
            List<Vm> requestedVms,
            List<Vm> createdVms,
            Map<Integer, String> vmOwners,
            Map<Integer, Integer> vmHostIds) {
        Set<Integer> createdVmIds = new HashSet<>();
        for (Vm vm : createdVms) {
            createdVmIds.add(vm.getId());
        }
        System.out.printf("VM INFORMATION (%d requested, %d created)%n",
                requestedVms.size(), createdVms.size());
        for (Vm vm : requestedVms) {
            Integer hostId = createdVmIds.contains(vm.getId()) ? vmHostIds.get(vm.getId()) : null;
            System.out.printf(
                    "VM %02d | Owner: %-49s | Host: %-4s | CPU: %,.0f MIPS | RAM: %,d MB | "
                            + "Storage: %,d MB | BW: %,d Mbps | Status: %s%n",
                    vm.getId(),
                    vmOwners.get(vm.getId()),
                    hostId == null ? "N/A" : String.format("%02d", hostId + 1),
                    vm.getMips() * vm.getNumberOfPes(),
                    vm.getRam(),
                    vm.getSize(),
                    vm.getBw(),
                    hostId == null ? "FAILED" : "CREATED");
        }
        System.out.println();
    }

    private static void printCloudletResults(
            List<Cloudlet> submitted,
            List<Cloudlet> received,
            Map<Integer, CloudletAssignment> assignments,
            Map<Integer, Integer> vmHostIds) {
        Map<Integer, Cloudlet> receivedById = new HashMap<>();
        for (Cloudlet cloudlet : received) {
            receivedById.put(cloudlet.getCloudletId(), cloudlet);
        }
        System.out.println("CLOUDLET RESULTS");
        System.out.println("ID | User | Team | VM | Host | PEs | Length (MI) | Status | Start (s) | Finish (s) | CPU execution (s)");
        for (Cloudlet requested : submitted) {
            Cloudlet result = receivedById.get(requested.getCloudletId());
            CloudletAssignment assignment = assignments.get(requested.getCloudletId());
            Integer hostId = result == null ? null : vmHostIds.get(result.getVmId());
            String status = result == null ? "NOT_RETURNED" : result.getCloudletStatusString();
            double start = result == null ? -1.0 : result.getExecStartTime();
            double finish = result == null ? -1.0 : result.getFinishTime();
            double cpuTime = result == null ? -1.0 : result.getActualCPUTime();
            System.out.printf(
                    "%02d | %4d | %-49s | %02d | %-4s | %3d | %,10d | %-12s | %9.3f | %10.3f | %16.3f%n",
                    requested.getCloudletId(),
                    requested.getUserId(),
                    assignment.teamName(),
                    assignment.vmId(),
                    hostId == null ? "N/A" : String.format("%02d", hostId + 1),
                    requested.getNumberOfPes(),
                    requested.getCloudletLength(),
                    status,
                    start,
                    finish,
                    cpuTime);
        }
        System.out.println();
    }

    private static void printResourceSummary(Map<Integer, HostResourceSnapshot> hosts) {
        double totalCpu = 0.0;
        double allocatedCpu = 0.0;
        long totalRam = 0;
        long allocatedRam = 0;
        long totalStorage = 0;
        long allocatedStorage = 0;
        long totalBw = 0;
        long allocatedBw = 0;

        System.out.println("RESOURCE AVAILABILITY AFTER VM ALLOCATION");
        System.out.println("Host | CPU allocated/available/total (MIPS) | RAM allocated/available/total (MB) | "
                + "Storage allocated/available/total (MB) | BW allocated/available/total (Mbps)");
        for (HostResourceSnapshot host : hosts.values()) {
            double hostCpu = host.cpuTotalMips();
            double hostAllocatedCpu = host.cpuAllocatedMips();
            long hostRam = host.ramTotalMb();
            long hostAllocatedRam = host.ramAllocatedMb();
            long hostStorage = host.storageTotalMb();
            long hostAllocatedStorage = host.storageAllocatedMb();
            long hostBw = host.bandwidthTotalMbps();
            long hostAllocatedBw = host.bandwidthAllocatedMbps();
            totalCpu += hostCpu;
            allocatedCpu += hostAllocatedCpu;
            totalRam += hostRam;
            allocatedRam += hostAllocatedRam;
            totalStorage += hostStorage;
            allocatedStorage += hostAllocatedStorage;
            totalBw += hostBw;
            allocatedBw += hostAllocatedBw;
            System.out.printf(
                    "%02d   | %,.0f / %,.0f / %,.0f | %,d / %,d / %,d | %,d / %,d / %,d | %,d / %,d / %,d%n",
                    host.hostId() + 1,
                    hostAllocatedCpu,
                    hostCpu - hostAllocatedCpu,
                    hostCpu,
                    hostAllocatedRam,
                    hostRam - hostAllocatedRam,
                    hostRam,
                    hostAllocatedStorage,
                    hostStorage - hostAllocatedStorage,
                    hostStorage,
                    hostAllocatedBw,
                    hostBw - hostAllocatedBw,
                    hostBw);
        }
        System.out.printf("Total allocated/available/capacity: CPU %,.0f/%,.0f/%,.0f MIPS | "
                + "RAM %,d/%,d/%,d MB | Storage %,d/%,d/%,d MB | Bandwidth %,d/%,d/%,d Mbps%n",
                allocatedCpu,
                totalCpu - allocatedCpu,
                totalCpu,
                allocatedRam,
                totalRam - allocatedRam,
                totalRam,
                allocatedStorage,
                totalStorage - allocatedStorage,
                totalStorage,
                allocatedBw,
                totalBw - allocatedBw,
                totalBw);
        System.out.println("CPU figures are VM scheduler reservations. RAM, storage, and bandwidth figures are "
                + "configured VM allocations, not dynamic utilization. Snapshot is after VM creation and before "
                + "broker shutdown releases VMs; no network packet transfer is modeled.");
        System.out.println();
    }

    private static void printFinalSummary(
            SimulationConfig config,
            List<Vm> requestedVms,
            List<Vm> createdVms,
            List<Cloudlet> submitted,
            List<Cloudlet> received,
            double simulationTime,
            int hostCount) {
        long completed = received.stream()
                .filter(cloudlet -> cloudlet.getCloudletStatus() == Cloudlet.SUCCESS)
                .count();
        long failedReturned = received.size() - completed;
        long unreturned = submitted.size() - received.size();
        long failedOrUnreturned = failedReturned + unreturned;
        System.out.println("FINAL SUMMARY");
        System.out.printf("Hosts created: %d%n", hostCount);
        System.out.printf("VMs requested: %d | VMs created: %d | VMs failed: %d%n",
                requestedVms.size(), createdVms.size(), requestedVms.size() - createdVms.size());
        System.out.printf("Cloudlets submitted: %d | Cloudlets completed: %d | Failed/unreturned: %d%n",
                submitted.size(), completed, failedOrUnreturned);
        System.out.printf("Total simulation time: %.3f seconds%n", simulationTime);
        System.out.printf("Configured host CPU capacity: %,.0f MIPS/Host; VM CPU reservation: %,.0f MIPS/VM%n",
                config.hostMips(), config.vmCpuMips());
        System.out.println("Cloudlet computation used CloudSim's time-shared schedulers; network packet simulation "
                + "is not included.");
    }

    private static Map<Integer, Vm> indexVms(List<Vm> vms) {
        Map<Integer, Vm> indexed = new HashMap<>();
        for (Vm vm : vms) {
            if (indexed.putIfAbsent(vm.getId(), vm) != null) {
                throw new IllegalStateException("Duplicate VM ID: " + vm.getId());
            }
        }
        return indexed;
    }

    private static String formatId(int id) {
        return String.format("%02d", id);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private static Map<Integer, HostResourceSnapshot> captureHostResources(
            SimulationConfig config,
            List<Host> hosts) {
        Map<Integer, HostResourceSnapshot> snapshots = new LinkedHashMap<>();
        for (Host host : hosts) {
            double cpuTotal = host.getTotalMips();
            snapshots.put(host.getId(), new HostResourceSnapshot(
                    host.getId(),
                    cpuTotal,
                    cpuTotal - host.getVmScheduler().getAvailableMips(),
                    host.getRam(),
                    host.getRamProvisioner().getUsedRam(),
                    config.hostStorageMb(),
                    config.hostStorageMb() - host.getStorage(),
                    host.getBw(),
                    host.getBwProvisioner().getUsedBw()));
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(snapshots));
    }

    /**
     * Intended owner and VM binding for one Cloudlet request.
     *
     * @param teamName team that owns the workload item
     * @param vmId explicitly assigned VM ID
     */
    record CloudletAssignment(String teamName, int vmId) {
    }

    /** Captures reserved Host resources after VM creation; capacities use MIPS, MiB, and Mbps. */
    private record HostResourceSnapshot(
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
     * Records actual CloudSim VM creation/destruction times for lifecycle-based cost calculation.
     */
    private static final class LifecycleCompanyDatacenter extends Datacenter {

        private final Map<Integer, Double> vmCreationTimes = new LinkedHashMap<>();
        private final Map<Integer, Double> vmDestructionTimes = new LinkedHashMap<>();

        /**
         * Creates the company Datacenter while retaining its normal CloudSim lifecycle behavior.
         *
         * @param name entity name registered with CloudSim
         * @param characteristics CPU/OS/VMM and Host characteristics
         * @param allocationPolicy VM placement policy
         * @param storageList Datacenter storage devices
         * @param schedulingInterval periodic scheduling interval in seconds
         * @throws Exception if CloudSim rejects Datacenter construction
         */
        private LifecycleCompanyDatacenter(
                String name,
                DatacenterCharacteristics characteristics,
                BalancedVmAllocationPolicy allocationPolicy,
                List<org.cloudbus.cloudsim.Storage> storageList,
                double schedulingInterval) throws Exception {
            super(name, characteristics, allocationPolicy, storageList, schedulingInterval);
        }

        @Override
        protected void processVmCreate(SimEvent event, boolean acknowledge) {
            Vm vm = (Vm) event.getData();
            super.processVmCreate(event, acknowledge);
            if (vm.getHost() != null) {
                // Record only successful placement, using the simulation clock rather than a configured estimate.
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
     * Captures actual VM/Host and resource snapshots before CloudSim clears broker lists at shutdown.
     */
    private static final class TrackingDatacenterBroker extends DatacenterBroker {

        private final SimulationConfig config;
        private final List<Host> hosts;
        private final BalancedVmAllocationPolicy allocationPolicy;
        private final int expectedVmCount;
        private List<Vm> createdVmSnapshot = List.of();
        private Map<Integer, Integer> vmHostIdSnapshot = Map.of();
        private Map<Integer, HostResourceSnapshot> hostResourceSnapshot = Map.of();
        private boolean allocationCaptured;

        /**
         * Creates a broker that can verify its allocation against the submitted resource plan.
         *
         * @param name broker entity name
         * @param config simulation configuration used for validation
         * @param hosts physical Host instances in the Datacenter
         * @param allocationPolicy policy whose recorded mappings are checked
         * @param expectedVmCount expected number of created VMs
         * @throws Exception if CloudSim rejects Broker construction
         */
        private TrackingDatacenterBroker(
                String name,
                SimulationConfig config,
                List<Host> hosts,
                BalancedVmAllocationPolicy allocationPolicy,
                int expectedVmCount) throws Exception {
            super(name);
            this.config = config;
            this.hosts = hosts;
            this.allocationPolicy = allocationPolicy;
            this.expectedVmCount = expectedVmCount;
        }

        @Override
        protected void processVmCreate(SimEvent event) {
            super.processVmCreate(event);
            if (!allocationCaptured && getVmsAcks() >= getVmsRequested()) {
                // CloudSim 3.0.3 clears created-VM bookkeeping during Datacenter cleanup;
                // snapshot placements and resource usage when all creation acknowledgements arrive.
                createdVmSnapshot = List.copyOf(getVmsCreatedList());
                Map<Integer, Integer> hostIds = new LinkedHashMap<>();
                for (Vm vm : createdVmSnapshot) {
                    if (vm.getHost() != null) {
                        hostIds.put(vm.getId(), vm.getHost().getId());
                    }
                }
                vmHostIdSnapshot = Map.copyOf(hostIds);
                verifyVmAllocations(config, getVmList(), createdVmSnapshot, hosts, allocationPolicy);
                require(createdVmSnapshot.size() == expectedVmCount,
                        "Broker created an unexpected number of VMs.");
                verifyInsufficientResourceAllocation(config, getId(), allocationPolicy, hosts.get(0));
                hostResourceSnapshot = captureHostResources(config, hosts);
                allocationCaptured = true;
            }
        }

        private List<Vm> createdVmsSnapshot() {
            return createdVmSnapshot;
        }

        private Map<Integer, Integer> vmHostIds() {
            return vmHostIdSnapshot;
        }

        private Map<Integer, HostResourceSnapshot> hostResourceSnapshots() {
            return hostResourceSnapshot;
        }
    }

    /**
     * Immutable units and resource counts for one simulation run.
     *
     * <p>Host and VM RAM/storage fields are MiB, bandwidth fields are Mbps, CPU fields are
     * aggregate MIPS, Cloudlet lengths are MI, and Cloudlet file/output sizes are bytes.
     * Default Hosts provide 20,000 MIPS over eight 2,500-MIPS PEs. Default VMs reserve
     * two vPEs at 2,000 MIPS each, 4,096 MiB RAM, 100,000 MiB storage, and 1,000 Mbps.
     * Placement is capped at two VMs per Host; Cloudlets request one PE.</p>
     *
     * @param hostCount number of physical Hosts
     * @param hostPes processing elements per Host
     * @param hostMips aggregate CPU capacity per Host in MIPS
     * @param hostRamMb RAM per Host in MiB
     * @param hostStorageMb storage per Host in MiB
     * @param hostBandwidthMbps bandwidth per Host in Mbps
     * @param vmCount requested VM count
     * @param vmPes virtual PEs per VM
     * @param vmCpuMips aggregate VM CPU in MIPS
     * @param vmRamMb RAM per VM in MiB
     * @param vmStorageMb storage per VM in MiB
     * @param vmBandwidthMbps provisioned VM bandwidth in Mbps
     * @param maxVmsPerHost placement limit for the baseline policy
     * @param cloudletPes PEs requested by each Cloudlet
     * @param cloudletFileSizeBytes workload input-size metadata in bytes
     * @param cloudletOutputSizeBytes workload output-size metadata in bytes
     * @param lightCloudletLengthMi light workload length in MI
     * @param mediumCloudletLengthMi medium workload length in MI
     * @param heavyCloudletLengthMi heavy workload length in MI
     */
    public record SimulationConfig(
            int hostCount,
            int hostPes,
            double hostMips,
            int hostRamMb,
            long hostStorageMb,
            long hostBandwidthMbps,
            int vmCount,
            int vmPes,
            double vmCpuMips,
            int vmRamMb,
            long vmStorageMb,
            long vmBandwidthMbps,
            int maxVmsPerHost,
            int cloudletPes,
            long cloudletFileSizeBytes,
            long cloudletOutputSizeBytes,
            long lightCloudletLengthMi,
            long mediumCloudletLengthMi,
            long heavyCloudletLengthMi) {

        /**
         * Returns the fixed baseline resource profile and 6-team workload.
         *
         * @return default configuration: 6 Hosts, 12 VMs, 18 Cloudlets
         */
        public static SimulationConfig defaults() {
            return new SimulationConfig(
                    6,
                    8,
                    20_000.0,
                    32_768,
                    1_000_000L,
                    10_000L,
                    12,
                    2,
                    4_000.0,
                    4_096,
                    100_000L,
                    1_000L,
                    2,
                    1,
                    300L,
                    300L,
                    10_000L,
                    20_000L,
                    40_000L);
        }

        /**
         * Ensures capacities, PE shapes, placement limits, and workload demands are compatible.
         *
         * @throws IllegalStateException if any configured resource relationship is invalid
         */
        void validate() {
            require(hostCount > 0 && hostPes > 0 && hostMips > 0.0
                    && hostRamMb > 0 && hostStorageMb > 0 && hostBandwidthMbps > 0,
                    "Host resource configuration must be positive.");
            require(vmCount >= TEAM_NAMES.length * 2 && vmPes > 0 && vmCpuMips > 0.0
                    && vmRamMb > 0 && vmStorageMb > 0 && vmBandwidthMbps > 0,
                    "VM configuration must be positive and include the 12 team/shared VMs.");
            require(maxVmsPerHost > 0 && cloudletPes > 0
                    && cloudletFileSizeBytes >= 0 && cloudletOutputSizeBytes >= 0
                    && lightCloudletLengthMi > 0 && mediumCloudletLengthMi > 0 && heavyCloudletLengthMi > 0,
                    "Cloudlet and placement configuration is invalid.");
            require(hostMips % hostPes == 0.0 && vmCpuMips % vmPes == 0.0,
                    "CPU capacities must divide evenly among PEs.");
            require(vmPes <= hostPes && vmCpuMips / vmPes <= hostMips / hostPes,
                    "Each VM PE must fit within one physical PE for VmSchedulerTimeShared.");
            require(hostCount * maxVmsPerHost >= vmCount,
                    "Configured placement policy cannot place all requested VMs.");
            require(hostRamMb >= vmRamMb && hostStorageMb >= vmStorageMb
                    && hostBandwidthMbps >= vmBandwidthMbps,
                    "A Host must be able to accommodate at least one configured VM.");
            require(cloudletPes <= vmPes,
                    "Cloudlet PE demand cannot exceed the configured VM PE count.");
        }
    }

    /**
     * Baseline deterministic placement: fill each Host up to its VM-count cap before advancing.
     *
     * <p>The inherited CloudSim policy remains responsible for actual PE, MIPS, RAM, bandwidth,
     * and storage reservation. The cap adds a placement rule; it does not replace capacity checks.</p>
     */
    private static final class BalancedVmAllocationPolicy extends VmAllocationPolicySimple {

        private final int maxVmsPerHost;

        /**
         * Creates the baseline placement policy.
         *
         * @param hosts ordered physical Host list
         * @param maxVmsPerHost maximum VM count before trying the next Host
         */
        private BalancedVmAllocationPolicy(List<? extends Host> hosts, int maxVmsPerHost) {
            super(hosts);
            this.maxVmsPerHost = maxVmsPerHost;
        }

        /**
         * Tries Hosts in list order while respecting the configured VM-count cap.
         *
         * @param vm requested VM
         * @return true only after CloudSim has allocated the VM on a Host
         */
        @Override
        public boolean allocateHostForVm(Vm vm) {
            for (Host host : getHostList()) {
                if (host.getVmList().size() < maxVmsPerHost
                        && super.allocateHostForVm(vm, host)) {
                    return true;
                }
            }
            return false;
        }
    }
}
