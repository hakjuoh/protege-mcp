package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

/**
 * Ontology-agnostic First-Order Logic (FOL) & Common Logic (CLIF) alignment checker comparing
 * user-supplied or annotation-stored FOL definitions against deterministic OWL renderings.
 */
public final class FolAlignmentService {

    private static final int DEFAULT_BATCH_LIMIT = 50;
    private static final int MAX_BATCH_LIMIT = 500;
    private static final int MAX_TEXT_LENGTH = 32_768;
    private static final int MAX_ERROR_LENGTH = 2_048;
    private static final int MAX_VAR_LENGTH = 256;
    private static final int MAX_REFERENCE_ITEMS = 1_000;
    private static final int MAX_ENTITY_LIST_ITEMS = 500;
    private static final int MAX_SYNTAX_ERRORS = 100;
    private static final int MAX_QUANTIFIERS = 32;
    private static final int MAX_FREE_VARIABLES = 128;
    private static final int MAX_ADDITIONAL_ANNOTATIONS = 100;
    private static final int MAX_ANNOTATION_COUNT = 10_000;
    private static final int MAX_COVERAGE_COUNT = 10_000_000;
    private static final String TRUNCATED_SUFFIX = "... [truncated]";

    private FolAlignmentService() {
    }

    public static final int MAX_EXPLICIT_BATCH_ITEMS = 64;

    public record BatchTarget(OWLEntity entity, String explicitFolText, String annotationProperty) {
    }

    private static final long DEFAULT_REASONER_TIMEOUT_MS = 10_000L;

    public static Map<String, Object> validateExplicitBatch(OWLOntology active,
            List<BatchTarget> targets) {
        return validateExplicitBatch(active, targets, null, 0L);
    }

    public static Map<String, Object> validateExplicitBatch(OWLOntology active,
            List<BatchTarget> targets, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (targets == null || targets.isEmpty() || targets.size() > MAX_EXPLICIT_BATCH_ITEMS) {
            throw new IllegalArgumentException(
                    "targets must contain between 1 and " + MAX_EXPLICIT_BATCH_ITEMS + " entries");
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        SignatureIndex index = SignatureIndex.build(closure);

        List<Map<String, Object>> items = new ArrayList<>(targets.size());
        int alignedCount = 0;
        int mismatchCount = 0;
        int syntaxErrorCount = 0;
        int needsReviewCount = 0;
        boolean truncated = false;

        for (BatchTarget target : targets) {
            if (target == null || target.entity() == null) {
                throw new IllegalArgumentException("batch target entity must not be null");
            }
            List<Map<String, Object>> evaluated = new ArrayList<>();
            if (target.explicitFolText() != null && !target.explicitFolText().isBlank()) {
                evaluated.add(evaluateEntity(active, closure, index, target.entity(),
                        target.explicitFolText(), null, reasonerFactory, timeoutMs));
            } else {
                List<AnnotationMatch> matches = findAllFolAnnotations(
                        target.entity(), closure, target.annotationProperty());
                if (matches.isEmpty()) {
                    evaluated.add(evaluateEntity(active, closure, index, target.entity(),
                            null, null, reasonerFactory, timeoutMs));
                } else {
                    for (AnnotationMatch match : matches) {
                        evaluated.add(evaluateEntity(active, closure, index, target.entity(),
                                match.text(), match.propertyIri(), reasonerFactory, timeoutMs));
                    }
                }
            }
            for (Map<String, Object> item : evaluated) {
                if (items.size() >= MAX_BATCH_LIMIT) {
                    truncated = true;
                    continue;
                }
                items.add(item);
                String status = String.valueOf(item.get("status"));
                switch (status) {
                    case "aligned" -> alignedCount++;
                    case "syntax_error" -> syntaxErrorCount++;
                    case "mismatch" -> mismatchCount++;
                    default -> needsReviewCount++;
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", "batch");
        out.put("checked_count", items.size());
        out.put("aligned_count", alignedCount);
        out.put("mismatch_count", mismatchCount);
        out.put("syntax_error_count", syntaxErrorCount);
        out.put("needs_review_count", needsReviewCount);
        out.put("truncated", truncated);
        out.put("items", items);
        return out;
    }

    public static Map<String, Object> validateSingle(OWLOntology active, OWLEntity entity,
            String explicitFolText, String annotationPropertyArg) {
        return validateSingle(active, entity, explicitFolText, annotationPropertyArg, null, 0L);
    }

    public static Map<String, Object> validateSingle(OWLOntology active, OWLEntity entity,
            String explicitFolText, String annotationPropertyArg,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null || entity == null) {
            throw new IllegalArgumentException("active ontology and entity must not be null");
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        SignatureIndex index = SignatureIndex.build(closure);

        if (explicitFolText != null && !explicitFolText.isBlank()) {
            return evaluateEntity(active, closure, index, entity, explicitFolText, null,
                    reasonerFactory, timeoutMs);
        }
        List<AnnotationMatch> matches = findAllFolAnnotations(entity, closure, annotationPropertyArg);
        if (matches.isEmpty()) {
            return evaluateEntity(active, closure, index, entity, null, null,
                    reasonerFactory, timeoutMs);
        }
        AnnotationMatch primary = matches.get(0);
        Map<String, Object> out = evaluateEntity(active, closure, index, entity,
                primary.text(), primary.propertyIri(), reasonerFactory, timeoutMs);
        if (matches.size() > 1) {
            int additionalCap = Math.min(matches.size() - 1, MAX_ADDITIONAL_ANNOTATIONS);
            List<Map<String, Object>> additional = new ArrayList<>(additionalCap);
            boolean anyReview = Boolean.TRUE.equals(out.get("review_required"));
            for (int i = 1; i < matches.size(); i++) {
                AnnotationMatch extra = matches.get(i);
                Map<String, Object> item = evaluateEntity(active, closure, index, entity,
                        extra.text(), extra.propertyIri(), reasonerFactory, timeoutMs);
                if (Boolean.TRUE.equals(item.get("review_required"))) {
                    anyReview = true;
                }
                if (additional.size() < MAX_ADDITIONAL_ANNOTATIONS) {
                    additional.add(item);
                }
            }
            out.put("annotation_count", Math.min(matches.size(), MAX_ANNOTATION_COUNT));
            out.put("additional_fol_annotations", additional);
            out.put("review_required", anyReview);
            if (matches.size() - 1 > MAX_ADDITIONAL_ANNOTATIONS) {
                out.put("truncated", true);
            }
        }
        return out;
    }

    public static Map<String, Object> validateBatch(OWLOntology active, boolean includeImports,
            String annotationPropertyArg, int requestedLimit) {
        return validateBatch(active, includeImports, annotationPropertyArg, requestedLimit, null, 0L);
    }

    public static Map<String, Object> validateBatch(OWLOntology active, boolean includeImports,
            String annotationPropertyArg, int requestedLimit,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        int limit = requestedLimit <= 0 ? DEFAULT_BATCH_LIMIT : Math.min(requestedLimit, MAX_BATCH_LIMIT);
        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        Set<OWLOntology> closure = active.getImportsClosure();
        SignatureIndex index = SignatureIndex.build(closure);

        OwnedSignature signature = OwnedSignature.of(scope, closure);
        List<OWLEntity> candidates = new ArrayList<>();
        candidates.addAll(signature.ownedClasses);
        candidates.addAll(signature.objectProperties);
        candidates.addAll(signature.dataProperties);
        candidates.sort(Comparator.comparing(e -> e.getIRI().toString()));

        List<Map<String, Object>> items = new ArrayList<>();
        int alignedCount = 0;
        int mismatchCount = 0;
        int syntaxErrorCount = 0;
        int needsReviewCount = 0;
        int annotatedEntityCount = 0;
        int unannotatedEntityCount = 0;
        int folAnnotationCount = 0;
        boolean truncated = false;

        for (OWLEntity entity : candidates) {
            List<AnnotationMatch> matches = findAllFolAnnotations(entity, scope, annotationPropertyArg);
            if (matches.isEmpty()) {
                unannotatedEntityCount++;
                continue;
            }
            annotatedEntityCount++;
            folAnnotationCount += matches.size();
            for (AnnotationMatch match : matches) {
                if (items.size() >= limit) {
                    truncated = true;
                    continue;
                }
                Map<String, Object> item = evaluateEntity(active, closure, index, entity,
                        match.text(), match.propertyIri(), reasonerFactory, timeoutMs);
                items.add(item);
                String status = String.valueOf(item.get("status"));
                switch (status) {
                    case "aligned" -> alignedCount++;
                    case "syntax_error" -> syntaxErrorCount++;
                    case "mismatch" -> mismatchCount++;
                    default -> needsReviewCount++;
                }
            }
        }

        int totalOwned = candidates.size();
        double coverageRatio = totalOwned == 0 ? 0.0
                : Math.round(((double) annotatedEntityCount / totalOwned) * 10000.0) / 10000.0;
        Map<String, Object> coverageSummary = new LinkedHashMap<>();
        coverageSummary.put("total_owned_entities", Math.min(totalOwned, MAX_COVERAGE_COUNT));
        coverageSummary.put("annotated_entity_count", Math.min(annotatedEntityCount, MAX_COVERAGE_COUNT));
        coverageSummary.put("unannotated_entity_count", Math.min(unannotatedEntityCount, MAX_COVERAGE_COUNT));
        coverageSummary.put("fol_annotation_count", Math.min(folAnnotationCount, MAX_COVERAGE_COUNT));
        coverageSummary.put("coverage_ratio", coverageRatio);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", "batch");
        out.put("checked_count", items.size());
        out.put("aligned_count", alignedCount);
        out.put("mismatch_count", mismatchCount);
        out.put("syntax_error_count", syntaxErrorCount);
        out.put("needs_review_count", needsReviewCount);
        out.put("truncated", truncated);
        out.put("coverage_summary", coverageSummary);
        out.put("items", items);
        return out;
    }

    private static Map<String, Object> evaluateEntity(OWLOntology active, Set<OWLOntology> closure,
            SignatureIndex index, OWLEntity entity, String folText, String annotationPropIri,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        String entityIri = entity.getIRI().toString();
        String entityLabel = HeadlessEntitySupport.preferredLabel(entity, closure);
        boolean isPrimitive = LogicalRenderingService.isPrimitive(entity, closure);
        Set<org.semanticweb.owlapi.model.OWLAxiom> defining =
                LogicalRenderingService.definingAxioms(entity, closure);
        int incomingReferencingAxiomCount =
                LogicalRenderingService.countIncomingReferencingAxioms(entity, closure, defining);
        List<Map<String, Object>> owlRenderings = LogicalRenderingService.renderDefiningForEntity(
                entity, closure, closure, LogicalRenderingService.FOL_STYLE_QUANTIFIED);

        List<String> owlFolReference = new ArrayList<>();
        Map<String, Map<String, Object>> owlReferencedByIri = new LinkedHashMap<>();
        boolean truncated = false;
        for (Map<String, Object> rendered : owlRenderings) {
            Object fol = rendered.get("fol");
            if (fol instanceof String s && !s.isBlank()) {
                if (owlFolReference.size() < MAX_REFERENCE_ITEMS) {
                    String bounded = truncateText(s, MAX_TEXT_LENGTH);
                    if (bounded.length() != s.length()) {
                        truncated = true;
                    }
                    owlFolReference.add(bounded);
                } else {
                    truncated = true;
                }
            }
            if (rendered.get("referenced_entities") instanceof List<?> refs) {
                for (Object refObj : refs) {
                    if (refObj instanceof Map<?, ?> refMap) {
                        Object iriObj = refMap.get("iri");
                        if (iriObj instanceof String refIri && !refIri.equals(entityIri)) {
                            Map<String, Object> copy = new LinkedHashMap<>();
                            copy.put("iri", refIri);
                            Object rawType = refMap.get("entity_type") != null
                                    ? refMap.get("entity_type") : refMap.get("type");
                            String normType = normalizeEntityType(
                                    rawType == null ? "entity" : String.valueOf(rawType));
                            copy.put("entity_type", normType);
                            Object rawLabel = refMap.get("label") != null
                                    ? refMap.get("label") : refMap.get("display");
                            if (rawLabel instanceof String lbl && !lbl.isBlank()) {
                                copy.put("label", lbl);
                            }
                            owlReferencedByIri.putIfAbsent(refIri, copy);
                        }
                    }
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entity_iri", entityIri);
        if (entityLabel != null) {
            out.put("entity_label", entityLabel);
        }
        if (annotationPropIri != null) {
            out.put("annotation_property", annotationPropIri);
        }

        List<Map<String, Object>> allOwlReferenced = new ArrayList<>(owlReferencedByIri.values());
        List<Map<String, Object>> boundedOwlReferenced = capList(allOwlReferenced, MAX_ENTITY_LIST_ITEMS);
        if (boundedOwlReferenced.size() < allOwlReferenced.size()) {
            truncated = true;
        }

        if (folText == null || folText.isBlank()) {
            out.put("status", "needs_review");
            out.put("review_required", true);
            out.put("syntax_valid", false);
            out.put("connective_alignment", "indeterminate");
            out.put("owl_is_primitive", isPrimitive);
            out.put("incoming_referencing_axiom_count",
                    Math.min(incomingReferencingAxiomCount, MAX_COVERAGE_COUNT));
            out.put("dialect", "none");
            out.put("top_level_connective", "none");
            out.put("syntax_errors", List.of("No FOL text or matching FOL annotation found for entity."));
            out.put("quantifiers", List.of());
            out.put("free_variables", List.of());
            out.put("uses_equality", false);
            out.put("fol_text", "");
            out.put("owl_fol_reference", owlFolReference);
            out.put("owl_referenced_entities", boundedOwlReferenced);
            out.put("predicates", List.of());
            out.put("matched_entities", List.of());
            out.put("unresolved_predicates", List.of());
            out.put("owl_entities_missing_from_fol", boundedOwlReferenced);
            out.put("higher_arity_predicates", List.of());
            out.put("owl_expressibility", "not_applicable");
            out.put("translated_owl_axioms", List.of());
            out.put("beyond_owl_reasons", List.of());
            out.put("formal_verification", Map.of("method", "none", "verdict", "not_checked"));
            if (truncated) {
                out.put("truncated", true);
            }
            return out;
        }

        ParsedFol parsed = parseFol(folText);

        List<Map<String, Object>> predicateRows = new ArrayList<>();
        List<Map<String, Object>> matchedEntities = new ArrayList<>();
        List<Map<String, Object>> unresolvedPredicates = new ArrayList<>();
        List<Map<String, Object>> higherArity = new ArrayList<>();
        Set<String> matchedIris = new LinkedHashSet<>();

        for (PredicateOccurrence pred : parsed.predicates()) {
            OWLEntity resolved = index.resolve(pred.name());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", pred.name());
            row.put("arity", pred.arity());
            if (resolved != null) {
                String resIri = resolved.getIRI().toString();
                String resType = entityTypeName(resolved);
                String resLabel = HeadlessEntitySupport.preferredLabel(resolved, closure);
                row.put("resolved_iri", resIri);
                row.put("resolved_entity_type", resType);
                if (resLabel != null) {
                    row.put("resolved_label", resLabel);
                }
                if (matchedIris.add(resIri)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("iri", resIri);
                    m.put("entity_type", resType);
                    if (resLabel != null) {
                        m.put("label", resLabel);
                    }
                    matchedEntities.add(m);
                }
            } else {
                unresolvedPredicates.add(Map.of("name", pred.name(), "arity", pred.arity()));
            }
            if (pred.arity() > 2) {
                higherArity.add(Map.of("name", pred.name(), "arity", pred.arity()));
            }
            predicateRows.add(row);
        }

        List<Map<String, Object>> missingFromFol = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> entry : owlReferencedByIri.entrySet()) {
            if (!matchedIris.contains(entry.getKey())) {
                missingFromFol.add(entry.getValue());
            }
        }

        String connectiveAlignment = evaluateConnectiveAlignment(
                parsed.syntaxErrors().isEmpty(), parsed.topLevelConnective(),
                isPrimitive, owlRenderings.isEmpty(), entity, defining);

        boolean syntaxValid = parsed.syntaxErrors().isEmpty();
        FolOwlTranslator.TranslationResult translation = syntaxValid
                ? FolOwlTranslator.translate(parsed.ast(), index::resolve,
                        active.getOWLOntologyManager().getOWLDataFactory())
                : null;
        Map<String, Object> formalVerification = syntaxValid
                ? FolOwlEquivalenceVerifier.verify(active, closure, entity, defining,
                        translation, reasonerFactory,
                        timeoutMs > 0 ? timeoutMs : DEFAULT_REASONER_TIMEOUT_MS)
                : Map.of("method", "none", "verdict", "not_checked");
        String formalVerdict = String.valueOf(formalVerification.get("verdict"));
        boolean formalMismatch = "divergent".equals(formalVerdict)
                || "structural_mismatch".equals(formalVerdict);
        boolean formalNeedsReview = "fol_stronger".equals(formalVerdict)
                || "owl_stronger".equals(formalVerdict)
                || "beyond_owl".equals(formalVerdict)
                || "unsatisfiable_entity".equals(formalVerdict);

        boolean hasGap = !syntaxValid
                || "mismatch".equals(connectiveAlignment)
                || formalMismatch
                || formalNeedsReview
                || !unresolvedPredicates.isEmpty()
                || !missingFromFol.isEmpty()
                || !higherArity.isEmpty()
                || !parsed.freeVariables().isEmpty();

        String status;
        if (!syntaxValid) {
            status = "syntax_error";
        } else if ("mismatch".equals(connectiveAlignment) || formalMismatch) {
            status = "mismatch";
        } else if (hasGap || "indeterminate".equals(connectiveAlignment)) {
            status = "needs_review";
        } else {
            status = "aligned";
        }

        String boundedFolText = truncateText(folText, MAX_TEXT_LENGTH);
        if (boundedFolText.length() != folText.length()) {
            truncated = true;
        }
        List<String> boundedSyntaxErrors = capStrings(parsed.syntaxErrors(), MAX_SYNTAX_ERRORS, MAX_ERROR_LENGTH);
        List<String> boundedQuantifiers = capList(parsed.quantifiers(), MAX_QUANTIFIERS);
        List<String> boundedFreeVars = capStrings(parsed.freeVariables(), MAX_FREE_VARIABLES, MAX_VAR_LENGTH);
        List<Map<String, Object>> boundedPredicates = capList(predicateRows, MAX_ENTITY_LIST_ITEMS);
        List<Map<String, Object>> boundedMatched = capList(matchedEntities, MAX_ENTITY_LIST_ITEMS);
        List<Map<String, Object>> boundedUnresolved = capList(unresolvedPredicates, MAX_ENTITY_LIST_ITEMS);
        List<Map<String, Object>> boundedMissing = capList(missingFromFol, MAX_ENTITY_LIST_ITEMS);
        List<Map<String, Object>> boundedHigherArity = capList(higherArity, MAX_ENTITY_LIST_ITEMS);
        if (boundedSyntaxErrors.size() < parsed.syntaxErrors().size()
                || boundedQuantifiers.size() < parsed.quantifiers().size()
                || boundedFreeVars.size() < parsed.freeVariables().size()
                || boundedPredicates.size() < predicateRows.size()
                || boundedMatched.size() < matchedEntities.size()
                || boundedUnresolved.size() < unresolvedPredicates.size()
                || boundedMissing.size() < missingFromFol.size()
                || boundedHigherArity.size() < higherArity.size()) {
            truncated = true;
        }

        out.put("status", status);
        out.put("review_required", !"aligned".equals(status));
        out.put("syntax_valid", syntaxValid);
        out.put("connective_alignment", connectiveAlignment);
        out.put("owl_is_primitive", isPrimitive);
        out.put("incoming_referencing_axiom_count",
                Math.min(incomingReferencingAxiomCount, MAX_COVERAGE_COUNT));
        out.put("dialect", parsed.dialect());
        out.put("top_level_connective", parsed.topLevelConnective());
        out.put("syntax_errors", boundedSyntaxErrors);
        out.put("quantifiers", boundedQuantifiers);
        out.put("free_variables", boundedFreeVars);
        out.put("uses_equality", parsed.usesEquality());
        out.put("fol_text", boundedFolText);
        out.put("owl_fol_reference", owlFolReference);
        out.put("owl_referenced_entities", boundedOwlReferenced);
        out.put("predicates", boundedPredicates);
        out.put("matched_entities", boundedMatched);
        out.put("unresolved_predicates", boundedUnresolved);
        out.put("owl_entities_missing_from_fol", boundedMissing);
        out.put("higher_arity_predicates", boundedHigherArity);
        out.put("owl_expressibility", translation == null ? "not_applicable" : translation.expressibility());
        List<String> translatedRendered = new ArrayList<>();
        if (translation != null && !translation.axioms().isEmpty()) {
            for (OWLAxiom translatedAx : translation.axioms()) {
                Object rendered = LogicalRenderingService.renderAxiom(translatedAx, closure).get("manchester");
                if (rendered != null) {
                    translatedRendered.add(truncateText(String.valueOf(rendered), MAX_TEXT_LENGTH));
                }
            }
        }
        out.put("translated_owl_axioms", capList(translatedRendered, MAX_REFERENCE_ITEMS));
        out.put("beyond_owl_reasons", translation == null
                ? List.of() : capStrings(translation.beyondOwlReasons(), MAX_SYNTAX_ERRORS, MAX_ERROR_LENGTH));
        out.put("formal_verification", formalVerification);
        if (truncated) {
            out.put("truncated", true);
        }
        return out;
    }

    private static String truncateText(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        int keep = Math.max(0, maxLen - TRUNCATED_SUFFIX.length());
        return text.substring(0, keep) + TRUNCATED_SUFFIX;
    }

    private static <T> List<T> capList(List<T> list, int maxItems) {
        if (list.size() <= maxItems) {
            return list;
        }
        return new ArrayList<>(list.subList(0, maxItems));
    }

    private static List<String> capStrings(List<String> list, int maxItems, int maxLen) {
        int count = Math.min(list.size(), maxItems);
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(truncateText(list.get(i), maxLen));
        }
        return out;
    }

    private static String evaluateConnectiveAlignment(boolean syntaxValid, String topLevel,
            boolean isPrimitive, boolean noLogicalAxioms, OWLEntity entity,
            Set<OWLAxiom> definingAxioms) {
        if (!syntaxValid || noLogicalAxioms) {
            return "indeterminate";
        }
        boolean isBiconditional = "biconditional".equals(topLevel)
                || "universal_biconditional".equals(topLevel);
        boolean isImplication = "implication".equals(topLevel)
                || "universal_implication".equals(topLevel);
        if (!isBiconditional && !isImplication) {
            return "indeterminate";
        }
        // Object/data property definitions often express InverseObjectProperties or
        // EquivalentObjectProperties as a universal biconditional (iff) alongside SubPropertyOf
        // or Transitive axioms (implications); allow both when matching defining axioms exist.
        if (entity != null && (entity.isOWLObjectProperty() || entity.isOWLDataProperty())) {
            boolean hasInverseOrEquiv = definingAxioms.stream().anyMatch(ax ->
                    ax instanceof org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom
                            || ax instanceof org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom
                            || ax instanceof org.semanticweb.owlapi.model.OWLEquivalentDataPropertiesAxiom);
            if (isBiconditional && hasInverseOrEquiv) {
                return "aligned";
            }
            if (isImplication) {
                return "aligned";
            }
        }
        if (isPrimitive) {
            return isImplication ? "aligned" : "mismatch";
        }
        return isBiconditional ? "aligned" : "mismatch";
    }

    private static String normalizeEntityType(String raw) {
        String norm = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        return switch (norm) {
            case "objectproperty" -> "object_property";
            case "dataproperty" -> "data_property";
            case "annotationproperty" -> "annotation_property";
            case "namedindividual" -> "individual";
            default -> norm;
        };
    }

    private static String entityTypeName(OWLEntity entity) {
        if (entity.isOWLClass()) return "class";
        if (entity.isOWLObjectProperty()) return "object_property";
        if (entity.isOWLDataProperty()) return "data_property";
        if (entity.isOWLAnnotationProperty()) return "annotation_property";
        if (entity.isOWLNamedIndividual()) return "individual";
        if (entity.isOWLDatatype()) return "datatype";
        return "entity";
    }

    private record AnnotationMatch(String propertyIri, String text) {
    }

    private static List<AnnotationMatch> findAllFolAnnotations(OWLEntity entity,
            Set<OWLOntology> scope, String explicitPropArg) {
        String targetPropNorm = explicitPropArg == null || explicitPropArg.isBlank()
                ? null : explicitPropArg.trim().toLowerCase(Locale.ROOT);
        Set<AnnotationMatch> matches = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (!(ax.getValue() instanceof OWLLiteral lit)) {
                    continue;
                }
                String text = lit.getLiteral();
                if (text == null || text.isBlank()) {
                    continue;
                }
                OWLAnnotationProperty prop = ax.getProperty();
                String propIri = prop.getIRI().toString();
                if (targetPropNorm != null) {
                    String local = IriNames.localName(propIri).toLowerCase(Locale.ROOT);
                    String label = HeadlessEntitySupport.preferredLabel(prop, scope);
                    String labelNorm = label == null ? "" : label.toLowerCase(Locale.ROOT);
                    if (propIri.toLowerCase(Locale.ROOT).equals(targetPropNorm)
                            || local.equals(targetPropNorm)
                            || labelNorm.equals(targetPropNorm)) {
                        matches.add(new AnnotationMatch(propIri, text.trim()));
                    }
                } else if (isFolAnnotationProperty(prop, scope)) {
                    matches.add(new AnnotationMatch(propIri, text.trim()));
                }
            }
        }
        List<AnnotationMatch> sorted = new ArrayList<>(matches);
        sorted.sort(Comparator.comparing(AnnotationMatch::propertyIri)
                .thenComparing(AnnotationMatch::text));
        return sorted;
    }

    private static boolean isFolAnnotationProperty(OWLAnnotationProperty prop, Set<OWLOntology> scope) {
        String iri = prop.getIRI().toString();
        String local = IriNames.localName(iri).toLowerCase(Locale.ROOT);
        if (matchesFolCue(local)) {
            return true;
        }
        String label = HeadlessEntitySupport.preferredLabel(prop, scope);
        return label != null && matchesFolCue(label.toLowerCase(Locale.ROOT));
    }

    private static boolean matchesFolCue(String text) {
        return text.contains("firstorderlogic")
                || text.contains("first-order")
                || text.contains("first order logic")
                || text.contains("commonlogic")
                || text.contains("common logic")
                || text.equals("fol")
                || text.equals("clif")
                || text.endsWith("_fol")
                || text.startsWith("fol_");
    }

    // ---- Signature index ----

    private static final class SignatureIndex {
        private final Map<String, OWLEntity> exactIri = new LinkedHashMap<>();
        private final Map<String, OWLEntity> byNormalizedKey = new LinkedHashMap<>();
        private final Set<String> ambiguousKeys = new LinkedHashSet<>();

        static SignatureIndex build(Set<OWLOntology> closure) {
            SignatureIndex idx = new SignatureIndex();
            for (OWLOntology ont : closure) {
                for (OWLEntity entity : ont.getSignature()) {
                    if (entity.isBuiltIn()) {
                        continue;
                    }
                    String iri = entity.getIRI().toString();
                    idx.exactIri.putIfAbsent(iri, entity);
                    String local = IriNames.localName(iri);
                    idx.registerKey(local, entity);
                    String pref = HeadlessEntitySupport.preferredLabel(entity, closure);
                    if (pref != null && !pref.isBlank()) {
                        idx.registerKey(pref, entity);
                    }
                }
            }
            return idx;
        }

        private void registerKey(String rawKey, OWLEntity entity) {
            if (rawKey == null || rawKey.isBlank()) {
                return;
            }
            String norm = normalizeName(rawKey);
            if (norm.isEmpty()) {
                return;
            }
            OWLEntity prev = byNormalizedKey.get(norm);
            if (prev == null) {
                byNormalizedKey.put(norm, entity);
            } else if (!prev.getIRI().equals(entity.getIRI())) {
                ambiguousKeys.add(norm);
            }
            String collapsed = norm.replace(" ", "").replace("_", "").replace("-", "");
            if (!collapsed.isEmpty() && !collapsed.equals(norm)) {
                OWLEntity prevC = byNormalizedKey.get(collapsed);
                if (prevC == null) {
                    byNormalizedKey.put(collapsed, entity);
                } else if (!prevC.getIRI().equals(entity.getIRI())) {
                    ambiguousKeys.add(collapsed);
                }
            }
        }

        OWLEntity resolve(String rawName) {
            if (rawName == null || rawName.isBlank()) {
                return null;
            }
            String trimmed = rawName.trim();
            OWLEntity direct = exactIri.get(trimmed);
            if (direct != null) {
                return direct;
            }
            int colon = trimmed.indexOf(':');
            if (colon > 0 && colon + 1 < trimmed.length() && !trimmed.contains("://")) {
                trimmed = trimmed.substring(colon + 1);
            }
            String norm = normalizeName(trimmed);
            if (!ambiguousKeys.contains(norm) && byNormalizedKey.containsKey(norm)) {
                return byNormalizedKey.get(norm);
            }
            String collapsed = norm.replace(" ", "").replace("_", "").replace("-", "");
            if (!ambiguousKeys.contains(collapsed) && byNormalizedKey.containsKey(collapsed)) {
                return byNormalizedKey.get(collapsed);
            }
            return null;
        }

        private static String normalizeName(String s) {
            return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        }
    }

    // ---- Recursive-descent FOL & CLIF Parser ----

    private record PredicateOccurrence(String name, int arity) {
    }

    private record ParsedFol(
            String dialect,
            List<String> syntaxErrors,
            String topLevelConnective,
            List<String> quantifiers,
            List<String> freeVariables,
            boolean usesEquality,
            List<PredicateOccurrence> predicates,
            FolAst ast) {
    }

    private record ClifNode(String kind, FolAst ast) {
    }

    private static final int MAX_NESTING_DEPTH = 256;

    private static ParsedFol parseFol(String text) {
        String trimmed = text.trim();
        try {
            if (trimmed.startsWith("(") && looksLikeClif(trimmed)) {
                return parseClif(trimmed);
            }
            return parseInfix(trimmed);
        } catch (StackOverflowError overflow) {
            String dialect = trimmed.startsWith("(") && looksLikeClif(trimmed) ? "clif" : "infix";
            return new ParsedFol(dialect,
                    List.of("Formula nesting depth exceeds maximum (" + MAX_NESTING_DEPTH + ")."),
                    "unknown", List.of(), List.of(), false, List.of(), null);
        }
    }

    private static boolean looksLikeClif(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        return lower.startsWith("(forall") || lower.startsWith("(exists")
                || lower.startsWith("(iff") || lower.startsWith("(if")
                || lower.startsWith("(implies") || lower.startsWith("(and")
                || lower.startsWith("(or") || lower.startsWith("(not")
                || lower.startsWith("(=");
    }

    private static ParsedFol parseClif(String input) {
        List<String> errors = new ArrayList<>();
        Set<String> quantifiers = new LinkedHashSet<>();
        Set<String> freeVars = new LinkedHashSet<>();
        Map<String, Integer> predArity = new LinkedHashMap<>();
        boolean[] usesEq = {false};

        List<String> tokens = tokenizeClif(input, errors);
        int[] pos = {0};
        ClifNode top = parseClifExpr(tokens, pos, new LinkedHashSet<>(), quantifiers, freeVars,
                predArity, usesEq, errors, 0);
        if (pos[0] < tokens.size() && errors.isEmpty()) {
            errors.add("Unexpected trailing token in CLIF expression: '" + tokens.get(pos[0]) + "'");
        }
        List<PredicateOccurrence> preds = new ArrayList<>();
        predArity.forEach((k, v) -> preds.add(new PredicateOccurrence(k, v)));
        return new ParsedFol("clif", errors, top.kind(), List.copyOf(quantifiers), List.copyOf(freeVars),
                usesEq[0], preds, errors.isEmpty() ? top.ast() : null);
    }

    private static List<String> tokenizeClif(String s, List<String> errors) {
        List<String> tokens = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(' || c == ')') {
                tokens.add(String.valueOf(c));
                i++;
            } else if (c == '"' || c == '\'') {
                char quote = c;
                int start = ++i;
                while (i < s.length() && s.charAt(i) != quote) {
                    i++;
                }
                if (i >= s.length()) {
                    errors.add("Unterminated quoted identifier in CLIF.");
                    break;
                }
                tokens.add(s.substring(start, i));
                i++;
            } else {
                int start = i;
                while (i < s.length() && !Character.isWhitespace(s.charAt(i))
                        && s.charAt(i) != '(' && s.charAt(i) != ')') {
                    i++;
                }
                tokens.add(s.substring(start, i));
            }
        }
        return tokens;
    }

    private static ClifNode parseClifExpr(List<String> tokens, int[] pos, Set<String> boundVars,
            Set<String> quantifiers, Set<String> freeVars, Map<String, Integer> predArity,
            boolean[] usesEq, List<String> errors, int depth) {
        if (depth > MAX_NESTING_DEPTH) {
            errors.add("Formula nesting depth exceeds maximum (" + MAX_NESTING_DEPTH + ").");
            pos[0] = tokens.size();
            return new ClifNode("unknown", new FolAst.Unsupported("nesting_depth_exceeded"));
        }
        if (pos[0] >= tokens.size()) {
            errors.add("Unexpected end of CLIF expression.");
            return new ClifNode("unknown", new FolAst.Unsupported("unexpected_eof"));
        }
        String tok = tokens.get(pos[0]++);
        if (!"(".equals(tok)) {
            if (!boundVars.contains(tok)) {
                freeVars.add(tok);
            }
            return new ClifNode("term", new FolAst.Unsupported("bare_term"));
        }
        if (pos[0] >= tokens.size()) {
            errors.add("Empty CLIF S-expression '()'.");
            return new ClifNode("unknown", new FolAst.Unsupported("empty_sexpr"));
        }
        String head = tokens.get(pos[0]++);
        String headLower = head.toLowerCase(Locale.ROOT);
        if ("forall".equals(headLower) || "exists".equals(headLower)) {
            quantifiers.add("forall".equals(headLower) ? "∀" : "∃");
            if (pos[0] >= tokens.size() || !"(".equals(tokens.get(pos[0]++))) {
                errors.add("Expected variable list '(' after '" + head + "'.");
                return new ClifNode("unknown", new FolAst.Unsupported("malformed_quantifier"));
            }
            List<String> vars = new ArrayList<>();
            Set<String> nextBound = new LinkedHashSet<>(boundVars);
            while (pos[0] < tokens.size() && !")".equals(tokens.get(pos[0]))) {
                String v = tokens.get(pos[0]++);
                if ("(".equals(v)) {
                    errors.add("Nested '(' in CLIF quantifier binder.");
                    break;
                }
                vars.add(v);
                nextBound.add(v);
            }
            if (pos[0] >= tokens.size() || !")".equals(tokens.get(pos[0]++))) {
                errors.add("Expected ')' closing quantifier variable list.");
                return new ClifNode("unknown", new FolAst.Unsupported("malformed_quantifier"));
            }
            ClifNode inner = parseClifExpr(tokens, pos, nextBound, quantifiers, freeVars, predArity,
                    usesEq, errors, depth + 1);
            consumeCloseParen(tokens, pos, errors);
            FolAst qAst = "forall".equals(headLower)
                    ? new FolAst.Forall(List.copyOf(vars), inner.ast())
                    : new FolAst.Exists(List.copyOf(vars), inner.ast());
            if ("forall".equals(headLower)) {
                if ("biconditional".equals(inner.kind()) || "universal_biconditional".equals(inner.kind())) {
                    return new ClifNode("universal_biconditional", qAst);
                }
                if ("implication".equals(inner.kind()) || "universal_implication".equals(inner.kind())) {
                    return new ClifNode("universal_implication", qAst);
                }
                return new ClifNode("universal", qAst);
            }
            return new ClifNode("existential", qAst);
        }
        if ("iff".equals(headLower) || "if".equals(headLower) || "implies".equals(headLower)
                || "and".equals(headLower) || "or".equals(headLower) || "not".equals(headLower)) {
            List<FolAst> subAsts = new ArrayList<>();
            while (pos[0] < tokens.size() && !")".equals(tokens.get(pos[0]))) {
                subAsts.add(parseClifExpr(tokens, pos, boundVars, quantifiers, freeVars, predArity,
                        usesEq, errors, depth + 1).ast());
            }
            consumeCloseParen(tokens, pos, errors);
            int argCount = subAsts.size();
            if ("not".equals(headLower) && argCount != 1) {
                errors.add("CLIF 'not' expects 1 argument (got " + argCount + ").");
            } else if (("iff".equals(headLower) || "if".equals(headLower) || "implies".equals(headLower))
                    && argCount != 2) {
                errors.add("CLIF '" + headLower + "' expects 2 arguments (got " + argCount + ").");
            }
            return switch (headLower) {
                case "iff" -> new ClifNode("biconditional", argCount == 2
                        ? new FolAst.Iff(subAsts.get(0), subAsts.get(1))
                        : new FolAst.Unsupported("invalid_iff_arity"));
                case "if", "implies" -> new ClifNode("implication", argCount == 2
                        ? new FolAst.Implies(subAsts.get(0), subAsts.get(1))
                        : new FolAst.Unsupported("invalid_implies_arity"));
                case "and" -> new ClifNode("conjunction", new FolAst.And(List.copyOf(subAsts)));
                case "or" -> new ClifNode("disjunction", new FolAst.Or(List.copyOf(subAsts)));
                default -> new ClifNode("negation", argCount == 1
                        ? new FolAst.Not(subAsts.get(0))
                        : new FolAst.Unsupported("invalid_not_arity"));
            };
        }
        if ("=".equals(headLower) || "!=".equals(headLower)) {
            usesEq[0] = true;
            List<String> args = new ArrayList<>();
            boolean hasFn = false;
            while (pos[0] < tokens.size() && !")".equals(tokens.get(pos[0]))) {
                String arg = tokens.get(pos[0]++);
                if ("(".equals(arg)) {
                    pos[0]--;
                    parseClifExpr(tokens, pos, boundVars, quantifiers, freeVars, predArity,
                            usesEq, errors, depth + 1);
                    hasFn = true;
                    args.add("?");
                } else {
                    if (!boundVars.contains(arg)) {
                        freeVars.add(arg);
                    }
                    args.add(arg);
                }
            }
            consumeCloseParen(tokens, pos, errors);
            if (args.size() != 2) {
                errors.add("CLIF equality '=' expects 2 terms (got " + args.size() + ").");
                return new ClifNode("equality", new FolAst.Unsupported("invalid_eq_arity"));
            }
            return new ClifNode("equality",
                    new FolAst.Eq(args.get(0), args.get(1), "!=".equals(headLower), hasFn));
        }
        if ("<".equals(headLower) || "<=".equals(headLower) || ">".equals(headLower)
                || ">=".equals(headLower) || "≤".equals(headLower) || "≥".equals(headLower)) {
            List<String> args = new ArrayList<>();
            while (pos[0] < tokens.size() && !")".equals(tokens.get(pos[0]))) {
                String arg = tokens.get(pos[0]++);
                if ("(".equals(arg)) {
                    pos[0]--;
                    parseClifExpr(tokens, pos, boundVars, quantifiers, freeVars, predArity,
                            usesEq, errors, depth + 1);
                    args.add("?");
                } else {
                    if (!boundVars.contains(arg)) {
                        freeVars.add(arg);
                    }
                    args.add(arg);
                }
            }
            consumeCloseParen(tokens, pos, errors);
            if (args.size() != 2) {
                errors.add("CLIF comparison '" + head + "' expects 2 terms (got " + args.size() + ").");
                return new ClifNode("comparison", new FolAst.Unsupported("invalid_cmp_arity"));
            }
            return new ClifNode("comparison", new FolAst.Cmp(head, args.get(0), args.get(1)));
        }

        // Predicate application
        List<String> args = new ArrayList<>();
        boolean hasFn = false;
        while (pos[0] < tokens.size() && !")".equals(tokens.get(pos[0]))) {
            String arg = tokens.get(pos[0]++);
            if ("(".equals(arg)) {
                pos[0]--;
                parseClifExpr(tokens, pos, boundVars, quantifiers, freeVars, predArity,
                        usesEq, errors, depth + 1);
                hasFn = true;
                args.add("?");
            } else {
                if (!boundVars.contains(arg)) {
                    freeVars.add(arg);
                }
                args.add(arg);
            }
        }
        consumeCloseParen(tokens, pos, errors);
        predArity.putIfAbsent(head, args.size());
        return new ClifNode("atom", new FolAst.Atom(head, List.copyOf(args), hasFn));
    }

    private static void consumeCloseParen(List<String> tokens, int[] pos, List<String> errors) {
        if (pos[0] >= tokens.size() || !")".equals(tokens.get(pos[0]))) {
            errors.add("Missing closing ')' in CLIF expression.");
        } else {
            pos[0]++;
        }
    }

    // ---- Infix Parser ----

    private enum TokKind {
        LPAREN, RPAREN, COMMA, DOT, COLON,
        FORALL, EXISTS, IFF, IMPLIES, OR, AND, NOT, EQ, NEQ, CMP,
        IDENT
    }

    private record Tok(TokKind kind, String text) {
    }

    private record InfixNode(String kind, FolAst ast) {
    }

    private record TermResult(String name, boolean isFunction) {
    }

    private static ParsedFol parseInfix(String input) {
        List<String> errors = new ArrayList<>();
        List<Tok> tokens = tokenizeInfix(input, errors);
        if (!errors.isEmpty()) {
            return new ParsedFol("infix", errors, "unknown", List.of(), List.of(), false, List.of(), null);
        }
        InfixParser parser = new InfixParser(tokens, errors);
        if (tokens.size() >= 3 && tokens.get(0).kind() == TokKind.IDENT
                && tokens.get(1).kind() == TokKind.COLON) {
            parser.pos = 2;
        }
        InfixNode top = parser.parseFormula(new LinkedHashSet<>());
        if (parser.pos < tokens.size() && errors.isEmpty()) {
            errors.add("Unexpected trailing token: '" + tokens.get(parser.pos).text() + "'");
        }
        List<PredicateOccurrence> preds = new ArrayList<>();
        parser.predArity.forEach((k, v) -> preds.add(new PredicateOccurrence(k, v)));
        return new ParsedFol("infix", errors, top.kind(),
                List.copyOf(parser.quantifiers), List.copyOf(parser.freeVars), parser.usesEquality,
                preds, errors.isEmpty() ? top.ast() : null);
    }

    private static List<Tok> tokenizeInfix(String s, List<String> errors) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '(') { out.add(new Tok(TokKind.LPAREN, "(")); i++; continue; }
            if (c == ')') { out.add(new Tok(TokKind.RPAREN, ")")); i++; continue; }
            if (c == ',') { out.add(new Tok(TokKind.COMMA, ",")); i++; continue; }
            if (c == '.') { out.add(new Tok(TokKind.DOT, ".")); i++; continue; }
            if (c == '∀') { out.add(new Tok(TokKind.FORALL, "∀")); i++; continue; }
            if (c == '∃') { out.add(new Tok(TokKind.EXISTS, "∃")); i++; continue; }
            if (c == '↔') { out.add(new Tok(TokKind.IFF, "↔")); i++; continue; }
            if (c == '→') { out.add(new Tok(TokKind.IMPLIES, "→")); i++; continue; }
            if (c == '∨' || c == '|') { out.add(new Tok(TokKind.OR, String.valueOf(c))); i++; continue; }
            if (c == '∧' || c == '&') { out.add(new Tok(TokKind.AND, String.valueOf(c))); i++; continue; }
            if (c == '¬' || c == '~') { out.add(new Tok(TokKind.NOT, String.valueOf(c))); i++; continue; }
            if (c == '≠') { out.add(new Tok(TokKind.NEQ, "≠")); i++; continue; }
            if (c == '=') { out.add(new Tok(TokKind.EQ, "=")); i++; continue; }
            if (c == '!') {
                if (i + 1 < s.length() && s.charAt(i + 1) == '=') {
                    out.add(new Tok(TokKind.NEQ, "!="));
                    i += 2;
                } else {
                    out.add(new Tok(TokKind.NOT, "!"));
                    i++;
                }
                continue;
            }
            if (s.startsWith("<->", i) || s.startsWith("<=>", i)) {
                out.add(new Tok(TokKind.IFF, s.substring(i, i + 3)));
                i += 3;
                continue;
            }
            if (s.startsWith("->", i) || s.startsWith("=>", i)) {
                out.add(new Tok(TokKind.IMPLIES, s.substring(i, i + 2)));
                i += 2;
                continue;
            }
            if (s.startsWith("<=", i) || s.startsWith(">=", i)) {
                out.add(new Tok(TokKind.CMP, s.substring(i, i + 2)));
                i += 2;
                continue;
            }
            if (c == '<' || c == '>' || c == '≤' || c == '≥') {
                out.add(new Tok(TokKind.CMP, String.valueOf(c)));
                i++;
                continue;
            }
            if (c == '\'' || c == '`' || c == '"') {
                char quote = c;
                int start = ++i;
                while (i < s.length() && s.charAt(i) != quote) {
                    i++;
                }
                if (i >= s.length()) {
                    errors.add("Unterminated quoted identifier.");
                    return out;
                }
                out.add(new Tok(TokKind.IDENT, s.substring(start, i)));
                i++;
                continue;
            }
            if (c == ':') {
                out.add(new Tok(TokKind.COLON, ":"));
                i++;
                continue;
            }
            if (isIdentChar(c)) {
                int start = i;
                while (i < s.length() && (isIdentChar(s.charAt(i))
                        || s.charAt(i) == '\''
                        || (s.charAt(i) == ':' && i + 1 < s.length() && isIdentChar(s.charAt(i + 1))))) {
                    i++;
                }
                String word = s.substring(start, i);
                String lower = word.toLowerCase(Locale.ROOT);
                switch (lower) {
                    case "forall" -> out.add(new Tok(TokKind.FORALL, word));
                    case "exists" -> out.add(new Tok(TokKind.EXISTS, word));
                    case "iff" -> out.add(new Tok(TokKind.IFF, word));
                    case "implies" -> out.add(new Tok(TokKind.IMPLIES, word));
                    case "or" -> out.add(new Tok(TokKind.OR, word));
                    case "and" -> out.add(new Tok(TokKind.AND, word));
                    case "not" -> out.add(new Tok(TokKind.NOT, word));
                    default -> out.add(new Tok(TokKind.IDENT, word));
                }
                continue;
            }
            errors.add("Unexpected character '" + c + "' at position " + i + ".");
            return out;
        }
        return out;
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '/' || c == '#' || c == '.';
    }

    private static final class InfixParser {
        private final List<Tok> tokens;
        private final List<String> errors;
        private int pos = 0;
        private int depth = 0;
        final Set<String> quantifiers = new LinkedHashSet<>();
        final Set<String> freeVars = new LinkedHashSet<>();
        final Map<String, Integer> predArity = new LinkedHashMap<>();
        boolean usesEquality = false;

        InfixParser(List<Tok> tokens, List<String> errors) {
            this.tokens = tokens;
            this.errors = errors;
        }

        InfixNode parseFormula(Set<String> bound) {
            if (++depth > MAX_NESTING_DEPTH) {
                errors.add("Formula nesting depth exceeds maximum (" + MAX_NESTING_DEPTH + ").");
                pos = tokens.size();
                depth--;
                return new InfixNode("unknown", new FolAst.Unsupported("nesting_depth_exceeded"));
            }
            try {
                return parseIff(bound);
            } finally {
                depth--;
            }
        }

        private InfixNode parseIff(Set<String> bound) {
            InfixNode left = parseImplies(bound);
            if (match(TokKind.IFF)) {
                InfixNode right = parseIff(bound);
                return new InfixNode("biconditional", new FolAst.Iff(left.ast(), right.ast()));
            }
            return left;
        }

        private InfixNode parseImplies(Set<String> bound) {
            InfixNode left = parseOr(bound);
            if (match(TokKind.IMPLIES)) {
                InfixNode right = parseImplies(bound);
                return new InfixNode("implication", new FolAst.Implies(left.ast(), right.ast()));
            }
            return left;
        }

        private InfixNode parseOr(Set<String> bound) {
            InfixNode left = parseAnd(bound);
            if (match(TokKind.OR)) {
                List<FolAst> disj = new ArrayList<>();
                disj.add(left.ast());
                disj.add(parseAnd(bound).ast());
                while (match(TokKind.OR)) {
                    disj.add(parseAnd(bound).ast());
                }
                return new InfixNode("disjunction", new FolAst.Or(List.copyOf(disj)));
            }
            return left;
        }

        private InfixNode parseAnd(Set<String> bound) {
            InfixNode left = parseUnary(bound);
            if (match(TokKind.AND)) {
                List<FolAst> conj = new ArrayList<>();
                conj.add(left.ast());
                conj.add(parseUnary(bound).ast());
                while (match(TokKind.AND)) {
                    conj.add(parseUnary(bound).ast());
                }
                return new InfixNode("conjunction", new FolAst.And(List.copyOf(conj)));
            }
            return left;
        }

        private InfixNode parseUnary(Set<String> bound) {
            if (++depth > MAX_NESTING_DEPTH) {
                errors.add("Formula nesting depth exceeds maximum (" + MAX_NESTING_DEPTH + ").");
                pos = tokens.size();
                depth--;
                return new InfixNode("unknown", new FolAst.Unsupported("nesting_depth_exceeded"));
            }
            try {
                return parseUnaryInner(bound);
            } finally {
                depth--;
            }
        }

        private InfixNode parseUnaryInner(Set<String> bound) {
            if (match(TokKind.NOT)) {
                InfixNode inner = parseUnary(bound);
                return new InfixNode("negation", new FolAst.Not(inner.ast()));
            }
            if (peekKind() == TokKind.FORALL || peekKind() == TokKind.EXISTS) {
                TokKind q = tokens.get(pos++).kind();
                quantifiers.add(q == TokKind.FORALL ? "∀" : "∃");
                List<String> vars = new ArrayList<>();
                Set<String> nextBound = new LinkedHashSet<>(bound);
                boolean afterComma = false;
                while (peekKind() == TokKind.IDENT) {
                    if (!afterComma && !vars.isEmpty() && peekKind(1) == TokKind.LPAREN
                            && !looksLikeFormulaParens(pos + 1)) {
                        break;
                    }
                    String v = tokens.get(pos++).text();
                    vars.add(v);
                    nextBound.add(v);
                    afterComma = match(TokKind.COMMA);
                }
                if (vars.isEmpty()) {
                    errors.add("Expected bound variable after quantifier.");
                    return new InfixNode("unknown", new FolAst.Unsupported("malformed_quantifier"));
                }
                match(TokKind.DOT);
                match(TokKind.COLON);
                InfixNode inner = parseUnary(nextBound);
                FolAst qAst = q == TokKind.FORALL
                        ? new FolAst.Forall(List.copyOf(vars), inner.ast())
                        : new FolAst.Exists(List.copyOf(vars), inner.ast());
                if (q == TokKind.FORALL) {
                    if ("biconditional".equals(inner.kind()) || "universal_biconditional".equals(inner.kind())) {
                        return new InfixNode("universal_biconditional", qAst);
                    }
                    if ("implication".equals(inner.kind()) || "universal_implication".equals(inner.kind())) {
                        return new InfixNode("universal_implication", qAst);
                    }
                    return new InfixNode("universal", qAst);
                }
                return new InfixNode("existential", qAst);
            }
            if (match(TokKind.LPAREN)) {
                InfixNode inner = parseFormula(bound);
                if (!match(TokKind.RPAREN)) {
                    errors.add("Expected closing ')'.");
                }
                return inner;
            }
            return parseAtom(bound);
        }

        private InfixNode parseAtom(Set<String> bound) {
            if (peekKind() != TokKind.IDENT) {
                errors.add("Expected predicate or term at position " + pos + ".");
                if (pos < tokens.size()) {
                    pos++;
                }
                return new InfixNode("unknown", new FolAst.Unsupported("unexpected_token"));
            }
            String first = tokens.get(pos++).text();
            if (match(TokKind.LPAREN)) {
                List<String> args = new ArrayList<>();
                boolean hasFn = false;
                if (peekKind() != TokKind.RPAREN) {
                    while (true) {
                        TermResult tr = parseTerm(bound);
                        args.add(tr.name());
                        if (tr.isFunction()) hasFn = true;
                        if (!match(TokKind.COMMA)) {
                            break;
                        }
                    }
                }
                if (!match(TokKind.RPAREN)) {
                    errors.add("Expected closing ')' after arguments of '" + first + "'.");
                }
                predArity.putIfAbsent(first, args.size());
                return new InfixNode("atom", new FolAst.Atom(first, List.copyOf(args), hasFn));
            }
            if (peekKind() == TokKind.EQ || peekKind() == TokKind.NEQ) {
                boolean negated = tokens.get(pos++).kind() == TokKind.NEQ;
                usesEquality = true;
                if (!bound.contains(first)) {
                    freeVars.add(first);
                }
                TermResult rhs = parseTerm(bound);
                return new InfixNode("equality", new FolAst.Eq(first, rhs.name(), negated, rhs.isFunction()));
            }
            if (peekKind() == TokKind.CMP) {
                String op = tokens.get(pos++).text();
                if (!bound.contains(first)) {
                    freeVars.add(first);
                }
                TermResult rhs = parseTerm(bound);
                return new InfixNode("comparison", new FolAst.Cmp(op, first, rhs.name()));
            }
            if (!bound.contains(first)) {
                freeVars.add(first);
            }
            return new InfixNode("atom", new FolAst.Atom(first, List.of(), false));
        }

        private TermResult parseTerm(Set<String> bound) {
            if (peekKind() != TokKind.IDENT) {
                errors.add("Expected term in predicate/equality.");
                return new TermResult("?", true);
            }
            String name = tokens.get(pos++).text();
            if (match(TokKind.LPAREN)) {
                if (peekKind() != TokKind.RPAREN) {
                    while (true) {
                        parseTerm(bound);
                        if (!match(TokKind.COMMA)) {
                            break;
                        }
                    }
                }
                if (!match(TokKind.RPAREN)) {
                    errors.add("Expected closing ')' in function term '" + name + "'.");
                }
                return new TermResult(name, true);
            } else if (!bound.contains(name)) {
                freeVars.add(name);
            }
            return new TermResult(name, false);
        }

        private boolean match(TokKind kind) {
            if (peekKind() == kind) {
                pos++;
                return true;
            }
            return false;
        }

        private TokKind peekKind() {
            return pos < tokens.size() ? tokens.get(pos).kind() : null;
        }

        private TokKind peekKind(int offset) {
            int idx = pos + offset;
            return idx < tokens.size() ? tokens.get(idx).kind() : null;
        }

        private boolean looksLikeFormulaParens(int openParenPos) {
            int depth = 1;
            int idx = openParenPos + 1;
            while (idx < tokens.size() && depth > 0) {
                TokKind kind = tokens.get(idx).kind();
                switch (kind) {
                    case LPAREN -> {
                        depth++;
                        return true;
                    }
                    case RPAREN -> depth--;
                    case FORALL, EXISTS, IFF, IMPLIES, OR, AND, NOT, EQ, NEQ, CMP -> {
                        return true;
                    }
                    default -> {
                    }
                }
                idx++;
            }
            return false;
        }
    }
}
