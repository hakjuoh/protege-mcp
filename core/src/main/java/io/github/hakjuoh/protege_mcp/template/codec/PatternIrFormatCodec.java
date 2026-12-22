package io.github.hakjuoh.protege_mcp.template.codec;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;
import io.github.hakjuoh.protege_mcp.core.owl.StructuredAxiomType;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.template.TemplateProfile;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternAnnotation;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundleSerializer;

/**
 * Bidirectional codec for the canonical YAML/JSON {@link PatternBundle} format (subsuming
 * declarative multi-entity design patterns).
 */
public final class PatternIrFormatCodec implements TemplateFormatCodec {

    public static final String ID = "pattern_ir";
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([^}]+)\\}\\}");
    private static final FormatCapabilities CAPABILITIES = new FormatCapabilities(
            true, true, false, true, true, true, true, true);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Canonical Pattern IR (YAML/JSON)";
    }

    @Override
    public Set<String> aliases() {
        return Set.of("pattern_ir", "pattern-ir", "odp", "yaml", "json");
    }

    @Override
    public Set<String> fileExtensions() {
        return Set.of(".yaml", ".yml", ".json");
    }

    @Override
    public FormatCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public TemplateInspection inspect(TemplateSourceInput input, TemplateContext context) {
        List<TemplateDiagnostic> parseDiagnostics = TemplateLimits.newBoundedDiagnostics();
        Optional<PatternBundle> parsedOpt = toPatternBundle(input, context, parseDiagnostics);
        List<Map<String, Object>> templates = new ArrayList<>();
        if (parsedOpt.isPresent()) {
            PatternBundle bundle = parsedOpt.get();
            List<Map<String, Object>> params = new ArrayList<>();
            for (PatternParam p : bundle.parameters()) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("name", p.name());
                pm.put("type", p.type());
                pm.put("required", p.required());
                pm.put("optional", !p.required());
                pm.put("non_blank", p.nonBlank());
                pm.put("multi_valued", p.multiValued());
                if (p.defaultValue() != null) {
                    pm.put("default", p.defaultValue());
                }
                params.add(pm);
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", bundle.id());
            entry.put("kind", "pattern");
            if (bundle.description() != null && !bundle.description().isBlank()) {
                entry.put("description", bundle.description());
            }
            entry.put("parameter_count", params.size());
            entry.put("parameters", params);
            entry.put("instance_count", bundle.instances().size());
            templates.add(entry);

            validateAxioms(bundle, parseDiagnostics);
            // Definition-only parameterized Pattern IR (no instances and no bindings):
            // mirror stOTTR inspect semantics — valid schema with 0 compiled rows instead of
            // failing on missing bindings during inspection.
            boolean definitionOnly = bundle.instances().isEmpty()
                    && (input.bindings() == null || input.bindings().isEmpty())
                    && bundle.parameters().stream().anyMatch(PatternParam::required);
            if (definitionOnly) {
                boolean hasErrors = parseDiagnostics.stream()
                        .anyMatch(d -> d.severity() == FindingSeverity.ERROR);
                Map<String, String> mergedPrefixes = new LinkedHashMap<>(context.prefixes());
                mergedPrefixes.putAll(bundle.prefixes());
                TemplateCompiler.Result emptyCompiled = new TemplateCompiler.Result(
                        !hasErrors, input.digest(), TemplateProfile.PATTERN_IR,
                        TemplateCompiler.COMPILER_VERSION, 0, 0, 0, List.of(), Map.of(), Set.of(),
                        parseDiagnostics, mergedPrefixes);
                return new TemplateInspection(
                        !hasErrors,
                        ID,
                        input.digest(),
                        List.of(),
                        0,
                        0,
                        List.of(),
                        templates,
                        0,
                        0,
                        Map.of(),
                        mergedPrefixes,
                        CAPABILITIES,
                        parseDiagnostics,
                        emptyCompiled);
            }
        }
        TemplateCompiler.Result compiled = compile(input, context, TemplateCompiler.DEFAULT_MAX_OPERATIONS);
        return new TemplateInspection(
                compiled.success(),
                ID,
                input.digest(),
                List.of(),
                compiled.rowCount(),
                0,
                List.of(),
                templates,
                compiled.generatedEntityCount(),
                compiled.generatedAxiomCount(),
                compiled.axiomTypeCounts(),
                compiled.effectivePrefixes(),
                CAPABILITIES,
                compiled.diagnostics(),
                compiled);
    }

    @Override
    public TemplateCompiler.Result compile(TemplateSourceInput input, TemplateContext context, int maxOperations) {
        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        Optional<PatternBundle> parsedOpt = toPatternBundle(input, context, diagnostics);
        if (parsedOpt.isEmpty()) {
            return new TemplateCompiler.Result(false, input.digest(), TemplateProfile.PATTERN_IR,
                    TemplateCompiler.COMPILER_VERSION, 0, 0, 0, List.of(), Map.of(), Set.of(),
                    diagnostics, context.prefixes());
        }
        PatternBundle bundle = parsedOpt.get();
        Map<String, String> mergedPrefixes = new LinkedHashMap<>(context.prefixes());
        mergedPrefixes.putAll(bundle.prefixes());

        validateAxioms(bundle, diagnostics);
        if (diagnostics.stream().anyMatch(d -> d.severity() == FindingSeverity.ERROR)) {
            return new TemplateCompiler.Result(false, input.digest(), TemplateProfile.PATTERN_IR,
                    TemplateCompiler.COMPILER_VERSION, 0, 0, 0, List.of(), Map.of(),
                    Set.of(), diagnostics, mergedPrefixes);
        }

        List<Map<String, Object>> bindingRows = effectiveBindingRows(bundle, input.bindings());
        List<Map<String, Object>> operations = new ArrayList<>();
        Set<String> mintedEntities = new LinkedHashSet<>();
        Map<String, Integer> axiomTypeCounts = new LinkedHashMap<>();

        String activeNs = context.vocabulary().defaultNamespace();
        Map<String, OWLEntity> existingByTypedIri = new LinkedHashMap<>();
        Map<String, OWLEntity> existingByTypedLabel = new LinkedHashMap<>();
        if (context.activeOntology() != null) {
            Set<OWLOntology> closure = context.activeOntology().getImportsClosure();
            for (OWLOntology ont : closure) {
                for (OWLEntity e : ont.getSignature()) {
                    if (e.isBuiltIn()) continue;
                    String type = entityTypeWireName(e);
                    existingByTypedIri.putIfAbsent(type + "|" + e.getIRI(), e);
                    String label = HeadlessEntitySupport.preferredLabel(e, closure);
                    if (label != null && !label.isBlank()) {
                        existingByTypedLabel.putIfAbsent(type + "|" + label.trim().toLowerCase(Locale.ROOT), e);
                    }
                }
            }
        }

        int rowNum = 0;
        for (Map<String, Object> rawRow : bindingRows) {
            rowNum++;
            Map<String, Object> rowBindings;
            try {
                rowBindings = resolveRowBindings(bundle, rawRow);
            } catch (IllegalArgumentException e) {
                diagnostics.add(TemplateDiagnostic.error("missing_pattern_parameter", e.getMessage(), rowNum, 1));
                continue;
            }
            compileRow(bundle, rowBindings, mergedPrefixes, activeNs, existingByTypedIri, existingByTypedLabel,
                    input.targetOntologyRef(), operations, mintedEntities, diagnostics, rowNum, maxOperations);
        }

        if (operations.size() > maxOperations) {
            diagnostics.add(TemplateDiagnostic.error("operation_limit_exceeded",
                    "Compiled operations exceeded maximum limit of " + maxOperations, 1, 1));
        }

        boolean hasErrors = diagnostics.stream()
                .anyMatch(d -> d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.ERROR);
        if (hasErrors) {
            return new TemplateCompiler.Result(false, input.digest(), TemplateProfile.PATTERN_IR,
                    TemplateCompiler.COMPILER_VERSION, bindingRows.size(), 0, 0, List.of(), Map.of(),
                    Set.of(), diagnostics, mergedPrefixes);
        }

        List<Map<String, Object>> deduped = deduplicate(operations);
        for (Map<String, Object> op : deduped) {
            String kind = String.valueOf(op.getOrDefault("axiom_type", "unknown"));
            axiomTypeCounts.merge(kind, 1, Integer::sum);
        }
        int axiomCount = axiomTypeCounts.entrySet().stream()
                .filter(e -> !"declaration".equals(e.getKey()))
                .mapToInt(Map.Entry::getValue).sum();

        return new TemplateCompiler.Result(true, input.digest(), TemplateProfile.PATTERN_IR,
                TemplateCompiler.COMPILER_VERSION, bindingRows.size(), mintedEntities.size(), axiomCount,
                deduped, axiomTypeCounts, mintedEntities, diagnostics, mergedPrefixes);
    }

    @Override
    public TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options) {
        List<TemplateDiagnostic> schemaDiagnostics = TemplateLimits.newBoundedDiagnostics();
        validateAxioms(bundle, schemaDiagnostics);
        if (schemaDiagnostics.stream().anyMatch(d -> d.severity() == FindingSeverity.ERROR)) {
            return TemplateEmission.failure(ID, List.of(), schemaDiagnostics);
        }
        try {
            PatternBundle enriched = withUsedPrefixes(bundle, context);
            String text = EmitOptions.SERIAL_JSON.equals(options.serialization())
                    ? PatternBundleSerializer.toJson(enriched)
                    : PatternBundleSerializer.toYaml(enriched);
            return new TemplateEmission(true, ID, text, null, null, null, List.of(), List.of());
        } catch (IOException e) {
            return TemplateEmission.failure(ID, List.of(),
                    List.of(TemplateDiagnostic.error("pattern_ir_emit_failed", e.getMessage(), 1, 1)));
        }
    }

    /** Validate that every axiom entry in {@code bundle} declares a recognized {@code axiom_type}. */
    public static void validateAxioms(PatternBundle bundle, List<TemplateDiagnostic> diagnostics) {
        if (bundle == null || bundle.axioms().isEmpty()) {
            return;
        }
        int idx = 0;
        for (Map<String, Object> axSpec : bundle.axioms()) {
            idx++;
            Object rawType = axSpec.get("axiom_type");
            if (!(rawType instanceof String axType) || axType.isBlank()) {
                diagnostics.add(TemplateDiagnostic.error("missing_axiom_type",
                        "Pattern axiom #" + idx + " must declare 'axiom_type' (e.g. 'subclass_of', "
                                + "'equivalent_classes', 'disjoint_classes', 'annotation_assertion').",
                        idx, 1));
                continue;
            }
            if (StructuredAxiomType.parse(axType) == null) {
                diagnostics.add(TemplateDiagnostic.error("unknown_axiom_type",
                        "Pattern axiom #" + idx + " has unknown axiom_type '" + axType + "'.",
                        idx, 1));
            }
        }
    }

    private static PatternBundle withUsedPrefixes(PatternBundle bundle, TemplateContext context) {
        Map<String, String> available = new LinkedHashMap<>();
        available.put("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#");
        available.put("rdfs", "http://www.w3.org/2000/01/rdf-schema#");
        available.put("owl", "http://www.w3.org/2002/07/owl#");
        available.put("xsd", "http://www.w3.org/2001/XMLSchema#");
        if (context != null && context.prefixes() != null) {
            for (Map.Entry<String, String> e : context.prefixes().entrySet()) {
                String k = e.getKey().endsWith(":") ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
                if (!k.isBlank() && !"xml".equals(k)) {
                    available.put(k, e.getValue());
                }
            }
        }
        for (Map.Entry<String, String> e : bundle.prefixes().entrySet()) {
            String k = e.getKey().endsWith(":") ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
            if (!k.isBlank() && !"xml".equals(k)) {
                available.put(k, e.getValue());
            }
        }
        Set<String> used = new LinkedHashSet<>();
        collectUsedPrefixes(bundle.toMap(), available, used);
        Map<String, String> pruned = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : available.entrySet()) {
            if (used.contains(e.getKey())) {
                pruned.put(e.getKey(), e.getValue());
            }
        }
        return bundle.withPrefixes(pruned);
    }

    private static void collectUsedPrefixes(Object node, Map<String, String> available, Set<String> used) {
        if (node instanceof String s) {
            Matcher m = Pattern.compile("(?<![A-Za-z0-9_:/-])([A-Za-z][A-Za-z0-9_-]*):(?!/)(?=[A-Za-z0-9_])").matcher(s);
            while (m.find()) {
                String pfx = m.group(1);
                if (available.containsKey(pfx)) {
                    used.add(pfx);
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object item : list) collectUsedPrefixes(item, available, used);
        } else if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if ("prefixes".equals(e.getKey())) continue;
                collectUsedPrefixes(e.getValue(), available, used);
            }
        }
    }

    @Override
    public Optional<PatternBundle> toPatternBundle(
            TemplateSourceInput input,
            TemplateContext context,
            List<TemplateDiagnostic> diagnostics) {
        if (input.inlineBundle() != null) {
            return Optional.of(input.inlineBundle());
        }
        if (input.bytes() == null || input.bytes().length == 0) {
            diagnostics.add(TemplateDiagnostic.error("empty_template", "Pattern IR source is empty.", 1, 1));
            return Optional.empty();
        }
        try {
            return Optional.of(PatternBundleSerializer.parseBytes(input.bytes(), input.sourceLabel()));
        } catch (IOException | IllegalArgumentException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_pattern_ir", e.getMessage(), 1, 1));
            return Optional.empty();
        }
    }

    private static List<Map<String, Object>> effectiveBindingRows(PatternBundle bundle, Map<String, String> overrides) {
        if (!bundle.instances().isEmpty()) {
            if (overrides == null || overrides.isEmpty()) {
                return bundle.instances();
            }
            List<Map<String, Object>> merged = new ArrayList<>();
            for (Map<String, Object> inst : bundle.instances()) {
                Map<String, Object> row = new LinkedHashMap<>(overrides);
                row.putAll(inst);
                merged.add(row);
            }
            return merged;
        }
        Map<String, Object> single = new LinkedHashMap<>();
        if (overrides != null) {
            single.putAll(overrides);
        }
        return List.of(single);
    }

    private static Map<String, Object> resolveRowBindings(PatternBundle bundle, Map<String, Object> rawRow) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (rawRow != null) {
            out.putAll(rawRow);
        }
        for (PatternParam p : bundle.parameters()) {
            Object val = out.get(p.name());
            boolean missing = val == null || (val instanceof String s && s.isBlank())
                    || (val instanceof List<?> l && l.isEmpty());
            if (missing) {
                if (p.defaultValue() != null) {
                    out.put(p.name(), p.defaultValue());
                } else if (p.required()) {
                    throw new IllegalArgumentException("Missing required pattern parameter: '" + p.name() + "'.");
                }
            }
        }
        return out;
    }

    private static void compileRow(
            PatternBundle bundle,
            Map<String, Object> bindings,
            Map<String, String> prefixes,
            String activeNs,
            Map<String, OWLEntity> existingByTypedIri,
            Map<String, OWLEntity> existingByTypedLabel,
            String targetOntologyRef,
            List<Map<String, Object>> ops,
            Set<String> mintedEntities,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int maxOperations) {
        Map<String, String> slotIris = new LinkedHashMap<>();
        for (PatternEntitySlot slot : bundle.entities()) {
            String resolvedLabel = slot.label() == null ? null : substituteOptional(slot.label(), bindings, slotIris);
            String resolvedIri;
            try {
                if (slot.iri() != null) {
                    String raw = substituteRequired(slot.iri(), bindings, slotIris);
                    resolvedIri = expandIriOrCurie(raw, activeNs, prefixes);
                } else if (slot.localName() != null) {
                    String local = sanitizeLocal(substituteRequired(slot.localName(), bindings, slotIris));
                    resolvedIri = activeNs + local;
                } else if (resolvedLabel != null && !resolvedLabel.isBlank()) {
                    resolvedIri = activeNs + sanitizeLocal(resolvedLabel);
                } else {
                    diagnostics.add(TemplateDiagnostic.error("invalid_entity_slot",
                            "Entity slot '" + slot.role() + "' must specify iri, local_name, or label.", rowNum, 1));
                    return;
                }
            } catch (IllegalArgumentException e) {
                diagnostics.add(TemplateDiagnostic.error("unbound_pattern_parameter", e.getMessage(), rowNum, 1));
                return;
            }
            if (resolvedIri.endsWith("#") || resolvedIri.endsWith("/") || resolvedIri.endsWith(":")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_entity_iri",
                        "Entity slot '" + slot.role() + "' resolved to '" + resolvedIri + "' with no local name.",
                        rowNum, 1));
                return;
            }
            for (Map.Entry<String, String> earlier : slotIris.entrySet()) {
                if (earlier.getValue().equals(resolvedIri) && !earlier.getKey().equals(slot.role())) {
                    diagnostics.add(TemplateDiagnostic.error("colliding_entity_slots",
                            "Entity slots '" + earlier.getKey() + "' and '" + slot.role()
                                    + "' resolved to the same IRI '" + resolvedIri + "'.", rowNum, 1));
                    return;
                }
            }

            OWLEntity existing = null;
            if (slot.reuseIfExists()) {
                existing = existingByTypedIri.get(slot.entityType() + "|" + resolvedIri);
                if (existing == null && resolvedLabel != null && !resolvedLabel.isBlank()) {
                    existing = existingByTypedLabel.get(
                            slot.entityType() + "|" + resolvedLabel.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (existing != null) {
                resolvedIri = existing.getIRI().toString();
            } else {
                mintedEntities.add(resolvedIri);
            }

            slotIris.put(slot.role(), resolvedIri);

            Map<String, Object> decl = new LinkedHashMap<>();
            decl.put("op", "add");
            decl.put("axiom_type", "declaration");
            decl.put("entity_type", slot.entityType());
            decl.put("entity", resolvedIri);
            attachTarget(decl, targetOntologyRef);
            addBounded(ops, decl, maxOperations);

            if (resolvedLabel != null && !resolvedLabel.isBlank()) {
                Map<String, Object> lbl = new LinkedHashMap<>();
                lbl.put("op", "add");
                lbl.put("axiom_type", "annotation_assertion");
                lbl.put("subject", resolvedIri);
                lbl.put("property", "http://www.w3.org/2000/01/rdf-schema#label");
                lbl.put("value", resolvedLabel);
                if (slot.labelLang() != null) {
                    lbl.put("lang", slot.labelLang());
                }
                attachTarget(lbl, targetOntologyRef);
                addBounded(ops, lbl, maxOperations);
            }

            for (PatternAnnotation ann : slot.annotations()) {
                String prop = resolveIriOrRaw(substituteOptional(ann.property(), bindings, slotIris), prefixes);
                if (prop == null) {
                    continue;
                }
                if (ann.valueIri() != null) {
                    List<String> iris = expandMultiValued(ann.valueIri(), bindings, slotIris);
                    for (String v : iris) {
                        String resolvedValIri = resolveIriOrRaw(v, prefixes);
                        if (resolvedValIri == null || resolvedValIri.isBlank()) continue;
                        Map<String, Object> annOp = new LinkedHashMap<>();
                        annOp.put("op", "add");
                        annOp.put("axiom_type", "annotation_assertion");
                        annOp.put("subject", resolvedIri);
                        annOp.put("property", prop);
                        annOp.put("value_iri", resolvedValIri);
                        attachTarget(annOp, targetOntologyRef);
                        addBounded(ops, annOp, maxOperations);
                    }
                } else if (ann.value() != null) {
                    List<String> vals = expandMultiValued(ann.value(), bindings, slotIris);
                    for (String v : vals) {
                        if (v == null || v.isBlank()) continue;
                        Map<String, Object> annOp = new LinkedHashMap<>();
                        annOp.put("op", "add");
                        annOp.put("axiom_type", "annotation_assertion");
                        annOp.put("subject", resolvedIri);
                        annOp.put("property", prop);
                        annOp.put("value", v);
                        if (ann.lang() != null) annOp.put("lang", ann.lang());
                        if (ann.datatype() != null) annOp.put("datatype", resolveIriOrRaw(ann.datatype(), prefixes));
                        attachTarget(annOp, targetOntologyRef);
                        addBounded(ops, annOp, maxOperations);
                    }
                }
            }
        }

        for (Map<String, Object> axSpec : bundle.axioms()) {
            List<Map<String, Object>> expanded = expandAxiomSpec(axSpec, bindings, slotIris, prefixes,
                    targetOntologyRef, diagnostics, rowNum);
            for (Map<String, Object> op : expanded) {
                addBounded(ops, op, maxOperations);
            }
        }

        for (List<String> group : bundle.disjointGroups()) {
            List<String> resolved = new ArrayList<>();
            for (String item : group) {
                for (String v : expandMultiValued(item, bindings, slotIris)) {
                    if (v != null && !v.isBlank()) {
                        resolved.add(resolveIriOrRaw(v, prefixes));
                    }
                }
            }
            if (resolved.size() >= 2) {
                Map<String, Object> dj = new LinkedHashMap<>();
                dj.put("op", "add");
                dj.put("axiom_type", "disjoint_classes");
                dj.put("classes", resolved);
                attachTarget(dj, targetOntologyRef);
                addBounded(ops, dj, maxOperations);
            }
        }
    }

    private static List<Map<String, Object>> expandAxiomSpec(
            Map<String, Object> axSpec,
            Map<String, Object> bindings,
            Map<String, String> slotIris,
            Map<String, String> prefixes,
            String targetOntologyRef,
            List<TemplateDiagnostic> diagnostics,
            int rowNum) {
        if (!(axSpec.get("axiom_type") instanceof String axType) || axType.isBlank()) {
            diagnostics.add(TemplateDiagnostic.error("missing_axiom_type",
                    "Every pattern axiom must declare 'axiom_type'.", rowNum, 1));
            return List.of();
        }
        // Check if any referenced placeholder is multi-valued (List) — if so, fan out one axiom per element.
        List<String> multiParams = findMultiValuedParams(axSpec, bindings);
        if (multiParams.isEmpty()) {
            Map<String, Object> op = instantiateAxiomOnce(axSpec, bindings, slotIris, prefixes,
                    targetOntologyRef, diagnostics, rowNum);
            return op == null ? List.of() : List.of(op);
        }
        String firstMulti = multiParams.get(0);
        List<?> items = (List<?>) bindings.get(firstMulti);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : items) {
            if (item == null || String.valueOf(item).isBlank()) continue;
            Map<String, Object> singleBindings = new LinkedHashMap<>(bindings);
            singleBindings.put(firstMulti, String.valueOf(item));
            Map<String, Object> op = instantiateAxiomOnce(axSpec, singleBindings, slotIris, prefixes,
                    targetOntologyRef, diagnostics, rowNum);
            if (op != null) {
                out.add(op);
            }
        }
        return out;
    }

    private static Map<String, Object> instantiateAxiomOnce(
            Map<String, Object> axSpec,
            Map<String, Object> bindings,
            Map<String, String> slotIris,
            Map<String, String> prefixes,
            String targetOntologyRef,
            List<TemplateDiagnostic> diagnostics,
            int rowNum) {
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        for (Map.Entry<String, Object> entry : axSpec.entrySet()) {
            Object val = substituteRecursiveOptional(entry.getValue(), bindings, slotIris);
            if (val == null) {
                // An optional unbound parameter skips this axiom cleanly (like OTTR 'none').
                return null;
            }
            val = expandAxiomField(entry.getKey(), val, prefixes);
            op.put(entry.getKey(), val);
        }
        attachTarget(op, targetOntologyRef);
        return op;
    }

    private static Object expandAxiomField(String key, Object val, Map<String, String> prefixes) {
        if (val instanceof String s) {
            if (isExpressionField(key)) {
                return resolveExpressionOrIri(s, prefixes);
            }
            if (isIriField(key)) {
                return resolveIriOrRaw(s, prefixes);
            }
            return val;
        }
        if (val instanceof List<?> list) {
            if ("classes".equals(key)) {
                List<Object> expanded = new ArrayList<>(list.size());
                for (Object item : list) {
                    expanded.add(item instanceof String s ? resolveExpressionOrIri(s, prefixes) : item);
                }
                return expanded;
            }
            if (isIriListField(key)) {
                List<Object> expanded = new ArrayList<>(list.size());
                for (Object item : list) {
                    expanded.add(item instanceof String s ? resolveIriOrRaw(s, prefixes) : item);
                }
                return expanded;
            }
            if ("annotations".equals(key)) {
                List<Object> expanded = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof Map<?, ?> annMap) {
                        Map<String, Object> annOut = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> ae : annMap.entrySet()) {
                            if (ae.getKey() instanceof String ak) {
                                Object av = ae.getValue();
                                if (av instanceof String as && ("property".equals(ak)
                                        || "value_iri".equals(ak) || "datatype".equals(ak))) {
                                    av = resolveIriOrRaw(as, prefixes);
                                }
                                annOut.put(ak, av);
                            }
                        }
                        expanded.add(annOut);
                    } else {
                        expanded.add(item);
                    }
                }
                return expanded;
            }
        }
        return val;
    }

    private static String resolveExpressionOrIri(String value, Map<String, String> prefixes) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return trimmed;
        boolean compound = trimmed.contains(" ") || trimmed.contains("(") || trimmed.contains(")")
                || trimmed.contains("{") || trimmed.contains("}");
        if (!compound) {
            return resolveIriOrRaw(trimmed, prefixes);
        }
        return PrefixExpansion.expandExpressionCuries(trimmed, prefixes, true);
    }

    private static boolean isExpressionField(String key) {
        return switch (key) {
            case "sub", "super", "class", "domain", "range", "expression" -> true;
            default -> false;
        };
    }

    private static boolean isIriListField(String key) {
        return switch (key) {
            case "chain", "properties", "individuals", "entities" -> true;
            default -> false;
        };
    }

    private static boolean isIriField(String key) {
        return switch (key) {
            case "subject", "property", "super_property", "inverse_property",
                    "individual", "object", "entity", "value_iri", "datatype" -> true;
            default -> false;
        };
    }

    private static List<String> findMultiValuedParams(Object raw, Map<String, Object> bindings) {
        List<String> found = new ArrayList<>();
        collectMultiValued(raw, bindings, found);
        return found;
    }

    private static void collectMultiValued(Object raw, Map<String, Object> bindings, List<String> out) {
        if (raw instanceof String s) {
            Matcher m = PLACEHOLDER_PATTERN.matcher(s);
            while (m.find()) {
                String key = m.group(1).trim();
                if (!key.startsWith("@") && bindings.get(key) instanceof List<?> && !out.contains(key)) {
                    out.add(key);
                }
            }
        } else if (raw instanceof List<?> list) {
            for (Object item : list) collectMultiValued(item, bindings, out);
        } else if (raw instanceof Map<?, ?> map) {
            for (Object v : map.values()) collectMultiValued(v, bindings, out);
        }
    }

    private static List<String> expandMultiValued(String template, Map<String, Object> bindings,
            Map<String, String> slotIris) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(template);
        while (m.find()) {
            String key = m.group(1).trim();
            if (!key.startsWith("@") && bindings.get(key) instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object item : list) {
                    if (item == null) continue;
                    Map<String, Object> copy = new LinkedHashMap<>(bindings);
                    copy.put(key, String.valueOf(item));
                    String sub = substituteOptional(template, copy, slotIris);
                    if (sub != null) out.add(sub);
                }
                return out;
            }
        }
        String sub = substituteOptional(template, bindings, slotIris);
        return sub == null ? List.of() : List.of(sub);
    }

    private static Object substituteRecursiveOptional(Object raw, Map<String, Object> bindings,
            Map<String, String> slotIris) {
        if (raw instanceof String s) {
            return substituteOptional(s, bindings, slotIris);
        }
        if (raw instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                Object sub = substituteRecursiveOptional(item, bindings, slotIris);
                if (sub == null) {
                    return null;
                }
                out.add(sub);
            }
            return out;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() instanceof String k) {
                    Object sub = substituteRecursiveOptional(e.getValue(), bindings, slotIris);
                    if (sub == null) {
                        return null;
                    }
                    out.put(k, sub);
                }
            }
            return out;
        }
        return raw;
    }

    private static String substituteRequired(String template, Map<String, Object> bindings,
            Map<String, String> slotIris) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String replacement = lookupPlaceholder(key, bindings, slotIris);
            if (replacement == null) {
                throw new IllegalArgumentException(key.startsWith("@")
                        ? "Unknown pattern entity slot '" + key + "'."
                        : "Unbound pattern parameter '{{" + key + "}}'.");
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String substituteOptional(String template, Map<String, Object> bindings,
            Map<String, String> slotIris) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String replacement = lookupPlaceholder(key, bindings, slotIris);
            if (replacement == null) {
                return null;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String lookupPlaceholder(String key, Map<String, Object> bindings,
            Map<String, String> slotIris) {
        if (key.startsWith("@")) {
            return slotIris.get(key.substring(1));
        }
        Object v = bindings.get(key);
        if (v == null) return null;
        String s = String.valueOf(v);
        return s.isBlank() ? null : s;
    }

    private static String resolveIriOrRaw(String value, Map<String, String> prefixes) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.contains(" ") || trimmed.contains("://") || trimmed.startsWith("urn:")
                || trimmed.startsWith("<")) {
            return trimmed;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String ns = PrefixExpansion.lookupPrefix(prefixes, trimmed.substring(0, colon));
            if (ns != null) {
                return ns + trimmed.substring(colon + 1);
            }
        }
        return trimmed;
    }

    private static String expandIriOrCurie(String ref, String defaultNs, Map<String, String> prefixMap) {
        String trimmed = ref.trim();
        if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.contains("://") || trimmed.startsWith("urn:")) {
            return trimmed;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String ns = PrefixExpansion.lookupPrefix(prefixMap, trimmed.substring(0, colon));
            if (ns != null) {
                return ns + trimmed.substring(colon + 1);
            }
        }
        return defaultNs + sanitizeLocal(trimmed);
    }

    private static String sanitizeLocal(String raw) {
        return raw.trim().replaceAll("\\s+", "_").replaceAll("[^\\p{L}\\p{N}._-]", "");
    }

    private static void attachTarget(Map<String, Object> op, String targetOntologyRef) {
        if (targetOntologyRef != null && !targetOntologyRef.isBlank()) {
            op.put("ontology", targetOntologyRef);
        }
    }

    private static void addBounded(List<Map<String, Object>> ops, Map<String, Object> op, int maxOperations) {
        if (ops.size() <= maxOperations) {
            ops.add(op);
        }
    }

    private static List<Map<String, Object>> deduplicate(List<Map<String, Object>> ops) {
        Map<String, Map<String, Object>> unique = new LinkedHashMap<>();
        for (Map<String, Object> op : ops) {
            unique.putIfAbsent(op.toString(), op);
        }
        return List.copyOf(unique.values());
    }

    private static String entityTypeWireName(OWLEntity e) {
        if (e.isOWLClass()) return "class";
        if (e.isOWLObjectProperty()) return "object_property";
        if (e.isOWLDataProperty()) return "data_property";
        if (e.isOWLAnnotationProperty()) return "annotation_property";
        if (e.isOWLNamedIndividual()) return "individual";
        if (e.isOWLDatatype()) return "datatype";
        return "class";
    }
}
