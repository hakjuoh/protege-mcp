package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.qc.ImportGraphAnalysisService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;

/**
 * The single OWLAPI-to-snapshot factory used by live, headless, and CLI crate paths.
 * Counts use the root document's own axioms (active-document scope, via
 * {@link OwlDocumentSignature}) so they agree with {@code summarize_ontology} run without
 * imports; closure rows mirror {@link ImportGraphAnalysisService#analyze}.
 */
public final class OntologySnapshotFactory {

    private OntologySnapshotFactory() {
    }

    /** Snapshot of {@code ontology} with no QC evidence. */
    public static OntologySnapshot snapshot(OWLOntology ontology) {
        return snapshot(ontology, null);
    }

    /** Snapshot of {@code ontology}, embedding QC evidence when {@code qc} is supplied. */
    public static OntologySnapshot snapshot(OWLOntology ontology, ProjectQcReport qc) {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        OWLOntologyID id = ontology.getOntologyID();
        Map<String, Integer> entityTypes = new TreeMap<>();
        for (OWLEntity entity : OwlDocumentSignature.of(ontology)) {
            entityTypes.merge(entity.getEntityType().getName(), 1, Integer::sum);
        }
        List<String> directImports = new ArrayList<>();
        for (OWLImportsDeclaration decl : ontology.getImportsDeclarations()) {
            directImports.add(decl.getIRI().toString());
        }
        directImports.sort(Comparator.naturalOrder());
        List<OntologyAnnotation> annotations = new ArrayList<>();
        for (OWLAnnotation annotation : ontology.getAnnotations()) {
            annotations.add(toAnnotation(annotation));
        }
        annotations.sort(Comparator.comparing(OntologyAnnotation::propertyIri)
                .thenComparing(OntologyAnnotation::literalValue,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OntologyAnnotation::iriValue,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OntologyAnnotation::language,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
        return new OntologySnapshot(
                iriOrNull(id.getOntologyIRI()), iriOrNull(id.getVersionIRI()), id.isAnonymous(),
                ontology.getAxiomCount(), ontology.getLogicalAxiomCount(), entityTypes,
                entityTypes.values().stream().mapToInt(Integer::intValue).sum(),
                ontology.getAnnotations().size(), directImports, closureRows(ontology),
                annotations, qc == null ? null : qcEvidence(qc));
    }

    private static OntologySnapshot.QcEvidence qcEvidence(ProjectQcReport qc) {
        List<OntologySnapshot.QcEvidence.StageEvidence> stages = new ArrayList<>();
        for (var stage : qc.stages()) {
            stages.add(new OntologySnapshot.QcEvidence.StageEvidence(
                    stage.execution().stage(), stage.status().json(), stage.findings().size()));
        }
        return new OntologySnapshot.QcEvidence(
                qc.gate().json(), stages, qc.stagesRan(), qc.stagesSkipped(),
                qc.findings().size(), qc.request().fingerprint().semanticFingerprint(),
                qc.rdfDatasetFingerprint(), qc.request().policyDigest(),
                qc.request().selectedReasoner(), qc.request().fingerprint().releaseStable());
    }

    private static List<ImportedOntologyRow> closureRows(OWLOntology root) {
        OWLOntologyManager manager = root.getOWLOntologyManager();
        Map<String, ImportedOntologyRow> byKey = new LinkedHashMap<>();
        for (var row : ImportGraphAnalysisService.analyze(root).ontologies()) {
            ImportedOntologyRow parsed = new ImportedOntologyRow(
                    string(row.get("ontology_iri")), string(row.get("version_iri")),
                    string(row.get("document_iri")), string(row.get("role")),
                    number(row.get("depth")), true);
            byKey.putIfAbsent(key(parsed), parsed);
        }
        // Unresolved direct imports still describe declared closure members.
        for (OWLImportsDeclaration decl : root.getImportsDeclarations()) {
            String imported = decl.getIRI().toString();
            boolean seen = byKey.values().stream().anyMatch(row ->
                    imported.equals(row.ontologyIri()) || imported.equals(row.versionIri())
                            || imported.equals(row.documentIri()));
            if (!seen) {
                ImportedOntologyRow row = new ImportedOntologyRow(
                        imported, null, null, "direct", 1, false);
                byKey.putIfAbsent(key(row), row);
            }
        }
        List<ImportedOntologyRow> rows = new ArrayList<>(byKey.values());
        rows.sort(Comparator.comparingInt(ImportedOntologyRow::depth)
                .thenComparing(row -> row.ontologyIri() == null ? "" : row.ontologyIri())
                .thenComparing(row -> row.versionIri() == null ? "" : row.versionIri()));
        return rows;
    }

    private static String key(ImportedOntologyRow row) {
        return (row.ontologyIri() == null ? "" : row.ontologyIri()) + "\u0000"
                + (row.versionIri() == null ? "" : row.versionIri()) + "\u0000"
                + (row.documentIri() == null ? "" : row.documentIri());
    }

    private static OntologyAnnotation toAnnotation(OWLAnnotation annotation) {
        String property = annotation.getProperty().getIRI().toString();
        if (annotation.getValue().isLiteral()) {
            var literal = annotation.getValue().asLiteral().get();
            String language = literal.getLang().isEmpty() ? null : literal.getLang();
            String datatype = literal.getDatatype().isRDFPlainLiteral()
                    ? null : literal.getDatatype().getIRI().toString();
            return OntologyAnnotation.literal(property, literal.getLiteral(), language, datatype);
        }
        if (annotation.getValue().isIRI()) {
            return OntologyAnnotation.iri(property, annotation.getValue().asIRI().get().toString());
        }
        // Anonymous-node annotation values carry no crate metadata.
        return OntologyAnnotation.literal(property, "", null, null);
    }

    private static String iriOrNull(com.google.common.base.Optional<IRI> iri) {
        return iri.isPresent() ? iri.get().toString() : null;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int number(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
