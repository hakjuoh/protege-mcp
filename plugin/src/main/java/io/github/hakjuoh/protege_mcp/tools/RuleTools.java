package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.SWRLArgument;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLBuiltInAtom;
import org.semanticweb.owlapi.model.SWRLClassAtom;
import org.semanticweb.owlapi.model.SWRLDArgument;
import org.semanticweb.owlapi.model.SWRLDataPropertyAtom;
import org.semanticweb.owlapi.model.SWRLDataRangeAtom;
import org.semanticweb.owlapi.model.SWRLDifferentIndividualsAtom;
import org.semanticweb.owlapi.model.SWRLIndividualArgument;
import org.semanticweb.owlapi.model.SWRLLiteralArgument;
import org.semanticweb.owlapi.model.SWRLObjectPropertyAtom;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.SWRLSameIndividualAtom;
import org.semanticweb.owlapi.model.SWRLVariable;
import org.semanticweb.owlapi.vocab.OWL2Datatype;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

import io.github.hakjuoh.protege_mcp.contracts.RuleAuthoringToolSchemas;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlRuleBuilder;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlRuleTextParser;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlVocabulary;
import io.github.hakjuoh.protege_mcp.plugins.SwrlTabPluginBridge;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerIdentity;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Structured and text-syntax read/add/remove for SWRL rules ({@link SWRLRule} axioms).
 *
 * <p>Rules may be supplied either in structured {@code body}/{@code head} atom form (preserving
 * exact variable IRIs and all atom kinds including {@code data_range}) or in SWRL text syntax
 * via {@code rule} (e.g. {@code Person(?x) ^ hasAge(?x, ?a) -> Adult(?x)}). Rule-level
 * annotations ({@code rdfs:label}, {@code dcterms:description}, ...) are carried via the same
 * {@code annotations} operand as the other write tools.
 *
 * <p>An argument string starting with {@code ?} is a variable: {@code ?name} resolves to
 * {@code variable_namespace + name} (default {@value #DEFAULT_VARIABLE_NS}), {@code ?prefix:name}
 * expands registered prefixes, and {@code ?<absoluteIRI>} uses that exact IRI. {@code list_rules}
 * emits variable arguments as {@code ?<absoluteIRI>}, so a listed rule round-trips through
 * {@code add_rule} with no namespace hint.
 */
public final class RuleTools {

    private RuleTools() {
    }

    /** Default scheme-valid URN namespace for {@code ?name} variables when omitted. */
    static final String DEFAULT_VARIABLE_NS = SwrlRuleBuilder.DEFAULT_VARIABLE_NS;
    private static final ReasonerCapabilityRegistry REASONER_PROFILES = new ReasonerCapabilityRegistry();

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("list_rules",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    String kind = Tools.optString(a, "kind");
                    return ctx.access().compute(mm -> listRules(mm, includeImports, kind));
                });
        tools.tool("add_rule",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ruleText = Tools.optString(a, "rule");
                    List<Map<String, Object>> head = Tools.objList(a, "head");
                    if (ruleText == null && head.isEmpty()) {
                        throw ToolArgException.prevented(
                                "A SWRL rule needs either 'rule' text or at least one head atom (body may be empty).");
                    }
                    if (Tools.optBool(a, "dry_run", false)) {
                        return dryRunAddRule(ctx, a);
                    }
                    SWRLRule swrlApiParsed = maybeParseViaSwrlApi(ctx, a);
                    return WriteTools.write(ctx, ex, "add SWRL rule",
                            mm -> addRule(mm, a, swrlApiParsed));
                });
        tools.tool(RuleAuthoringToolSchemas.TOOL_UPDATE_RULE,
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    if (Tools.optBool(a, "dry_run", false)) {
                        return dryRunUpdateRule(ctx, a);
                    }
                    SWRLRule swrlApiParsed = maybeParseViaSwrlApi(ctx, a);
                    return WriteTools.write(ctx, ex, "update SWRL rule",
                            mm -> updateRule(mm, a, swrlApiParsed));
                });
        tools.tool("remove_rule",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ruleText = Tools.optString(a, "rule");
                    List<Map<String, Object>> body = Tools.objList(a, "body");
                    List<Map<String, Object>> head = Tools.objList(a, "head");
                    Integer index = a.containsKey("index") ? Tools.optInt(a, "index", -1) : null;
                    String label = Tools.optString(a, "label");
                    if (ruleText == null && body.isEmpty() && head.isEmpty() && index == null && label == null) {
                        return Tools.error("Identify the rule to remove: pass 'index' and/or 'label', "
                                + "'rule' text, or the structured 'body'/'head' of the rule.");
                    }
                    return WriteTools.write(ctx, ex, "remove SWRL rule", mm -> removeRule(mm, a));
                });
    }

    // ------------------------------------------------------------------ shared builder

    static SWRLRule buildRule(OWLModelManager mm, Map<String, Object> a,
            Set<OWLAnnotation> annotations, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        return SwrlRuleBuilder.build(liveResolver(mm, batchDeclared), a, annotations, strict);
    }

    private static SwrlRuleBuilder.Resolver liveResolver(OWLModelManager mm,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        Map<IRI, Set<EntityType<?>>> declared = batchDeclared == null ? Map.of() : batchDeclared;
        return new SwrlRuleBuilder.Resolver() {
            @Override
            public OWLDataFactory dataFactory() {
                return mm.getOWLDataFactory();
            }

            @Override
            public OWLClassExpression resolveClassExpression(String ref, boolean strict) {
                return EntityResolver.resolveClassExpression(mm, ref, strict, declared);
            }

            @Override
            public OWLObjectPropertyExpression resolveObjectProperty(String ref, boolean strict) {
                return Tools.resolveObjectProperty(mm, ref, strict);
            }

            @Override
            public OWLDataProperty resolveDataProperty(String ref, boolean strict) {
                return Tools.resolveDataProperty(mm, ref, strict);
            }

            @Override
            public OWLDataRange resolveDataRange(String ref, boolean strict) {
                return Tools.resolveDataRange(mm, ref, strict);
            }

            @Override
            public OWLNamedIndividual resolveIndividual(String ref, boolean strict) {
                return Tools.resolveIndividual(mm, ref, strict);
            }

            @Override
            public OWLDatatype resolveDatatype(String ref, boolean strict) {
                return Tools.resolveDatatype(mm, ref, strict);
            }

            @Override
            public IRI requireAbsoluteIri(String ref, String what) {
                return EntityResolver.requireAbsoluteIri(mm, ref, what);
            }

            @Override
            public IRI variableIri(String arg, String variableNamespace) {
                return RuleTools.variableIri(mm, arg, variableNamespace);
            }

            @Override
            public Set<OWLEntity> findEntities(String ref) {
                return EntityResolver.findEntities(mm, ref);
            }

            @Override
            public RuntimeException invalidArgument(String message) {
                return new ToolArgException(message);
            }
        };
    }

    // ------------------------------------------------------------------ remove

    static CallToolResult removeRule(OWLModelManager mm, Map<String, Object> a) {
        String ruleText = Tools.optString(a, "rule");
        List<Map<String, Object>> head = Tools.objList(a, "head");
        Integer index = a.containsKey("index") ? Tools.optInt(a, "index", -1) : null;
        String label = Tools.optString(a, "label");
        boolean removeAll = Tools.optBool(a, "all", false);
        OWLOntology ont = mm.getActiveOntology();
        if (ruleText != null || !head.isEmpty()) {
            Set<OWLAnnotation> annotations = Tools.annotationSet(mm, a, "annotations");
            SWRLRule rule = buildRule(mm, a, annotations, false, Map.of());
            if (!ont.containsAxiom(rule)) {
                return Tools.error("No such rule in the active ontology: "
                        + renderRule(mm, rule));
            }
            mm.applyChange(new RemoveAxiom(ont, rule));
            return Tools.json().put("removed", 1)
                    .put("rule", ruleJson(mm, rule, -1)).result();
        }
        List<SWRLRule> sorted = sortedRules(mm, ont);
        List<SWRLRule> targets = new ArrayList<>();
        if (index != null) {
            if (index < 0 || index >= sorted.size()) {
                return Tools.error("index " + index + " is out of range (0.."
                        + (sorted.size() - 1) + "); see list_rules.");
            }
            SWRLRule indexed = sorted.get(index);
            if (label != null && !hasLabel(indexed, label)) {
                return Tools.error("Rule at index " + index + " does not have rdfs:label '" + label
                        + "'; nothing removed. See list_rules.");
            }
            targets.add(indexed);
        } else if (label != null) {
            List<Integer> matchedIndices = new ArrayList<>();
            for (int i = 0; i < sorted.size(); i++) {
                SWRLRule r = sorted.get(i);
                if (hasLabel(r, label)) {
                    targets.add(r);
                    matchedIndices.add(i);
                }
            }
            if (targets.isEmpty()) {
                return Tools.error("No rule has rdfs:label '" + label + "'; see list_rules.");
            }
            if (targets.size() > 1 && !removeAll) {
                return Tools.error("Multiple rules (" + targets.size() + ") have rdfs:label '" + label
                        + "' at indices " + matchedIndices + "; pass 'index' to remove a single rule "
                        + "or all=true to remove all matching rules.");
            }
        }
        List<Map<String, Object>> removed = new ArrayList<>();
        for (SWRLRule r : targets) {
            mm.applyChange(new RemoveAxiom(ont, r));
            removed.add(ruleJson(mm, r, -1));
        }
        return Tools.json().put("removed", removed.size())
                .put("rules", removed).result();
    }

    // ------------------------------------------------------------------ add & dry-run

    static CallToolResult addRule(OWLModelManager mm, Map<String, Object> a) {
        return addRule(mm, a, null);
    }

    static CallToolResult addRule(OWLModelManager mm, Map<String, Object> a, SWRLRule swrlApiParsed) {
        String ruleText = Tools.optString(a, "rule");
        List<Map<String, Object>> head = Tools.objList(a, "head");
        if (swrlApiParsed == null && ruleText == null && head.isEmpty()) {
            throw ToolArgException.prevented(
                    "A SWRL rule needs either 'rule' text or at least one head atom (body may be empty).");
        }
        boolean strict = Tools.optBool(a, "strict", false);
        OWLOntology ont = mm.getActiveOntology();
        OWLDataFactory df = mm.getOWLDataFactory();
        Set<OWLAnnotation> annotations = buildRuleAnnotations(mm, Set.of(), a, strict, true);
        SWRLRule rule = swrlApiParsed != null
                ? withAnnotations(df, swrlApiParsed, annotations)
                : buildRule(mm, a, annotations, strict, Map.of());
        Set<OWLEntity> minted = PreviewTools.newEntities(
                ont.getImportsClosure(), rule.getAxiomWithoutAnnotations());
        if (strict && !minted.isEmpty()) {
            throw ToolArgException.prevented(
                    "Refusing to add rule (strict): the reference(s) "
                            + EntityRendering.renderMinted(mm, minted)
                            + " are not declared anywhere in the imports closure and would be created"
                            + " as new, empty entities — likely a typo'd IRI/name. Fix the reference,"
                            + " create the entity first, or set strict=false to allow minting.");
        }
        boolean already = ont.containsAxiom(rule);
        List<OWLOntologyChange> changes = new ArrayList<>();
        changes.add(new AddAxiom(ont, rule));
        EntityWriteService.declareMinted(df, ont, minted, changes);
        EntityWriteService.declareUsedAnnotationProperties(df, ont, changes);
        mm.applyChanges(changes);
        Tools.Json out = Tools.json()
                .put("added", !already)
                .put("already_present", already)
                .put("rule", ruleJson(mm, rule, -1));
        if (!minted.isEmpty()) {
            out.put("new_entities", entityJsonList(mm, minted));
        }
        return out.result();
    }

    static CallToolResult dryRunAddRule(ToolContext ctx, Map<String, Object> a) {
        boolean strict = Tools.optBool(a, "strict", false);
        boolean executePreview = Tools.optBool(a, "execute_preview", true);
        boolean includeImports = Tools.optBool(a, "include_imports", true);
        int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 50)));
        long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", 120_000)));
        SwrlTabPluginBridge.Owl2RlConfig owl2Rl = PluginBridgeTools.parseOwl2RlConfig(a);
        java.nio.file.Path externalDir = PluginBridgeTools.parseExternalBuiltInsDir(a);
        SWRLRule swrlApiParsed = maybeParseViaSwrlApi(ctx, a);

        record PreparedDraft(
                SWRLRule rule,
                boolean alreadyPresent,
                Map<String, Object> ruleMap,
                List<Map<String, Object>> newEntities,
                Map<String, Object> validation) {
        }
        PreparedDraft prepared = ctx.access().compute(mm -> {
            OWLOntology ont = mm.getActiveOntology();
            OWLDataFactory df = mm.getOWLDataFactory();
            Set<OWLAnnotation> annotations = buildRuleAnnotations(mm, Set.of(), a, strict, true);
            SWRLRule rule = swrlApiParsed != null
                    ? withAnnotations(df, swrlApiParsed, annotations)
                    : buildRule(mm, a, annotations, strict, Map.of());
            Set<OWLEntity> minted = PreviewTools.newEntities(
                    ont.getImportsClosure(), rule.getAxiomWithoutAnnotations());
            if (strict && !minted.isEmpty()) {
                throw ToolArgException.prevented(
                        "Refusing candidate rule (strict): the reference(s) "
                                + EntityRendering.renderMinted(mm, minted)
                                + " are not declared anywhere in the imports closure.");
            }
            Map<String, Object> validation = validateDraftRuleStatic(mm, rule);
            return new PreparedDraft(
                    rule,
                    ont.containsAxiom(rule),
                    ruleJson(mm, rule, -1),
                    entityJsonList(mm, minted),
                    validation);
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", true);
        out.put("added", false);
        out.put("already_present", prepared.alreadyPresent());
        out.put("rule", prepared.ruleMap());
        if (!prepared.newEntities().isEmpty()) {
            out.put("new_entities", prepared.newEntities());
        }
        out.put("validation", prepared.validation());
        if (executePreview) {
            out.put("execution_preview", PluginBridgeTools.evaluateDraftRulePreview(
                    ctx, prepared.rule(), null, includeImports, limit, owl2Rl, externalDir, timeoutMs));
        }
        return Tools.ok(out);
    }

    // ------------------------------------------------------------------ update & dry-run

    static CallToolResult updateRule(OWLModelManager mm, Map<String, Object> a) {
        return updateRule(mm, a, null);
    }

    static CallToolResult updateRule(OWLModelManager mm, Map<String, Object> a, SWRLRule swrlApiParsed) {
        boolean strict = Tools.optBool(a, "strict", false);
        OWLOntology ont = mm.getActiveOntology();
        OWLDataFactory df = mm.getOWLDataFactory();
        SWRLRule existing = locateSingleRuleForUpdate(mm, ont, a);
        SWRLRule updated = buildUpdatedRule(mm, existing, a, strict, swrlApiParsed);
        Set<OWLEntity> minted = PreviewTools.newEntities(
                ont.getImportsClosure(), updated.getAxiomWithoutAnnotations());
        if (strict && !minted.isEmpty()) {
            throw ToolArgException.prevented(
                    "Refusing to update rule (strict): the reference(s) "
                            + EntityRendering.renderMinted(mm, minted)
                            + " are not declared anywhere in the imports closure.");
        }
        boolean unchanged = existing.equals(updated);
        if (!unchanged) {
            List<OWLOntologyChange> changes = new ArrayList<>();
            changes.add(new RemoveAxiom(ont, existing));
            changes.add(new AddAxiom(ont, updated));
            EntityWriteService.declareMinted(df, ont, minted, changes);
            EntityWriteService.declareUsedAnnotationProperties(df, ont, changes);
            mm.applyChanges(changes);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", false);
        out.put("updated", !unchanged);
        out.put("unchanged", unchanged);
        out.put("previous_rule", ruleJson(mm, existing, -1));
        out.put("rule", ruleJson(mm, updated, -1));
        if (!minted.isEmpty()) {
            out.put("new_entities", entityJsonList(mm, minted));
        }
        out.put("message", unchanged
                ? "Target SWRL rule already matched the requested atoms and metadata; no changes applied."
                : "Updated SWRL rule atomically.");
        return Tools.ok(out);
    }

    static CallToolResult dryRunUpdateRule(ToolContext ctx, Map<String, Object> a) {
        boolean strict = Tools.optBool(a, "strict", false);
        boolean executePreview = Tools.optBool(a, "execute_preview", true);
        boolean includeImports = Tools.optBool(a, "include_imports", true);
        int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 50)));
        long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", 120_000)));
        SwrlTabPluginBridge.Owl2RlConfig owl2Rl = PluginBridgeTools.parseOwl2RlConfig(a);
        java.nio.file.Path externalDir = PluginBridgeTools.parseExternalBuiltInsDir(a);
        SWRLRule swrlApiParsed = maybeParseViaSwrlApi(ctx, a);

        record PreparedUpdate(
                SWRLRule existing,
                SWRLRule updated,
                boolean unchanged,
                Map<String, Object> prevMap,
                Map<String, Object> nextMap,
                List<Map<String, Object>> newEntities,
                Map<String, Object> validation) {
        }
        PreparedUpdate prepared = ctx.access().compute(mm -> {
            OWLOntology ont = mm.getActiveOntology();
            SWRLRule existing = locateSingleRuleForUpdate(mm, ont, a);
            SWRLRule updated = buildUpdatedRule(mm, existing, a, strict, swrlApiParsed);
            Set<OWLEntity> minted = PreviewTools.newEntities(
                    ont.getImportsClosure(), updated.getAxiomWithoutAnnotations());
            if (strict && !minted.isEmpty()) {
                throw ToolArgException.prevented(
                        "Refusing candidate rule update (strict): the reference(s) "
                                + EntityRendering.renderMinted(mm, minted)
                                + " are not declared anywhere in the imports closure.");
            }
            Map<String, Object> validation = validateDraftRuleStatic(mm, updated);
            return new PreparedUpdate(
                    existing,
                    updated,
                    existing.equals(updated),
                    ruleJson(mm, existing, -1),
                    ruleJson(mm, updated, -1),
                    entityJsonList(mm, minted),
                    validation);
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", true);
        out.put("updated", false);
        out.put("unchanged", prepared.unchanged());
        out.put("previous_rule", prepared.prevMap());
        out.put("rule", prepared.nextMap());
        if (!prepared.newEntities().isEmpty()) {
            out.put("new_entities", prepared.newEntities());
        }
        out.put("validation", prepared.validation());
        if (executePreview) {
            out.put("execution_preview", PluginBridgeTools.evaluateDraftRulePreview(
                    ctx, prepared.updated(), prepared.existing(), includeImports, limit,
                    owl2Rl, externalDir, timeoutMs));
        }
        out.put("message", prepared.unchanged()
                ? "Dry-run update: target SWRL rule is already identical; no changes would be applied."
                : "Dry-run update validated candidate SWRL rule without mutating the active ontology.");
        return Tools.ok(out);
    }

    private static SWRLRule maybeParseViaSwrlApi(ToolContext ctx, Map<String, Object> a) {
        String ruleText = Tools.optString(a, "rule");
        if (ruleText == null) {
            return null;
        }
        boolean hasRing = SwrlRuleTextParser.containsSqwrlRing(ruleText);
        boolean explicit = Tools.optBool(a, "use_swrlapi_parser", false);
        if (!explicit && !hasRing) {
            return null;
        }
        boolean includeImports = Tools.optBool(a, "include_imports", true);
        long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", 120_000)));
        String name = Tools.optString(a, "name");
        String comment = a.get("comment") instanceof String s ? s : "";
        boolean enabled = !(a.get("enabled") instanceof Boolean b) || b;
        java.nio.file.Path externalDir = PluginBridgeTools.parseExternalBuiltInsDir(a);
        return PluginBridgeTools.parseRuleWithSwrlApi(
                ctx, ruleText, name, comment, enabled, includeImports, externalDir, timeoutMs);
    }

    private static SWRLRule withAnnotations(OWLDataFactory df, SWRLRule base, Set<OWLAnnotation> annotations) {
        if (annotations == null || annotations.isEmpty()) {
            return base;
        }
        Set<OWLAnnotation> merged = new LinkedHashSet<>(base.getAnnotations());
        for (OWLAnnotation ann : annotations) {
            if (ann.getProperty().isLabel()) {
                merged.removeIf(x -> x.getProperty().isLabel());
            } else if (ann.getProperty().isComment()) {
                merged.removeIf(x -> x.getProperty().isComment());
            } else if (SwrlVocabulary.SWRLA_IS_RULE_ENABLED.equals(ann.getProperty().getIRI())) {
                merged.removeIf(x -> SwrlVocabulary.SWRLA_IS_RULE_ENABLED.equals(x.getProperty().getIRI()));
            }
            merged.add(ann);
        }
        return df.getSWRLRule(base.getBody(), base.getHead(), merged);
    }

    private static SWRLRule locateSingleRuleForUpdate(OWLModelManager mm, OWLOntology ont,
            Map<String, Object> a) {
        Integer index = a.containsKey("index") ? Tools.optInt(a, "index", -1) : null;
        String label = Tools.optString(a, "label");
        String matchRuleText = Tools.optString(a, "match_rule");
        if (index == null && label == null && matchRuleText == null) {
            throw ToolArgException.prevented(
                    "Identify the rule to update: pass 'index', 'label', or 'match_rule'.");
        }
        List<SWRLRule> sorted = sortedRules(mm, ont);
        if (matchRuleText != null) {
            SWRLRule probe = buildRule(mm, Map.of("rule", matchRuleText), Set.of(), false, Map.of());
            List<SWRLRule> matched = new ArrayList<>();
            for (SWRLRule candidate : sorted) {
                if (candidate.getAxiomWithoutAnnotations().equals(probe.getAxiomWithoutAnnotations())) {
                    if (label == null || hasLabel(candidate, label)) {
                        matched.add(candidate);
                    }
                }
            }
            if (matched.isEmpty()) {
                throw ToolArgException.prevented("No rule in the active ontology matches match_rule: "
                        + renderRule(mm, probe));
            }
            if (matched.size() > 1) {
                throw ToolArgException.prevented("Multiple rules (" + matched.size()
                        + ") match match_rule; pass 'index' or 'label' to disambiguate.");
            }
            return matched.get(0);
        }
        if (index != null) {
            if (index < 0 || index >= sorted.size()) {
                throw ToolArgException.prevented("index " + index + " is out of range (0.."
                        + Math.max(0, sorted.size() - 1) + "); see list_rules.");
            }
            SWRLRule indexed = sorted.get(index);
            if (label != null && !hasLabel(indexed, label)) {
                throw ToolArgException.prevented("Rule at index " + index
                        + " does not have rdfs:label '" + label + "'; see list_rules.");
            }
            return indexed;
        }
        List<SWRLRule> matched = new ArrayList<>();
        List<Integer> matchedIndices = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            SWRLRule r = sorted.get(i);
            if (hasLabel(r, label)) {
                matched.add(r);
                matchedIndices.add(i);
            }
        }
        if (matched.isEmpty()) {
            throw ToolArgException.prevented("No rule has rdfs:label '" + label + "'; see list_rules.");
        }
        if (matched.size() > 1) {
            throw ToolArgException.prevented("Multiple rules (" + matched.size() + ") have rdfs:label '"
                    + label + "' at indices " + matchedIndices + "; pass 'index' to select a single rule.");
        }
        return matched.get(0);
    }

    private static SWRLRule buildUpdatedRule(OWLModelManager mm, SWRLRule existing,
            Map<String, Object> a, boolean strict, SWRLRule swrlApiParsed) {
        boolean replaceAnnotations = a.containsKey("annotations");
        Set<OWLAnnotation> annotations = buildRuleAnnotations(
                mm, existing.getAnnotations(), a, strict, replaceAnnotations);
        OWLDataFactory df = mm.getOWLDataFactory();
        if (swrlApiParsed != null) {
            return annotations.isEmpty()
                    ? df.getSWRLRule(swrlApiParsed.getBody(), swrlApiParsed.getHead())
                    : df.getSWRLRule(swrlApiParsed.getBody(), swrlApiParsed.getHead(), annotations);
        }
        boolean replaceAtoms = Tools.optString(a, "rule") != null
                || a.containsKey("body") || a.containsKey("head");
        if (replaceAtoms) {
            return buildRule(mm, a, annotations, strict, Map.of());
        }
        return annotations.isEmpty()
                ? df.getSWRLRule(existing.getBody(), existing.getHead())
                : df.getSWRLRule(existing.getBody(), existing.getHead(), annotations);
    }

    /**
     * Merge base/caller annotations with first-class SWRL rule metadata fields ({@code name} ->
     * {@code rdfs:label}, {@code comment} -> {@code rdfs:comment}, {@code enabled} ->
     * {@code swrla:isRuleEnabled}).
     */
    private static Set<OWLAnnotation> buildRuleAnnotations(OWLModelManager mm,
            Set<OWLAnnotation> baseAnnotations, Map<String, Object> a, boolean strict,
            boolean useCallerAnnotationList) {
        Set<OWLAnnotation> out = new LinkedHashSet<>();
        if (useCallerAnnotationList) {
            out.addAll(Tools.annotationSet(mm, a, "annotations", strict));
        } else if (baseAnnotations != null) {
            out.addAll(baseAnnotations);
        }
        OWLDataFactory df = mm.getOWLDataFactory();
        String name = Tools.optString(a, "name");
        if (name != null) {
            out.removeIf(ann -> ann.getProperty().isLabel());
            out.add(df.getOWLAnnotation(df.getRDFSLabel(), df.getOWLLiteral(name)));
        }
        if (a.containsKey("comment") && a.get("comment") instanceof String comment) {
            out.removeIf(ann -> ann.getProperty().isComment());
            out.add(df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(comment)));
        }
        if (a.containsKey("enabled") && a.get("enabled") instanceof Boolean enabled) {
            out.removeIf(ann -> SwrlVocabulary.SWRLA_IS_RULE_ENABLED.equals(ann.getProperty().getIRI()));
            out.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(SwrlVocabulary.SWRLA_IS_RULE_ENABLED),
                    df.getOWLLiteral(Boolean.toString(enabled), OWL2Datatype.XSD_BOOLEAN)));
        }
        return out;
    }

    private static Map<String, Object> validateDraftRuleStatic(OWLModelManager mm, SWRLRule rule) {
        IsolatedReasonerSpec selected = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
        ReasonerIdentity identity = selected != null
                ? selected.capabilityIdentity()
                : ReasonerIdentity.capture(
                        "org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory",
                        "No reasoner selected (structural fallback)",
                        new org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory(),
                        new org.semanticweb.owlapi.reasoner.SimpleConfiguration(),
                        org.semanticweb.owlapi.reasoner.BufferingMode.BUFFERING,
                        "unselected_fallback");
        ReasonerCapabilityReport report = REASONER_PROFILES.report(identity);
        RuleValidationService.RuleSnapshot snap = RuleValidationService.snapshotRules(
                List.of(rule), "draft_rule");
        return RuleValidationService.validate(
                RuleValidationService.capture(snap), report, 0, 1, null);
    }

    private static List<Map<String, Object>> entityJsonList(OWLModelManager mm, Set<OWLEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> ne = new ArrayList<>(entities.size());
        for (OWLEntity e : entities) {
            ne.add(Tools.entityJson(mm, e));
        }
        return ne;
    }

    // ------------------------------------------------------------------ list

    private static CallToolResult listRules(OWLModelManager mm, boolean includeImports, String kind) {
        String filter = (kind == null || kind.isBlank()) ? "all" : kind.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"all".equals(filter) && !"swrl".equals(filter) && !"sqwrl".equals(filter)) {
            throw ToolArgException.prevented("Invalid kind '" + kind + "'. Use 'all', 'swrl', or 'sqwrl'.");
        }
        OWLOntology ont = mm.getActiveOntology();
        Set<SWRLRule> rules = new LinkedHashSet<>(ont.getAxioms(AxiomType.SWRL_RULE));
        if (includeImports) {
            for (OWLOntology o : ont.getImportsClosure()) {
                rules.addAll(o.getAxioms(AxiomType.SWRL_RULE));
            }
        }
        List<SWRLRule> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparing(r -> renderRule(mm, r)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            SWRLRule r = sorted.get(i);
            boolean isSqwrl = SwrlRuleBuilder.isSqwrlQuery(r);
            if ("swrl".equals(filter) && isSqwrl) {
                continue;
            }
            if ("sqwrl".equals(filter) && !isSqwrl) {
                continue;
            }
            items.add(ruleJson(mm, r, i));
        }
        return Tools.json()
                .put("count", items.size())
                .put("rules", items)
                .result();
    }

    /**
     * Rules of an ontology in the SAME deterministic order {@code list_rules} returns — sorted by the
     * rendered string, so an {@code index} a caller saw in list_rules (without include_imports) selects
     * the same rule here.
     */
    private static List<SWRLRule> sortedRules(OWLModelManager mm, OWLOntology ont) {
        List<SWRLRule> sorted = new ArrayList<>(ont.getAxioms(AxiomType.SWRL_RULE));
        sorted.sort(Comparator.comparing(r -> renderRule(mm, r)));
        return sorted;
    }

    // ------------------------------------------------------------------ helpers (retained for unit tests)

    /**
     * The predicate reference for a class/object/data atom: {@code predicate_iri} (preferred, so
     * list_rules output replays verbatim across ontologies) else the display-name {@code predicate}.
     */
    static String predicateRef(Map<String, Object> spec) {
        String iri = Tools.optString(spec, "predicate_iri");
        return iri != null ? iri : Tools.reqString(spec, "predicate");
    }

    /**
     * The variable IRI for a {@code ?}-prefixed argument, or {@code null} when {@code arg} is not a
     * variable. {@code ?<absoluteIRI>} uses that IRI exactly; {@code ?name} expands against
     * {@code varNs}.
     */
    static IRI variableIri(String arg, String varNs) {
        return variableIri(null, arg, varNs);
    }

    /**
     * {@link #variableIri(String, String)} that also expands a registered-prefix CURIE ({@code ?ex:process1})
     * against the ontology's prefix map and refuses an unregistered {@code ?prefix:name}.
     */
    static IRI variableIri(OWLModelManager mm, String arg, String varNs) {
        if (arg == null || arg.isEmpty() || arg.charAt(0) != '?') {
            return null;
        }
        String name = arg.substring(1).trim();
        if (name.isEmpty()) {
            throw new ToolArgException("Empty variable name in '" + arg + "'.");
        }
        if (mm != null) {
            IRI curie = EntityResolver.expandCurie(mm, name);
            if (curie != null) {
                return curie;
            }
            if (Tools.asIri(name) != null && EntityResolver.looksLikeUnregisteredCurie(name)) {
                throw new ToolArgException("The prefix of variable '" + arg + "' is not registered in the active "
                        + "ontology. Register it with set_prefix, use a full ?<IRI>, or use a plain ?name.");
            }
        }
        IRI asIri = Tools.asIri(name);
        if (asIri != null) {
            return asIri;
        }
        String ns = varNs == null ? DEFAULT_VARIABLE_NS : varNs;
        return IRI.create(ns + name);
    }

    // ------------------------------------------------------------------ render rules (SWRL → structured)

    static Map<String, Object> ruleJson(OWLModelManager mm, SWRLRule rule, int index) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (index >= 0) {
            m.put("index", index);
        }
        m.put("body", atomsJson(mm, rule.getBody()));
        m.put("head", atomsJson(mm, rule.getHead()));
        List<String> vars = new ArrayList<>();
        for (SWRLVariable v : rule.getVariables()) {
            vars.add(v.getIRI().toString());
        }
        m.put("variables", vars);
        List<Map<String, Object>> anns = new ArrayList<>();
        String ruleName = null;
        String ruleComment = null;
        boolean ruleEnabled = true;
        for (OWLAnnotation ann : rule.getAnnotations()) {
            anns.add(Tools.annotationJson(mm, ann));
            if (ann.getValue().asLiteral().isPresent()) {
                String lit = ann.getValue().asLiteral().get().getLiteral();
                IRI propIri = ann.getProperty().getIRI();
                if (OWLRDFVocabulary.RDFS_LABEL.getIRI().equals(propIri) && ruleName == null) {
                    ruleName = lit;
                } else if (OWLRDFVocabulary.RDFS_COMMENT.getIRI().equals(propIri) && ruleComment == null) {
                    ruleComment = lit;
                } else if (SwrlVocabulary.SWRLA_IS_RULE_ENABLED.equals(propIri)) {
                    ruleEnabled = Boolean.parseBoolean(lit.trim());
                }
            }
        }
        if (ruleName != null) {
            m.put("name", ruleName);
        }
        if (ruleComment != null) {
            m.put("comment", ruleComment);
        }
        m.put("enabled", ruleEnabled);
        m.put("is_sqwrl_query", SwrlRuleBuilder.isSqwrlQuery(rule));
        if (!anns.isEmpty()) {
            m.put("annotations", anns);
        }
        m.put("rendering", renderRule(mm, rule));
        return m;
    }

    private static List<Map<String, Object>> atomsJson(OWLModelManager mm, Set<SWRLAtom> atoms) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SWRLAtom atom : atoms) {
            out.add(atomJson(mm, atom));
        }
        return out;
    }

    private static Map<String, Object> atomJson(OWLModelManager mm, SWRLAtom atom) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (atom instanceof SWRLClassAtom a) {
            m.put("type", "class");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLClass().getIRI().toString());
            }
            m.put("arg1", argString(a.getArgument()));
        } else if (atom instanceof SWRLObjectPropertyAtom a) {
            m.put("type", "object_property");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLObjectProperty().getIRI().toString());
            }
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLDataPropertyAtom a) {
            m.put("type", "data_property");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLDataProperty().getIRI().toString());
            }
            m.put("arg1", argString(a.getFirstArgument()));
            putDataArg(m, "arg2", a.getSecondArgument());
        } else if (atom instanceof SWRLDataRangeAtom a) {
            m.put("type", "data_range");
            m.put("predicate", renderDataRange(mm, a.getPredicate()));
            if (a.getPredicate().isDatatype()) {
                m.put("predicate_iri", a.getPredicate().asOWLDatatype().getIRI().toString());
            }
            putDataArg(m, "arg1", a.getArgument());
        } else if (atom instanceof SWRLSameIndividualAtom a) {
            m.put("type", "same_as");
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLDifferentIndividualsAtom a) {
            m.put("type", "different_from");
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLBuiltInAtom a) {
            m.put("type", "builtin");
            m.put("builtin", a.getPredicate().toString());
            List<Object> args = new ArrayList<>();
            for (SWRLDArgument d : a.getArguments()) {
                args.add(dArgJson(d));
            }
            m.put("args", args);
        } else {
            m.put("type", "unknown");
            m.put("rendering", atom.toString());
        }
        return m;
    }

    /** A single SWRL argument as a string: a variable as {@code ?<IRI>}, an individual IRI, or a literal. */
    private static String argString(SWRLArgument arg) {
        if (arg instanceof SWRLVariable v) {
            return "?" + v.getIRI().toString();
        }
        if (arg instanceof SWRLIndividualArgument ind) {
            return ind.getIndividual().toStringID();
        }
        if (arg instanceof SWRLLiteralArgument lit) {
            return lit.getLiteral().getLiteral();
        }
        return arg.toString();
    }

    /**
     * Emit a data argument so it round-trips: a {@code ?}-variable under {@code varKey}; a literal
     * as {@code value} plus {@code lang}/{@code datatype} when non-plain.
     */
    private static void putDataArg(Map<String, Object> m, String varKey, SWRLDArgument arg) {
        if (arg instanceof SWRLLiteralArgument litArg) {
            OWLLiteral lit = litArg.getLiteral();
            m.put("value", lit.getLiteral());
            if (lit.hasLang()) {
                m.put("lang", lit.getLang());
            } else if (!lit.getDatatype().isString()) {
                m.put("datatype", lit.getDatatype().getIRI().toString());
            }
        } else {
            m.put(varKey, argString(arg));
        }
    }

    /**
     * A builtin d-argument as JSON: a {@code ?}variable or a plain (xsd:string) literal as a String, a
     * typed/lang literal as {@code {value, datatype|lang}} so it round-trips through add_rule.
     */
    static Object dArgJson(SWRLDArgument arg) {
        if (arg instanceof SWRLLiteralArgument litArg) {
            OWLLiteral lit = litArg.getLiteral();
            if (lit.hasLang()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lit.getLiteral());
                o.put("lang", lit.getLang());
                return o;
            }
            if (!lit.getDatatype().isString()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lit.getLiteral());
                o.put("datatype", lit.getDatatype().getIRI().toString());
                return o;
            }
            String lexical = lit.getLiteral();
            if (lexical.startsWith("?")) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lexical);
                return o;
            }
            return lexical;
        }
        return argString(arg);
    }

    /** Render a rule as {@code body -> head} with each atom {@code predicate(args)}. */
    static String renderRule(OWLModelManager mm, SWRLRule rule) {
        return renderAtoms(mm, rule.getBody()) + " -> " + renderAtoms(mm, rule.getHead());
    }

    private static String renderAtoms(OWLModelManager mm, Set<SWRLAtom> atoms) {
        StringBuilder sb = new StringBuilder();
        for (SWRLAtom atom : atoms) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(renderAtom(mm, atom));
        }
        return sb.toString();
    }

    private static String renderAtom(OWLModelManager mm, SWRLAtom atom) {
        if (atom instanceof SWRLClassAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getArgument()) + ")";
        }
        if (atom instanceof SWRLObjectPropertyAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getFirstArgument())
                    + ", " + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDataPropertyAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getFirstArgument())
                    + ", " + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDataRangeAtom a) {
            return renderDataRange(mm, a.getPredicate()) + "(" + renderArg(mm, a.getArgument()) + ")";
        }
        if (atom instanceof SWRLSameIndividualAtom a) {
            return "sameAs(" + renderArg(mm, a.getFirstArgument()) + ", "
                    + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDifferentIndividualsAtom a) {
            return "differentFrom(" + renderArg(mm, a.getFirstArgument()) + ", "
                    + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLBuiltInAtom a) {
            StringBuilder sb = new StringBuilder(renderBuiltin(a.getPredicate())).append("(");
            boolean first = true;
            for (SWRLDArgument d : a.getArguments()) {
                if (!first) {
                    sb.append(", ");
                }
                sb.append(renderArg(mm, d));
                first = false;
            }
            return sb.append(")").toString();
        }
        return atom.toString();
    }

    /** Render an {@link OWLDataRange} in round-trippable Manchester syntax (e.g. {@code xsd:integer[>= 18]}). */
    private static String renderDataRange(OWLModelManager mm, OWLDataRange range) {
        if (range.isDatatype()) {
            return Tools.renderObject(mm, range);
        }
        org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl renderer =
                new org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl();
        return renderer.render(range).replaceAll("\\s+", " ").trim();
    }

    private static String renderArg(OWLModelManager mm, SWRLArgument arg) {
        if (arg instanceof SWRLVariable v) {
            return "?" + shortName(v.getIRI());
        }
        if (arg instanceof SWRLIndividualArgument ind) {
            return Tools.renderObject(mm, ind.getIndividual());
        }
        if (arg instanceof SWRLLiteralArgument lit) {
            return lit.getLiteral().getLiteral();
        }
        return arg.toString();
    }

    private static String renderBuiltin(IRI builtin) {
        return SwrlVocabulary.renderBuiltIn(builtin);
    }

    private static String shortName(IRI iri) {
        String frag = iri.getFragment();
        if (frag != null && !frag.isEmpty()) {
            return frag;
        }
        String s = iri.toString();
        int slash = s.lastIndexOf('/');
        return slash >= 0 && slash < s.length() - 1 ? s.substring(slash + 1) : s;
    }

    private static boolean hasLabel(SWRLRule rule, String label) {
        for (OWLAnnotation ann : rule.getAnnotations()) {
            if (ann.getProperty().isLabel() && ann.getValue().asLiteral().isPresent()
                    && label.equals(ann.getValue().asLiteral().get().getLiteral())) {
                return true;
            }
        }
        return false;
    }
}
