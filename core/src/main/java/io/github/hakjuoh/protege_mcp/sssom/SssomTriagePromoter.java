package io.github.hakjuoh.protege_mcp.sssom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds canonical and staged SSSOM documents during triage staging, preview validation, and
 * promotion into the canonical mapping store.
 */
final class SssomTriagePromoter {

    private SssomTriagePromoter() {
    }

    static SssomDocument documentFromRecords(List<Map<String, String>> rows,
            Map<String, Object> initialMetadata, Map<String, String> initialPrefixes) {
        if (rows.size() > SssomParser.MAX_ROWS) {
            throw new IllegalArgumentException("candidate row count exceeds limit");
        }
        Set<String> columns = new LinkedHashSet<>(SssomDocument.REQUIRED_COLUMNS);
        List<MappingRecord> records = new ArrayList<>(rows.size());
        for (Map<String, String> row : rows) {
            if (row == null) throw new IllegalArgumentException("candidate record must not be null");
            MappingRecord record = new MappingRecord(row);
            columns.addAll(record.cells().keySet());
            records.add(record);
        }
        Map<String, Object> metadata = initialMetadata == null ? Map.of() : initialMetadata;
        Map<String, String> prefixes = initialPrefixes == null ? Map.of() : initialPrefixes;
        return new SssomDocument(metadata, prefixes, List.copyOf(columns), records);
    }

    static SssomDocument buildNextCanonical(SssomDocument canonical,
            boolean canonicalExists, SssomDocument staged, List<MappingRecord> promoted,
            Map<String, Object> metadataArg, Map<String, String> prefixArg)
            throws SssomStoreException {
        return buildNextCanonical(canonical, canonicalExists, staged, promoted, List.of(),
                metadataArg, prefixArg);
    }

    static SssomDocument buildNextCanonical(SssomDocument canonical,
            boolean canonicalExists, SssomDocument staged, List<MappingRecord> promoted,
            List<MappingRecord> mintMappings,
            Map<String, Object> metadataArg, Map<String, String> prefixArg)
            throws SssomStoreException {
        if (promoted.isEmpty() && mintMappings.isEmpty() && !canonicalExists) {
            return canonical;
        }
        Map<String, Object> nextMetadata;
        if (!canonicalExists) {
            nextMetadata = promoted.isEmpty()
                    ? new LinkedHashMap<>()
                    : new LinkedHashMap<>(staged.metadata());
            nextMetadata.putAll(metadataArg);
        } else {
            nextMetadata = canonical.metadata();
        }
        Map<String, String> nextPrefixes = new LinkedHashMap<>(canonical.prefixMap());
        if (!promoted.isEmpty()) {
            for (Map.Entry<String, String> entry : staged.prefixMap().entrySet()) {
                String previous = nextPrefixes.putIfAbsent(entry.getKey(), entry.getValue());
                // Promoted rows are copied verbatim, CURIEs included: if the canonical store binds the prefix to
                // a DIFFERENT namespace, a promoted "ex:Y" would silently mean another IRI than the matcher
                // (and the approved preview) produced. Fail closed, like the merge path, when a promoted row
                // actually uses the conflicting prefix.
                if (previous != null && !previous.equals(entry.getValue())
                        && promotedUsesPrefix(promoted, entry.getKey())) {
                    throw new SssomStoreException("mapping_prefix_conflict",
                            "staged prefix '" + entry.getKey() + "' is bound to <" + entry.getValue()
                                    + "> in the candidate store but to <" + previous
                                    + "> in the canonical store; a promoted row would be retargeted",
                            true);
                }
            }
        }
        for (Map.Entry<String, String> entry : prefixArg.entrySet()) {
            String prev = nextPrefixes.putIfAbsent(entry.getKey(), entry.getValue());
            if (prev != null && !prev.equals(entry.getValue())) {
                throw new SssomStoreException("mapping_prefix_conflict",
                        "prefix_map conflicts with existing mapping store prefix " + entry.getKey(),
                        true);
            }
        }
        Set<String> nextColumns = new LinkedHashSet<>(canonical.columns());
        if (nextColumns.isEmpty()) nextColumns.addAll(SssomDocument.REQUIRED_COLUMNS);
        List<MappingRecord> nextRecords = new ArrayList<>(canonical.records());
        for (MappingRecord raw : promoted) {
            MappingRecord materialized = materializePropagatedMetadata(
                    raw, staged.metadata(), nextMetadata);
            nextColumns.addAll(materialized.cells().keySet());
            nextRecords.add(materialized);
        }
        for (MappingRecord mintRow : mintMappings) {
            nextColumns.addAll(mintRow.cells().keySet());
            nextRecords.add(mintRow);
        }
        return new SssomDocument(nextMetadata, nextPrefixes, List.copyOf(nextColumns), nextRecords);
    }

    static boolean promotedUsesPrefix(List<MappingRecord> promoted, String prefix) {
        String head = (prefix.endsWith(":") ? prefix : prefix + ":");
        for (MappingRecord record : promoted) {
            for (String value : record.cells().values()) {
                if (value != null && value.startsWith(head)) {
                    return true;
                }
            }
        }
        return false;
    }

    static MappingRecord materializePropagatedMetadata(MappingRecord row,
            Map<String, Object> stagedMeta, Map<String, Object> canonicalMeta) {
        if (stagedMeta.isEmpty()) return row;
        Map<String, String> cells = new LinkedHashMap<>(row.cells());
        for (String col : SssomDocument.PROPAGATABLE_COLUMNS) {
            materializeSlot(cells, col, stagedMeta, canonicalMeta);
        }
        materializeSlot(cells, "license", stagedMeta, canonicalMeta);
        return cells.equals(row.cells()) ? row : new MappingRecord(cells);
    }

    private static void materializeSlot(Map<String, String> cells, String column,
            Map<String, Object> stagedMeta, Map<String, Object> canonicalMeta) {
        if (!cells.getOrDefault(column, "").isBlank()) return;
        Object stagedVal = stagedMeta.get(column);
        if (!(stagedVal instanceof String text) || text.isBlank()) return;
        Object canonicalVal = canonicalMeta.get(column);
        if (canonicalVal instanceof String existing && existing.equals(text)) return;
        cells.put(column, text.trim());
    }

    static SssomDocument appendToCanonical(SssomDocument base,
            Map<String, String> extraPrefixes, MappingRecord record) {
        Map<String, String> prefixes = mergedPrefixes(base.prefixMap(), extraPrefixes);
        Set<String> cols = new LinkedHashSet<>(base.columns());
        cols.addAll(record.cells().keySet());
        List<MappingRecord> records = new ArrayList<>(base.records().size() + 1);
        records.addAll(base.records());
        records.add(record);
        return new SssomDocument(base.metadata(), prefixes, List.copyOf(cols), records);
    }

    static Map<String, String> mergedPrefixes(Map<String, String> first,
            Map<String, String> second) {
        Map<String, String> merged = new LinkedHashMap<>(first);
        second.forEach(merged::putIfAbsent);
        return merged;
    }
}
