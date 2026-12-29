package io.github.hakjuoh.protege_mcp.core.crate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;

/** Self-contained {@code ro-crate-preview.html} rendered from the same snapshot as the metadata. */
public final class RoCratePreview {

    /** Summary row for one bound non-root ontology module. */
    public record ModuleRow(
            String name,
            String relativePath,
            String ontologyIri,
            String versionIri,
            int axiomCount,
            int logicalAxiomCount,
            int signatureEntityCount,
            String description) {
    }

    private RoCratePreview() {
    }

    public static String render(OntologySnapshot snapshot, CrateMetadataMapping.MappedMetadata mapped,
            ProjectCrateGenerator.Options options) {
        return render(snapshot, mapped, mapped.description(), List.of(), List.of(), List.of(),
                options, List.of(), List.of(), Map.of(), Set.of());
    }

    public static String render(OntologySnapshot snapshot, CrateMetadataMapping.MappedMetadata mapped,
            ProjectCrateGenerator.Options options, List<ProjectCrateGenerator.AttachedFile> attached) {
        return render(snapshot, mapped, mapped.description(), List.of(), List.of(), List.of(),
                options, attached, List.of(), Map.of(), Set.of());
    }

    /** Full preview rendering including license, authors/contributors/publisher, bound modules, import graph, and QC status. */
    public static String render(OntologySnapshot snapshot, CrateMetadataMapping.MappedMetadata mapped,
            String resolvedRootDescription, List<String> authorNames, List<String> contributorNames,
            List<String> publisherNames, ProjectCrateGenerator.Options options,
            List<ProjectCrateGenerator.AttachedFile> attached, List<ModuleRow> boundModules,
            Map<String, List<String>> importEdges, Set<String> boundOntologyIds) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\">\n<title>");
        html.append(esc(mapped.title() != null ? mapped.title() : options.projectId()));
        html.append(" — RO-Crate preview</title>\n<style>");
        html.append("body{font-family:system-ui,sans-serif;margin:2em;color:#111;max-width:1200px}"
                + "table{border-collapse:collapse;margin-bottom:1.2em}"
                + "th,td{border:1px solid #ccc;padding:.35em .6em;text-align:left;vertical-align:top}"
                + "th{background:#f6f6f6}"
                + "code{word-break:break-all}"
                + ".badge{display:inline-block;padding:.15em .5em;border-radius:4px;font-size:.85em;font-weight:600}"
                + ".badge-not-run{background:#fff3cd;color:#664d03}"
                + ".badge-pass{background:#d1e7dd;color:#0f5132}"
                + ".badge-fail{background:#f8d7da;color:#842029}"
                + ".badge-bound{background:#e7f1ff;color:#084298}"
                + ".badge-detached{background:#eee;color:#444}</style>");
        html.append("</head>\n<body>\n<h1>").append(esc(mapped.title() != null ? mapped.title()
                : options.projectId() + " ontology project")).append("</h1>\n");
        if (resolvedRootDescription != null && !resolvedRootDescription.isBlank()) {
            html.append("<p>").append(esc(resolvedRootDescription)).append("</p>\n");
        }
        html.append("<table>\n<tr><th>Ontology IRI</th><td><code>").append(esc(snapshot.ontologyIri())).append("</code></td></tr>\n");
        if (snapshot.versionIri() != null) {
            html.append("<tr><th>Version IRI</th><td><code>").append(esc(snapshot.versionIri())).append("</code></td></tr>\n");
        }
        if (mapped.versionInfo() != null) {
            html.append("<tr><th>Version info</th><td>").append(esc(mapped.versionInfo())).append("</td></tr>\n");
        }
        html.append("<tr><th>Date published</th><td>").append(esc(options.datePublished())).append("</td></tr>\n");
        if (mapped.license() != null) {
            html.append("<tr><th>License</th><td>").append(renderLicense(mapped.license(), mapped.licenseEntity())).append("</td></tr>\n");
        }
        if (mapped.url() != null) {
            html.append("<tr><th>Homepage</th><td><a href=\"").append(esc(mapped.url())).append("\">")
                    .append(esc(mapped.url())).append("</a></td></tr>\n");
        }
        if (!mapped.keywords().isEmpty()) {
            html.append("<tr><th>Keywords</th><td>").append(esc(String.join(", ", mapped.keywords()))).append("</td></tr>\n");
        }
        if (mapped.contactPointEntity() != null) {
            html.append("<tr><th>Contact</th><td>").append(renderContactPoint(mapped.contactPointEntity())).append("</td></tr>\n");
        }
        if (mapped.doiEntity() != null && mapped.doiEntity().get("url") instanceof String doiUrl) {
            String doiVal = mapped.doiEntity().get("value") instanceof String v ? v : doiUrl;
            html.append("<tr><th>DOI</th><td><a href=\"").append(esc(doiUrl)).append("\">")
                    .append(esc(doiVal)).append("</a></td></tr>\n");
        }
        if (!mapped.maintainerEntities().isEmpty()) {
            html.append("<tr><th>Maintainers</th><td>")
                    .append(esc(summarizeList(entityDisplayNames(mapped.maintainerEntities()), 12)))
                    .append("</td></tr>\n");
        }
        if (!mapped.funderEntities().isEmpty()) {
            html.append("<tr><th>Funders</th><td>")
                    .append(esc(summarizeList(entityDisplayNames(mapped.funderEntities()), 12)))
                    .append("</td></tr>\n");
        }
        if (!mapped.citationValues().isEmpty()) {
            html.append("<tr><th>Citations</th><td>")
                    .append(renderCitations(mapped.citationValues(), mapped.citationEntities()))
                    .append("</td></tr>\n");
        }
        if (!mapped.isBasedOn().isEmpty()) {
            html.append("<tr><th>Based on</th><td>")
                    .append(esc(summarizeList(mapped.isBasedOn(), 8))).append("</td></tr>\n");
        }
        if (!mapped.sameAs().isEmpty()) {
            html.append("<tr><th>Same as</th><td>")
                    .append(esc(summarizeList(mapped.sameAs(), 8))).append("</td></tr>\n");
        }
        if (publisherNames != null && !publisherNames.isEmpty()) {
            html.append("<tr><th>Publisher</th><td>").append(esc(String.join(", ", publisherNames))).append("</td></tr>\n");
        }
        if (authorNames != null && !authorNames.isEmpty()) {
            html.append("<tr><th>Authors</th><td>").append(esc(summarizeList(authorNames, 12))).append("</td></tr>\n");
        }
        if (contributorNames != null && !contributorNames.isEmpty()) {
            html.append("<tr><th>Contributors</th><td>").append(esc(summarizeList(contributorNames, 12))).append("</td></tr>\n");
        }
        int totalAxioms = snapshot.axiomCount();
        int totalLogical = snapshot.logicalAxiomCount();
        int totalSignature = snapshot.signatureEntityCount();
        if (boundModules != null && !boundModules.isEmpty()) {
            for (ModuleRow module : boundModules) {
                totalAxioms += module.axiomCount();
                totalLogical += module.logicalAxiomCount();
                totalSignature += module.signatureEntityCount();
            }
            html.append("<tr><th>Project totals (").append(boundModules.size() + 1)
                    .append(" bound modules)</th><td>").append(totalAxioms)
                    .append(" axioms (").append(totalLogical).append(" logical), ")
                    .append(totalSignature).append(" signature entities</td></tr>\n");
            html.append("<tr><th>Root module axioms</th><td>").append(snapshot.axiomCount())
                    .append(" (").append(snapshot.logicalAxiomCount()).append(" logical)</td></tr>\n");
        } else {
            html.append("<tr><th>Axioms</th><td>").append(snapshot.axiomCount())
                    .append(" (").append(snapshot.logicalAxiomCount()).append(" logical)</td></tr>\n");
        }
        html.append("<tr><th>Signature entities</th><td>").append(snapshot.signatureEntityCount()).append("</td></tr>\n");
        html.append("<tr><th>Ontology annotations</th><td>").append(snapshot.ontologyAnnotationCount()).append("</td></tr>\n");
        html.append("<tr><th>Root artifact</th><td><a href=\"").append(esc(options.rootArtifact())).append("\">").append(esc(options.rootArtifact())).append("</a> (attached)</td></tr>\n");
        if (snapshot.qc() == null) {
            html.append("<tr><th>QC Status</th><td><span class=\"badge badge-not-run\">not_run</span> Not yet run (development snapshot)</td></tr>\n");
        } else {
            String badgeClass = "pass".equals(snapshot.qc().gate()) ? "badge-pass" : "badge-fail";
            html.append("<tr><th>QC Status</th><td><span class=\"badge ").append(badgeClass)
                    .append("\">verified (").append(esc(snapshot.qc().gate())).append(")</span></td></tr>\n");
        }
        html.append("</table>\n");

        html.append("<h2>Entity type counts</h2>\n<table><tr><th>Type</th><th>Count</th></tr>\n");
        for (Map.Entry<String, Integer> entry : snapshot.entityTypeCounts().entrySet()) {
            html.append("<tr><td>").append(esc(entry.getKey())).append("</td><td>").append(entry.getValue()).append("</td></tr>\n");
        }
        html.append("</table>\n");

        if (boundModules != null && !boundModules.isEmpty()) {
            html.append("<h2>Bound ontology modules (").append(boundModules.size() + 1)
                    .append(" total)</h2>\n<table><tr><th>Module</th><th>File</th><th>Ontology IRI</th>"
                            + "<th>Version IRI</th><th>Axioms (Logical)</th><th>Signature</th>"
                            + "<th>Description</th></tr>\n");
            html.append("<tr><td>").append(esc(mapped.title() != null ? mapped.title() : options.projectId()))
                    .append(" (root)</td><td><a href=\"").append(esc(options.rootArtifact())).append("\">")
                    .append(esc(options.rootArtifact())).append("</a></td><td><code>")
                    .append(esc(snapshot.ontologyIri())).append("</code></td><td><code>")
                    .append(esc(snapshot.versionIri())).append("</code></td><td>")
                    .append(snapshot.axiomCount()).append(" (").append(snapshot.logicalAxiomCount())
                    .append(")</td><td>").append(snapshot.signatureEntityCount()).append("</td><td>")
                    .append(esc(excerpt(resolvedRootDescription))).append("</td></tr>\n");
            for (ModuleRow module : boundModules) {
                html.append("<tr><td>").append(esc(module.name())).append("</td><td>");
                if (module.relativePath() != null) {
                    html.append("<a href=\"").append(esc(module.relativePath())).append("\">")
                            .append(esc(module.relativePath())).append("</a>");
                }
                html.append("</td><td><code>").append(esc(module.ontologyIri()))
                        .append("</code></td><td><code>").append(esc(module.versionIri()))
                        .append("</code></td><td>").append(module.axiomCount()).append(" (")
                        .append(module.logicalAxiomCount()).append(")</td><td>")
                        .append(module.signatureEntityCount()).append("</td><td>")
                        .append(esc(excerpt(module.description()))).append("</td></tr>\n");
            }
            html.append("<tr><th colspan=\"4\">Total across bound modules</th><th>")
                    .append(totalAxioms).append(" (").append(totalLogical).append(")</th><th>")
                    .append(totalSignature).append("</th><th></th></tr>\n</table>\n");
        }

        if (importEdges != null && !importEdges.isEmpty()) {
            html.append("<h2>Module import graph</h2>\n<table><tr><th>Source Ontology</th>"
                    + "<th>Imported Ontology</th><th>Scope</th></tr>\n");
            for (Map.Entry<String, List<String>> edge : importEdges.entrySet()) {
                for (String target : edge.getValue()) {
                    boolean isBound = boundOntologyIds != null && boundOntologyIds.contains(target);
                    html.append("<tr><td><code>").append(esc(edge.getKey()))
                            .append("</code></td><td><code>").append(esc(target))
                            .append("</code></td><td><span class=\"badge ")
                            .append(isBound ? "badge-bound\">bound" : "badge-detached\">detached")
                            .append("</span></td></tr>\n");
                }
            }
            html.append("</table>\n");
        }

        html.append("<h2>Imports closure (detached)</h2>\n<table><tr><th>Ontology IRI</th><th>Version IRI</th><th>Role</th><th>Depth</th></tr>\n");
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if ("root".equals(row.role())) {
                continue;
            }
            if (boundOntologyIds != null && row.ontologyIri() != null
                    && boundOntologyIds.contains(row.ontologyIri())) {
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

        html.append("<h2>QC verification</h2>\n");
        if (snapshot.qc() == null) {
            html.append("<p><span class=\"badge badge-not-run\">not_run</span> "
                    + "QC has not been executed on this snapshot.</p>\n");
        } else {
            html.append("<table>\n<tr><th>Status</th><td>verified</td></tr>\n");
            html.append("<tr><th>Gate</th><td>").append(esc(snapshot.qc().gate())).append("</td></tr>\n");
            if (snapshot.qc().reasoner() != null) {
                html.append("<tr><th>Reasoner</th><td>").append(esc(snapshot.qc().reasoner())).append("</td></tr>\n");
            }
            html.append("<tr><th>Stages</th><td>").append(snapshot.qc().stagesRan()).append(" ran, ")
                    .append(snapshot.qc().stagesSkipped()).append(" skipped, ")
                    .append(snapshot.qc().findingCount()).append(" findings</td></tr>\n");
            if (snapshot.qc().semanticFingerprint() != null) {
                html.append("<tr><th>Semantic fingerprint</th><td><code>")
                        .append(esc(snapshot.qc().semanticFingerprint())).append("</code></td></tr>\n");
            }
            html.append("</table>\n");
            if (!snapshot.qc().stages().isEmpty()) {
                html.append("<table><tr><th>Stage</th><th>Status</th><th>Findings</th><th>Message</th></tr>\n");
                for (OntologySnapshot.QcEvidence.StageEvidence stage : snapshot.qc().stages()) {
                    html.append("<tr><td>").append(esc(stage.stage())).append("</td><td>")
                            .append(esc(stage.status())).append("</td><td>")
                            .append(stage.findingCount()).append("</td><td>")
                            .append(esc(stage.message())).append("</td></tr>\n");
                }
                html.append("</table>\n");
            }
        }
        html.append("<p><a href=\"").append(esc(ProjectCrateGenerator.PREVIEW_FILE)).append("\">This preview</a> — generated by protege-mcp.</p>\n</body>\n</html>\n");
        return html.toString();
    }

    private static String renderLicense(Object license, Map<String, Object> licenseEntity) {
        if (license instanceof Map<?, ?> map && map.get("@id") instanceof String id) {
            String entityName = licenseEntity != null && licenseEntity.get("name") instanceof String n
                    && !n.isBlank() ? n : null;
            String spdx = licenseEntity != null && licenseEntity.get("identifier") instanceof String i
                    && !i.isBlank() ? i : null;
            String label = entityName != null ? entityName
                    : (map.get("name") instanceof String n && !n.isBlank() ? n : id);
            if (spdx != null && !label.contains(spdx)) {
                label = label + " (" + spdx + ")";
            }
            if (id.startsWith("http://") || id.startsWith("https://")) {
                return "<a href=\"" + esc(id) + "\">" + esc(label) + "</a>";
            }
            return "<code>" + esc(label) + "</code>";
        }
        return esc(license);
    }

    private static String renderContactPoint(Map<String, Object> contact) {
        String name = contact.get("name") instanceof String n && !n.isBlank() ? n : null;
        String email = contact.get("email") instanceof String e && !e.isBlank() ? e : null;
        String url = contact.get("url") instanceof String u && !u.isBlank() ? u : null;
        if (email != null) {
            String label = name != null && !name.equals(email) ? name + " (" + email + ")" : email;
            return "<a href=\"mailto:" + esc(email) + "\">" + esc(label) + "</a>";
        }
        if (url != null) {
            return "<a href=\"" + esc(url) + "\">" + esc(name != null ? name : url) + "</a>";
        }
        return esc(name != null ? name : contact.get("@id"));
    }

    private static List<String> entityDisplayNames(List<Map<String, Object>> entities) {
        List<String> names = new java.util.ArrayList<>();
        for (Map<String, Object> entity : entities) {
            Object name = entity.get("name");
            Object id = entity.get("@id");
            if (name instanceof String s && !s.isBlank()) {
                names.add(s);
            } else if (id instanceof String s && !s.isBlank()) {
                names.add(s);
            }
        }
        return names;
    }

    private static String renderCitations(List<Object> values, List<Map<String, Object>> entities) {
        Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
        for (Map<String, Object> entity : entities) {
            byId.put(String.valueOf(entity.get("@id")), entity);
        }
        List<String> parts = new java.util.ArrayList<>();
        for (Object value : values) {
            if (value instanceof Map<?, ?> ref && ref.get("@id") instanceof String id) {
                Map<String, Object> ent = byId.get(id);
                String label = ent != null && ent.get("name") instanceof String n && !n.isBlank() ? n : id;
                String href = ent != null && ent.get("url") instanceof String u ? u
                        : (id.startsWith("http://") || id.startsWith("https://") ? id : null);
                parts.add(href != null
                        ? "<a href=\"" + esc(href) + "\">" + esc(label) + "</a>"
                        : esc(label));
            } else {
                parts.add(esc(value));
            }
        }
        return String.join("; ", parts);
    }

    private static String summarizeList(List<String> items, int maxShown) {
        if (items.size() <= maxShown) {
            return String.join(", ", items);
        }
        return String.join(", ", items.subList(0, maxShown))
                + " (+ " + (items.size() - maxShown) + " more)";
    }

    private static String excerpt(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 160 ? normalized : normalized.substring(0, 157) + "...";
    }

    /**
     * Universal, self-contained HTML preview renderer for any {@link RoCrateDocument}, regardless
     * of domain or profile (workflows, ISA/ARC, TRE/Five Safes, imaging, archives, or ontologies).
     */
    public static String renderDocument(RoCrateDocument document) {
        if (document == null) {
            throw new IllegalArgumentException("document must not be null");
        }
        Map<String, Object> root = document.root() != null ? document.root() : Map.of();
        String title = root.get("name") instanceof String s && !s.isBlank()
                ? s : document.rootId();
        String description = root.get("description") instanceof String s ? s : null;

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\">\n<title>")
                .append(esc(title)).append(" — RO-Crate preview</title>\n<style>")
                .append("body{font-family:system-ui,sans-serif;margin:2em;color:#111;max-width:1200px}"
                        + "table{border-collapse:collapse;margin-bottom:1.2em;width:100%}"
                        + "th,td{border:1px solid #ccc;padding:.35em .6em;text-align:left;vertical-align:top}"
                        + "th{background:#f6f6f6;white-space:nowrap}"
                        + "code{word-break:break-all}"
                        + ".badge{display:inline-block;padding:.15em .45em;border-radius:4px;font-size:.82em;background:#e7f1ff;color:#084298;margin-right:.25em}")
                .append("</style>\n</head>\n<body>\n<h1>").append(esc(title)).append("</h1>\n");
        if (description != null && !description.isBlank()) {
            html.append("<p>").append(esc(description)).append("</p>\n");
        }

        // Root metadata table
        html.append("<h2>Root Dataset</h2>\n<table>\n");
        html.append("<tr><th>Root @id</th><td><code>").append(esc(document.rootId())).append("</code></td></tr>\n");
        html.append("<tr><th>@type</th><td>").append(esc(String.join(", ", RoCrateDocument.typesOf(root)))).append("</td></tr>\n");
        html.append("<tr><th>RO-Crate version</th><td>").append(esc(document.version().version())).append("</td></tr>\n");
        appendOptionalRow(html, "Date published", root.get("datePublished"), document);
        appendOptionalRow(html, "Version", root.get("version"), document);
        appendOptionalRow(html, "License", root.get("license"), document);
        appendOptionalRow(html, "Author / Creator", root.get("author") != null ? root.get("author") : root.get("creator"), document);
        appendOptionalRow(html, "Publisher", root.get("publisher"), document);
        appendOptionalRow(html, "Keywords", root.get("keywords"), document);
        appendOptionalRow(html, "Main entity", root.get("mainEntity"), document);
        List<String> profiles = document.declaredProfiles();
        if (!profiles.isEmpty()) {
            html.append("<tr><th>Profiles (conformsTo)</th><td>");
            for (String p : profiles) {
                Map<String, Object> pe = document.entity(p);
                String label = pe != null && pe.get("name") instanceof String n && !n.isBlank() ? n : p;
                html.append("<span class=\"badge\">").append(esc(label)).append("</span> <code>")
                        .append(esc(p)).append("</code><br>");
            }
            html.append("</td></tr>\n");
        }
        html.append("</table>\n");

        // Categorize remaining @graph entities
        List<Map<String, Object>> dataEntities = new ArrayList<>();
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> ontologies = new ArrayList<>();
        List<Map<String, Object>> contextual = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : document.entities().entrySet()) {
            String id = entry.getKey();
            if (id.equals(document.descriptorId()) || id.equals(document.rootId())) {
                continue;
            }
            Map<String, Object> entity = entry.getValue();
            List<String> types = RoCrateDocument.typesOf(entity);
            if (entity.containsKey(RoCrateOntologyExtension.AXIOM_COUNT_KEY)
                    || RoCrateDocument.refIds(entity.get("conformsTo")).stream()
                            .anyMatch(c -> c.contains("owl2"))) {
                ontologies.add(entity);
            } else if (types.stream().anyMatch(t -> t.endsWith("Action"))) {
                actions.add(entity);
            } else if (types.contains("File") || types.contains("Dataset")
                    || types.contains("ComputationalWorkflow") || types.contains("SoftwareSourceCode")) {
                dataEntities.add(entity);
            } else {
                contextual.add(entity);
            }
        }

        if (!dataEntities.isEmpty()) {
            html.append("<h2>Data Entities (").append(dataEntities.size()).append(")</h2>\n")
                    .append("<table><tr><th>@id</th><th>@type</th><th>Format</th><th>Size</th><th>Description</th></tr>\n");
            int limit = Math.min(dataEntities.size(), 250);
            for (int i = 0; i < limit; i++) {
                Map<String, Object> e = dataEntities.get(i);
                html.append("<tr><td><code>").append(esc(e.get("@id"))).append("</code></td><td>")
                        .append(esc(String.join(", ", RoCrateDocument.typesOf(e)))).append("</td><td>")
                        .append(esc(e.get("encodingFormat"))).append("</td><td>")
                        .append(esc(e.get("contentSize"))).append("</td><td>")
                        .append(esc(excerpt(e.get("description") instanceof String d ? d
                                : (e.get("name") instanceof String n ? n : ""))))
                        .append("</td></tr>\n");
            }
            html.append("</table>\n");
        }

        if (!ontologies.isEmpty()) {
            html.append("<h2>Ontologies (").append(ontologies.size()).append(")</h2>\n")
                    .append("<table><tr><th>@id</th><th>Name</th><th>Axioms</th><th>Logical</th><th>QC Status</th></tr>\n");
            for (Map<String, Object> o : ontologies) {
                html.append("<tr><td><code>").append(esc(o.get("@id"))).append("</code></td><td>")
                        .append(esc(o.get("name"))).append("</td><td>")
                        .append(esc(o.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY))).append("</td><td>")
                        .append(esc(o.get(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY))).append("</td><td>")
                        .append(esc(o.get(RoCrateOntologyExtension.QC_STATUS_KEY))).append("</td></tr>\n");
            }
            html.append("</table>\n");
        }

        if (!actions.isEmpty()) {
            html.append("<h2>Actions &amp; Provenance (").append(actions.size()).append(")</h2>\n")
                    .append("<table><tr><th>@id</th><th>@type</th><th>Name</th><th>Status</th><th>End Time</th></tr>\n");
            int limit = Math.min(actions.size(), 100);
            for (int i = 0; i < limit; i++) {
                Map<String, Object> a = actions.get(i);
                html.append("<tr><td><code>").append(esc(a.get("@id"))).append("</code></td><td>")
                        .append(esc(String.join(", ", RoCrateDocument.typesOf(a)))).append("</td><td>")
                        .append(esc(a.get("name"))).append("</td><td>")
                        .append(esc(a.get("actionStatus"))).append("</td><td>")
                        .append(esc(a.get("endTime"))).append("</td></tr>\n");
            }
            html.append("</table>\n");
        }

        if (!contextual.isEmpty()) {
            html.append("<h2>Contextual Entities (").append(contextual.size()).append(")</h2>\n")
                    .append("<table><tr><th>@id</th><th>@type</th><th>Name</th></tr>\n");
            int limit = Math.min(contextual.size(), 250);
            for (int i = 0; i < limit; i++) {
                Map<String, Object> c = contextual.get(i);
                html.append("<tr><td><code>").append(esc(c.get("@id"))).append("</code></td><td>")
                        .append(esc(String.join(", ", RoCrateDocument.typesOf(c)))).append("</td><td>")
                        .append(esc(c.get("name"))).append("</td></tr>\n");
            }
            html.append("</table>\n");
        }

        html.append("</body>\n</html>\n");
        return html.toString();
    }

    private static void appendOptionalRow(StringBuilder html, String label, Object value,
            RoCrateDocument doc) {
        if (value == null) {
            return;
        }
        String rendered = formatDisplayValue(value, doc);
        if (!rendered.isBlank()) {
            html.append("<tr><th>").append(esc(label)).append("</th><td>")
                    .append(esc(rendered)).append("</td></tr>\n");
        }
    }

    private static String formatDisplayValue(Object value, RoCrateDocument doc) {
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof Map<?, ?> map && map.get("@id") instanceof String id) {
            Map<String, Object> target = doc.entity(id);
            if (target != null && target.get("name") instanceof String n && !n.isBlank()) {
                return n + " (" + id + ")";
            }
            return id;
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                String formatted = formatDisplayValue(item, doc);
                if (!formatted.isBlank()) {
                    parts.add(formatted);
                }
            }
            return summarizeList(parts, 12);
        }
        return String.valueOf(value);
    }

    static String esc(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
