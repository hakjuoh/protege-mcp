package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class MissingOntologyMetadataSmell implements SmellCheck {

    @Override
    public String id() {
        return "missing_ontology_metadata";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<String> titleProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_TITLE, EntityVocabulary.DC_TITLE,
                EntityVocabulary.RDFS_LABEL, EntityVocabulary.SKOS_PREF_LABEL));
        Set<String> descProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_DESCRIPTION, EntityVocabulary.DC_DESCRIPTION,
                EntityVocabulary.RDFS_COMMENT, EntityVocabulary.SKOS_DEFINITION));
        Set<String> licenseProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_LICENSE, EntityVocabulary.DCTERMS_RIGHTS,
                EntityVocabulary.DC_RIGHTS));
        for (OWLOntology ont : ctx.closure()) {
            for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                String sf = ap.getIRI().getShortForm();
                if (sf != null) {
                    String lower = sf.toLowerCase(Locale.ROOT);
                    if (lower.contains("license") || lower.contains("rights")) {
                        licenseProps.add(ap.getIRI().toString());
                    }
                }
            }
        }
        boolean hasVersion = ctx.active().getOntologyID().getVersionIRI().isPresent();
        boolean hasTitle = false, hasDesc = false, hasLicense = false;
        for (OWLAnnotation ann : ctx.active().getAnnotations()) {
            String propIri = ann.getProperty().getIRI().toString();
            if (titleProps.contains(propIri)) hasTitle = true;
            if (descProps.contains(propIri)) hasDesc = true;
            if (licenseProps.contains(propIri)) hasLicense = true;
        }
        String ontIri = ctx.active().getOntologyID().getOntologyIRI()
                .transform(IRI::toString).or("(anonymous)");
        List<String> missing = new ArrayList<>();
        if (!hasVersion) missing.add("version_iri");
        if (!hasTitle) missing.add("title");
        if (!hasDesc) missing.add("description");
        if (!hasLicense) missing.add("license");
        List<Map<String, Object>> examples = new ArrayList<>();
        for (String field : missing) {
            if (examples.size() >= ctx.cap()) break;
            examples.add(Map.of("ontology_iri", ontIri, "missing_field", field));
        }
        return SmellCheck.smellCheck("missing_ontology_metadata", "info",
                "Ontology header is missing standard FAIR metadata (versionIRI, title, description, or license).",
                examples);
    }
}
