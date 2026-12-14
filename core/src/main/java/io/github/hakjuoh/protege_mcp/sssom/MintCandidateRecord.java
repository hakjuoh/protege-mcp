package io.github.hakjuoh.protege_mcp.sssom;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A staged new-term mint proposal linked to an external-matcher SSSOM triage workflow.
 */
public record MintCandidateRecord(
        String mintId,
        String label,
        String proposedIri,
        String parentIri,
        String definition,
        String mappingId,
        String subjectId,
        String predicateId,
        Double confidence,
        Map<String, Object> metadata) {

    public MintCandidateRecord {
        if (mintId == null || mintId.isBlank()) {
            throw new IllegalArgumentException("mint_id is required");
        }
        mintId = mintId.trim();
        label = trimOrNull(label);
        proposedIri = trimOrNull(proposedIri);
        parentIri = trimOrNull(parentIri);
        definition = trimOrNull(definition);
        mappingId = trimOrNull(mappingId);
        subjectId = trimOrNull(subjectId);
        predicateId = trimOrNull(predicateId);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mint_id", mintId);
        if (label != null) m.put("label", label);
        if (proposedIri != null) m.put("proposed_iri", proposedIri);
        if (parentIri != null) m.put("parent_iri", parentIri);
        if (definition != null) m.put("definition", definition);
        if (mappingId != null) m.put("mapping_id", mappingId);
        if (subjectId != null) m.put("subject_id", subjectId);
        if (predicateId != null) m.put("predicate_id", predicateId);
        if (confidence != null) m.put("confidence", confidence);
        if (!metadata.isEmpty()) m.put("metadata", metadata);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static MintCandidateRecord fromMap(Map<String, Object> map) {
        if (map == null) {
            throw new IllegalArgumentException("mint candidate must not be null");
        }
        String mintId = str(map.get("mint_id"));
        String label = str(map.get("label"));
        String proposedIri = str(map.get("proposed_iri"));
        String parentIri = str(map.get("parent_iri"));
        String definition = str(map.get("definition"));
        String mappingId = str(map.get("mapping_id"));
        String subjectId = str(map.get("subject_id"));
        String predicateId = str(map.get("predicate_id"));
        Double conf = null;
        if (map.get("confidence") instanceof Number n) {
            conf = n.doubleValue();
        }
        Map<String, Object> meta = map.get("metadata") instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
        return new MintCandidateRecord(mintId, label, proposedIri, parentIri, definition,
                mappingId, subjectId, predicateId, conf, meta);
    }

    public static List<MintCandidateRecord> fromRawList(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        return list.stream()
                .filter(Map.class::isInstance)
                .map(o -> fromMap((Map<String, Object>) o))
                .toList();
    }

    private static String trimOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String str(Object o) {
        return o instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
