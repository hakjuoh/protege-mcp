package io.github.hakjuoh.protege_mcp.core.owl;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.SetOntologyID;
import org.semanticweb.owlapi.util.OWLEntityRenamer;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.BatchRenameResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.ConvertIrisConfig;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.IdGenerator;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.MatchTarget;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.OntologyIdChangeResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.RenameEntityResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.RenameMapping;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.WordSeparator;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Deterministic planners for entity renaming, batch search-replace renaming, IRI-to-label
 * conversion, and ontology IRI/version updates.
 */
final class OntologyRenameRefactorer {

    private static final Pattern CAMEL_BOUNDARY_1 = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");
    private static final Pattern CAMEL_BOUNDARY_2 = Pattern.compile("(?<=[A-Z])(?=[A-Z][a-z])");
    private static final Pattern DEFAULT_OPAQUE_ID = Pattern.compile("^[A-Za-z][A-Za-z0-9]*[_:-]\\d{4,}$");
    private static final Pattern COMPACT_ZERO_OPAQUE_ID = Pattern.compile("^[A-Za-z]{1,8}0\\d{3,}$");
    private static final Pattern COMPACT_LONG_OPAQUE_ID = Pattern.compile("^[A-Za-z]{1,6}\\d{5,}$");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^(?:[A-Za-z][A-Za-z0-9]*[_:-])?[0-9a-fA-F]{8}[_-][0-9a-fA-F]{4}[_-]"
                    + "[0-9a-fA-F]{4}[_-][0-9a-fA-F]{4}[_-][0-9a-fA-F]{12}$");

    private OntologyRenameRefactorer() {
    }

    static RenameEntityResult planRenameEntity(
            OWLOntologyManager om,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            IRI oldIri,
            IRI newIri) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(oldIri, "oldIri");
        Objects.requireNonNull(newIri, "newIri");
        if (oldIri.equals(newIri)) {
            throw new IllegalArgumentException("The entity already has IRI <" + newIri + ">.");
        }
        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = renamer.changeIRI(oldIri, newIri);
        boolean collision = false;
        if (collisionScope != null) {
            for (OWLOntology o : collisionScope) {
                if (o.containsEntityInSignature(newIri)) {
                    collision = true;
                    break;
                }
            }
        }
        return new RenameEntityResult(
                List.copyOf(changes), collision, OntologyRefactorSupport.affectedOntologyLabels(changes));
    }

    static BatchRenameResult planSearchReplaceRename(
            OWLOntologyManager om,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            String find,
            String replace,
            boolean regex,
            MatchTarget matchTarget,
            Set<EntityType<?>> entityTypes,
            String namespaceFilter) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(targets, "targets");
        if (find == null || find.isEmpty()) {
            throw new IllegalArgumentException("'find' must be non-empty.");
        }
        String replacement = replace == null ? "" : replace;
        MatchTarget targetMode = matchTarget == null ? MatchTarget.IRI : matchTarget;
        Pattern compiled = null;
        if (regex) {
            try {
                compiled = Pattern.compile(find);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("Invalid regular expression in 'find': " + e.getMessage());
            }
        }

        List<OWLEntity> candidates = collectFilteredEntities(targets, entityTypes, namespaceFilter);
        Map<IRI, IRI> iriMap = new LinkedHashMap<>();
        Map<OWLEntity, IRI> entityRenameMap = new LinkedHashMap<>();
        Set<IRI> signatureIris = collectSignatureIris(collisionScope != null ? collisionScope : targets);

        for (OWLEntity entity : candidates) {
            IRI oldIri = entity.getIRI();
            IRI mapped = iriMap.get(oldIri);
            if (mapped == null && !iriMap.containsKey(oldIri)) {
                String oldStr = oldIri.toString();
                String newStr;
                if (targetMode == MatchTarget.LOCAL_NAME) {
                    int split = splitIndex(oldStr);
                    String prefix = split >= 0 ? oldStr.substring(0, split + 1) : "";
                    String local = split >= 0 ? oldStr.substring(split + 1) : oldStr;
                    String updatedLocal = regex
                            ? compiled.matcher(local).replaceAll(replacement)
                            : local.replace(find, replacement);
                    newStr = prefix + updatedLocal;
                } else {
                    newStr = regex
                            ? compiled.matcher(oldStr).replaceAll(replacement)
                            : oldStr.replace(find, replacement);
                }
                if (newStr.equals(oldStr)) {
                    iriMap.put(oldIri, null);
                    continue;
                }
                IRI newIri = validateAbsoluteIri(newStr, oldStr);
                iriMap.put(oldIri, newIri);
                mapped = newIri;
            }
            if (mapped != null) {
                entityRenameMap.put(entity, mapped);
            }
        }

        if (entityRenameMap.isEmpty()) {
            return new BatchRenameResult(List.of(), List.of(), List.of(), List.of(), 0);
        }

        Set<String> collisions = new TreeSet<>();
        Map<IRI, Set<IRI>> reverseTargets = new LinkedHashMap<>();
        List<RenameMapping> mappings = new ArrayList<>();
        for (Map.Entry<IRI, IRI> entry : iriMap.entrySet()) {
            IRI oldIri = entry.getKey();
            IRI newIri = entry.getValue();
            if (newIri == null) {
                continue;
            }
            mappings.add(new RenameMapping(oldIri.toString(), newIri.toString(), null));
            reverseTargets.computeIfAbsent(newIri, k -> new LinkedHashSet<>()).add(oldIri);
            // iriMap also holds candidates whose IRI is unchanged (null value): only an entity that is itself
            // renamed away (non-null) frees its IRI, so an unchanged candidate at newIri is a real merge.
            if (signatureIris.contains(newIri) && iriMap.get(newIri) == null) {
                collisions.add(newIri + " (already exists in signature; rename merges with existing entity)");
            }
        }
        for (Map.Entry<IRI, Set<IRI>> entry : reverseTargets.entrySet()) {
            if (entry.getValue().size() > 1) {
                collisions.add(entry.getKey() + " (multiple entities map to the same target IRI)");
            }
        }

        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = renamer.changeIRI(entityRenameMap);
        return new BatchRenameResult(
                List.copyOf(changes),
                List.copyOf(mappings),
                List.copyOf(collisions),
                OntologyRefactorSupport.affectedOntologyLabels(changes),
                0);
    }

    static BatchRenameResult planConvertIrisToLabels(
            OWLOntologyManager om,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            ConvertIrisConfig config) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(config, "config");

        String prefix = config.idPrefix();
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("'id_prefix' is required for mode=iris_to_labels.");
        }
        validateAbsoluteIri(prefix, prefix);
        String token = config.idPrefixToken() == null ? "" : config.idPrefixToken();
        IdGenerator generator = config.idGenerator() == null ? IdGenerator.SEQUENTIAL : config.idGenerator();
        long counter = Math.max(1L, config.idStart());
        int digits = Math.max(0, config.idDigits());
        OWLAnnotationProperty labelProp = config.labelProperty() == null ? df.getRDFSLabel() : config.labelProperty();
        WordSeparator sep = config.wordSeparator() == null ? WordSeparator.SPACE : config.wordSeparator();
        Pattern tokenOpaquePattern = token.isEmpty()
                ? null
                : Pattern.compile("^" + Pattern.quote(token) + "\\d{2,}$");

        List<OWLEntity> candidates = collectFilteredEntities(targets, config.entityTypes(), config.namespaceFilter());
        Map<IRI, List<OWLEntity>> byIri = new LinkedHashMap<>();
        for (OWLEntity e : candidates) {
            byIri.computeIfAbsent(e.getIRI(), k -> new ArrayList<>()).add(e);
        }

        Set<IRI> usedIris = new LinkedHashSet<>(
                collectSignatureIris(collisionScope != null ? collisionScope : targets));
        Map<OWLEntity, IRI> renameMap = new LinkedHashMap<>();
        List<RenameMapping> mappings = new ArrayList<>();
        Map<IRI, String> newIriToLabel = new LinkedHashMap<>();
        Map<IRI, Set<OWLOntology>> newIriToTargetOntologies = new LinkedHashMap<>();
        int skipped = 0;

        boolean hasNamespaceFilter = config.namespaceFilter() != null && !config.namespaceFilter().isBlank();
        Set<String> scopeHosts = hasNamespaceFilter ? Set.of() : computeScopeHosts(targets);
        for (Map.Entry<IRI, List<OWLEntity>> entry : byIri.entrySet()) {
            IRI oldIri = entry.getKey();
            if (!hasNamespaceFilter && isExternalOrReserved(entry.getValue(), scopeHosts)) {
                skipped++;
                continue;
            }
            // Without an explicit namespace_filter only terms the target ontologies DECLARE are renamed: an
            // entity that is merely referenced (prov:Activity under SubClassOf, an imported upper-ontology
            // class) belongs to someone else, and renaming it would cut the active ontology off from its
            // definition and leave an orphan IRI.
            if (!hasNamespaceFilter && !isDeclaredIn(entry.getValue(), targets)) {
                skipped++;
                continue;
            }
            String local = localName(oldIri);
            if (local.isBlank()) {
                skipped++;
                continue;
            }
            if (!config.includeAlreadyOpaque() && isAlreadyOpaque(local, tokenOpaquePattern)) {
                skipped++;
                continue;
            }
            boolean addLabels = config.addLabels();
            String label = addLabels ? localNameToLabel(local, sep) : null;
            if (addLabels && (label == null || label.isBlank())) {
                skipped++;
                continue;
            }
            IRI newIri;
            if (generator == IdGenerator.UUID) {
                // Deterministic per old IRI (a name-based UUID, salted only on a collision) so the previewed
                // mapping, the cached change set a commit applies, the post-commit signals and every rebase
                // agree; random UUIDs made each planning run mint different IRIs.
                int attempt = 0;
                do {
                    String seed = oldIri + (attempt == 0 ? "" : "#" + attempt);
                    newIri = IRI.create(prefix + token
                            + UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)));
                    attempt++;
                } while (!usedIris.add(newIri));
            } else {
                do {
                    String num = digits > 0
                            ? String.format(Locale.ROOT, "%0" + digits + "d", counter++)
                            : Long.toString(counter++);
                    newIri = IRI.create(prefix + token + num);
                } while (!usedIris.add(newIri));
            }

            List<OWLEntity> group = entry.getValue();
            for (OWLEntity entity : group) {
                renameMap.put(entity, newIri);
            }
            mappings.add(new RenameMapping(oldIri.toString(), newIri.toString(), label));

            if (addLabels) {
                boolean alreadyLabeled = config.skipIfLabeled() && hasAnnotation(targets, oldIri, labelProp);
                if (!alreadyLabeled) {
                    newIriToLabel.put(newIri, label);
                    Set<OWLOntology> labelTargets = new LinkedHashSet<>();
                    for (OWLOntology ont : targets) {
                        for (OWLEntity entity : group) {
                            if (ont.isDeclared(entity)) {
                                labelTargets.add(ont);
                            }
                        }
                    }
                    if (labelTargets.isEmpty()) {
                        for (OWLOntology ont : targets) {
                            if (ont.containsEntityInSignature(oldIri)) {
                                labelTargets.add(ont);
                                break;
                            }
                        }
                    }
                    newIriToTargetOntologies.put(newIri, labelTargets);
                }
            }
        }

        if (renameMap.isEmpty()) {
            return new BatchRenameResult(List.of(), List.of(), List.of(), List.of(), skipped);
        }

        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = new ArrayList<>(renamer.changeIRI(renameMap));
        boolean needsPropDecl = !labelProp.isBuiltIn()
                && !OntologyRefactorSupport.isDeclaredAnywhere(targets, labelProp);
        boolean propDeclared = !needsPropDecl;

        for (Map.Entry<IRI, String> entry : newIriToLabel.entrySet()) {
            IRI newIri = entry.getKey();
            OWLLiteral lit = (config.lang() == null || config.lang().isBlank())
                    ? df.getOWLLiteral(entry.getValue())
                    : df.getOWLLiteral(entry.getValue(), config.lang());
            OWLAnnotationAssertionAxiom ax = df.getOWLAnnotationAssertionAxiom(labelProp, newIri, lit);
            for (OWLOntology ont : newIriToTargetOntologies.getOrDefault(newIri, Set.of())) {
                if (!propDeclared) {
                    changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(labelProp)));
                    propDeclared = true;
                }
                changes.add(new AddAxiom(ont, ax));
            }
        }

        return new BatchRenameResult(
                List.copyOf(changes),
                List.copyOf(mappings),
                List.of(),
                OntologyRefactorSupport.affectedOntologyLabels(changes),
                skipped);
    }

    static OntologyIdChangeResult planChangeOntologyId(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology target,
            Set<OWLOntology> entityScope,
            Set<OWLOntology> allLoaded,
            OWLOntologyID newId,
            boolean updateEntityIris,
            boolean updateImports) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(newId, "newId");

        OWLOntologyID oldId = target.getOntologyID();
        List<OWLOntologyChange> changes = new ArrayList<>();
        if (!oldId.equals(newId)) {
            changes.add(new SetOntologyID(target, newId));
        }

        int entityRenameCount = 0;
        List<RenameMapping> entitySamples = new ArrayList<>();
        if (updateEntityIris
                && oldId.getOntologyIRI().isPresent()
                && newId.getOntologyIRI().isPresent()) {
            String oldOntIri = oldId.getOntologyIRI().get().toString();
            String newOntIri = newId.getOntologyIRI().get().toString();
            String oldBase = stripTrailingSeparator(oldOntIri);
            String newBase = stripTrailingSeparator(newOntIri);
            if (!oldBase.equals(newBase)) {
                Set<OWLOntology> scope = (entityScope == null || entityScope.isEmpty())
                        ? Collections.singleton(target) : entityScope;
                Map<OWLEntity, IRI> renameMap = new LinkedHashMap<>();
                Set<IRI> seen = new LinkedHashSet<>();
                for (OWLEntity entity : collectFilteredEntities(scope, Set.of(), null)) {
                    IRI oldEntityIri = entity.getIRI();
                    String s = oldEntityIri.toString();
                    String suffix = matchBaseSuffix(s, oldBase);
                    if (suffix != null) {
                        IRI newEntityIri = IRI.create(newBase + suffix);
                        renameMap.put(entity, newEntityIri);
                        if (seen.add(oldEntityIri)) {
                            entityRenameCount++;
                            if (entitySamples.size() < 20) {
                                entitySamples.add(new RenameMapping(
                                        oldEntityIri.toString(), newEntityIri.toString(), null));
                            }
                        }
                    }
                }
                if (!renameMap.isEmpty()) {
                    changes.addAll(new OWLEntityRenamer(om, scope).changeIRI(renameMap));
                }
            }
        }

        int updatedImports = 0;
        if (updateImports && allLoaded != null) {
            IRI oldOntIri = oldId.getOntologyIRI().orNull();
            IRI newOntIri = newId.getOntologyIRI().orNull();
            IRI oldVerIri = oldId.getVersionIRI().orNull();
            IRI newVerIri = newId.getVersionIRI().orNull();
            for (OWLOntology other : allLoaded) {
                if (other.equals(target)) {
                    continue;
                }
                for (OWLImportsDeclaration decl : new ArrayList<>(other.getImportsDeclarations())) {
                    IRI imported = decl.getIRI();
                    IRI replacement = null;
                    if (oldOntIri != null && imported.equals(oldOntIri)
                            && newOntIri != null && !newOntIri.equals(oldOntIri)) {
                        replacement = newOntIri;
                    } else if (oldVerIri != null && imported.equals(oldVerIri)) {
                        IRI candidate = newVerIri != null ? newVerIri : newOntIri;
                        if (candidate != null && !candidate.equals(oldVerIri)) {
                            replacement = candidate;
                        }
                    }
                    if (replacement != null) {
                        changes.add(new RemoveImport(other, decl));
                        changes.add(new AddImport(other, df.getOWLImportsDeclaration(replacement)));
                        updatedImports++;
                    }
                }
            }
        }

        return new OntologyIdChangeResult(
                List.copyOf(changes),
                entityRenameCount,
                updatedImports,
                List.copyOf(entitySamples),
                OntologyRefactorSupport.affectedOntologyLabels(changes));
    }

    static String localNameToLabel(String local, WordSeparator separator) {
        String decoded = local;
        try {
            decoded = URLDecoder.decode(local, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            decoded = local;
        }
        if (separator == WordSeparator.RAW) {
            return decoded.trim();
        }
        String spaced = decoded.replace('_', ' ').replace('-', ' ');
        spaced = CAMEL_BOUNDARY_1.matcher(spaced).replaceAll(" ");
        spaced = CAMEL_BOUNDARY_2.matcher(spaced).replaceAll(" ");
        return OntologyRefactorSupport.MULTI_SPACE.matcher(spaced).replaceAll(" ").trim();
    }

    private static List<OWLEntity> collectFilteredEntities(
            Set<OWLOntology> targets, Set<EntityType<?>> entityTypes, String namespaceFilter) {
        Set<OWLEntity> entities = new LinkedHashSet<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn()) {
                    continue;
                }
                if (entityTypes != null && !entityTypes.isEmpty() && !entityTypes.contains(e.getEntityType())) {
                    continue;
                }
                if (namespaceFilter != null && !namespaceFilter.isEmpty()
                        && !e.getIRI().toString().startsWith(namespaceFilter)) {
                    continue;
                }
                entities.add(e);
            }
        }
        List<OWLEntity> sorted = new ArrayList<>(entities);
        sorted.sort(Comparator.comparing((OWLEntity e) -> e.getEntityType().getName())
                .thenComparing(e -> e.getIRI().toString()));
        return sorted;
    }

    private static Set<IRI> collectSignatureIris(Set<OWLOntology> ontologies) {
        Set<IRI> iris = new LinkedHashSet<>();
        for (OWLOntology ont : ontologies) {
            for (OWLEntity e : ont.getSignature()) {
                iris.add(e.getIRI());
            }
        }
        return iris;
    }

    private static boolean hasAnnotation(Set<OWLOntology> targets, IRI subject, OWLAnnotationProperty prop) {
        for (OWLOntology ont : targets) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(subject)) {
                if (ax.getProperty().equals(prop)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Set<String> computeScopeHosts(Set<OWLOntology> targets) {
        Set<String> hosts = new LinkedHashSet<>();
        for (OWLOntology ont : targets) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String host = hostOf(ontIri.get().toString());
                if (!host.isEmpty()) {
                    hosts.add(host);
                }
            }
        }
        if (hosts.isEmpty()) {
            for (OWLOntology ont : targets) {
                for (OWLEntity e : ont.getSignature()) {
                    if (e.isBuiltIn()) {
                        continue;
                    }
                    if ((e.isOWLClass() || e.isOWLObjectProperty() || e.isOWLDataProperty())
                            && ont.isDeclared(e)) {
                        String host = hostOf(e.getIRI().toString());
                        if (!host.isEmpty()) {
                            hosts.add(host);
                        }
                    }
                }
            }
        }
        return Set.copyOf(hosts);
    }

    private static boolean isDeclaredIn(List<OWLEntity> group, Set<OWLOntology> targets) {
        for (OWLEntity entity : group) {
            for (OWLOntology ont : targets) {
                if (ont.isDeclared(entity)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isExternalOrReserved(List<OWLEntity> group, Set<String> scopeHosts) {
        boolean allAnnotationProps = !group.isEmpty();
        for (OWLEntity entity : group) {
            if (EntityVocabulary.isReserved(entity)) {
                return true;
            }
            if (!entity.isOWLAnnotationProperty()) {
                allAnnotationProps = false;
            }
        }
        if (allAnnotationProps && !scopeHosts.isEmpty()) {
            String host = hostOf(group.get(0).getIRI().toString());
            if (!host.isEmpty() && !scopeHosts.contains(host)) {
                return true;
            }
        }
        return false;
    }

    private static String hostOf(String iri) {
        try {
            String host = URI.create(iri).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    private static boolean isAlreadyOpaque(String local, Pattern tokenOpaquePattern) {
        if (tokenOpaquePattern != null && tokenOpaquePattern.matcher(local).matches()) {
            return true;
        }
        return DEFAULT_OPAQUE_ID.matcher(local).matches()
                || COMPACT_ZERO_OPAQUE_ID.matcher(local).matches()
                || COMPACT_LONG_OPAQUE_ID.matcher(local).matches()
                || UUID_PATTERN.matcher(local).matches();
    }

    private static String localName(IRI iri) {
        String s = iri.toString();
        int idx = splitIndex(s);
        return idx >= 0 && idx + 1 < s.length() ? s.substring(idx + 1) : "";
    }

    private static int splitIndex(String s) {
        int hash = s.lastIndexOf('#');
        int slash = s.lastIndexOf('/');
        return Math.max(hash, slash);
    }

    private static IRI validateAbsoluteIri(String candidate, String context) {
        if (candidate == null || candidate.isBlank()) {
            throw new IllegalArgumentException("Resulting IRI is blank for '" + context + "'.");
        }
        try {
            URI uri = URI.create(candidate);
            if (!uri.isAbsolute()) {
                throw new IllegalArgumentException("Resulting IRI is not absolute: '" + candidate + "'.");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Resulting IRI is invalid ('" + candidate + "'): "
                    + e.getMessage());
        }
        return IRI.create(candidate);
    }

    private static String stripTrailingSeparator(String iri) {
        if (iri.endsWith("#") || iri.endsWith("/")) {
            return iri.substring(0, iri.length() - 1);
        }
        return iri;
    }

    private static String matchBaseSuffix(String entityIri, String oldBase) {
        if (!entityIri.startsWith(oldBase)) {
            return null;
        }
        String rest = entityIri.substring(oldBase.length());
        if (rest.startsWith("#") || rest.startsWith("/")) {
            return rest;
        }
        return null;
    }
}
