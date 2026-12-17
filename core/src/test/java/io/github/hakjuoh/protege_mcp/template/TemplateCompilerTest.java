package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TemplateCompilerTest {

    @Test
    void compileRobotTemplateBasic() {
        String tsv = """
                ID\tLabel\tSubClass Of\tDefinition
                ID\tLABEL@en\tSC %\tA obo:IAO_0000115
                ex:Heart\tHeart\tex:Organ\tMuscular organ.
                ex:Organ\tOrgan\tex:AnatomicalStructure\tOrgan structure.
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/anatomy.tsv");
        TemplateCompiler.Result result = TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/anatomy#"));

        assertNotNull(result);
        assertTrue(result.success());
        assertEquals("0.9.0", result.compilerVersion());
        assertEquals(2, result.rowCount());
        assertEquals(2, result.generatedEntityCount());
        assertTrue(result.generatedEntities().contains("http://example.org/anatomy#Heart"));
        assertTrue(result.generatedEntities().contains("http://example.org/anatomy#Organ"));

        // 2 declarations + 2 labels + 2 subclasses + 2 definitions = 8 operations
        assertEquals(8, result.operations().size());

        // Check declarations exist
        long declCount = result.operations().stream()
                .filter(op -> "declaration".equals(op.get("axiom_type")))
                .count();
        assertEquals(2, declCount);

        // Check subclass of
        long scCount = result.operations().stream()
                .filter(op -> "subclass_of".equals(op.get("axiom_type")))
                .count();
        assertEquals(2, scCount);

        // Check annotations
        long annCount = result.operations().stream()
                .filter(op -> "annotation_assertion".equals(op.get("axiom_type")))
                .count();
        assertEquals(4, annCount);
    }

    @Test
    void compileRobotTemplateWithSplitsAndExpressions() {
        String csv = """
                "ID","Label","Synonyms","Parents"
                "ID","LABEL","A oboInOwl:hasExactSynonym SPLIT=|","SC 'part of' some % SPLIT=|"
                "ex:Neuron","Neuron","nerve cell|neural cell","ex:Brain|ex:NervousSystem"
                """;

        TemplateDocument doc = RobotTemplateParser.parse(csv, "templates/cells.csv");
        TemplateCompiler.Result result = TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/cells#"));

        assertTrue(result.success());
        assertEquals(1, result.generatedEntityCount());

        // 1 declaration + 1 label + 2 synonyms + 2 parents = 6 operations
        assertEquals(6, result.operations().size());
    }

    @Test
    void compileOttrStOttr() {
        String stottr = """
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix ex: <http://example.org/ottr#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

                ax:SubClassOf(ex:SportsCar, ex:Car) .
                ottr:Triple(ex:SportsCar, rdfs:label, "Sports Car"@en) .
                """;

        TemplateDocument doc = OttrTemplateParser.parse(stottr, "templates/ottr.stottr");
        TemplateCompiler.Result result = TemplateCompiler.compile(doc, Map.of());

        assertTrue(result.success());
        // ax:SubClassOf and ottr:Triple(rdfs:label) assert exactly what the OTTR templates expand to; they do not
        // declare the entities implicitly.
        assertEquals(0, result.generatedEntityCount());
        assertTrue(result.operations().stream().anyMatch(op -> "subclass_of".equals(op.get("axiom_type"))));
        assertTrue(result.operations().stream().anyMatch(op -> "annotation_assertion".equals(op.get("axiom_type"))));
    }

    @Test
    void compileReportsUnresolvedPrefixes() {
        String tsv = """
                ID\tBadProp
                ID\tA unknown_prefix:customProp
                ex:1\tValue
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/unresolved.tsv");
        TemplateCompiler.Result result = TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/"));

        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d -> "unresolved_prefix".equals(d.code())));
    }

    @Test
    void compilerUsesChangePlannerOperandNamesForSubPropertyAxioms() {
        String tsv = """
                ID\tType\tParent
                ID\tTYPE\tSP %
                ex:p\towl:ObjectProperty\tex:q
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/properties.tsv"),
                Map.of("ex", "http://example.org/"));

        assertTrue(result.success());
        Map<String, Object> operation = result.operations().stream()
                .filter(op -> "sub_object_property_of".equals(op.get("axiom_type")))
                .findFirst().orElseThrow();
        assertEquals("http://example.org/p", operation.get("property"));
        assertEquals("http://example.org/q", operation.get("super_property"));
    }

    @Test
    void typeClassIriCreatesIndividualAndClassAssertion() {
        String tsv = """
                ID\tType
                ID\tTYPE
                ex:individual\tex:Person
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/individuals.tsv"),
                Map.of("ex", "http://example.org/"));

        assertTrue(result.success());
        assertTrue(result.operations().stream().anyMatch(op ->
                "individual".equals(op.get("entity_type"))));
        assertTrue(result.operations().stream().anyMatch(op ->
                "class_assertion".equals(op.get("axiom_type"))
                        && "http://example.org/Person".equals(op.get("class"))));
    }

    @Test
    void unknownDirectivesAndUnsupportedOttrTriplesFailClosed() {
        TemplateCompiler.Result robot = TemplateCompiler.compile(RobotTemplateParser.parse("""
                ID\tFuture
                ID\tNOT_A_ROBOT_DIRECTIVE
                ex:x\tvalue
                """, "templates/future.tsv"), Map.of("ex", "http://example.org/"));
        assertFalse(robot.success());

        TemplateCompiler.Result ottr = TemplateCompiler.compile(OttrTemplateParser.parse("""
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                ottr:Triple(ex:s, owl:futureVocabulary, ex:o) .
                """, "templates/future.stottr"), Map.of());
        assertFalse(ottr.success());
        assertTrue(ottr.diagnostics().stream()
                .anyMatch(d -> "ottr_unmapped_triples".equals(d.code())), () -> ottr.diagnostics().toString());
    }

    @Test
    void operationLimitAppliesToOttr() {
        TemplateDocument doc = OttrTemplateParser.parse("""
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix ex: <http://example.org/> .
                ax:SubClassOf(ex:A, ex:B) .
                ax:SubClassOf(ex:C, ex:D) .
                """, "templates/limited.stottr");
        TemplateCompiler.Result result = TemplateCompiler.compile(doc, Map.of(), 1);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "operation_limit_exceeded".equals(d.code())));
    }

    @Test
    void ottrRdfTypeDeclaresTheCorrectEntityKind() {
        TemplateCompiler.Result result = TemplateCompiler.compile(OttrTemplateParser.parse("""
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix ex: <http://example.org/> .
                ottr:Triple(ex:p, rdf:type, owl:ObjectProperty) .
                """, "templates/property.stottr"), Map.of());

        assertTrue(result.success());
        assertTrue(result.operations().stream().anyMatch(op ->
                "declaration".equals(op.get("axiom_type"))
                        && "object_property".equals(op.get("entity_type"))));
        assertFalse(result.operations().stream().anyMatch(op ->
                "class_assertion".equals(op.get("axiom_type"))));
    }

    @Test
    void classTypeAggregatesCExpressions() {
        String tsv = """
                ID\tClass type\tDefinition one\tDefinition two
                ID\tCLASS_TYPE\tC %\tC %
                ex:A\tequivalent\tex:B\tex:C
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/class-type.tsv"),
                Map.of("ex", "http://example.org/"));

        assertTrue(result.success());
        Map<String, Object> operation = result.operations().stream()
                .filter(op -> "equivalent_classes".equals(op.get("axiom_type")))
                .findFirst().orElseThrow();
        assertEquals(java.util.List.of("http://example.org/A",
                "(<http://example.org/B> and <http://example.org/C>)"), operation.get("classes"));
    }

    @Test
    void disjointClassTypeIsPairwiseWithTheRowNotAmongTheExpressions() {
        String tsv = """
                ID\tClass type\tDefinition one\tDefinition two
                ID\tCLASS_TYPE\tC %\tC %
                ex:A\tdisjoint\tex:B\tex:C
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/disjoint.tsv"),
                Map.of("ex", "http://example.org/"));

        assertTrue(result.success());
        java.util.List<Object> axioms = result.operations().stream()
                .filter(op -> "disjoint_classes".equals(op.get("axiom_type")))
                .map(op -> op.get("classes")).toList();
        assertEquals(java.util.List.of(
                java.util.List.of("http://example.org/A", "<http://example.org/B>"),
                java.util.List.of("http://example.org/A", "<http://example.org/C>")), axioms);
    }

    @Test
    void propertyDirectiveGeneratesObjectPropertyRestriction() {
        String tsv = """
                ID\tLabel\tPart Of
                ID\tLABEL\tP obo:BFO_0000050
                ex:Heart\tHeart\tex:Body
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/p_test.tsv"),
                Map.of("ex", "http://example.org/", "obo", "http://purl.obolibrary.org/obo/"));

        assertTrue(result.success());
        Map<String, Object> scOp = result.operations().stream()
                .filter(op -> "subclass_of".equals(op.get("axiom_type")))
                .findFirst().orElseThrow();
        assertEquals("http://example.org/Heart", scOp.get("sub"));
        assertEquals("<http://purl.obolibrary.org/obo/BFO_0000050> some <http://example.org/Body>", scOp.get("super"));
    }

    @Test
    void prefixesWithTrailingColonsAndDefaultPrefixResolved() {
        String tsv = """
                ID\tLabel\tParent
                ID\tLABEL\tSC %
                T1\tTerm One\tParentTerm
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/default_prefix.tsv"),
                Map.of(":", "http://example.org/default/"));

        assertTrue(result.success());
        assertEquals("http://example.org/default/T1", result.generatedEntities().iterator().next());
    }

    @Test
    void annotationExpressionTemplateSubstitutions() {
        String tsv = """
                ID\tLabel\tPrefixed Label\tDefinition
                ID\tLABEL\tLABEL Prefix: %\tA obo:IAO_0000115 Definition: %
                ex:T1\tOriginal\tOriginal\tA sample term.
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/annot_expr.tsv"),
                Map.of("ex", "http://example.org/", "obo", "http://purl.obolibrary.org/obo/"));

        assertTrue(result.success());
        assertTrue(result.operations().stream().anyMatch(op ->
                "annotation_assertion".equals(op.get("axiom_type"))
                        && "Prefix: Original".equals(op.get("value"))));
        assertTrue(result.operations().stream().anyMatch(op ->
                "annotation_assertion".equals(op.get("axiom_type"))
                        && "Definition: A sample term.".equals(op.get("value"))));
    }

    @Test
    void resolvesDoiIriAsAbsoluteIri() {
        String tsv = """
                ID\tParent
                ID\tSC %
                doi:10.1000/example\tdoi:10.1000/parent
                """;

        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/doi.tsv"), Map.of());

        assertTrue(result.success());
        assertTrue(result.operations().stream().anyMatch(op ->
                "doi:10.1000/example".equals(op.get("entity"))));
    }

    @Test
    void failedCompilationDoesNotExposePartialOperations() {
        String tsv = """
                ID\tParent
                ID\tSC %
                ex:A\tex:B
                ex:C\tunknown:Missing
                """;

        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/partial.tsv"),
                Map.of("ex", "http://example.org/"));

        assertFalse(result.success());
        assertTrue(result.operations().isEmpty());
        assertTrue(result.axiomTypeCounts().isEmpty());
    }

    @Test
    void blankIdWithNonIgnoreDataEmitsErrorWhileIgnoreOnlyRowIsSkipped() {
        String withData = """
                ID\tLabel
                ID\tLABEL
                \tOrphan label
                """;
        TemplateCompiler.Result err = TemplateCompiler.compile(
                RobotTemplateParser.parse(withData, "templates/blank-id.tsv"), Map.of());
        assertFalse(err.success());
        assertTrue(err.diagnostics().stream().anyMatch(d -> "missing_id_value".equals(d.code())));

        String ignoreOnly = """
                ID\tNote\tLabel
                ID\tIGNORE\tLABEL
                ex:A\tnote\tAlpha
                \tcomment-only\t
                """;
        TemplateCompiler.Result ok = TemplateCompiler.compile(
                RobotTemplateParser.parse(ignoreOnly, "templates/ignore-only.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(ok.success(), () -> ok.diagnostics().toString());
        assertEquals(1, ok.generatedEntityCount());
    }

    @Test
    void strictLiteralAndIriResolutionPreservesQuotedAtAndRejectsMalformedLiterals() {
        String valid = """
                ID\tType\tEmail\tRel
                ID\tTYPE\tI ex:email\tP ex:relatedTo
                ex:Ind1\tindividual\t'user@example.org'\t<http://user@example.org/item>
                ex:Ind2\tindividual\t'a^^b'@en\tex:Ind1
                """;
        TemplateCompiler.Result ok = TemplateCompiler.compile(
                RobotTemplateParser.parse(valid, "templates/strict-lit.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(ok.success(), () -> ok.diagnostics().toString());
        assertTrue(ok.operations().stream().anyMatch(op ->
                "data_property_assertion".equals(op.get("axiom_type"))
                        && "user@example.org".equals(op.get("value"))
                        && op.get("lang") == null));
        assertTrue(ok.operations().stream().anyMatch(op ->
                "data_property_assertion".equals(op.get("axiom_type"))
                        && "a^^b".equals(op.get("value"))
                        && "en".equals(op.get("lang"))));
        assertTrue(ok.operations().stream().anyMatch(op ->
                "object_property_assertion".equals(op.get("axiom_type"))
                        && "http://user@example.org/item".equals(op.get("object"))));

        String unclosed = """
                ID\tType\tEmail
                ID\tTYPE\tI ex:email
                ex:Ind1\tindividual\t'unclosed
                """;
        TemplateCompiler.Result errLit = TemplateCompiler.compile(
                RobotTemplateParser.parse(unclosed, "templates/unclosed.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errLit.success());
        assertTrue(errLit.diagnostics().stream()
                .anyMatch(d -> "invalid_literal_syntax".equals(d.code())));

        String badDt = """
                ID\tScore
                ID\tAT ex:score^^unknown:int
                ex:C1\t5
                """;
        TemplateCompiler.Result errDt = TemplateCompiler.compile(
                RobotTemplateParser.parse(badDt, "templates/bad-dt.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errDt.success());
        assertTrue(errDt.diagnostics().stream()
                .anyMatch(d -> "unresolved_datatype".equals(d.code())));
    }

    @Test
    void honorsObjectPropertyRestrictionExpressionsAndRejectsUnsupportedOrIndividualRestrictions() {
        String valid = """
                ID\tOnly\tMin\tMax\tExact\tVal\tSome\tSelfCol
                ID\tP ex:r only %\tP ex:r min 1 %\tP ex:r max 2 %\tP ex:r exactly 1 %\tP ex:r value %\tP ex:r some %\tP ex:r Self
                ex:A\tex:B\tex:C\tex:D\tex:E\tex:Ind\tex:F\ttrue
                """;
        TemplateCompiler.Result ok = TemplateCompiler.compile(
                RobotTemplateParser.parse(valid, "templates/p-restrictions.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(ok.success(), () -> ok.diagnostics().toString());
        var supers = ok.operations().stream()
                .filter(op -> "subclass_of".equals(op.get("axiom_type")))
                .map(op -> String.valueOf(op.get("super")))
                .toList();
        assertTrue(supers.contains("<http://example.org/r> only <http://example.org/B>"));
        assertTrue(supers.contains("<http://example.org/r> min 1 <http://example.org/C>"));
        assertTrue(supers.contains("<http://example.org/r> max 2 <http://example.org/D>"));
        assertTrue(supers.contains("<http://example.org/r> exactly 1 <http://example.org/E>"));
        assertTrue(supers.contains("<http://example.org/r> value <http://example.org/Ind>"));
        assertTrue(supers.contains("<http://example.org/r> some <http://example.org/F>"));
        assertTrue(supers.contains("<http://example.org/r> Self"));

        String unsupported = "ID\tBad\nID\tP ex:r inverse %\nex:A\tex:B\n";
        TemplateCompiler.Result errExpr = TemplateCompiler.compile(
                RobotTemplateParser.parse(unsupported, "templates/bad-p.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errExpr.success());
        assertTrue(errExpr.diagnostics().stream()
                .anyMatch(d -> "unsupported_property_expression".equals(d.code())));

        String indRestriction = "ID\tType\tOnly\nID\tTYPE\tP ex:r only %\nex:Ind1\tindividual\tex:B\n";
        TemplateCompiler.Result errInd = TemplateCompiler.compile(
                RobotTemplateParser.parse(indRestriction, "templates/ind-p.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errInd.success());
        assertTrue(errInd.diagnostics().stream()
                .anyMatch(d -> "unsupported_individual_restriction".equals(d.code())));
    }

    @Test
    void detectsConflictingEntityTypesAndIncompatibleDirectives() {
        String conflict = """
                ID\tType\tLabel
                ID\tTYPE\tLABEL
                ex:X\tclass\tAs class
                ex:X\tindividual\tAs individual
                """;
        TemplateCompiler.Result errConflict = TemplateCompiler.compile(
                RobotTemplateParser.parse(conflict, "templates/conflict.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errConflict.success());
        assertTrue(errConflict.diagnostics().stream()
                .anyMatch(d -> "conflicting_entity_type".equals(d.code())));

        String badScOnInd = "ID\tType\tParent\nID\tTYPE\tSC %\nex:Ind\tindividual\tex:C\n";
        TemplateCompiler.Result errSc = TemplateCompiler.compile(
                RobotTemplateParser.parse(badScOnInd, "templates/sc-on-ind.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errSc.success());
        assertTrue(errSc.diagnostics().stream()
                .anyMatch(d -> "incompatible_directive".equals(d.code())));

        String badSpOnClass = "ID\tSuperProp\nID\tSP %\nex:C\tex:P\n";
        TemplateCompiler.Result errSp = TemplateCompiler.compile(
                RobotTemplateParser.parse(badSpOnClass, "templates/sp-on-class.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errSp.success());
        assertTrue(errSp.diagnostics().stream()
                .anyMatch(d -> "incompatible_directive".equals(d.code())));

        String badIOnClass = "ID\tIndCol\nID\tI ex:p\nex:C\tex:Val\n";
        TemplateCompiler.Result errI = TemplateCompiler.compile(
                RobotTemplateParser.parse(badIOnClass, "templates/i-on-class.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errI.success());
        assertTrue(errI.diagnostics().stream()
                .anyMatch(d -> "incompatible_directive".equals(d.code())));

        String badPOnProp = "ID\tType\tRel\nID\tTYPE\tP ex:r\nex:P\tobject_property\tex:Q\n";
        TemplateCompiler.Result errP = TemplateCompiler.compile(
                RobotTemplateParser.parse(badPOnProp, "templates/p-on-prop.tsv"),
                Map.of("ex", "http://example.org/"));
        assertFalse(errP.success());
        assertTrue(errP.diagnostics().stream()
                .anyMatch(d -> "incompatible_directive".equals(d.code())));
    }

    @Test
    void handlesDefaultPrefixOverridePrecedenceOttrTypeConflictsAndExpressionSemantics() {
        // Default prefix :LocalName + normalized prefix precedence (no duplicate ex: keys)
        String defaultPrefixTsv = """
                ID\tType\tLabel\tPart
                ID\tTYPE\tLABEL\tTI ex:partOf some %
                :Thing1\tindividual\tThing One\t:Organ
                """;
        TemplateCompiler.Result defRes = TemplateCompiler.compile(
                RobotTemplateParser.parse(defaultPrefixTsv, "templates/default-prefix.tsv"),
                Map.of(":", "http://default.example.org/", "ex:", "http://example.org/",
                        "rdfs:", "http://custom-rdfs.example.org/"));
        assertTrue(defRes.success(), () -> defRes.diagnostics().toString());
        assertEquals("http://custom-rdfs.example.org/", defRes.effectivePrefixes().get("rdfs"));
        assertFalse(defRes.effectivePrefixes().containsKey("ex:"));
        assertTrue(defRes.operations().stream().anyMatch(op ->
                "http://default.example.org/Thing1".equals(op.get("entity"))));
        assertTrue(defRes.operations().stream().anyMatch(op ->
                "class_assertion".equals(op.get("axiom_type"))
                        && "<http://example.org/partOf> some <http://default.example.org/Organ>".equals(op.get("class"))));

        // SC % with Manchester expression in cell + EC with multiple expressions -> separate axioms
        String exprTsv = """
                ID\tSuper\tEquiv
                ID\tSC %\tEC % SPLIT=|
                ex:A\tex:partOf some ex:B\tex:C|ex:D
                """;
        TemplateCompiler.Result exprRes = TemplateCompiler.compile(
                RobotTemplateParser.parse(exprTsv, "templates/expr.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(exprRes.success(), () -> exprRes.diagnostics().toString());
        assertTrue(exprRes.operations().stream().anyMatch(op ->
                "subclass_of".equals(op.get("axiom_type"))
                        && "<http://example.org/partOf> some <http://example.org/B>".equals(op.get("super"))));
        long eqCount = exprRes.operations().stream()
                .filter(op -> "equivalent_classes".equals(op.get("axiom_type")))
                .count();
        assertEquals(2, eqCount);

        // OTTR entity-type conflict detection
        String ottrConflict = """
                @prefix ex: <http://example.org/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                ottr:Triple(ex:X, rdf:type, owl:DatatypeProperty) .
                ottr:Triple(ex:X, rdf:type, owl:ObjectProperty) .
                """;
        TemplateCompiler.Result conflictRes = TemplateCompiler.compile(
                OttrTemplateParser.parse(ottrConflict, "templates/conflict.stottr"), Map.of());
        assertFalse(conflictRes.success());
        assertTrue(conflictRes.diagnostics().stream()
                .anyMatch(d -> "conflicting_entity_type".equals(d.code())),
                () -> conflictRes.diagnostics().toString());
    }

    @Test
    void emitsUnusedColumnAndBulkAboxEtlBoundaryWarningsWithoutBreakingValidModules() {
        StringBuilder sb = new StringBuilder();
        sb.append("ID\tKind\tTypeCls\tEmptyNotes\n");
        sb.append("ID\tTYPE\tTI %\tA rdfs:comment\n");
        for (int i = 0; i < 60; i++) {
            sb.append("ex:ind").append(i).append("\tindividual\tex:SampleClass\t\n");
        }
        TemplateCompiler.Result aboxResult = TemplateCompiler.compile(
                RobotTemplateParser.parse(sb.toString(), "templates/bulk-abox.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(aboxResult.success(), () -> aboxResult.diagnostics().toString());
        assertTrue(aboxResult.diagnostics().stream().anyMatch(d ->
                d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.WARNING
                        && "unused_template_column".equals(d.code())));
        assertTrue(aboxResult.diagnostics().stream().anyMatch(d ->
                d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.WARNING
                        && "abox_etl_recommended".equals(d.code())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compilesAxiomAnnotationsDomainRangeAndCharacteristicDirectives() {
        String tsv = String.join("\n",
                "ID\tType\tParent\tSource\tDomain\tRange\tChar",
                "ID\tTYPE\tSC %\t>A rdfs:comment\tDOMAIN\tRANGE\tCHARACTERISTIC",
                "ex:Widget\tclass\tex:Product\tFrom ISO 9001\t\t\t",
                "ex:usesPart\tobject_property\t\t\tex:Product\tex:Part\tTransitive");
        TemplateCompiler.Result res = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/extended.tsv"),
                Map.of("ex", "http://example.org/"));
        assertTrue(res.success(), () -> res.diagnostics().toString());
        assertTrue(res.operations().stream().anyMatch(op ->
                "subclass_of".equals(op.get("axiom_type"))
                        && op.get("annotations") instanceof java.util.List<?> anns && anns.size() == 1));
        assertTrue(res.operations().stream().anyMatch(op ->
                "object_property_domain".equals(op.get("axiom_type"))
                        && "http://example.org/Product".equals(op.get("domain"))));
        assertTrue(res.operations().stream().anyMatch(op ->
                "object_property_range".equals(op.get("axiom_type"))
                        && "http://example.org/Part".equals(op.get("range"))));
        assertTrue(res.operations().stream().anyMatch(op ->
                "transitive_object_property".equals(op.get("axiom_type"))));
    }

    private static final String OTTR_PREFIXES = """
            @prefix ex: <http://example.org/> .
            @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
            @prefix owl: <http://www.w3.org/2002/07/owl#> .
            @prefix ottr: <http://ns.ottr.xyz/0.4/> .
            """;

    private static TemplateCompiler.Result compileOttr(String body) {
        TemplateDocument doc = OttrTemplateParser.parse(OTTR_PREFIXES + body, "t.stottr");
        return TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/",
                "rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
                "owl", "http://www.w3.org/2002/07/owl#"));
    }

    @Test
    void ottrDatatypePropertyAndNamedIndividualAreDeclaredNotClassAsserted() {
        TemplateCompiler.Result result = compileOttr(
                "ottr:Triple(ex:age, rdf:type, owl:DatatypeProperty) .\n"
                        + "ottr:Triple(ex:bob, rdf:type, owl:NamedIndividual) .\n");

        assertTrue(result.success(), result.diagnostics()::toString);
        assertTrue(result.operations().stream().noneMatch(op -> "class_assertion".equals(op.get("axiom_type"))),
                "no individual may be asserted into an OWL vocabulary class: " + result.operations());
        assertTrue(result.operations().stream().anyMatch(op -> "declaration".equals(op.get("axiom_type"))
                && "data_property".equals(op.get("entity_type"))
                && "http://example.org/age".equals(op.get("entity"))), result.operations()::toString);
        assertTrue(result.operations().stream().anyMatch(op -> "declaration".equals(op.get("axiom_type"))
                && "individual".equals(op.get("entity_type"))
                && "http://example.org/bob".equals(op.get("entity"))), result.operations()::toString);
    }

    @Test
    void ottrPropertyCharacteristicTypesBecomeAxiomsNotClassAssertions() {
        TemplateCompiler.Result result = compileOttr(
                "ottr:Triple(ex:p, rdf:type, owl:TransitiveProperty) .\n");

        assertTrue(result.success(), result.diagnostics()::toString);
        assertTrue(result.operations().stream().anyMatch(op -> "transitive_object_property".equals(op.get("axiom_type"))
                && "http://example.org/p".equals(op.get("property"))), result.operations()::toString);
        assertTrue(result.operations().stream().noneMatch(op -> "class_assertion".equals(op.get("axiom_type"))));
    }

    @Test
    void ottrTypeAssertionToARealClassIsStillAClassAssertion() {
        TemplateCompiler.Result result = compileOttr(
                "ottr:Triple(ex:rex, rdf:type, ex:Dog) .\nottr:Triple(ex:x, rdf:type, owl:Thing) .\n");

        assertTrue(result.success(), result.diagnostics()::toString);
        assertEquals(2, result.operations().stream()
                .filter(op -> "class_assertion".equals(op.get("axiom_type"))).count());
    }

    @Test
    void robotReservedTypeFallbackFailsClosed() {
        String tsv = """
                # prefix ex: <http://example.org/>
                ID\tType
                ID\tTYPE
                ex:p\towl:TransitiveProperty
                """;
        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "t.tsv"), Map.of("ex", "http://example.org/"));

        assertTrue(result.diagnostics().stream().anyMatch(d -> "reserved_vocabulary_type".equals(d.code())),
                result.diagnostics()::toString);
    }

    private static final String STD_OTTR_PREFIXES = """
            @prefix ex: <http://example.org/ottr#> .
            @prefix ottr: <http://ns.ottr.xyz/0.4/> .
            @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
            @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
            """;

    private static TemplateCompiler.Result compileOttrText(String text) {
        return TemplateCompiler.compile(OttrTemplateParser.parse(text, "templates/t.stottr"), Map.of());
    }

    private static boolean hasCode(TemplateCompiler.Result result, String code) {
        return result.diagnostics().stream().anyMatch(d -> code.equals(d.code()));
    }

    @Test
    void ottrTemplateNamesResolveByIriNotByPrefixSpelling() {
        // An aliased prefix bound to the standard OTTR namespace is the same template.
        TemplateCompiler.Result aliased = compileOttrText("""
                @prefix o: <http://ns.ottr.xyz/0.4/> .
                @prefix ex: <http://example.org/ottr#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                o:Triple(ex:A, rdfs:label, "A") .
                """);
        assertTrue(aliased.success(), () -> aliased.diagnostics().toString());

        // The spelling "ottr:" bound to a foreign namespace is NOT the OTTR Triple template.
        TemplateCompiler.Result foreign = compileOttrText("""
                @prefix ottr: <http://example.org/not-ottr#> .
                @prefix ex: <http://example.org/ottr#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ottr:Triple(ex:A, rdfs:label, "A") .
                """);
        assertFalse(foreign.success());
        assertTrue(hasCode(foreign, "unknown_ottr_template"));
    }

    @Test
    void undeclaredOttrPrefixAndBareTemplateNamesAreRejected() {
        TemplateCompiler.Result undeclared = compileOttrText("""
                @prefix ex: <http://example.org/ottr#> .
                ottr:Triple(ex:A, ex:p, ex:B) .
                """);
        assertFalse(undeclared.success());
        assertTrue(hasCode(undeclared, "unresolved_prefix"));

        TemplateCompiler.Result bare = compileOttrText(STD_OTTR_PREFIXES + "Triple(ex:A, ex:p, ex:B) .\n");
        assertFalse(bare.success());
        assertTrue(hasCode(bare, "unresolved_ottr_template"));
    }

    @Test
    void templateNamesAreCaseSensitive() {
        TemplateCompiler.Result result = compileOttrText(STD_OTTR_PREFIXES + "ottr:triple(ex:A, ex:p, ex:B) .\n");
        assertFalse(result.success());
        assertTrue(hasCode(result, "unknown_ottr_template"));
    }

    @Test
    void nonStandardOttrSubClassOfAndTypeAreRejectedWithMigrationHint() {
        for (String name : new String[] {"ottr:SubClassOf", "ottr:Type"}) {
            TemplateCompiler.Result result = compileOttrText(STD_OTTR_PREFIXES + name + "(ex:A, ex:B) .\n");
            assertFalse(result.success(), name);
            assertTrue(hasCode(result, "unknown_ottr_template"), name);
            assertTrue(result.diagnostics().stream().anyMatch(d -> d.message().contains("ax:SubClassOf")), name);
        }
    }

    @Test
    void standardAxSubClassOfAndRdfTypeTemplatesCompile() {
        TemplateCompiler.Result sub = compileOttrText(STD_OTTR_PREFIXES + "ax:SubClassOf(ex:A, ex:B) .\n");
        assertTrue(sub.success(), () -> sub.diagnostics().toString());
        assertTrue(sub.operations().stream().anyMatch(op -> "subclass_of".equals(op.get("axiom_type"))));

        TemplateCompiler.Result type = compileOttrText(STD_OTTR_PREFIXES + "o-rdf:Type(ex:rex, ex:Dog) .\n");
        assertTrue(type.success(), () -> type.diagnostics().toString());
        assertTrue(type.operations().stream().anyMatch(op -> "class_assertion".equals(op.get("axiom_type"))));
    }

    @Test
    void shorthandLiteralsKeepTheirOwnDatatypeAndIrisBecomeIriValuedAnnotations() {
        TemplateCompiler.Result r = compileOttrText(STD_OTTR_PREFIXES + """
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ottr:Triple(ex:A, rdfs:label, 5) .
                ottr:Triple(ex:A, rdfs:label, 1.5) .
                ottr:Triple(ex:A, rdfs:label, true) .
                ottr:Triple(ex:A, rdfs:label, ex:B) .
                ottr:Triple(ex:A, rdfs:label, "plain") .
                """);
        assertTrue(r.success(), () -> r.diagnostics().toString());
        String xsd = "http://www.w3.org/2001/XMLSchema#";
        assertTrue(r.operations().stream().anyMatch(op -> "5".equals(op.get("value"))
                && (xsd + "integer").equals(op.get("datatype"))));
        assertTrue(r.operations().stream().anyMatch(op -> "1.5".equals(op.get("value"))
                && (xsd + "decimal").equals(op.get("datatype"))));
        assertTrue(r.operations().stream().anyMatch(op -> "true".equals(op.get("value"))
                && (xsd + "boolean").equals(op.get("datatype"))));
        assertTrue(r.operations().stream().anyMatch(op ->
                "http://example.org/ottr#B".equals(op.get("value_iri")) && op.get("value") == null));
        assertTrue(r.operations().stream().anyMatch(op -> "plain".equals(op.get("value"))
                && op.get("datatype") == null));

        TemplateCompiler.Result bad = compileOttrText(STD_OTTR_PREFIXES
                + "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\nottr:Triple(ex:A, rdfs:label, TRUE) .\n");
        assertFalse(bad.success());
        assertTrue(bad.diagnostics().stream().anyMatch(d -> d.message().contains("TRUE")), bad.diagnostics()::toString);
    }

    @Test
    void typedTemplateParametersRejectArgumentsOfTheWrongKind() {
        String defs = STD_OTTR_PREFIXES + """
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                ex:N[ xsd:integer ?x ] :: { ottr:Triple(ex:A, rdfs:label, ?x) } .
                ex:C[ owl:Class ?c ] :: { ax:SubClassOf(?c, ex:Root) } .
                """;
        TemplateCompiler.Result iriForInteger = compileOttrText(defs + "ex:N(ex:A) .\n");
        assertFalse(iriForInteger.success());
        assertTrue(hasCode(iriForInteger, "ottr_type_mismatch"));

        TemplateCompiler.Result stringForInteger = compileOttrText(defs + "ex:N(\"5\") .\n");
        assertTrue(hasCode(stringForInteger, "ottr_type_mismatch"));

        TemplateCompiler.Result literalForClass = compileOttrText(defs + "ex:C(\"lit\") .\n");
        assertTrue(hasCode(literalForClass, "ottr_type_mismatch"));

        TemplateCompiler.Result ok = compileOttrText(defs + "ex:N(5) .\nex:C(ex:A) .\n");
        assertTrue(ok.success(), () -> ok.diagnostics().toString());
    }

    @Test
    void ottrTemplatesDeclareOnlyWhatTheyExpandToAndDeclarationsAreExplicit() {
        TemplateCompiler.Result implicit = compileOttrText(STD_OTTR_PREFIXES + """
                @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ax:SubClassOf(ex:A, ex:B) .
                o-rdf:Type(ex:rex, ex:Dog) .
                ottr:Triple(ex:C, rdfs:subClassOf, ex:D) .
                ottr:Triple(ex:i, rdf:type, ex:Dog) .
                """);
        assertTrue(implicit.success(), () -> implicit.diagnostics().toString());
        assertTrue(implicit.operations().stream().noneMatch(op -> "declaration".equals(op.get("axiom_type"))),
                implicit.operations().toString());

        TemplateCompiler.Result explicit = compileOttrText(STD_OTTR_PREFIXES + """
                @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ottr:Triple(ex:A, rdf:type, owl:Class) .
                ottr:Triple(ex:p, rdf:type, owl:AnnotationProperty) .
                ottr:Triple(ex:d, rdf:type, rdfs:Datatype) .
                """);
        assertTrue(explicit.success(), () -> explicit.diagnostics().toString());
        for (String kind : new String[] {"class", "annotation_property", "datatype"}) {
            assertTrue(explicit.operations().stream().anyMatch(op -> "declaration".equals(op.get("axiom_type"))
                    && kind.equals(op.get("entity_type"))), kind);
        }
    }

    @Test
    void ottrLanguageTagsAreNormalizedByTheOwlMapping() {
        TemplateCompiler.Result r = compileOttrText(STD_OTTR_PREFIXES + """
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ottr:Triple(ex:A, rdfs:label, "a"@EN-us) .
                ottr:Triple(ex:A, rdfs:label, "b"@zh-hans-cn) .
                """);
        assertTrue(r.success(), () -> r.diagnostics().toString());
        // The expansion keeps RDF-canonical casing (en-US); OWL language tags are case-insensitive and the OWL API
        // normalizes them to lower case.
        assertTrue(r.operations().stream().anyMatch(op -> "en-us".equals(op.get("lang"))));
        assertTrue(r.operations().stream().anyMatch(op -> "zh-hans-cn".equals(op.get("lang"))));
    }

    @Test
    void predicateParameterMustBeDeclaredNonBlank() {
        String head = STD_OTTR_PREFIXES + "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n";
        TemplateCompiler.Result bad = compileOttrText(head
                + "ex:T[ ?x, ?p ] :: { ottr:Triple(?x, ?p, \"v\") } .\nex:T(ex:A, rdfs:label) .\n");
        assertFalse(bad.success());
        assertTrue(hasCode(bad, "ottr_nonblank_mismatch"));

        TemplateCompiler.Result good = compileOttrText(head
                + "ex:T[ ?x, ! ?p ] :: { ottr:Triple(?x, ?p, \"v\") } .\nex:T(ex:A, rdfs:label) .\n");
        assertTrue(good.success(), () -> good.diagnostics().toString());
    }
}
