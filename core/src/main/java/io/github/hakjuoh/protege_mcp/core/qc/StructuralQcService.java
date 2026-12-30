package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;

/** The shared eleven-rule modelling-quality stage used by live and headless project QC. */
public final class StructuralQcService {

    public static final List<String> CHECK_IDS = List.of(
            "missing_label", "missing_definition", "duplicate_label", "multiple_labels",
            "deprecated_in_use", "undeclared_entity", "property_missing_domain",
            "property_missing_range", "self_subclass", "subclass_cycle", "isolated_class");

    private StructuralQcService() {
    }

    /** Detailed structural check findings formatted for {@code validate_ontology} (live/headless parity). */
    public record InspectionResult(List<Map<String, Object>> checksJson,
            List<ValidationSupport.CheckCount> mechanicalCounts, int totalIssues,
            List<Map<String, Object>> policyEffects) {
        public InspectionResult(List<Map<String, Object>> checksJson,
                List<ValidationSupport.CheckCount> mechanicalCounts, int totalIssues) {
            this(checksJson, mechanicalCounts, totalIssues, List.of());
        }
    }

    /** Run structural checks with bounded offender examples and mechanical counts for batch hints. */
    public static InspectionResult inspect(OWLOntology active, Set<OWLOntology> closure,
            boolean includeImports, List<String> requestedChecks, int limit) {
        return inspect(active, closure, includeImports, requestedChecks, limit, false);
    }

    public static InspectionResult inspect(OWLOntology active, Set<OWLOntology> closure,
            boolean includeImports, List<String> requestedChecks, int limit,
            boolean includeQualitySmells) {
        return inspect(active, closure, includeImports, requestedChecks, limit,
                includeQualitySmells, EntityVocabulary.PolicyHints.NONE);
    }

    public static InspectionResult inspect(OWLOntology active, Set<OWLOntology> closure,
            boolean includeImports, List<String> requestedChecks, int limit,
            boolean includeQualitySmells, EntityVocabulary.PolicyHints policyHints) {
        return inspect(active, closure, includeImports, requestedChecks, limit,
                includeQualitySmells, policyHints, PolicyGovernanceConfig.StructuralSettings.EMPTY);
    }

    public static InspectionResult inspect(OWLOntology active, Set<OWLOntology> closure,
            boolean includeImports, List<String> requestedChecks, int limit,
            boolean includeQualitySmells, EntityVocabulary.PolicyHints policyHints,
            PolicyGovernanceConfig.StructuralSettings structuralSettings) {
        requireKnownChecks(requestedChecks);
        EntityVocabulary.PolicyHints hints = policyHints == null
                ? EntityVocabulary.PolicyHints.NONE : policyHints;
        PolicyGovernanceConfig.StructuralSettings settings = structuralSettings == null
                ? PolicyGovernanceConfig.StructuralSettings.EMPTY : structuralSettings;
        boolean explicitRequest = requestedChecks != null && !requestedChecks.isEmpty();
        Set<OWLOntology> scope = includeImports ? closure : Collections.singleton(active);
        List<Check> findings = analyze(scope, closure, hints);
        List<Map<String, Object>> checksJson = new ArrayList<>();
        List<ValidationSupport.CheckCount> mechanical = new ArrayList<>();
        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.Builder policyEffects =
                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.builder();
        int totalIssues = 0;
        int irisPerGroup = Math.min(Math.max(0, limit), 10);
        for (Check f : findings) {
            if (settings.isDisabled(f.id)) {
                if (!explicitRequest || requestedChecks.contains(f.id)) {
                    policyEffects.record("validation.structural.disabled",
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SKIPPED,
                            f.id, settings.disabledReason(f.id));
                }
                continue;
            }
            if (explicitRequest && !requestedChecks.contains(f.id)) {
                continue;
            }
            totalIssues += f.entities.size();
            String effectiveSeverity = settings.effectiveSeverity(f.id, f.severity);
            if (settings.severityOverrides().containsKey(f.id)) {
                policyEffects.record("validation.structural.severity_overrides",
                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN,
                        f.id + "=" + effectiveSeverity,
                        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", f.id);
            row.put("severity", effectiveSeverity);
            row.put("title", f.title);
            row.put("count", f.entities.size());
            row.put("suggestion", f.suggestion);
            row.put("examples", HeadlessEntitySupport.entityList(f.entities, closure, limit));
            if (!f.details.isEmpty()) {
                int max = Math.max(0, limit);
                row.put("details", f.details.size() > max
                        ? new ArrayList<>(f.details.subList(0, max)) : f.details);
            }
            checksJson.add(row);
            List<String> sampleIris = irisPerGroup <= 0 ? List.of()
                    : f.entities.stream().limit(irisPerGroup)
                            .map(e -> e.getIRI().toString()).toList();
            mechanical.add(new ValidationSupport.CheckCount(f.id, f.entities.size(), sampleIris));
        }
        Set<String> enabledSmells = resolveEnabledSmells(requestedChecks, includeQualitySmells);
        if (!settings.disabled().isEmpty() && !enabledSmells.isEmpty()) {
            Set<String> filtered = new LinkedHashSet<>();
            for (String smellId : enabledSmells) {
                if (settings.isDisabled(smellId)) {
                    policyEffects.record("validation.structural.disabled",
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SKIPPED,
                            smellId, settings.disabledReason(smellId));
                } else {
                    filtered.add(smellId);
                }
            }
            enabledSmells = filtered;
        }
        if (!enabledSmells.isEmpty()) {
            List<Map<String, Object>> smells = ModelingQualitySmells.run(
                    active, includeImports, enabledSmells, limit, null, hints);
            for (Map<String, Object> smell : smells) {
                Map<String, Object> adjusted = settings.withSeverityOverride(smell);
                Object smellId = adjusted.get("id");
                if (smellId instanceof String id && settings.severityOverrides().containsKey(id)) {
                    policyEffects.record("validation.structural.severity_overrides",
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_SEVERITY_OVERRIDDEN,
                            id + "=" + adjusted.get("severity"),
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_SEVERITY_OVERRIDE_REASON);
                }
                checksJson.add(adjusted);
                if (smell.get("count") instanceof Number n) {
                    totalIssues += n.intValue();
                }
            }
        }
        return new InspectionResult(checksJson, mechanical, totalIssues, policyEffects.buildMaps());
    }

    /**
     * Rejects check ids that are neither a structural check nor a quality-smell id, so a typo such as
     * {@code missing_labels} cannot silently produce an empty, clean-looking result.
     *
     * @throws IllegalArgumentException listing the unknown ids and every valid id
     */
    public static void requireKnownChecks(List<String> requestedChecks) {
        if (requestedChecks == null || requestedChecks.isEmpty()) {
            return;
        }
        List<String> unknown = new ArrayList<>();
        for (String rc : requestedChecks) {
            if (!CHECK_IDS.contains(rc) && !ModelingQualitySmells.SMELL_IDS.contains(rc)
                    && !unknown.contains(rc)) {
                unknown.add(rc);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown check id(s): " + unknown
                    + ". Valid structural checks: " + CHECK_IDS
                    + ". Valid quality-smell checks: "
                    + new java.util.TreeSet<>(ModelingQualitySmells.SMELL_IDS) + ".");
        }
    }

    public static Set<String> resolveEnabledSmells(List<String> requestedChecks,
            boolean includeQualitySmells) {
        Set<String> enabledSmells = new LinkedHashSet<>();
        if (includeQualitySmells && (requestedChecks == null || requestedChecks.isEmpty())) {
            enabledSmells.addAll(ModelingQualitySmells.SMELL_IDS);
        } else if (requestedChecks != null) {
            for (String rc : requestedChecks) {
                if (ModelingQualitySmells.SMELL_IDS.contains(rc)) {
                    enabledSmells.add(rc);
                }
            }
            if (includeQualitySmells && enabledSmells.isEmpty()) {
                enabledSmells.addAll(ModelingQualitySmells.SMELL_IDS);
            }
        }
        return enabledSmells;
    }

    public static Result evaluate(OWLOntology root, Set<OWLOntology> closure,
            Set<String> disabled, Map<String, String> severityOverrides,
            boolean surfaceInfo) {
        return evaluate(root, closure, disabled, severityOverrides, surfaceInfo,
                EntityVocabulary.PolicyHints.NONE, false);
    }

    public static Result evaluate(OWLOntology root, Set<OWLOntology> closure,
            Set<String> disabled, Map<String, String> severityOverrides,
            boolean surfaceInfo, EntityVocabulary.PolicyHints policyHints) {
        return evaluate(root, closure, disabled, severityOverrides, surfaceInfo,
                policyHints, false);
    }

    public static Result evaluate(OWLOntology root, Set<OWLOntology> closure,
            Set<String> disabled, Map<String, String> severityOverrides,
            boolean surfaceInfo, EntityVocabulary.PolicyHints policyHints,
            boolean includeQualitySmells) {
        if (root == null || closure == null || !closure.contains(root)) {
            throw new IllegalArgumentException("closure must contain the root ontology");
        }
        if (disabled == null || severityOverrides == null) {
            throw new IllegalArgumentException("structural configuration must not be null");
        }
        List<Check> findings = analyze(Set.of(root), closure, policyHints);
        int total = 0;
        int warnings = 0;
        int errors = 0;
        Set<String> gatingIdentities = new LinkedHashSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Check finding : findings) {
            if (disabled.contains(finding.id)) {
                continue;
            }
            String severity = normalizeSeverity(
                    severityOverrides.getOrDefault(finding.id, finding.severity));
            total += finding.entities.size();
            if (finding.entities.isEmpty()) {
                continue;
            }
            List<String> entityIdentities = finding.entities.stream()
                    .map(QcFindingIdentity::entity).sorted().toList();
            List<String> digestIdentities = new ArrayList<>(entityIdentities);
            finding.details.forEach(detail -> digestIdentities.add("detail\u0000" + detail));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", finding.id);
            row.put("severity", severity);
            row.put("count", finding.entities.size());
            row.put("identity_digest", QcFindingIdentity.digest(digestIdentities));
            rows.add(row);
            if ("error".equals(severity)) {
                errors += finding.entities.size();
            } else if ("warn".equals(severity)) {
                warnings += finding.entities.size();
            }
            if ("error".equals(severity) || "warn".equals(severity)) {
                entityIdentities.forEach(value -> gatingIdentities.add(finding.id + "|" + value));
            }
        }
        Set<String> optedInSmells = new LinkedHashSet<>();
        if (includeQualitySmells) {
            for (String smellId : ModelingQualitySmells.SMELL_IDS) {
                if (!disabled.contains(smellId)) {
                    optedInSmells.add(smellId);
                }
            }
        }
        for (String key : severityOverrides.keySet()) {
            if (ModelingQualitySmells.SMELL_IDS.contains(key) && !disabled.contains(key)) {
                optedInSmells.add(key);
            }
        }
        if (!optedInSmells.isEmpty()) {
            for (Map<String, Object> smell : ModelingQualitySmells.run(
                    root, false, optedInSmells, 25, null, policyHints)) {
                String id = String.valueOf(smell.get("id"));
                int count = smell.get("count") instanceof Number n ? n.intValue() : 0;
                if (count <= 0) {
                    continue;
                }
                String defaultSeverity = smell.get("severity") instanceof String s ? s : "info";
                String severity = normalizeSeverity(severityOverrides.getOrDefault(id, defaultSeverity));
                List<String> exampleIdentities = new ArrayList<>();
                if (smell.get("examples") instanceof List<?> examples) {
                    for (Object example : examples) {
                        exampleIdentities.add(String.valueOf(example));
                    }
                }
                exampleIdentities.sort(String::compareTo);
                total += count;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("severity", severity);
                row.put("count", count);
                row.put("identity_digest", QcFindingIdentity.digest(exampleIdentities));
                rows.add(row);
                if ("error".equals(severity)) {
                    errors += count;
                } else if ("warn".equals(severity)) {
                    warnings += count;
                }
                if ("error".equals(severity) || "warn".equals(severity)) {
                    exampleIdentities.forEach(value -> gatingIdentities.add(id + "|" + value));
                }
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total_issues", total);
        summary.put("warnings", warnings);
        summary.put("errors", errors);
        summary.put("checks", rows);
        QcStageVerdict verdict = errors > 0 ? QcStageVerdict.FAIL
                : warnings > 0 ? QcStageVerdict.WARNING
                : surfaceInfo && total > 0 ? QcStageVerdict.INFO : QcStageVerdict.PASS;
        return new Result(new QcStageExecution("structural", verdict, null, summary),
                gatingIdentities);
    }

    public static List<Check> analyze(Set<OWLOntology> scope, Set<OWLOntology> closure) {
        return analyze(scope, closure, EntityVocabulary.PolicyHints.NONE);
    }

    public static List<Check> analyze(Set<OWLOntology> scope, Set<OWLOntology> closure,
            EntityVocabulary.PolicyHints policyHints) {
        EntityVocabulary.PolicyHints hints = policyHints == null
                ? EntityVocabulary.PolicyHints.NONE : policyHints;
        Set<String> labelProps = EntityVocabulary.resolveLabelProperties(closure, hints);
        Set<String> defProps = EntityVocabulary.resolveDefinitionProperties(closure, hints);
        OwnedSignature signature = OwnedSignature.of(scope, closure);
        return List.of(
                missingLabel(scope, closure, signature, labelProps),
                missingDefinition(scope, closure, signature, defProps),
                duplicateLabel(scope, signature, labelProps),
                multipleLabels(scope, signature, labelProps),
                deprecatedInUse(scope, closure, signature), undeclaredEntity(signature),
                propertyMissingDomain(scope, closure, signature),
                propertyMissingRange(scope, closure, signature),
                selfSubclass(scope, signature), subclassCycle(scope, signature),
                isolatedClass(scope, closure, signature));
    }

    private static Check missingLabel(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature, Set<String> labelProps) {
        Check check = new Check("missing_label", "warn", "Entities with no preferred label",
                "Add an rdfs:label or skos:prefLabel.");
        signature.labelable.stream()
                .filter(entity -> !SyntacticImpactService.isDeprecated(entity, closure))
                .filter(entity -> labels(entity, scope, labelProps).isEmpty())
                .forEach(check.entities::add);
        return check;
    }

    private static Check missingDefinition(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature, Set<String> defProps) {
        Check check = new Check("missing_definition", "info",
                "Classes/properties with no definition annotation", "Add a definition annotation.");
        signature.definable.stream()
                .filter(entity -> !SyntacticImpactService.isDeprecated(entity, closure))
                .filter(entity -> !hasDefinition(entity, scope, defProps))
                .forEach(check.entities::add);
        return check;
    }

    private static Check duplicateLabel(Set<OWLOntology> scope, OwnedSignature signature,
            Set<String> labelProps) {
        Check check = new Check("duplicate_label", "warn",
                "A label shared by more than one entity", "Make labels unique within a language.");
        Map<String, Set<OWLEntity>> byLabel = new TreeMap<>();
        Map<String, String> display = new LinkedHashMap<>();
        for (OWLEntity entity : signature.labelBearing) {
            for (OWLOntology ontology : scope) {
                for (OWLAnnotation annotation : EntitySearcher.getAnnotations(entity, ontology)) {
                    if (EntityVocabulary.isLabelProperty(annotation.getProperty(), labelProps)
                            && annotation.getValue().asLiteral().isPresent()) {
                        var literal = annotation.getValue().asLiteral().get();
                        String language = literal.getLang() == null ? "" : literal.getLang();
                        String key = literal.getLiteral() + "\u0001" + language;
                        byLabel.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(entity);
                        display.put(key, "\"" + literal.getLiteral() + "\""
                                + (language.isEmpty() ? "" : "@" + language));
                    }
                }
            }
        }
        byLabel.forEach((key, entities) -> {
            if (entities.size() > 1) {
                check.entities.addAll(entities);
                check.details.add("label " + display.get(key) + " used by " + entities.size()
                        + " entities");
            }
        });
        return check;
    }

    private static Check multipleLabels(Set<OWLOntology> scope, OwnedSignature signature,
            Set<String> labelProps) {
        Check check = new Check("multiple_labels", "warn",
                "An entity with more than one label in the same language",
                "Keep one preferred label per language.");
        for (OWLEntity entity : signature.labelBearing) {
            Map<String, Integer> byPropAndLang = new LinkedHashMap<>();
            Map<String, Set<String>> distinctValuesByLang = new LinkedHashMap<>();
            for (OWLOntology ontology : scope) {
                for (OWLAnnotation annotation : EntitySearcher.getAnnotations(entity, ontology)) {
                    if (EntityVocabulary.isLabelProperty(annotation.getProperty(), labelProps)
                            && annotation.getValue().asLiteral().isPresent()) {
                        var lit = annotation.getValue().asLiteral().get();
                        String rawLang = lit.getLang();
                        String language = rawLang == null ? "" : rawLang;
                        String propLangKey = annotation.getProperty().getIRI() + "\u0001" + language;
                        byPropAndLang.merge(propLangKey, 1, Integer::sum);
                        distinctValuesByLang.computeIfAbsent(language, ignored -> new LinkedHashSet<>())
                                .add(lit.getLiteral().trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            if (byPropAndLang.values().stream().anyMatch(count -> count > 1)
                    || distinctValuesByLang.values().stream().anyMatch(vals -> vals.size() > 1)) {
                check.entities.add(entity);
            }
        }
        return check;
    }

    private static Check deprecatedInUse(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature) {
        Check check = new Check("deprecated_in_use", "warn",
                "Deprecated entities referenced by logical axioms", "Replace deprecated usages.");
        signature.all.stream().filter(entity -> !EntityVocabulary.isReserved(entity))
                .filter(entity -> SyntacticImpactService.isDeprecated(entity, closure))
                .filter(entity -> referencedByActiveLogicalAxiom(entity, scope))
                .forEach(check.entities::add);
        return check;
    }

    private static Check undeclaredEntity(OwnedSignature signature) {
        Check check = new Check("undeclared_entity", "info",
                "Entities used but never declared", "Add a declaration or fix the IRI.");
        signature.all.stream().filter(entity -> !EntityVocabulary.isReserved(entity))
                .filter(entity -> !signature.declaredInClosure.contains(entity))
                .forEach(check.entities::add);
        return check;
    }

    private static Check propertyMissingDomain(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature) {
        Check check = new Check("property_missing_domain", "info",
                "Object/data properties with no asserted domain", "Add a property domain.");
        signature.objectProperties.stream()
                .filter(value -> !SyntacticImpactService.isDeprecated(value, closure))
                .filter(value -> EntitySearcher.getDomains(value, scope).isEmpty())
                .forEach(check.entities::add);
        signature.dataProperties.stream()
                .filter(value -> !SyntacticImpactService.isDeprecated(value, closure))
                .filter(value -> EntitySearcher.getDomains(value, scope).isEmpty())
                .forEach(check.entities::add);
        return check;
    }

    private static Check propertyMissingRange(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature) {
        Check check = new Check("property_missing_range", "info",
                "Object/data properties with no asserted range", "Add a property range.");
        signature.objectProperties.stream()
                .filter(value -> !SyntacticImpactService.isDeprecated(value, closure))
                .filter(value -> EntitySearcher.getRanges(value, scope).isEmpty())
                .forEach(check.entities::add);
        signature.dataProperties.stream()
                .filter(value -> !SyntacticImpactService.isDeprecated(value, closure))
                .filter(value -> EntitySearcher.getRanges(value, scope).isEmpty())
                .forEach(check.entities::add);
        return check;
    }

    private static Check selfSubclass(Set<OWLOntology> scope, OwnedSignature signature) {
        Check check = new Check("self_subclass", "warn",
                "Classes asserted as subclasses of themselves", "Remove the redundant axiom.");
        for (OWLClass clazz : signature.classes) {
            for (OWLClassExpression parent : EntitySearcher.getSuperClasses(clazz, scope)) {
                if (!parent.isAnonymous() && parent.asOWLClass().equals(clazz)) {
                    check.entities.add(clazz);
                    break;
                }
            }
        }
        return check;
    }

    private static Check subclassCycle(Set<OWLOntology> scope, OwnedSignature signature) {
        Check check = new Check("subclass_cycle", "warn", "Classes in an asserted subclass cycle",
                "Break the cycle or assert equivalence explicitly.");
        Map<OWLClass, List<OWLClass>> graph = new LinkedHashMap<>();
        for (OWLClass clazz : signature.classes) {
            List<OWLClass> parents = new ArrayList<>();
            for (OWLClassExpression parent : EntitySearcher.getSuperClasses(clazz, scope)) {
                if (!parent.isAnonymous() && !parent.asOWLClass().equals(clazz)
                        && signature.classes.contains(parent.asOWLClass())) {
                    parents.add(parent.asOWLClass());
                }
            }
            graph.put(clazz, parents);
        }
        for (List<OWLClass> component : stronglyConnected(graph)) {
            if (component.size() > 1) {
                check.entities.addAll(component);
                List<String> names = component.stream()
                        .map(value -> value.getIRI().getShortForm()).toList();
                check.details.add("cycle of " + component.size() + ": "
                        + String.join(" → ", names));
            }
        }
        return check;
    }

    private static Check isolatedClass(Set<OWLOntology> scope, Set<OWLOntology> closure,
            OwnedSignature signature) {
        Check check = new Check("isolated_class", "info",
                "Classes with no asserted parent, child, or logical usage",
                "Place the class in the hierarchy or remove it.");
        for (OWLClass clazz : signature.ownedClasses) {
            if (SyntacticImpactService.isDeprecated(clazz, closure)) {
                continue;
            }
            boolean parent = EntitySearcher.getSuperClasses(clazz, scope).stream()
                    .anyMatch(value -> !value.isAnonymous() && !value.asOWLClass().isOWLThing());
            boolean child = !EntitySearcher.getSubClasses(clazz, scope).isEmpty();
            if (!parent && !child && !referencedByLogicalAxiom(clazz, scope)) {
                check.entities.add(clazz);
            }
        }
        return check;
    }

    public static List<String> labels(OWLEntity entity, Set<OWLOntology> scope) {
        return labels(entity, scope, EntityVocabulary.STANDARD_LABEL_PROPERTIES);
    }

    public static List<String> labels(OWLEntity entity, Set<OWLOntology> scope,
            Set<String> labelProps) {
        List<String> values = new ArrayList<>();
        for (OWLOntology ontology : scope) {
            for (OWLAnnotation annotation : EntitySearcher.getAnnotations(entity, ontology)) {
                if (EntityVocabulary.isLabelProperty(annotation.getProperty(), labelProps)
                        && annotation.getValue().asLiteral().isPresent()) {
                    values.add(annotation.getValue().asLiteral().get().getLiteral());
                }
            }
        }
        return values;
    }

    private static boolean hasDefinition(OWLEntity entity, Set<OWLOntology> scope,
            Set<String> defProps) {
        for (OWLOntology ontology : scope) {
            for (OWLAnnotation annotation : EntitySearcher.getAnnotations(entity, ontology)) {
                if (EntityVocabulary.isDefinitionProperty(annotation.getProperty(), defProps)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean referencedByActiveLogicalAxiom(OWLEntity entity, Set<OWLOntology> scope) {
        for (OWLOntology ontology : scope) {
            for (OWLAxiom axiom : ontology.getReferencingAxioms(entity)) {
                if (!axiom.isLogicalAxiom()) {
                    continue;
                }
                if (isTrivialDeprecatedTopPlacement(entity, axiom)) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    private static boolean isTrivialDeprecatedTopPlacement(OWLEntity entity, OWLAxiom axiom) {
        if (axiom instanceof OWLSubClassOfAxiom sc
                && !sc.getSubClass().isAnonymous()
                && sc.getSubClass().asOWLClass().equals(entity)
                && sc.getSuperClass().isOWLThing()) {
            return true;
        }
        if (axiom instanceof OWLSubObjectPropertyOfAxiom sp
                && !sp.getSubProperty().isAnonymous()
                && sp.getSubProperty().asOWLObjectProperty().equals(entity)
                && sp.getSuperProperty().isOWLTopObjectProperty()) {
            return true;
        }
        if (axiom instanceof OWLSubDataPropertyOfAxiom sdp
                && !sdp.getSubProperty().isAnonymous()
                && sdp.getSubProperty().asOWLDataProperty().equals(entity)
                && sdp.getSuperProperty().isOWLTopDataProperty()) {
            return true;
        }
        return false;
    }

    private static boolean referencedByLogicalAxiom(OWLEntity entity, Set<OWLOntology> scope) {
        for (OWLOntology ontology : scope) {
            for (OWLAxiom axiom : ontology.getReferencingAxioms(entity)) {
                if (axiom.isLogicalAxiom()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String normalizeSeverity(String value) {
        if (value == null) return "info";
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "error" -> "error";
            case "warn", "warning" -> "warn";
            case "info" -> "info";
            default -> throw new IllegalArgumentException("unknown structural severity: " + value);
        };
    }

    public static List<List<OWLClass>> stronglyConnected(Map<OWLClass, List<OWLClass>> graph) {
        Map<OWLClass, Integer> index = new LinkedHashMap<>();
        Map<OWLClass, Integer> low = new LinkedHashMap<>();
        Set<OWLClass> onStack = new LinkedHashSet<>();
        Deque<OWLClass> stack = new ArrayDeque<>();
        List<List<OWLClass>> result = new ArrayList<>();
        int[] counter = {0};
        for (OWLClass start : graph.keySet()) {
            if (index.containsKey(start)) continue;
            Deque<int[]> positions = new ArrayDeque<>();
            Deque<OWLClass> nodes = new ArrayDeque<>();
            index.put(start, counter[0]);
            low.put(start, counter[0]++);
            stack.push(start);
            onStack.add(start);
            nodes.push(start);
            positions.push(new int[]{0});
            while (!nodes.isEmpty()) {
                OWLClass value = nodes.peek();
                int[] position = positions.peek();
                List<OWLClass> successors = graph.getOrDefault(value, Collections.emptyList());
                if (position[0] < successors.size()) {
                    OWLClass successor = successors.get(position[0]++);
                    if (!index.containsKey(successor)) {
                        index.put(successor, counter[0]);
                        low.put(successor, counter[0]++);
                        stack.push(successor);
                        onStack.add(successor);
                        nodes.push(successor);
                        positions.push(new int[]{0});
                    } else if (onStack.contains(successor)) {
                        low.put(value, Math.min(low.get(value), index.get(successor)));
                    }
                } else {
                    if (low.get(value).equals(index.get(value))) {
                        List<OWLClass> component = new ArrayList<>();
                        OWLClass member;
                        do {
                            member = stack.pop();
                            onStack.remove(member);
                            component.add(member);
                        } while (!member.equals(value));
                        result.add(component);
                    }
                    nodes.pop();
                    positions.pop();
                    if (!nodes.isEmpty()) {
                        OWLClass parent = nodes.peek();
                        low.put(parent, Math.min(low.get(parent), low.get(value)));
                    }
                }
            }
        }
        return result;
    }

    public record Result(QcStageExecution execution, Set<String> gatingIdentities) {
        public Result {
            if (execution == null || gatingIdentities == null) {
                throw new IllegalArgumentException("structural result fields must not be null");
            }
            gatingIdentities = Set.copyOf(gatingIdentities);
        }
    }

    public static final class Check {
        public final String id;
        public final String severity;
        public final String title;
        public final String suggestion;
        public final Set<OWLEntity> entities = new LinkedHashSet<>();
        public final List<String> details = new ArrayList<>();

        Check(String id, String severity, String title, String suggestion) {
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.suggestion = suggestion;
        }
    }
}
