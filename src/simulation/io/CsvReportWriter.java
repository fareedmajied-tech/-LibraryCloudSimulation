/**
 * File: CsvReportWriter.java
 * Package: simulation.io
 *
 * Purpose: Writes small UTF-8 CSV reports for completed standalone simulation programs.
 * Responsibilities: Validates row shape, escapes CSV fields, creates output directories, and overwrites reports.
 * Related components: EconomicComparisonRunner, SchedulingComparisonRunner, AfaqWaeiNetworkSimulation,
 * NetworkTest01, and CloudletCsvExporter.
 * Important dependencies: Java NIO file APIs.
 * Architecture: Shared report-output utility; CloudletCsvExporter remains responsible for Cloudlet-specific
 * collection and read-back validation.
 */
package simulation.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Writes structured CSV records after a program has completed its own simulation or smoke test.
 *
 * <p>Every row must contain exactly the declared number of fields. Values containing commas,
 * quotes, or line breaks are quoted and escaped according to CSV conventions.</p>
 */
public final class CsvReportWriter {

    /** Relative output directory shared by all standalone program reports. */
    public static final Path OUTPUT_DIRECTORY = Path.of("results", "csv");

    /** Prevents construction of this stateless writer. */
    private CsvReportWriter() {
    }

    /**
     * Writes and overwrites one report, creating its parent directory when required.
     *
     * @param outputFile destination path, normally below {@link #OUTPUT_DIRECTORY}
     * @param header ordered column names
     * @param rows data records in output order
     * @return normalized absolute path and number of exported rows
     * @throws IllegalArgumentException if headers or row values are invalid
     * @throws IOException if the output directory or report cannot be written
     */
    public static ExportSummary write(
            Path outputFile,
            List<String> header,
            List<? extends List<String>> rows) throws IOException {
        if (outputFile == null || header == null || header.isEmpty() || rows == null) {
            throw new IllegalArgumentException("CSV path, columns, and rows are required.");
        }
        Set<String> uniqueHeaders = new HashSet<>();
        for (String column : header) {
            if (column == null || column.isBlank() || !uniqueHeaders.add(column)) {
                throw new IllegalArgumentException("CSV column names must be non-empty and unique.");
            }
        }

        List<String> encodedRows = new ArrayList<>(rows.size() + 1);
        encodedRows.add(encodeRow(header));
        for (List<String> row : rows) {
            if (row == null || row.size() != header.size() || row.stream().anyMatch(value -> value == null)) {
                throw new IllegalArgumentException(
                        "Every CSV record must contain exactly " + header.size() + " non-null fields.");
            }
            encodedRows.add(encodeRow(row));
        }

        Path absolutePath = outputFile.toAbsolutePath().normalize();
        Path parent = absolutePath.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("CSV output path must have a parent directory.");
        }
        Files.createDirectories(parent);
        Files.writeString(
                absolutePath,
                String.join("\r\n", encodedRows) + "\r\n",
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        return new ExportSummary(absolutePath, rows.size());
    }

    private static String encodeRow(List<String> values) {
        List<String> encoded = new ArrayList<>(values.size());
        for (String value : values) {
            if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                    || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                encoded.add("\"" + value.replace("\"", "\"\"") + "\"");
            } else {
                encoded.add(value);
            }
        }
        return String.join(",", encoded);
    }

    /**
     * Summary returned only after the report has been successfully written.
     *
     * @param outputPath normalized absolute path to the written CSV
     * @param exportedRows number of data records, excluding the header
     */
    public record ExportSummary(Path outputPath, int exportedRows) {
        /** Validates the written path and non-negative row count. */
        public ExportSummary {
            if (outputPath == null || exportedRows < 0) {
                throw new IllegalArgumentException("CSV export summary is invalid.");
            }
        }
    }
}
