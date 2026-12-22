package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.template.DirectiveType;
import io.github.hakjuoh.protege_mcp.template.RobotTemplateEmitter;
import io.github.hakjuoh.protege_mcp.template.RobotTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateCell;
import io.github.hakjuoh.protege_mcp.template.TemplateColumn;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.TemplateDirective;
import io.github.hakjuoh.protege_mcp.template.TemplateDocument;
import io.github.hakjuoh.protege_mcp.template.TemplateRow;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternAnnotation;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;

/** Bidirectional codec for ROBOT Template 1.9 TSV/CSV files. */
public final class RobotFormatCodec implements TemplateFormatCodec {

    public static final String ID = "robot";
    private static final FormatCapabilities CAPABILITIES = new FormatCapabilities(
            false, false, false, true, true, false, true, true);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "ROBOT Template 1.9 (TSV/CSV)";
    }

    @Override
    public Set<String> aliases() {
        return Set.of("robot", "robot-1.9", "tsv", "csv");
    }

    @Override
    public Set<String> fileExtensions() {
        return Set.of(".tsv", ".csv", ".tab");
    }

    @Override
    public FormatCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public TemplateInspection inspect(TemplateSourceInput input, TemplateContext context) {
        TemplateDocument doc = RobotTemplateParser.parse(input.bytes(), input.sourceLabel());
        TemplateCompiler.Result compiled = compile(input, context, TemplateCompiler.DEFAULT_MAX_OPERATIONS);
        List<Map<String, Object>> cols = new ArrayList<>();
        for (TemplateColumn col : doc.columns()) {
            cols.add(Map.of(
                    "index", col.index(),
                    "header", col.header(),
                    "directive", col.rawDirective(),
                    "type", col.directive().type().name()));
        }
        return new TemplateInspection(
                !doc.hasErrors() && compiled.success(),
                ID,
                doc.templateDigest(),
                List.of(),
                compiled.rowCount(),
                doc.columns().size(),
                cols,
                List.of(),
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
        TemplateDocument doc = RobotTemplateParser.parse(input.bytes(), input.sourceLabel());
        return TemplateCompiler.compile(doc, context.prefixes(), maxOperations);
    }

    @Override
    public TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options) {
        return RobotTemplateEmitter.emit(bundle, context, options);
    }

    @Override
    public Optional<PatternBundle> toPatternBundle(
            TemplateSourceInput input,
            TemplateContext context,
            List<TemplateDiagnostic> diagnostics) {
        TemplateDocument doc = RobotTemplateParser.parse(input.bytes(), input.sourceLabel());
        diagnostics.addAll(doc.diagnostics());
        if (doc.hasErrors()) {
            return Optional.empty();
        }
        if (doc.idColumnIndex() < 0) {
            diagnostics.add(TemplateDiagnostic.error("missing_id_column",
                    "ROBOT template conversion requires an ID column.", 1, 1));
            return Optional.empty();
        }

        // Determine uniform entity type across rows (default class).
        String entityType = "class";
        for (TemplateColumn col : doc.columns()) {
            if (col.directive().type() == DirectiveType.ENTITY_TYPE && !doc.rows().isEmpty()) {
                TemplateCell firstCell = doc.rows().get(0).cellAt(col.index());
                if (firstCell != null && !firstCell.isBlank()) {
                    entityType = normalizeType(firstCell.rawValue());
                }
            }
        }

        List<PatternParam> params = new ArrayList<>();
        Map<Integer, String> paramByCol = new LinkedHashMap<>();
        Set<String> usedParamNames = new LinkedHashSet<>();

        String labelParam = null;
        String labelLang = null;
        List<PatternAnnotation> annotations = new ArrayList<>();
        List<Map<String, Object>> axioms = new ArrayList<>();
        String idParam = null;

        for (TemplateColumn col : doc.columns()) {
            TemplateDirective dir = col.directive();
            if (dir.type() == DirectiveType.IGNORE || dir.type() == DirectiveType.ENTITY_TYPE
                    || dir.type() == DirectiveType.CLASS_TYPE) {
                continue;
            }
            String pName = uniqueParam(sanitizeParam(col.header(), "col_" + (col.index() + 1)), usedParamNames);
            usedParamNames.add(pName);
            boolean multi = dir.splitDelimiter() != null;
            boolean required = dir.type() == DirectiveType.ID;

            switch (dir.type()) {
                case ID -> {
                    idParam = pName;
                    params.add(new PatternParam(pName, entityTypeToOwlType(entityType), true, true, false, null));
                    paramByCol.put(col.index(), pName);
                }
                case LABEL -> {
                    labelParam = pName;
                    labelLang = dir.languageTag();
                    params.add(new PatternParam(pName, "xsd:string", false, false, false, null));
                    paramByCol.put(col.index(), pName);
                }
                case ANNOTATION_ASSERTION -> {
                    boolean isLabelProp = labelParam == null && !multi && dir.datatype() == null
                            && isRdfsLabelRef(dir.propertyRef());
                    if (isLabelProp) {
                        labelParam = pName;
                        labelLang = dir.languageTag();
                        params.add(new PatternParam(pName, "xsd:string", false, false, false, null));
                        paramByCol.put(col.index(), pName);
                    } else {
                        String dt = dir.datatype() != null ? dir.datatype() : "xsd:string";
                        params.add(new PatternParam(pName, dt, false, false, multi, null));
                        paramByCol.put(col.index(), pName);
                        annotations.add(new PatternAnnotation(dir.propertyRef(), "{{" + pName + "}}", null,
                                dir.languageTag(), dir.datatype()));
                    }
                }
                case ANNOTATION_IRI -> {
                    params.add(new PatternParam(pName, "ottr:IRI", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    annotations.add(new PatternAnnotation(dir.propertyRef(), null, "{{" + pName + "}}",
                            null, null));
                }
                case SUBCLASS_OF, CLASS_EXPRESSION -> {
                    params.add(new PatternParam(pName, "owl:Class", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String superExpr = (dir.expressionTemplate() == null ? "%" : dir.expressionTemplate())
                            .replace("%", "{{" + pName + "}}");
                    axioms.add(Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}", "super", superExpr));
                }
                case EQUIVALENT_CLASSES -> {
                    params.add(new PatternParam(pName, "owl:Class", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String rhs = (dir.expressionTemplate() == null ? "%" : dir.expressionTemplate())
                            .replace("%", "{{" + pName + "}}");
                    axioms.add(Map.of("axiom_type", "equivalent_classes", "classes", List.of("{{@entity}}", rhs)));
                }
                case DISJOINT_CLASSES -> {
                    params.add(new PatternParam(pName, "owl:Class", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String rhs = (dir.expressionTemplate() == null ? "%" : dir.expressionTemplate())
                            .replace("%", "{{" + pName + "}}");
                    axioms.add(Map.of("axiom_type", "disjoint_classes", "classes", List.of("{{@entity}}", rhs)));
                }
                case SUB_PROPERTY_OF -> {
                    params.add(new PatternParam(pName, entityTypeToOwlType(entityType), false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String axType = "data_property".equals(entityType) ? "sub_data_property_of"
                            : ("annotation_property".equals(entityType) ? "sub_annotation_property_of"
                                    : "sub_object_property_of");
                    axioms.add(Map.of("axiom_type", axType, "property", "{{@entity}}",
                            "super_property", "{{" + pName + "}}"));
                }
                case INVERSE_PROPERTY -> {
                    params.add(new PatternParam(pName, "owl:ObjectProperty", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    axioms.add(Map.of("axiom_type", "inverse_object_properties",
                            "property", "{{@entity}}", "inverse_property", "{{" + pName + "}}"));
                }
                case DOMAIN -> {
                    params.add(new PatternParam(pName, "owl:Class", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String axType = "data_property".equals(entityType) ? "data_property_domain"
                            : "object_property_domain";
                    axioms.add(Map.of("axiom_type", axType, "property", "{{@entity}}",
                            "domain", "{{" + pName + "}}"));
                }
                case RANGE -> {
                    params.add(new PatternParam(pName,
                            "data_property".equals(entityType) ? "rdfs:Datatype" : "owl:Class",
                            false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String axType = "data_property".equals(entityType) ? "data_property_range"
                            : "object_property_range";
                    axioms.add(Map.of("axiom_type", axType, "property", "{{@entity}}",
                            "range", "{{" + pName + "}}"));
                }
                case TYPE_ASSERTION -> {
                    params.add(new PatternParam(pName, "owl:Class", false, false, multi, null));
                    paramByCol.put(col.index(), pName);
                    String clsExpr = (dir.expressionTemplate() == null ? "%" : dir.expressionTemplate())
                            .replace("%", "{{" + pName + "}}");
                    axioms.add(Map.of("axiom_type", "class_assertion", "individual", "{{@entity}}",
                            "class", clsExpr));
                }
                default -> {
                    diagnostics.add(TemplateDiagnostic.error("unsupported_robot_to_ir",
                            "ROBOT directive '" + dir.rawDirective()
                                    + "' cannot be converted losslessly to Pattern IR.",
                            2, col.index() + 1, col.header(), dir.rawDirective(), null));
                    return Optional.empty();
                }
            }
        }

        PatternEntitySlot slot = new PatternEntitySlot("entity", entityType,
                "{{" + idParam + "}}", null,
                labelParam != null ? "{{" + labelParam + "}}" : null,
                labelLang, true, annotations);

        List<Map<String, Object>> instances = new ArrayList<>();
        for (TemplateRow row : doc.rows()) {
            TemplateCell idCell = row.cellAt(doc.idColumnIndex());
            if (idCell == null || idCell.isBlank()) continue;
            Map<String, Object> instRow = new LinkedHashMap<>();
            for (Map.Entry<Integer, String> e : paramByCol.entrySet()) {
                TemplateCell cell = row.cellAt(e.getKey());
                if (cell == null || cell.isBlank()) continue;
                TemplateColumn col = doc.columns().get(e.getKey());
                if (col.directive().splitDelimiter() != null) {
                    instRow.put(e.getValue(), cell.splitValues());
                } else {
                    instRow.put(e.getValue(), cell.rawValue().trim());
                }
            }
            instances.add(instRow);
        }

        Map<String, String> prefixes = new LinkedHashMap<>();
        if (context != null && context.prefixes() != null) {
            prefixes.putAll(context.prefixes());
        }
        prefixes.putAll(doc.inlinePrefixes());
        prefixes.remove("xml");
        String id = input.sourceLabel() != null
                ? input.sourceLabel().replaceAll("^.*/", "").replaceAll("\\.[^.]+$", "")
                : "robot-pattern";
        return Optional.of(new PatternBundle(id, null, prefixes, params, List.of(slot), axioms,
                List.of(), instances));
    }

    private static boolean isRdfsLabelRef(String propRef) {
        if (propRef == null) return false;
        String t = propRef.trim();
        return "rdfs:label".equals(t)
                || "http://www.w3.org/2000/01/rdf-schema#label".equals(t)
                || "<http://www.w3.org/2000/01/rdf-schema#label>".equals(t);
    }

    private static String normalizeType(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return switch (s) {
            case "class", "owl:class" -> "class";
            case "object_property", "owl:objectproperty" -> "object_property";
            case "data_property", "datatype_property", "owl:datatypeproperty" -> "data_property";
            case "annotation_property", "owl:annotationproperty" -> "annotation_property";
            case "individual", "named_individual", "owl:namedindividual" -> "individual";
            case "datatype", "rdfs:datatype" -> "datatype";
            default -> "individual";
        };
    }

    private static String entityTypeToOwlType(String entityType) {
        return switch (entityType) {
            case "class" -> "owl:Class";
            case "object_property" -> "owl:ObjectProperty";
            case "data_property" -> "owl:DatatypeProperty";
            case "annotation_property" -> "owl:AnnotationProperty";
            case "individual" -> "owl:NamedIndividual";
            case "datatype" -> "rdfs:Datatype";
            default -> "ottr:IRI";
        };
    }

    private static String sanitizeParam(String header, String fallback) {
        if (header == null || header.isBlank()) return fallback;
        String s = header.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_")
                .replaceAll("^_+|_+$", "");
        if (s.isEmpty() || Character.isDigit(s.charAt(0))) return fallback;
        return s;
    }

    private static String uniqueParam(String base, Set<String> used) {
        String cand = base;
        int n = 2;
        while (used.contains(cand)) {
            cand = base + "_" + n++;
        }
        return cand;
    }
}
