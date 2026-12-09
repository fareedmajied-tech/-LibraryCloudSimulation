/**
 * File: CloudletCsvExporter.java
 * Package: simulation.compute
 *
 * Purpose: Exports completed and non-completed CloudSim Cloudlet records to a validated UTF-8 CSV.
 * Responsibilities: Collects actual results, resolves VM/Host IDs, formats/escapes rows, writes the file,
 * and parses it again for structural and value validation.
 * Related components: CompanyCloudSimulation, CloudletCostAllocator, Cloudlet, Vm, and Host.
 * Important dependencies: Java NIO file APIs and CloudSim 3.0.3 Cloudlet status/time getters.
 * Architecture: Compute result-collection and export layer; it never starts a simulation.
 */
package simulation.compute;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

import org.cloudbus.cloudsim.Cloudlet;

/**
 * Writes and validates CloudSim results after the caller has completed a simulation.
 *
 * <p>Unavailable IDs, times, or costs are represented by {@code N/A}. A successful status is
 * exported only from the actual CloudSim result; submitted-but-not-returned Cloudlets keep their
 * actual non-success status and do not receive invented times.</p>
 */
public final class CloudletCsvExporter {

    /** Required CSV schema in the exact order consumed by the report and validator. */
    public static final List<String> REQUIRED_HEADER = List.of(
            "CloudletId", "VMId", "HostId", "StartTime",
            "FinishTime", "ExecutionTime", "Cost", "Status");

    private static final String MISSING_VALUE = "N/A";

    /** Creates a stateless exporter; output paths are supplied per export operation. */
    public CloudletCsvExporter() {
    }

    /**
     * Writes rows, overwrites an existing file, then parses the written CSV to verify it.
     *
     * @param outputFile destination path; parent directories are created when needed
     * @param records ordered Cloudlet records collected from one completed simulation
     * @return resolved absolute path, counts, and the result of read-back validation
     * @throws IllegalArgumentException if the path/records are invalid or IDs repeat
     * @throws IOException if directory creation, writing, or read-back fails
     * @throws IllegalStateException if the written file does not match the collected records
     */
    public ExportSummary export(Path outputFile, List<CloudletCsvRecord> records) throws IOException {
        if (outputFile == null || records == null) {
            throw new IllegalArgumentException("CSV output path and result records are required.");
        }
        verifyCsvEscaping();

        Path absolutePath = outputFile.toAbsolutePath().normalize();
        Path parent = absolutePath.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("CSV output file must have a parent directory.");
        }
        Files.createDirectories(parent);

        // Build the complete file before writing so an empty/partial row cannot be appended accidentally.
        List<String> lines = new ArrayList<>(records.size() + 1);
        lines.add(encodeRow(REQUIRED_HEADER));
        Set<Integer> cloudletIds = new HashSet<>();
        for (CloudletCsvRecord record : records) {
            if (record == null || !cloudletIds.add(record.cloudletId())) {
                throw new IllegalArgumentException("CSV records must be non-null with unique Cloudlet IDs.");
            }
            lines.add(encodeRow(record.columns()));
        }
        Files.writeString(
                absolutePath,
                String.join("\r\n", lines) + "\r\n",
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);

        Validation validation = validate(absolutePath, records);
        if (!validation.passed()) {
            throw new IllegalStateException("CSV validation failed: " + String.join("; ", validation.errors()));
        }

        int successful = (int) records.stream().filter(record -> "SUCCESS".equals(record.status())).count();
        int failed = (int) records.stream().filter(record -> switch (record.status()) {
            case "FAILED", "CANCELED", "RESOURCE_UNAVAILABLE" -> true;
            default -> false;
        }).count();
        return new ExportSummary(
                absolutePath,
                records.size(),
                successful,
                failed,
                records.size() - successful - failed,
                validation.passed());
    }

    /**
     * Joins requests with the broker's returned CloudSim instances by Cloudlet ID.
     *
     * <p>Returned objects provide actual status, VM assignment, and times. A request missing from
     * the returned list is retained with its actual request status and unavailable measurements.</p>
     *
     * @param submitted Cloudlets submitted to the broker
     * @param returned Cloudlets returned by the broker after simulation
     * @param vmHostIds verified VM ID to actual Host ID mapping
     * @param costByCloudletId allocated CPU cost in USD, if available
     * @return one immutable record per submitted Cloudlet, in submission order
     * @throws IllegalArgumentException if inputs are null, IDs duplicate, or a returned result was not submitted
     */
    public List<CloudletCsvRecord> collectRecords(
            List<Cloudlet> submitted,
            List<Cloudlet> returned,
            Map<Integer, Integer> vmHostIds,
            Map<Integer, OptionalDouble> costByCloudletId) {
        if (submitted == null || returned == null || vmHostIds == null || costByCloudletId == null) {
            throw new IllegalArgumentException("Cloudlet results and verified mappings are required.");
        }

        Map<Integer, Cloudlet> returnedById = new HashMap<>();
        for (Cloudlet cloudlet : returned) {
            if (returnedById.putIfAbsent(cloudlet.getCloudletId(), cloudlet) != null) {
                throw new IllegalArgumentException(
                        "Duplicate returned Cloudlet ID: " + cloudlet.getCloudletId());
            }
        }

        Set<Integer> submittedIds = new HashSet<>();
        List<CloudletCsvRecord> records = new ArrayList<>(submitted.size());
        for (Cloudlet request : submitted) {
            if (!submittedIds.add(request.getCloudletId())) {
                throw new IllegalArgumentException(
                        "Duplicate submitted Cloudlet ID: " + request.getCloudletId());
            }
            Cloudlet result = returnedById.getOrDefault(request.getCloudletId(), request);
            int vmId = result.getVmId();
            OptionalInt csvVmId = vmId >= 0 ? OptionalInt.of(vmId) : OptionalInt.empty();
            Integer hostId = vmId >= 0 ? vmHostIds.get(vmId) : null;
            OptionalInt csvHostId = hostId == null || hostId < 0
                    ? OptionalInt.empty()
                    : OptionalInt.of(hostId);
            boolean hasReturnedResult = returnedById.containsKey(request.getCloudletId());
            double actualCpuTime = result.getActualCPUTime();
            OptionalDouble startTime = hasReturnedResult
                    ? nonNegativeFinite(result.getExecStartTime())
                    : OptionalDouble.empty();
            OptionalDouble finishTime = Cloudlet.SUCCESS == result.getCloudletStatus()
                    ? nonNegativeFinite(result.getFinishTime())
                    : OptionalDouble.empty();
            OptionalDouble executionTime = hasReturnedResult
                    ? nonNegativeFinite(actualCpuTime)
                    : OptionalDouble.empty();
            OptionalDouble cost = costByCloudletId.getOrDefault(
                    request.getCloudletId(), OptionalDouble.empty());

            records.add(new CloudletCsvRecord(
                    result.getCloudletId(),
                    csvVmId,
                    csvHostId,
                    startTime,
                    finishTime,
                    executionTime,
                    cost,
                    statusLabel(result.getCloudletStatus())));
        }
        if (returnedById.keySet().stream().anyMatch(id -> !submittedIds.contains(id))) {
            throw new IllegalArgumentException("CloudSim returned a Cloudlet that was not submitted.");
        }
        return List.copyOf(records);
    }

    /**
     * Converts a CloudSim 3.0.3 Cloudlet status constant to a stable readable CSV label.
     *
     * @param statusCode actual CloudSim status constant
     * @return supported status label
     * @throws IllegalStateException if the CloudSim status is not handled by this exporter
     */
    public static String statusLabel(int statusCode) {
        return switch (statusCode) {
            case Cloudlet.CREATED -> "CREATED";
            case Cloudlet.READY -> "READY";
            case Cloudlet.QUEUED -> "QUEUED";
            case Cloudlet.INEXEC -> "IN_EXECUTION";
            case Cloudlet.SUCCESS -> "SUCCESS";
            case Cloudlet.FAILED -> "FAILED";
            case Cloudlet.CANCELED -> "CANCELED";
            case Cloudlet.PAUSED -> "PAUSED";
            case Cloudlet.RESUMED -> "RESUMED";
            case Cloudlet.FAILED_RESOURCE_UNAVAILABLE -> "RESOURCE_UNAVAILABLE";
            default -> throw new IllegalStateException("Unsupported CloudSim Cloudlet status: " + statusCode);
        };
    }

    private static Validation validate(Path path, List<CloudletCsvRecord> expectedRecords) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) == 0L) {
            return new Validation(false, 0, List.of("Output file is missing or empty."));
        }
        List<List<String>> parsed = parseCsv(Files.readString(path, StandardCharsets.UTF_8));
        List<String> errors = new ArrayList<>();
        if (parsed.isEmpty() || !REQUIRED_HEADER.equals(parsed.get(0))) {
            errors.add("CSV header does not match the required columns and order.");
        }
        if (parsed.size() - 1 != expectedRecords.size()) {
            errors.add("Parsed record count differs from the collected Cloudlet count.");
        }

        int dataRows = Math.max(0, parsed.size() - 1);
        for (int index = 0; index < dataRows; index++) {
            List<String> actual = parsed.get(index + 1);
            if (actual.size() != REQUIRED_HEADER.size()) {
                errors.add("Data row " + (index + 1) + " does not contain exactly eight columns.");
                continue;
            }
            if (index < expectedRecords.size()
                    && !expectedRecords.get(index).columns().equals(actual)) {
                errors.add("Data row " + (index + 1) + " does not match its CloudSim result.");
            }
        }
        return new Validation(errors.isEmpty(), dataRows, List.copyOf(errors));
    }

    /**
     * Parses quoted CSV fields, including escaped quotes and embedded line breaks.
     * The state machine rejects malformed quotes instead of silently shifting columns.
     */
    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        // Once a quoted field closes, only a delimiter or record separator is legal.
        boolean afterClosingQuote = false;

        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (inQuotes) {
                if (current == '"') {
                    if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
                        field.append('"');
                        index++;
                    } else {
                        inQuotes = false;
                        afterClosingQuote = true;
                    }
                } else {
                    field.append(current);
                }
                continue;
            }

            if (afterClosingQuote) {
                if (current == ',') {
                    row.add(field.toString());
                    field.setLength(0);
                    afterClosingQuote = false;
                } else if (current == '\r' || current == '\n') {
                    row.add(field.toString());
                    rows.add(List.copyOf(row));
                    row.clear();
                    field.setLength(0);
                    afterClosingQuote = false;
                    if (current == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                        index++;
                    }
                } else {
                    throw new IllegalArgumentException("Unexpected character after a quoted CSV field.");
                }
                continue;
            }

            if (current == '"') {
                if (field.length() != 0) {
                    throw new IllegalArgumentException("Quote found inside an unquoted CSV field.");
                }
                inQuotes = true;
            } else if (current == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (current == '\r' || current == '\n') {
                row.add(field.toString());
                rows.add(List.copyOf(row));
                row.clear();
                field.setLength(0);
                if (current == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
            } else {
                field.append(current);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("CSV contains an unterminated quoted field.");
        }
        if (afterClosingQuote || field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(List.copyOf(row));
        }
        return List.copyOf(rows);
    }

    /** Encodes exactly eight fields in the required order, applying RFC-style quote escaping. */
    private static String encodeRow(List<String> values) {
        if (values.size() != REQUIRED_HEADER.size()) {
            throw new IllegalArgumentException("Every CSV row must contain exactly eight fields.");
        }
        return values.stream()
                .map(CloudletCsvExporter::escape)
                .reduce((first, second) -> first + "," + second)
                .orElseThrow();
    }

    /** Quotes fields containing CSV delimiters, quote characters, or line breaks. */
    private static String escape(String value) {
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static OptionalDouble nonNegativeFinite(double value) {
        return Double.isFinite(value) && value >= 0.0
                ? OptionalDouble.of(value)
                : OptionalDouble.empty();
    }

    private static void verifyCsvEscaping() {
        String multiline = "FAILED, \"reason\"\r\ncontinued";
        List<String> expected = List.of("11", "2", "0", "0.000000", "N/A", "N/A", "N/A", multiline);
        List<List<String>> parsed = parseCsv(encodeRow(expected));
        if (!parsed.equals(List.of(expected))) {
            throw new IllegalStateException("CSV escaping failed its quoted-comma/newline round-trip check.");
        }
    }

    private static String numeric(OptionalDouble value, int decimalPlaces) {
        if (value.isEmpty()) {
            return MISSING_VALUE;
        }
        return String.format(Locale.ROOT, "%." + decimalPlaces + "f", value.getAsDouble());
    }

    /**
     * One export row in the required CSV column order.
     *
     * @param cloudletId CloudSim Cloudlet ID
     * @param vmId actual VM ID, or empty when no valid assignment is known
     * @param hostId actual Host ID, or empty when the VM-to-Host mapping is unavailable
     * @param startTimeSeconds CloudSim execution start time in seconds
     * @param finishTimeSeconds CloudSim finish time in seconds, present only for success
     * @param executionTimeSeconds Cloudlet actual CPU execution time in seconds
     * @param costUsd allocated CPU cost in USD
     * @param status readable label derived from the CloudSim status constant
     */
    public record CloudletCsvRecord(
            int cloudletId,
            OptionalInt vmId,
            OptionalInt hostId,
            OptionalDouble startTimeSeconds,
            OptionalDouble finishTimeSeconds,
            OptionalDouble executionTimeSeconds,
            OptionalDouble costUsd,
            String status) {

        /**
         * Validates field ranges and the relationship between status and available times.
         *
         * @param cloudletId non-negative Cloudlet ID
         * @param vmId optional actual VM ID
         * @param hostId optional actual Host ID; cannot exist without a VM ID
         * @param startTimeSeconds optional start time in seconds
         * @param finishTimeSeconds optional successful finish time in seconds
         * @param executionTimeSeconds optional actual CPU time in seconds
         * @param costUsd optional allocated cost in USD
         * @param status non-blank CloudSim-derived status label
         * @throws IllegalArgumentException if values are invalid or a successful result lacks required times
         */
        public CloudletCsvRecord {
            if (cloudletId < 0 || vmId == null || hostId == null
                    || startTimeSeconds == null || finishTimeSeconds == null
                    || executionTimeSeconds == null || costUsd == null
                    || status == null || status.isBlank()) {
                throw new IllegalArgumentException("CSV record fields must be present or explicitly unavailable.");
            }
            if ((vmId.isPresent() && vmId.getAsInt() < 0)
                    || (hostId.isPresent() && hostId.getAsInt() < 0)
                    || (hostId.isPresent() && vmId.isEmpty())) {
                throw new IllegalArgumentException("CSV VM/Host IDs are invalid.");
            }
            requireNonNegativeFinite(startTimeSeconds, "start time");
            requireNonNegativeFinite(finishTimeSeconds, "finish time");
            requireNonNegativeFinite(executionTimeSeconds, "execution time");
            requireNonNegativeFinite(costUsd, "cost");
            if (finishTimeSeconds.isPresent() && !"SUCCESS".equals(status)) {
                throw new IllegalArgumentException("A finish time may only be exported for a successful Cloudlet.");
            }
            if ("SUCCESS".equals(status)
                    && (startTimeSeconds.isEmpty()
                            || finishTimeSeconds.isEmpty()
                            || executionTimeSeconds.isEmpty()
                            || finishTimeSeconds.getAsDouble() < startTimeSeconds.getAsDouble())) {
                throw new IllegalArgumentException(
                        "A successful Cloudlet must have valid start, finish, and CPU execution times.");
            }
        }

        /** Returns the record as eight serialized fields in {@link #REQUIRED_HEADER} order. */
        private List<String> columns() {
            return List.of(
                    Integer.toString(cloudletId),
                    vmId.isPresent() ? Integer.toString(vmId.getAsInt()) : MISSING_VALUE,
                    hostId.isPresent() ? Integer.toString(hostId.getAsInt()) : MISSING_VALUE,
                    numeric(startTimeSeconds, 6),
                    numeric(finishTimeSeconds, 6),
                    numeric(executionTimeSeconds, 6),
                    numeric(costUsd, 8),
                    status);
        }

        private static void requireNonNegativeFinite(OptionalDouble value, String field) {
            if (value.isPresent()
                    && (!Double.isFinite(value.getAsDouble()) || value.getAsDouble() < 0.0)) {
                throw new IllegalArgumentException("CSV " + field + " must be finite and non-negative.");
            }
        }
    }

    /**
     * Summary of one written and read-back-validated CSV file.
     *
     * @param outputPath resolved absolute output path
     * @param exportedRecords number of data rows written
     * @param successfulCloudlets rows with SUCCESS status
     * @param failedCloudlets rows with supported failure/cancellation status
     * @param otherStatuses rows with statuses outside the success/failure counters
     * @param validationPassed whether header, row count, width, and values matched
     */
    public record ExportSummary(
            Path outputPath,
            int exportedRecords,
            int successfulCloudlets,
            int failedCloudlets,
            int otherStatuses,
            boolean validationPassed) {
    }

    /** Read-back validation outcome; errors explain any mismatch against collected records. */
    private record Validation(boolean passed, int dataRows, List<String> errors) {
    }
}
