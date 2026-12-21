package io.github.hakjuoh.protege_mcp.sssom;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure document-level merge, format-bound checks, and spreadsheet formula neutralization helpers
 * used by {@link SssomMappingStore}.
 */
final class SssomStoreDocuments {

    private SssomStoreDocuments() {
    }

    static SssomDocument merge(SssomDocument current, SssomDocument incoming)
            throws SssomStoreException {
        long rows = (long) current.records().size() + incoming.records().size();
        if (rows > SssomParser.MAX_ROWS) {
            throw new SssomStoreException("mapping_input_limit_exceeded",
                    "merged mapping row count exceeds the format limit", true);
        }
        Map<String, Object> metadata = new LinkedHashMap<>(current.metadata());
        for (Map.Entry<String, Object> entry : incoming.metadata().entrySet()) {
            Object previous = metadata.putIfAbsent(entry.getKey(), entry.getValue());
            if (previous != null && !previous.equals(entry.getValue())) {
                throw new SssomStoreException("mapping_metadata_conflict",
                        "merge input conflicts on metadata key " + entry.getKey(), true);
            }
        }
        Map<String, String> prefixes = new LinkedHashMap<>(current.prefixMap());
        for (Map.Entry<String, String> entry : incoming.prefixMap().entrySet()) {
            String previous = prefixes.putIfAbsent(entry.getKey(), entry.getValue());
            if (previous != null && !previous.equals(entry.getValue())) {
                throw new SssomStoreException("mapping_prefix_conflict",
                        "merge input conflicts on prefix " + entry.getKey(), true);
            }
        }
        Set<String> columns = new LinkedHashSet<>(current.columns());
        columns.addAll(incoming.columns());
        List<MappingRecord> records = new ArrayList<>(current.records());
        records.addAll(incoming.records());
        return new SssomDocument(metadata, prefixes, List.copyOf(columns), records);
    }

    static void ensureBounds(SssomDocument document) throws SssomStoreException {
        int rows = document.records().size();
        int columns = document.columns().size();
        if (rows > SssomParser.MAX_ROWS || columns > SssomParser.MAX_COLUMNS
                || (long) rows * columns > SssomParser.MAX_CELLS) {
            throw new SssomStoreException("mapping_input_limit_exceeded",
                    "mapping candidate exceeds row, column, or cell limits", true);
        }
        long bytes = 0;
        for (String column : document.columns()) bytes += utf8Length(column) + 1;
        for (MappingRecord record : document.records()) {
            for (String column : document.columns()) {
                String value = record.value(column);
                long cell = utf8Length(value);
                if (cell > SssomParser.MAX_CELL_BYTES) {
                    throw new SssomStoreException("mapping_input_limit_exceeded",
                            "mapping candidate contains a cell above the byte limit", true);
                }
                bytes += cell + 3;
                if (bytes > SssomParser.MAX_BYTES) {
                    throw new SssomStoreException("mapping_input_limit_exceeded",
                            "mapping candidate exceeds the byte limit", true);
                }
            }
        }
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.add(document.metadata());
        long nodes = 0;
        while (!pending.isEmpty()) {
            Object value = pending.removeLast();
            if (value instanceof Map<?, ?> map) {
                nodes += map.size();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    bytes += utf8Length(String.valueOf(entry.getKey()));
                    if (entry.getValue() != null) pending.add(entry.getValue());
                }
            } else if (value instanceof Collection<?> collection) {
                nodes += collection.size();
                for (Object item : collection) if (item != null) pending.add(item);
            } else {
                nodes++;
                bytes += utf8Length(String.valueOf(value));
            }
            if (nodes > SssomParser.MAX_METADATA_ENTRIES || bytes > SssomParser.MAX_BYTES) {
                throw new SssomStoreException("mapping_input_limit_exceeded",
                        "mapping candidate metadata exceeds its structural or byte limit", true);
            }
        }
        for (Map.Entry<String, String> prefix : document.prefixMap().entrySet()) {
            bytes += utf8Length(prefix.getKey()) + utf8Length(prefix.getValue());
        }
        if (bytes > SssomParser.MAX_BYTES) {
            throw new SssomStoreException("mapping_input_limit_exceeded",
                    "mapping candidate exceeds the byte limit", true);
        }
    }

    static SssomDocument spreadsheetSafe(SssomDocument source) {
        List<MappingRecord> records = source.records().stream().map(record -> {
            Map<String, String> cells = new LinkedHashMap<>(record.cells());
            cells.replaceAll((column, value) -> formula(value) ? "'" + value : value);
            return new MappingRecord(cells);
        }).toList();
        return new SssomDocument(source.metadata(), source.prefixMap(), source.columns(), records);
    }

    private static long utf8Length(CharSequence value) {
        long bytes = 0;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current <= 0x7f) bytes++;
            else if (current <= 0x7ff) bytes += 2;
            else if (Character.isHighSurrogate(current) && index + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(index + 1))) {
                bytes += 4;
                index++;
            } else bytes += 3;
        }
        return bytes;
    }

    private static boolean formula(String value) {
        if (value == null || value.isEmpty()) return false;
        String candidate = value.stripLeading();
        if (candidate.isEmpty()) return false;
        return candidate.charAt(0) == '=' || candidate.charAt(0) == '+'
                || candidate.charAt(0) == '-' || candidate.charAt(0) == '@';
    }
}
