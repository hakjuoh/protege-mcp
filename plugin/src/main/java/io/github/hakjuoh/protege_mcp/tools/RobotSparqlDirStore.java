package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The default competency-question convention: a {@code cqs/} folder of {@code *.rq} SPARQL files next to
 * the ontology document — the shape ROBOT / CI pipelines consume, so CQs authored here are portable
 * outside Protégé. Metadata a bare {@code .rq} can't hold lives in leading {@code # key: value} header
 * comments:
 *
 * <pre>
 *   # id: CQ-3
 *   # text: Does every measurement process have a participant?
 *   # type: Validating
 *   # expected: nonEmpty        (default when absent → nonEmpty)
 *   # include_inferred: true
 *   # tags: a, b
 *
 *   SELECT ... WHERE { ... }
 * </pre>
 *
 * <p>An {@code id}/{@code text} fall back to the filename for a headerless ROBOT file. Values awkward in a
 * comment (an EXACT_ROWS declared set) are encoded compactly on the header line; a project needing richer
 * fidelity uses {@code sidecar-manifest}. Reads are bounded to the resolved folder.
 */
final class RobotSparqlDirStore implements CqStore {

    private static final long MAX_CQ_BYTES = 1_048_576L;

    @Override
    public String conventionId() {
        return Cq.CONV_ROBOT;
    }

    @Override
    public boolean isWritable(CqContext ctx) {
        return ctx.documentFolder() != null;
    }

    @Override
    public boolean detect(CqContext ctx) {
        File dir = ctx.cqsDir();
        return dir != null && dir.isDirectory() && rqFiles(dir).length > 0;
    }

    @Override
    public LoadResult load(CqContext ctx) {
        File dir = ctx.cqsDir();
        return loadDirectory(dir);
    }

    /** Read a policy-selected ROBOT CQ directory (already path-confined by the policy loader). */
    static LoadResult loadDirectory(File dir) {
        LoadResult result = new LoadResult();
        if (dir == null || !dir.isDirectory()) {
            return result;
        }
        java.nio.file.Path base;
        try {
            base = dir.toPath().toRealPath();
        } catch (IOException e) {
            return result;
        }
        for (File f : rqFiles(dir)) {
            try {
                // The loader confines the directory, but a .rq INSIDE it could be a symlink pointing
                // outside the project. Fail closed on any entry whose real path escapes the directory,
                // so an external file cannot be read/executed through a confined CQ folder.
                if (!f.toPath().toRealPath().startsWith(base)) {
                    result.skip(f.getName(), "competency-question file resolves outside the cqs directory");
                    continue;
                }
                CompetencyQuestion cq = readCq(f);
                cq.convention = Cq.CONV_ROBOT;
                CompetencyQuestion.validate(cq);
                result.add(cq);
            } catch (RuntimeException | IOException e) {
                result.skip(f.getName(), e.getMessage() == null ? e.getClass().getSimpleName()
                        : e.getMessage());
            }
        }
        return result;
    }

    @Override
    public void upsert(CqContext ctx, CompetencyQuestion cq) {
        File dir = ctx.cqsDir();
        if (dir == null) {
            throw new ToolArgException("The active ontology has no saved file document, so a cqs/ folder "
                    + "cannot be located. Save it first, or use convention=ontology-annotations.");
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new ToolArgException("Could not create the cqs/ folder: " + dir);
        }
        File target = targetFile(dir, cq.id);
        if (!SidecarPaths.isWithin(dir, target)) {
            throw new ToolArgException("Refusing to write outside the cqs/ folder: " + target);
        }
        try {
            Files.write(target.toPath(), render(cq).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ToolArgException("Could not write " + target.getName() + ": " + e.getMessage());
        }
    }

    @Override
    public java.util.Set<String> existingIds(CqContext ctx) {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        File dir = ctx.cqsDir();
        if (dir == null || !dir.isDirectory()) {
            return ids;
        }
        for (File f : rqFiles(dir)) {
            // Both the header id (what targetFile matches on) and the file stem (the fallback id).
            ids.add(stripRq(f.getName()));
            try {
                String headerId = readCq(f).id;
                if (headerId != null) {
                    ids.add(headerId);
                }
            } catch (RuntimeException | IOException unreadable) {
                // the stem above still reserves the name
            }
        }
        return ids;
    }

    /**
     * The file to (over)write for {@code id}, honouring "replace by id": if an existing {@code .rq} already
     * carries this effective id (via its {@code # id:} header, which can differ from the filename stem), it
     * is reused so an update replaces it in place. Otherwise a fresh {@code <sanitizeId>.rq} is used —
     * suffixed to a free name when that stem is already taken by a DIFFERENT id (two ids can sanitise to the
     * same stem, e.g. "CQ 1" and "CQ/1"), so a distinct CQ is never silently clobbered.
     */
    private static File targetFile(File dir, String id) {
        for (File f : rqFiles(dir)) {
            String fileId;
            try {
                fileId = readCq(f).id;
            } catch (RuntimeException | IOException e) {
                fileId = stripRq(f.getName());
            }
            if (id.equals(fileId)) {
                return f;   // replace the existing file that owns this id
            }
        }
        String stem = SidecarPaths.sanitizeId(id);
        File candidate = new File(dir, stem + ".rq");
        for (int n = 2; candidate.exists(); n++) {
            candidate = new File(dir, stem + "-" + n + ".rq");
        }
        return candidate;
    }

    @Override
    public boolean remove(CqContext ctx, String id) {
        File dir = ctx.cqsDir();
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        boolean removed = false;
        for (File f : rqFiles(dir)) {
            String fileId;
            try {
                fileId = readCq(f).id;
            } catch (RuntimeException | IOException e) {
                fileId = stripRq(f.getName());
            }
            if (id.equals(fileId) && f.delete()) {
                removed = true;
            }
        }
        return removed;
    }

    // ------------------------------------------------------------------ file <-> model

    /** Render a CQ to {@code .rq} text: header comments, a blank line, then the query body. */
    static String render(CompetencyQuestion cq) {
        StringBuilder sb = new StringBuilder();
        sb.append("# id: ").append(cq.id).append('\n');
        if (cq.text != null) {
            sb.append("# text: ").append(oneLine(cq.text)).append('\n');
        }
        if (cq.type != null) {
            sb.append("# type: ").append(oneLine(cq.type)).append('\n');
        }
        if (cq.status != null && !"active".equalsIgnoreCase(cq.status)) {
            sb.append("# status: ").append(oneLine(cq.status)).append('\n');
        }
        if (cq.tier != null && !"release".equalsIgnoreCase(cq.tier)) {
            sb.append("# tier: ").append(oneLine(cq.tier)).append('\n');
        }
        if (cq.graphMode != null && !"auto".equalsIgnoreCase(cq.graphMode)) {
            sb.append("# graph_mode: ").append(oneLine(cq.graphMode)).append('\n');
        }
        if (cq.suite != null && !cq.suite.isBlank()) {
            sb.append("# suite: ").append(oneLine(cq.suite)).append('\n');
        }
        if (cq.domain != null && !cq.domain.isBlank()) {
            sb.append("# domain: ").append(oneLine(cq.domain)).append('\n');
        }
        if (cq.queryLang != null && !"sparql".equalsIgnoreCase(cq.queryLang)) {
            sb.append("# query_lang: ").append(oneLine(cq.queryLang)).append('\n');
        }
        sb.append("# expected: ").append(cq.expected.toHeaderString()).append('\n');
        sb.append("# include_inferred: ").append(cq.includeInferred).append('\n');
        if (cq.tags != null && !cq.tags.isEmpty()) {
            sb.append("# tags: ").append(String.join(", ", cq.tags)).append('\n');
        }
        if (cq.sourceDoc != null && !cq.sourceDoc.isBlank()) {
            sb.append("# source_doc: ").append(oneLine(cq.sourceDoc)).append('\n');
        }
        if (cq.stakeholder != null && !cq.stakeholder.isBlank()) {
            sb.append("# stakeholder: ").append(oneLine(cq.stakeholder)).append('\n');
        }
        if (cq.relatedEntities != null && !cq.relatedEntities.isEmpty()) {
            sb.append("# related_entities: ").append(String.join(", ", cq.relatedEntities)).append('\n');
        }
        String body = (cq.query == null || cq.query.trim().isEmpty())
                ? "# (draft query unbound)" : cq.query.trim();
        sb.append('\n').append(body).append('\n');
        return sb.toString();
    }

    /** Parse a {@code .rq} file into a CQ: read leading {@code # key: value} headers, then the body. */
    static CompetencyQuestion readCq(File f) throws IOException {
        java.nio.file.Path path = f.toPath();
        if (!Files.isRegularFile(path)) {
            throw new IOException("CQ path is not a regular file");
        }
        // Enforce the cap DURING the read (a pre-check size can be raced, and a FIFO reports size 0 yet
        // reads unboundedly), rejecting anything larger rather than slurping it whole.
        byte[] data;
        try (java.io.InputStream in = Files.newInputStream(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (out.size() + read > MAX_CQ_BYTES) {
                    throw new IOException("CQ file exceeds " + MAX_CQ_BYTES + " bytes");
                }
                out.write(buffer, 0, read);
            }
            data = out.toByteArray();
        }
        String content = new String(data, StandardCharsets.UTF_8);
        CompetencyQuestion cq = new CompetencyQuestion();
        cq.id = stripRq(f.getName());
        cq.text = null;
        StringBuilder body = new StringBuilder();
        // Metadata is the LEADING comment block only. A '# expected: empty' (or '# status: draft') comment
        // inside the query body must stay part of the query, not overwrite the declared metadata or, when
        // its value is prose, make the whole file fail to load.
        boolean inHeader = true;
        for (String line : content.split("\n", -1)) {
            String trimmed = line.trim();
            if (inHeader && trimmed.startsWith("#")) {
                applyHeader(cq, trimmed.substring(1).trim());
            } else if (inHeader && trimmed.isEmpty()) {
                continue;
            } else {
                inHeader = false;
                body.append(line).append('\n');
            }
        }
        cq.query = body.toString().trim();
        return cq;
    }

    private static void applyHeader(CompetencyQuestion cq, String header) {
        int colon = header.indexOf(':');
        if (colon < 0) {
            return;
        }
        String key = header.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        String value = header.substring(colon + 1).trim();
        switch (key) {
            case "id":
                if (!value.isEmpty()) {
                    cq.id = value;
                }
                break;
            case "text":
                cq.text = value;
                break;
            case "type":
                cq.type = value;
                break;
            case "query_lang":
                if (!value.isEmpty()) {
                    cq.queryLang = value;
                }
                break;
            case "expected":
                cq.expected = Expectation.fromHeaderString(value);
                break;
            case "include_inferred":
                cq.includeInferred = Boolean.parseBoolean(value);
                break;
            case "tags":
                for (String t : value.split(",")) {
                    if (!t.trim().isEmpty()) {
                        cq.tags.add(t.trim());
                    }
                }
                break;
            case "source_doc":
                if (!value.isEmpty()) {
                    cq.sourceDoc = value;
                }
                break;
            case "stakeholder":
                if (!value.isEmpty()) {
                    cq.stakeholder = value;
                }
                break;
            case "related_entities":
                for (String r : value.split(",")) {
                    if (!r.trim().isEmpty()) {
                        cq.relatedEntities.add(r.trim());
                    }
                }
                break;
            case "tier":
                if (!value.isEmpty()) {
                    cq.tier = value;
                }
                break;
            case "graph_mode":
                if (!value.isEmpty()) {
                    cq.graphMode = value;
                }
                break;
            case "suite":
                if (!value.isEmpty()) {
                    cq.suite = value;
                }
                break;
            case "domain":
                if (!value.isEmpty()) {
                    cq.domain = value;
                }
                break;
            case "status":
                if (!value.isEmpty()) {
                    cq.status = value;
                }
                break;
            default:
                break;   // unknown header (e.g. cqs-format) is ignored, not fatal
        }
    }

    private static File[] rqFiles(File dir) {
        File[] files = dir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".rq"));
        if (files == null) {
            return new File[0];
        }
        // Deterministic order so list/run/remove are stable run-to-run.
        List<File> sorted = new ArrayList<>(java.util.Arrays.asList(files));
        sorted.sort(java.util.Comparator.comparing(File::getName));
        return sorted.toArray(new File[0]);
    }

    private static String stripRq(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".rq")
                ? name.substring(0, name.length() - 3) : name;
    }

    private static String oneLine(String s) {
        return s.replace("\r", " ").replace("\n", " ").trim();
    }
}
