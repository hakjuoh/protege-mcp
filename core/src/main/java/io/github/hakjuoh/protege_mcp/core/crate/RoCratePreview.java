package io.github.hakjuoh.protege_mcp.core.crate;

import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;

/** Self-contained {@code ro-crate-preview.html} rendered from the same snapshot as the metadata. */
public final class RoCratePreview {

    private RoCratePreview() {
    }

    public static String render(OntologySnapshot snapshot, CrateMetadataMapping.MappedMetadata mapped,
            ProjectCrateGenerator.Options options) {
        return render(snapshot, mapped, options, List.of());
    }

    /** As {@link #render(OntologySnapshot, CrateMetadataMapping.MappedMetadata, ProjectCrateGenerator.Options)}
     * plus an attached-files section linking every bundled file (reports, diff, …). */
    public static String render(OntologySnapshot snapshot, CrateMetadataMapping.MappedMetadata mapped,
            ProjectCrateGenerator.Options options, List<ProjectCrateGenerator.AttachedFile> attached) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\">\n<title>");
        html.append(esc(mapped.title() != null ? mapped.title() : options.projectId()));
        html.append(" — RO-Crate preview</title>\n<style>");
        html.append("body{font-family:system-ui,sans-serif;margin:2em;color:#111}table{border-collapse:collapse}"
                + "th,td{border:1px solid #ccc;padding:.3em .6em;text-align:left}code{word-break:break-all}</style>");
        html.append("</head>\n<body>\n<h1>").append(esc(mapped.title() != null ? mapped.title()
                : options.projectId() + " ontology project")).append("</h1>\n");
        if (mapped.description() != null) {
            html.append("<p>").append(esc(mapped.description())).append("</p>\n");
        }
        html.append("<table>\n<tr><th>Ontology IRI</th><td><code>").append(esc(snapshot.ontologyIri())).append("</code></td></tr>\n");
        if (snapshot.versionIri() != null) {
            html.append("<tr><th>Version IRI</th><td><code>").append(esc(snapshot.versionIri())).append("</code></td></tr>\n");
        }
        html.append("<tr><th>Axioms</th><td>").append(snapshot.axiomCount())
                .append(" (").append(snapshot.logicalAxiomCount()).append(" logical)</td></tr>\n");
        html.append("<tr><th>Signature entities</th><td>").append(snapshot.signatureEntityCount()).append("</td></tr>\n");
        html.append("<tr><th>Ontology annotations</th><td>").append(snapshot.ontologyAnnotationCount()).append("</td></tr>\n");
        html.append("<tr><th>Root artifact</th><td><a href=\"").append(esc(options.rootArtifact())).append("\">").append(esc(options.rootArtifact())).append("</a> (attached)</td></tr>\n");
        html.append("</table>\n<h2>Entity type counts</h2>\n<table><tr><th>Type</th><th>Count</th></tr>\n");
        for (Map.Entry<String, Integer> entry : snapshot.entityTypeCounts().entrySet()) {
            html.append("<tr><td>").append(esc(entry.getKey())).append("</td><td>").append(entry.getValue()).append("</td></tr>\n");
        }
        html.append("</table>\n<h2>Imports closure (detached)</h2>\n<table><tr><th>Ontology IRI</th><th>Version IRI</th><th>Role</th><th>Depth</th></tr>\n");
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if ("root".equals(row.role())) {
                continue;
            }
            html.append("<tr><td><code>").append(esc(row.ontologyIri())).append("</code></td><td><code>")
                    .append(esc(row.versionIri())).append("</code></td><td>").append(esc(row.role()))
                    .append("</td><td>").append(row.depth()).append("</td></tr>\n");
        }
        html.append("</table>\n");
        if (attached != null && !attached.isEmpty()) {
            html.append("<h2>Attached files</h2>\n<table><tr><th>File</th><th>Media type</th><th>Size</th><th>SHA-256</th></tr>\n");
            for (ProjectCrateGenerator.AttachedFile file : attached) {
                html.append("<tr><td><a href=\"").append(esc(file.path())).append("\">")
                        .append(esc(file.path())).append("</a></td><td>")
                        .append(esc(file.encodingFormat())).append("</td><td>")
                        .append(file.bytes()).append("</td><td><code>")
                        .append(esc(file.sha256())).append("</code></td></tr>\n");
            }
            html.append("</table>\n");
        }
        if (snapshot.qc() != null) {
            html.append("<h2>QC</h2>\n<table>\n<tr><th>Gate</th><td>").append(esc(snapshot.qc().gate())).append("</td></tr>\n");
            html.append("<tr><th>Stages</th><td>").append(snapshot.qc().stagesRan()).append(" ran, ")
                    .append(snapshot.qc().stagesSkipped()).append(" skipped, ")
                    .append(snapshot.qc().findingCount()).append(" findings</td></tr>\n");
            if (snapshot.qc().semanticFingerprint() != null) {
                html.append("<tr><th>Semantic fingerprint</th><td><code>").append(esc(snapshot.qc().semanticFingerprint())).append("</code></td></tr>\n");
            }
            html.append("</table>\n");
        }
        html.append("<p><a href=\"").append(esc(ProjectCrateGenerator.PREVIEW_FILE)).append("\">This preview</a> — generated by protege-mcp.</p>\n</body>\n</html>\n");
        return html.toString();
    }

    static String esc(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
