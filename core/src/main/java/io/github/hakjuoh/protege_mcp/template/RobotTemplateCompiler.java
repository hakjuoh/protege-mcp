package io.github.hakjuoh.protege_mcp.template;

import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.applyLiteralMetadata;
import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.declaration;
import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.incrementCount;
import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.isAbsoluteIri;
import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.parseLiteralStrict;
import static io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.resolveIri;

import io.github.hakjuoh.protege_mcp.template.TemplateCompilerSupport.ParsedLiteral;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiles ROBOT tabular template documents into normalized ontology change operations.
 */
final class RobotTemplateCompiler {

    private static final int MAX_VALUE_CHARS = 65_536;
    private static final int MAX_SPLIT_VALUES = 1_000;
    private static final Pattern CARDINALITY_TEMPLATE = Pattern.compile(
            "^(min|max|exactly) (\\d+) %$", Pattern.CASE_INSENSITIVE);
    private static final String[] RESERVED_NAMESPACES = {
        "http://www.w3.org/2002/07/owl#",
        "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
        "http://www.w3.org/2000/01/rdf-schema#",
    };

    private RobotTemplateCompiler() {
    }

    static TemplateCompiler.Result compile(
            TemplateDocument document,
            Map<String, String> prefixes,
            int maxOperations,
            List<TemplateDiagnostic> diagnostics) {
        int idColIdx = document.idColumnIndex();
        if (idColIdx < 0) {
            diagnostics.add(TemplateDiagnostic.error("missing_id_column",
                    "ROBOT template compilation requires an ID column.", 1, 1));
            return new TemplateCompiler.Result(false, document.templateDigest(), document.profile(),
                    TemplateCompiler.COMPILER_VERSION,
                    document.rows().size(), 0, 0, List.of(), Map.of(), Set.of(), diagnostics, prefixes);
        }

        int entityTypeColIdx = -1;
        int classTypeColIdx = -1;
        for (int i = 0; i < document.columns().size(); i++) {
            if (document.columns().get(i).directive().type() == DirectiveType.ENTITY_TYPE) {
                entityTypeColIdx = i;
            } else if (document.columns().get(i).directive().type() == DirectiveType.CLASS_TYPE) {
                classTypeColIdx = i;
            }
        }

        List<Map<String, Object>> rawOperations = new ArrayList<>();
        Set<String> mintedEntities = new LinkedHashSet<>();
        Map<String, String> declaredTypes = new LinkedHashMap<>();
        Map<String, Integer> typeCounts = new LinkedHashMap<>();

        for (TemplateRow row : document.rows()) {
            TemplateCell idCell = row.cellAt(idColIdx);
            if (idCell == null || idCell.isBlank()) {
                if (hasNonIgnoreData(row, idCell)) {
                    TemplateColumn idCol = document.columns().get(idColIdx);
                    diagnostics.add(TemplateDiagnostic.error("missing_id_value",
                            "Row has non-blank data without an entity identifier in the ID column.",
                            row.rowNumber(), idColIdx + 1, idCol.header(), idCol.rawDirective(), null));
                }
                continue;
            }

            String rawId = idCell.rawValue().trim();
            String entityIri = resolveIri(rawId, idCell.column().directive().expressionTemplate(), prefixes);
            if (entityIri == null || entityIri.isBlank() || !isAbsoluteIri(entityIri)) {
                diagnostics.add(TemplateDiagnostic.error("invalid_entity_id",
                        "Cannot resolve entity identifier '" + rawId + "' to a valid IRI.",
                        row.rowNumber(), idColIdx + 1, idCell.column().header(), "ID", rawId));
                continue;
            }

            // Determine entity type
            String entityType = "class";
            String typeAssertion = null;
            if (entityTypeColIdx >= 0) {
                TemplateCell typeCell = row.cellAt(entityTypeColIdx);
                if (typeCell != null && !typeCell.isBlank()) {
                    String rawType = typeCell.rawValue().trim();
                    entityType = normalizeEntityType(rawType);
                    if (entityType == null) {
                        typeAssertion = resolveIri(rawType, "%", prefixes);
                        if (typeAssertion != null && isUnsupportedReservedType(typeAssertion)) {
                            diagnostics.add(TemplateDiagnostic.error("reserved_vocabulary_type",
                                    "TYPE '" + rawType + "' is an OWL/RDF/RDFS vocabulary term that cannot be "
                                            + "used as a class assertion target; use class, object_property, "
                                            + "data_property, annotation_property, datatype or individual.",
                                    row.rowNumber(), entityTypeColIdx + 1, typeCell.column().header(),
                                    "TYPE", rawType));
                            entityType = "class";
                        } else if (typeAssertion == null || !isAbsoluteIri(typeAssertion)) {
                            diagnostics.add(TemplateDiagnostic.error("invalid_entity_type",
                                    "TYPE must be a supported entity type or a resolvable class IRI.",
                                    row.rowNumber(), entityTypeColIdx + 1, typeCell.column().header(),
                                    "TYPE", rawType));
                            entityType = "class";
                        } else {
                            entityType = "individual";
                        }
                    }
                }
            }

            String existingType = declaredTypes.putIfAbsent(entityIri, entityType);
            if (existingType != null && !existingType.equals(entityType)) {
                diagnostics.add(TemplateDiagnostic.error("conflicting_entity_type",
                        "Entity '" + entityIri + "' is declared as both '" + existingType
                                + "' and '" + entityType + "'.",
                        row.rowNumber(), idColIdx + 1, idCell.column().header(), "TYPE", entityType));
                continue;
            }

            // Mint declaration
            rawOperations.add(declaration(entityType, entityIri));
            mintedEntities.add(entityIri);
            incrementCount(typeCounts, "declaration");
            if (typeAssertion != null) {
                Map<String, Object> assertion = new LinkedHashMap<>();
                assertion.put("op", "add");
                assertion.put("axiom_type", "class_assertion");
                assertion.put("individual", entityIri);
                assertion.put("class", typeAssertion);
                rawOperations.add(assertion);
                incrementCount(typeCounts, "class_assertion");
            }

            String classType = "subclass";
            if (classTypeColIdx >= 0) {
                TemplateCell classTypeCell = row.cellAt(classTypeColIdx);
                if (classTypeCell != null && !classTypeCell.isBlank()) {
                    if (!isDirectiveCompatible(DirectiveType.CLASS_TYPE, entityType)) {
                        diagnostics.add(TemplateDiagnostic.error("incompatible_directive",
                                "Directive 'CLASS_TYPE' is not valid for entity type '" + entityType + "'.",
                                row.rowNumber(), classTypeColIdx + 1,
                                classTypeCell.column().header(), "CLASS_TYPE", classTypeCell.rawValue()));
                    } else {
                        classType = normalizeClassType(classTypeCell.rawValue().trim());
                        if (classType == null) {
                            diagnostics.add(TemplateDiagnostic.error("invalid_class_type",
                                    "CLASS_TYPE must be subclass, equivalent, or disjoint.",
                                    row.rowNumber(), classTypeColIdx + 1,
                                    classTypeCell.column().header(), "CLASS_TYPE", classTypeCell.rawValue()));
                            classType = "subclass";
                        }
                    }
                }
            }
            List<String> classExpressions = new ArrayList<>();
            List<String> equivalentExpressions = new ArrayList<>();
            List<Map<String, Object>> lastColumnOps = new ArrayList<>();

            // Process all other columns
            for (int c = 0; c < document.columns().size(); c++) {
                if (c == idColIdx || c == entityTypeColIdx || c == classTypeColIdx) {
                    continue;
                }
                TemplateColumn col = document.columns().get(c);
                TemplateDirective dir = col.directive();
                if (dir.type() == DirectiveType.IGNORE) {
                    continue;
                }
                boolean isAxiomAnn = dir.type() == DirectiveType.AXIOM_ANNOTATION
                        || dir.type() == DirectiveType.AXIOM_ANNOTATION_IRI;

                TemplateCell cell = row.cellAt(c);
                if (cell == null || cell.isBlank()) {
                    if (!isAxiomAnn) {
                        lastColumnOps.clear();
                    }
                    continue;
                }
                if (!isDirectiveCompatible(dir.type(), entityType)) {
                    diagnostics.add(TemplateDiagnostic.error("incompatible_directive",
                            "Directive '" + dir.rawDirective() + "' is not valid for entity type '"
                                    + entityType + "'.",
                            row.rowNumber(), c + 1, col.header(), dir.rawDirective(), cell.rawValue()));
                    if (!isAxiomAnn) {
                        lastColumnOps.clear();
                    }
                    continue;
                }

                List<String> values = cell.splitValues().isEmpty()
                        ? List.of(cell.rawValue().trim())
                        : cell.splitValues();

                if (cell.rawValue().length() > MAX_VALUE_CHARS) {
                    diagnostics.add(TemplateDiagnostic.error("cell_limit_exceeded",
                            "Template cell exceeds the maximum of " + MAX_VALUE_CHARS + " characters.",
                            row.rowNumber(), c + 1, col.header(), dir.rawDirective(), null));
                    if (!isAxiomAnn) {
                        lastColumnOps.clear();
                    }
                    continue;
                }
                if (values.size() > MAX_SPLIT_VALUES) {
                    diagnostics.add(TemplateDiagnostic.error("split_limit_exceeded",
                            "Template cell expands to more than " + MAX_SPLIT_VALUES + " values.",
                            row.rowNumber(), c + 1, col.header(), dir.rawDirective(), null));
                    if (!isAxiomAnn) {
                        lastColumnOps.clear();
                    }
                    continue;
                }

                if (isAxiomAnn) {
                    if (lastColumnOps.isEmpty()) {
                        diagnostics.add(TemplateDiagnostic.error("orphan_axiom_annotation",
                                "Axiom annotation directive '" + dir.rawDirective()
                                        + "' has no preceding axiom on row " + row.rowNumber() + ".",
                                row.rowNumber(), c + 1, col.header(), dir.rawDirective(), cell.rawValue()));
                        continue;
                    }
                    for (String val : values) {
                        if (val.isEmpty()) {
                            continue;
                        }
                        attachAxiomAnnotation(lastColumnOps, dir, val, prefixes, diagnostics,
                                row.rowNumber(), c + 1, col.header());
                    }
                } else {
                    int beforeIdx = rawOperations.size();
                    for (String val : values) {
                        if (val.isEmpty()) {
                            continue;
                        }
                        compileCellDirective(entityIri, entityType, dir, val, prefixes, rawOperations,
                                typeCounts, diagnostics, row.rowNumber(), c + 1, col.header(),
                                classExpressions, equivalentExpressions);
                    }
                    lastColumnOps.clear();
                    for (int idx = beforeIdx; idx < rawOperations.size(); idx++) {
                        lastColumnOps.add(rawOperations.get(idx));
                    }
                }
            }

            compileClassExpressions(entityIri, classType, classExpressions, rawOperations, typeCounts);
            compileEquivalentExpressions(entityIri, equivalentExpressions, rawOperations, typeCounts);

            if (rawOperations.size() > maxOperations) {
                diagnostics.add(TemplateDiagnostic.error("operation_limit_exceeded",
                        "Compiled operations exceeded maximum limit of " + maxOperations,
                        row.rowNumber(), 1));
                break;
            }
        }

        // Deduplicate & deterministically sort operations
        warnUnusedRobotColumns(document, diagnostics);
        return TemplateCompilerSupport.finalizePlan(
                document, prefixes, rawOperations, mintedEntities, declaredTypes, diagnostics);
    }

    private static boolean hasNonIgnoreData(TemplateRow row, TemplateCell idCell) {
        for (TemplateCell cell : row.cells()) {
            if (cell == idCell || cell.column().directive().type() == DirectiveType.IGNORE) {
                continue;
            }
            if (!cell.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static void compileCellDirective(
            String entityIri,
            String entityType,
            TemplateDirective dir,
            String value,
            Map<String, String> prefixes,
            List<Map<String, Object>> ops,
            Map<String, Integer> counts,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header,
            List<String> classExpressions,
            List<String> equivalentExpressions) {
        switch (dir.type()) {
            case LABEL -> {
                if (dir.languageTag() != null && !TemplateCompiler.isValidLanguageTag(dir.languageTag())) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_language_tag",
                            "Invalid language tag '" + dir.languageTag() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String labelVal = dir.expressionTemplate() != null && !dir.expressionTemplate().equals("%")
                        ? dir.expressionTemplate().replace("%", value) : value;
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "annotation_assertion");
                op.put("subject", entityIri);
                op.put("property", "http://www.w3.org/2000/01/rdf-schema#label");
                op.put("value", labelVal);
                if (dir.languageTag() != null) {
                    op.put("lang", dir.languageTag());
                }
                ops.add(op);
                incrementCount(counts, "annotation_assertion");
            }
            case ANNOTATION_ASSERTION -> {
                String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
                if (!isAbsoluteIri(propIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved annotation property '" + dir.propertyRef() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String annotVal = dir.expressionTemplate() != null && !dir.expressionTemplate().equals("%")
                        ? dir.expressionTemplate().replace("%", value) : value;
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "annotation_assertion");
                op.put("subject", entityIri);
                op.put("property", propIri);
                op.put("value", annotVal);
                if (dir.datatype() != null) {
                    String datatype = resolveIri(dir.datatype(), "%", prefixes);
                    if (!isAbsoluteIri(datatype)) {
                        diagnostics.add(TemplateDiagnostic.error("unresolved_datatype",
                                "Unresolved datatype '" + dir.datatype() + "'.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                    op.put("datatype", datatype);
                }
                if (dir.languageTag() != null && !TemplateCompiler.isValidLanguageTag(dir.languageTag())) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_language_tag",
                            "Invalid language tag '" + dir.languageTag() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                if (dir.languageTag() != null) {
                    op.put("lang", dir.languageTag());
                }
                ops.add(op);
                incrementCount(counts, "annotation_assertion");
            }
            case ANNOTATION_IRI -> {
                String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
                String valIri = resolveIri(value, "%", prefixes);
                if (!isAbsoluteIri(propIri) || !isAbsoluteIri(valIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved annotation property or IRI value in '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "annotation_assertion");
                op.put("subject", entityIri);
                op.put("property", propIri);
                op.put("value_iri", valIri);
                ops.add(op);
                incrementCount(counts, "annotation_assertion");
            }
            case DOMAIN -> compilePropertyDomainOrRange(
                    entityIri, entityType, dir, value, prefixes, ops, counts, diagnostics,
                    rowNum, colNum, header, "domain");
            case RANGE -> compilePropertyDomainOrRange(
                    entityIri, entityType, dir, value, prefixes, ops, counts, diagnostics,
                    rowNum, colNum, header, "range");
            case CHARACTERISTIC -> {
                String norm = value.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
                String axType = switch (norm) {
                    case "functional" -> "data_property".equals(entityType)
                            ? "functional_data_property" : "functional_object_property";
                    case "inversefunctional" -> "inverse_functional_object_property";
                    case "transitive" -> "transitive_object_property";
                    case "symmetric" -> "symmetric_object_property";
                    case "asymmetric" -> "asymmetric_object_property";
                    case "reflexive" -> "reflexive_object_property";
                    case "irreflexive" -> "irreflexive_object_property";
                    default -> null;
                };
                if (axType == null) {
                    diagnostics.add(TemplateDiagnostic.error("unknown_characteristic",
                            "Unrecognized property characteristic '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", axType);
                op.put("property", entityIri);
                ops.add(op);
                incrementCount(counts, axType);
            }
            case SUBCLASS_OF -> {
                if (!validExpressionReference(value, prefixes)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved class expression reference '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String expr = substituteExpression(dir.expressionTemplate(), value, prefixes);
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "subclass_of");
                op.put("sub", entityIri);
                op.put("super", expr);
                ops.add(op);
                incrementCount(counts, "subclass_of");
            }
            case CLASS_EXPRESSION -> {
                if (!validExpressionReference(value, prefixes)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved class expression reference '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                classExpressions.add(substituteExpression(dir.expressionTemplate(), value, prefixes));
            }
            case EQUIVALENT_CLASSES -> {
                if (!validExpressionReference(value, prefixes)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved class expression reference '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                equivalentExpressions.add(substituteExpression(dir.expressionTemplate(), value, prefixes));
            }
            case DISJOINT_CLASSES -> {
                if (!validExpressionReference(value, prefixes)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved class expression reference '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String expr = substituteExpression(dir.expressionTemplate(), value, prefixes);
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "disjoint_classes");
                op.put("classes", List.of(entityIri, expr));
                ops.add(op);
                incrementCount(counts, "disjoint_classes");
            }
            case OBJECT_PROPERTY_ASSERTION -> {
                String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
                if (!isAbsoluteIri(propIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved object property '" + dir.propertyRef() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                if ("individual".equalsIgnoreCase(entityType) || "named_individual".equalsIgnoreCase(entityType)) {
                    String tmpl = dir.expressionTemplate() == null ? "%" : dir.expressionTemplate().trim();
                    if (!tmpl.isEmpty() && !"%".equals(tmpl)) {
                        diagnostics.add(TemplateDiagnostic.error("unsupported_individual_restriction",
                                "Object property restriction expression '" + tmpl
                                        + "' cannot be applied to an individual.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                    String trimmedVal = value.trim();
                    if (trimmedVal.startsWith("\"") || trimmedVal.startsWith("'")
                            || parseLiteralStrict(trimmedVal) != null) {
                        diagnostics.add(TemplateDiagnostic.error("invalid_object_property_value",
                                "Object property assertions require an IRI object, not a literal.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                    String objIri = resolveIri(value, "%", prefixes);
                    if (!isAbsoluteIri(objIri)) {
                        diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                                "Unresolved individual IRI '" + value + "'.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                    Map<String, Object> op = new LinkedHashMap<>();
                    op.put("op", "add");
                    op.put("axiom_type", "object_property_assertion");
                    op.put("subject", entityIri);
                    op.put("property", propIri);
                    op.put("object", objIri);
                    ops.add(op);
                    incrementCount(counts, "object_property_assertion");
                } else {
                    String expr = buildObjectPropertyRestriction(
                            propIri, dir.expressionTemplate(), value, prefixes, diagnostics,
                            rowNum, colNum, header, dir.rawDirective());
                    if (expr == null) {
                        return;
                    }
                    Map<String, Object> op = new LinkedHashMap<>();
                    op.put("op", "add");
                    op.put("axiom_type", "subclass_of");
                    op.put("sub", entityIri);
                    op.put("super", expr);
                    ops.add(op);
                    incrementCount(counts, "subclass_of");
                }
            }
            case DATA_PROPERTY_ASSERTION -> {
                String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
                if (!isAbsoluteIri(propIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved data property '" + dir.propertyRef() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                if ("individual".equalsIgnoreCase(entityType) || "named_individual".equalsIgnoreCase(entityType)) {
                    Map<String, Object> op = new LinkedHashMap<>();
                    op.put("op", "add");
                    op.put("axiom_type", "data_property_assertion");
                    op.put("subject", entityIri);
                    op.put("property", propIri);
                    op.put("value", value);
                    if (dir.datatype() != null) {
                        String datatype = resolveIri(dir.datatype(), "%", prefixes);
                        if (!isAbsoluteIri(datatype)) {
                            diagnostics.add(TemplateDiagnostic.error("unresolved_datatype",
                                    "Unresolved datatype '" + dir.datatype() + "'.",
                                    rowNum, colNum, header, dir.rawDirective(), value));
                            return;
                        }
                        op.put("datatype", datatype);
                    }
                    ops.add(op);
                    incrementCount(counts, "data_property_assertion");
                } else {
                    String expr = "<" + propIri + "> value \"" + escapeLiteral(value) + "\"";
                    if (dir.datatype() != null) {
                        String datatype = resolveIri(dir.datatype(), "%", prefixes);
                        if (!isAbsoluteIri(datatype)) {
                            diagnostics.add(TemplateDiagnostic.error("unresolved_datatype",
                                    "Unresolved datatype '" + dir.datatype() + "'.",
                                    rowNum, colNum, header, dir.rawDirective(), value));
                            return;
                        }
                        expr += "^^<" + datatype + ">";
                    } else if (dir.languageTag() != null) {
                        if (!TemplateCompiler.isValidLanguageTag(dir.languageTag())) {
                            diagnostics.add(TemplateDiagnostic.error("invalid_language_tag",
                                    "Invalid language tag '" + dir.languageTag() + "'.",
                                    rowNum, colNum, header, dir.rawDirective(), value));
                            return;
                        }
                        expr += "@" + dir.languageTag();
                    }
                    Map<String, Object> op = new LinkedHashMap<>();
                    op.put("op", "add");
                    op.put("axiom_type", "subclass_of");
                    op.put("sub", entityIri);
                    op.put("super", expr);
                    ops.add(op);
                    incrementCount(counts, "subclass_of");
                }
            }
            case SUB_PROPERTY_OF -> {
                String parentIri = resolveIri(value, dir.expressionTemplate(), prefixes);
                if (!isAbsoluteIri(parentIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved sub-property IRI '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                String axiomType = switch (entityType) {
                    case "data_property" -> "sub_data_property_of";
                    case "annotation_property" -> "sub_annotation_property_of";
                    default -> "sub_object_property_of";
                };
                op.put("axiom_type", axiomType);
                op.put("property", entityIri);
                op.put("super_property", parentIri);
                ops.add(op);
                incrementCount(counts, axiomType);
            }
            case EQUIVALENT_PROPERTIES -> compileBinaryPropertyRelation(
                    entityIri, entityType, dir, value, prefixes, ops, counts, diagnostics,
                    rowNum, colNum, header, "equivalent", "EP");
            case DISJOINT_PROPERTIES -> compileBinaryPropertyRelation(
                    entityIri, entityType, dir, value, prefixes, ops, counts, diagnostics,
                    rowNum, colNum, header, "disjoint", "DP");
            case INVERSE_PROPERTY -> {
                String invIri = resolveIri(value, dir.expressionTemplate(), prefixes);
                if (!isAbsoluteIri(invIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved inverse property IRI '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "inverse_object_properties");
                op.put("property", entityIri);
                op.put("inverse_property", invIri);
                ops.add(op);
                incrementCount(counts, "inverse_object_properties");
            }
            case SAME_INDIVIDUAL, DIFFERENT_INDIVIDUALS -> {
                String targetIri = resolveIri(value, dir.expressionTemplate(), prefixes);
                if (!isAbsoluteIri(targetIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved individual IRI '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String axType = dir.type() == DirectiveType.SAME_INDIVIDUAL
                        ? "same_individual" : "different_individuals";
                List<String> pair = new ArrayList<>(List.of(entityIri, targetIri));
                pair.sort(String::compareTo);
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", axType);
                op.put("individuals", pair);
                ops.add(op);
                incrementCount(counts, axType);
            }
            case ANNOTATION_PAIR -> {
                String trimmed = value.trim();
                int ws = -1;
                for (int i = 0; i < trimmed.length(); i++) {
                    if (Character.isWhitespace(trimmed.charAt(i))) {
                        ws = i;
                        break;
                    }
                }
                if (ws <= 0 || ws + 1 >= trimmed.length()) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_annotation_pair",
                            "AP cell must contain '<property> <value>' pair, got '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String propToken = trimmed.substring(0, ws).trim();
                String valToken = trimmed.substring(ws + 1).trim();
                String propIri = resolveIri(propToken, "%", prefixes);
                if (!isAbsoluteIri(propIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved annotation property '" + propToken + "' in AP cell.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> annOp = new LinkedHashMap<>();
                annOp.put("op", "add");
                annOp.put("axiom_type", "annotation_assertion");
                annOp.put("subject", entityIri);
                annOp.put("property", propIri);
                ParsedLiteral lit = parseLiteralStrict(valToken);
                if (lit != null) {
                    annOp.put("value", lit.lexicalForm());
                    if (!applyLiteralMetadata(annOp, lit, valToken, prefixes, diagnostics,
                            rowNum, colNum, header, dir.rawDirective())) {
                        return;
                    }
                } else {
                    String valIri = resolveIri(valToken, "%", prefixes);
                    if (!isAbsoluteIri(valIri)) {
                        diagnostics.add(TemplateDiagnostic.error("invalid_annotation_pair",
                                "AP value '" + valToken + "' must be a quoted literal or resolvable IRI/CURIE.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                    annOp.put("value_iri", valIri);
                }
                ops.add(annOp);
                incrementCount(counts, "annotation_assertion");
            }
            case TYPE_ASSERTION -> {
                if (!validExpressionReference(value, prefixes)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved class assertion reference '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String substituted = substituteExpression(dir.expressionTemplate(), value, prefixes);
                String expr = substituted;
                if (expr.startsWith("<") && expr.endsWith(">") && expr.indexOf(' ', 1) < 0) {
                    String unwrapped = expr.substring(1, expr.length() - 1);
                    if (isAbsoluteIri(unwrapped)) {
                        expr = unwrapped;
                    }
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "class_assertion");
                op.put("individual", entityIri);
                op.put("class", expr);
                ops.add(op);
                incrementCount(counts, "class_assertion");
            }
            case INDIVIDUAL -> {
                String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
                if (!isAbsoluteIri(propIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved individual property '" + dir.propertyRef() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                String trimmedVal = value.trim();
                ParsedLiteral lit = parseLiteralStrict(trimmedVal);
                if (trimmedVal.startsWith("\"") || trimmedVal.startsWith("'")) {
                    if (lit == null) {
                        diagnostics.add(TemplateDiagnostic.error("invalid_literal_syntax",
                                "Malformed quoted literal '" + value + "'.",
                                rowNum, colNum, header, dir.rawDirective(), value));
                        return;
                    }
                }
                if (lit != null) {
                    Map<String, Object> dataOp = new LinkedHashMap<>();
                    dataOp.put("op", "add");
                    dataOp.put("axiom_type", "data_property_assertion");
                    dataOp.put("subject", entityIri);
                    dataOp.put("property", propIri);
                    dataOp.put("value", lit.lexicalForm());
                    if (!applyLiteralMetadata(dataOp, lit, value, prefixes, diagnostics,
                            rowNum, colNum, header, dir.rawDirective())) {
                        return;
                    }
                    ops.add(dataOp);
                    incrementCount(counts, "data_property_assertion");
                    return;
                }
                String objectIri = resolveIri(value, "%", prefixes);
                if (!isAbsoluteIri(objectIri)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                            "Unresolved individual IRI '" + value + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                Map<String, Object> op = new LinkedHashMap<>();
                op.put("op", "add");
                op.put("axiom_type", "object_property_assertion");
                op.put("subject", entityIri);
                op.put("property", propIri);
                op.put("object", objectIri);
                ops.add(op);
                incrementCount(counts, "object_property_assertion");
            }
            default -> {
            }
        }
    }

    private static void compileClassExpressions(
            String entityIri,
            String classType,
            List<String> expressions,
            List<Map<String, Object>> ops,
            Map<String, Integer> counts) {
        if (expressions.isEmpty()) {
            return;
        }
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        switch (classType) {
            case "equivalent" -> {
                op.put("axiom_type", "equivalent_classes");
                String rhs = expressions.size() == 1
                        ? expressions.get(0)
                        : "(" + String.join(" and ", expressions) + ")";
                op.put("classes", List.of(entityIri, rhs));
                incrementCount(counts, "equivalent_classes");
            }
            case "disjoint" -> {
                // One pairwise DisjointClasses(entity, expr) per expression, as ROBOT does: a single
                // n-ary axiom would also make the expressions disjoint from each other.
                for (String expression : expressions) {
                    Map<String, Object> pair = new LinkedHashMap<>();
                    pair.put("op", "add");
                    pair.put("axiom_type", "disjoint_classes");
                    pair.put("classes", List.of(entityIri, expression));
                    ops.add(pair);
                    incrementCount(counts, "disjoint_classes");
                }
                return;
            }
            default -> {
                for (String expression : expressions) {
                    Map<String, Object> subclass = new LinkedHashMap<>();
                    subclass.put("op", "add");
                    subclass.put("axiom_type", "subclass_of");
                    subclass.put("sub", entityIri);
                    subclass.put("super", expression);
                    ops.add(subclass);
                    incrementCount(counts, "subclass_of");
                }
                return;
            }
        }
        ops.add(op);
    }

    private static void compileEquivalentExpressions(
            String entityIri,
            List<String> expressions,
            List<Map<String, Object>> ops,
            Map<String, Integer> counts) {
        for (String expr : expressions) {
            Map<String, Object> op = new LinkedHashMap<>();
            op.put("op", "add");
            op.put("axiom_type", "equivalent_classes");
            op.put("classes", List.of(entityIri, expr));
            ops.add(op);
            incrementCount(counts, "equivalent_classes");
        }
    }

    private static void compilePropertyDomainOrRange(
            String entityIri,
            String entityType,
            TemplateDirective dir,
            String value,
            Map<String, String> prefixes,
            List<Map<String, Object>> ops,
            Map<String, Integer> counts,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header,
            String field) {
        String expr = resolveIri(value, "%", prefixes);
        if (!isAbsoluteIri(expr) && !validExpressionReference(value, prefixes)) {
            diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                    "Unresolved " + field + " reference '" + value + "'.",
                    rowNum, colNum, header, dir.rawDirective(), value));
            return;
        }
        String axType = ("data_property".equals(entityType) ? "data_property_" : "object_property_") + field;
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        op.put("axiom_type", axType);
        op.put("property", entityIri);
        op.put(field, expr);
        ops.add(op);
        incrementCount(counts, axType);
    }

    private static void compileBinaryPropertyRelation(
            String entityIri,
            String entityType,
            TemplateDirective dir,
            String value,
            Map<String, String> prefixes,
            List<Map<String, Object>> ops,
            Map<String, Integer> counts,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header,
            String kind,
            String shortCode) {
        String targetIri = resolveIri(value, dir.expressionTemplate(), prefixes);
        if (!isAbsoluteIri(targetIri)) {
            diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                    "Unresolved " + kind + "-property IRI '" + value + "'.",
                    rowNum, colNum, header, dir.rawDirective(), value));
            return;
        }
        String axiomType = switch (entityType) {
            case "data_property" -> kind + "_data_properties";
            case "annotation_property" -> null;
            default -> kind + "_object_properties";
        };
        if (axiomType == null) {
            diagnostics.add(TemplateDiagnostic.error("unsupported_property_axiom",
                    "Annotation properties cannot use " + shortCode + ".", rowNum, colNum, header,
                    dir.rawDirective(), value));
            return;
        }
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        op.put("axiom_type", axiomType);
        op.put("properties", List.of(entityIri, targetIri));
        ops.add(op);
        incrementCount(counts, axiomType);
    }

    private static void warnUnusedRobotColumns(
            TemplateDocument document,
            List<TemplateDiagnostic> diagnostics) {
        if (document.rows().isEmpty()) {
            return;
        }
        for (int c = 0; c < document.columns().size(); c++) {
            TemplateColumn col = document.columns().get(c);
            DirectiveType type = col.directive().type();
            if (type == DirectiveType.ID || type == DirectiveType.ENTITY_TYPE
                    || type == DirectiveType.CLASS_TYPE || type == DirectiveType.IGNORE) {
                continue;
            }
            boolean anyNonBlank = false;
            for (TemplateRow row : document.rows()) {
                TemplateCell cell = row.cellAt(c);
                if (cell != null && !cell.isBlank()) {
                    anyNonBlank = true;
                    break;
                }
            }
            if (!anyNonBlank) {
                diagnostics.add(TemplateDiagnostic.warning("unused_template_column",
                        "Column '" + col.header() + "' (" + col.rawDirective()
                                + ") has no populated data values across "
                                + document.rows().size() + " row(s).",
                        2, c + 1, col.header(), col.rawDirective(), null));
            }
        }
    }

    private static String substituteExpression(String template, String value, Map<String, String> prefixes) {
        if (template == null || template.equals("%")) {
            String resolved = resolveIri(value, "%", prefixes);
            return resolved != null && isAbsoluteIri(resolved)
                    ? "<" + resolved + ">"
                    : expandExpressionCuries(value, prefixes);
        }
        String resolvedVal = resolveIri(value, "%", prefixes);
        String targetVal = (resolvedVal != null && isAbsoluteIri(resolvedVal))
                ? "<" + resolvedVal + ">"
                : expandExpressionCuries(value, prefixes);
        return expandExpressionCuries(template.replace("%", targetVal), prefixes);
    }

    private static boolean validExpressionReference(String value, Map<String, String> prefixes) {
        String resolved = resolveIri(value, "%", prefixes);
        return isAbsoluteIri(resolved) || looksLikeManchesterExpression(value);
    }

    @SuppressWarnings("unchecked")
    private static void attachAxiomAnnotation(
            List<Map<String, Object>> targetOps,
            TemplateDirective dir,
            String value,
            Map<String, String> prefixes,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header) {
        String propIri = resolveIri(dir.propertyRef(), "%", prefixes);
        if (!isAbsoluteIri(propIri)) {
            diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                    "Unresolved axiom annotation property '" + dir.propertyRef() + "'.",
                    rowNum, colNum, header, dir.rawDirective(), value));
            return;
        }
        Map<String, Object> ann = new LinkedHashMap<>();
        ann.put("property", propIri);
        if (dir.type() == DirectiveType.AXIOM_ANNOTATION_IRI) {
            String valIri = resolveIri(value, "%", prefixes);
            if (!isAbsoluteIri(valIri)) {
                diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                        "Unresolved axiom annotation IRI '" + value + "'.",
                        rowNum, colNum, header, dir.rawDirective(), value));
                return;
            }
            ann.put("value_iri", valIri);
        } else {
            ann.put("value", value);
            if (dir.datatype() != null) {
                String dt = resolveIri(dir.datatype(), "%", prefixes);
                if (!isAbsoluteIri(dt)) {
                    diagnostics.add(TemplateDiagnostic.error("unresolved_datatype",
                            "Unresolved datatype '" + dir.datatype() + "'.",
                            rowNum, colNum, header, dir.rawDirective(), value));
                    return;
                }
                ann.put("datatype", dt);
            }
            if (dir.languageTag() != null) {
                ann.put("lang", dir.languageTag());
            }
        }
        for (Map<String, Object> op : targetOps) {
            List<Map<String, Object>> anns = (List<Map<String, Object>>) op.computeIfAbsent(
                    "annotations", ignored -> new ArrayList<Map<String, Object>>());
            anns.add(new LinkedHashMap<>(ann));
        }
    }

    private static boolean isDirectiveCompatible(DirectiveType type, String entityKind) {
        return switch (type) {
            case CLASS_TYPE, SUBCLASS_OF, CLASS_EXPRESSION, EQUIVALENT_CLASSES, DISJOINT_CLASSES ->
                    "class".equals(entityKind);
            case SUB_PROPERTY_OF, EQUIVALENT_PROPERTIES, DISJOINT_PROPERTIES ->
                    "object_property".equals(entityKind)
                            || "data_property".equals(entityKind)
                            || "annotation_property".equals(entityKind);
            case INVERSE_PROPERTY -> "object_property".equals(entityKind);
            case DOMAIN, RANGE, CHARACTERISTIC ->
                    "object_property".equals(entityKind)
                            || "data_property".equals(entityKind);
            case TYPE_ASSERTION, INDIVIDUAL, SAME_INDIVIDUAL, DIFFERENT_INDIVIDUALS ->
                    "individual".equals(entityKind);
            case OBJECT_PROPERTY_ASSERTION, DATA_PROPERTY_ASSERTION ->
                    "class".equals(entityKind) || "individual".equals(entityKind);
            default -> true;
        };
    }

    /**
     * An rdf:type / TYPE object in the OWL/RDF/RDFS vocabulary that is not a legitimate class-assertion
     * target. owl:Thing/owl:Nothing are real classes and stay assertable; every other reserved term would
     * otherwise mint a class for a reserved IRI and an individual asserted into it.
     */
    private static boolean isUnsupportedReservedType(String iri) {
        if (iri == null || "http://www.w3.org/2002/07/owl#Thing".equals(iri)
                || "http://www.w3.org/2002/07/owl#Nothing".equals(iri)) {
            return false;
        }
        for (String namespace : RESERVED_NAMESPACES) {
            if (iri.startsWith(namespace)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeEntityType(String typeStr) {
        String lower = typeStr.toLowerCase(Locale.ROOT).trim().replaceAll("[\\s-]+", "_");
        return switch (lower) {
            case "individual", "named_individual", "instance", "owl:individual", "owl:namedindividual" -> "individual";
            case "class", "owl:class" -> "class";
            case "object_property", "objectproperty", "owl:objectproperty" -> "object_property";
            case "data_property", "dataproperty", "owl:dataproperty", "datatype_property", "datatypeproperty",
                    "owl:datatypeproperty" -> "data_property";
            case "annotation_property", "annotationproperty", "owl:annotationproperty" -> "annotation_property";
            case "datatype", "owl:datatype" -> "datatype";
            default -> null;
        };
    }

    private static String normalizeClassType(String type) {
        return switch (type.toLowerCase(Locale.ROOT).trim()) {
            case "subclass" -> "subclass";
            case "equivalent" -> "equivalent";
            case "disjoint" -> "disjoint";
            default -> null;
        };
    }

    private static String expandExpressionCuries(String expr, Map<String, String> prefixes) {
        if (expr == null || expr.isEmpty() || expr.indexOf(':') < 0) {
            return expr;
        }
        StringBuilder out = new StringBuilder(expr.length());
        int len = expr.length();
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean escaped = false;
        boolean inIri = false;
        int i = 0;
        while (i < len) {
            char c = expr.charAt(i);
            if (inQuotes) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == quoteChar) {
                    inQuotes = false;
                }
                i++;
                continue;
            }
            if (inIri) {
                out.append(c);
                if (c == '>') {
                    inIri = false;
                }
                i++;
                continue;
            }
            if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
                out.append(c);
                i++;
                continue;
            }
            if (c == '<') {
                inIri = true;
                out.append(c);
                i++;
                continue;
            }
            if (isCurieChar(c)) {
                int j = i + 1;
                while (j < len && isCurieChar(expr.charAt(j))) {
                    j++;
                }
                String token = expr.substring(i, j);
                if (token.indexOf(':') >= 0
                        && !token.startsWith("http://")
                        && !token.startsWith("https://")
                        && !token.startsWith("urn:")
                        && !token.startsWith("doi:")) {
                    String resolved = resolveIri(token, "%", prefixes);
                    if (isAbsoluteIri(resolved)) {
                        out.append('<').append(resolved).append('>');
                        i = j;
                        continue;
                    }
                }
                out.append(token);
                i = j;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static boolean isCurieChar(char c) {
        return Character.isLetterOrDigit(c) || c == ':' || c == '_' || c == '-' || c == '.' || c == '#' || c == '/';
    }

    private static String escapeLiteral(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n");
    }

    private static String buildObjectPropertyRestriction(
            String propIri,
            String rawTemplate,
            String value,
            Map<String, String> prefixes,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header,
            String rawDirective) {
        String tmpl = rawTemplate == null || rawTemplate.isBlank()
                ? "%" : rawTemplate.trim().replaceAll("\\s+", " ");
        if ("self".equalsIgnoreCase(tmpl)) {
            if ("false".equalsIgnoreCase(value.trim())) {
                return null;
            }
            return "<" + propIri + "> Self";
        }
        String quantifier;
        if ("%".equals(tmpl) || "some %".equalsIgnoreCase(tmpl)) {
            quantifier = "some";
        } else if ("only %".equalsIgnoreCase(tmpl)) {
            quantifier = "only";
        } else if ("value %".equalsIgnoreCase(tmpl)) {
            quantifier = "value";
        } else {
            Matcher m = CARDINALITY_TEMPLATE.matcher(tmpl);
            if (!m.matches()) {
                diagnostics.add(TemplateDiagnostic.error("unsupported_property_expression",
                        "Unsupported object property restriction expression '" + tmpl + "'.",
                        rowNum, colNum, header, rawDirective, value));
                return null;
            }
            quantifier = m.group(1).toLowerCase(Locale.ROOT) + " " + m.group(2);
        }
        String objRef = resolveIri(value, "%", prefixes);
        if (!isAbsoluteIri(objRef)) {
            diagnostics.add(TemplateDiagnostic.error("unresolved_prefix",
                    "Unresolved object-property restriction target '" + value + "'.",
                    rowNum, colNum, header, rawDirective, value));
            return null;
        }
        return "<" + propIri + "> " + quantifier + " <" + objRef + ">";
    }

    private static boolean looksLikeManchesterExpression(String value) {
        return value != null && (value.contains(" ") || value.contains("(")
                || value.contains(")") || value.contains("'") || value.contains("\""));
    }
}
