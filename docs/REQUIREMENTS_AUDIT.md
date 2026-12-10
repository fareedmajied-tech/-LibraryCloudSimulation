# Project Requirements Audit

This audit maps the requirements supplied in the conversation to the current source, report, and available runtime evidence. "Implemented" describes source/document coverage; it does not imply a successful recent simulation run.

| Requirement | Status | Evidence and remaining gap |
|---|---|---|
| Company scenario, organization, teams, and services | Implemented | The official report describes Afaq Waei as a hypothetical digital knowledge-services company, its six teams, responsibilities, workflows, and services. The compute workload maps 18 Cloudlets to the six-team scenario. |
| CloudSim network topology with nodes, links, bandwidth, and delay | Partial | `NetworkTopologyModel` defines 16 nodes and 15 links; `AfaqWaeiNetworkSimulation` maps CloudSim entities and registers links with `NetworkTopology`, then runs four 1-Mbit probes. It is not a `NetworkDatacenter`/switch-entity simulation and does not connect probe traffic to Cloudlets or model contention. The probe results are historical; this audit could not confirm a new runtime run. |
| Datacenter, Hosts, VMs, Cloudlets, and resource assignments | Implemented in source; runtime unverified | Defaults define 6 Hosts, 8 PEs and 20,000 MIPS per Host, 12 VMs, and 18 Cloudlets. The broker records actual VM-to-Host placement and the simulation validates resource limits. A fresh run was not confirmed. |
| Placement and scheduling comparison; execution, waiting, and CPU metrics | Implemented in source; runtime unverified | `SchedulingComparisonRunner` defines First/Best/Worst Fit × TimeShared/SpaceShared and calculates execution time, waiting time, makespan, work-derived CPU utilization, and static reservation ratios. No fresh scheduling result table is available for this audit. |
| Cost by CPU-time, memory, storage, and bandwidth; identify a low-cost VM profile | Partial; reserved-bandwidth model configured, runtime unverified | CPU, RAM, and storage use explicit educational rates. Historical subtotals are Economy $0.01581300, Balanced $0.02028600, and Performance $0.04057200; they exclude bandwidth and remain valid only as historical partial results. `EconomicComparisonRunner` now selects a reserved-capacity estimate derived as $0.01/decimal-GB × 450 GB per Gbps-hour = $4.50/Gbps-hour, charging provisioned bandwidth for the observed VM lifetime. This assumes full utilization for conversion and is not measured traffic or a provider quotation. No scenario totals using this model have been runtime-verified; do not replace the historical results or claim a validated complete-cost winner. |
| Cloudlet results CSV with the exact eight columns | Exporter implemented; output missing | The exporter uses CloudSim results and actual mappings, UTF-8, CSV quoting, `N/A` for unavailable fields, and read-back validation. `results/csv/afaq_waei_cloudlet_results.csv` does not exist; exported rows, sample rows, and PASS validation are therefore unavailable. |
| Java sources, official report, images, tables, graphs, and conclusion | Partial | The 15 Java files and bilingual HTML report are present. The report includes topology/compute diagrams, tables, formulas, and historical-result charts added in this audit. The required PDF is not present. |
| Code documentation and JavaDoc | Implemented; revalidated | All 15 Java files have file headers and JavaDoc. The current source compiles with Java 21 `-Xlint:all`, and JavaDoc passes `-Xdoclint:all -Werror`. |

## Runtime verification attempt

Two attempts to start `simulation.compute.CompanyCloudSimulation` through Java Debug did not establish a session within 120 seconds. One used automatic build/classpath resolution; the other used the compiled classes and explicit local JAR classpath. A single status check after each attempt found no active debug session. The Java Debug terminal showed `CommandNotFoundException`, but no usable CloudSim output was available. No further launch was attempted. The CSV remained absent.

Accordingly, do not report the current runtime, CSV, scheduling suite, topology probes, `NetworkTest01`, or current cost suite as passing. Previously recorded economic and network values are retained as historical evidence only.

## Completion blockers

1. Diagnose the Java Debug terminal command error in the user's Eclipse/VS Code environment, then run each existing entry point once and save the complete console output.
2. Verify the generated CSV row-by-row against the completed CloudSim results.
3. Run and validate `EconomicComparisonRunner` with its explicitly documented reserved-capacity assumption before reporting modeled scenario totals. Do not treat the estimate as measured traffic, a provider quotation, or infer Cloudlet traffic from file-size metadata.
4. Export the official HTML report to PDF after runtime results and the audit status are final.

No CloudSim source, existing network test, or existing network transfer calculator was modified in this audit.
