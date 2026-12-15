package io.github.hakjuoh.protege_mcp.core.qc;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;

/** Partitioned signature of an audited ontology scope for structural and governance QC. */
public final class OwnedSignature {

    public final Set<OWLEntity> all = new LinkedHashSet<>();
    public final Set<OWLClass> classes = new LinkedHashSet<>();
    public final Set<OWLClass> ownedClasses = new LinkedHashSet<>();
    public final Set<OWLObjectProperty> objectProperties = new LinkedHashSet<>();
    public final Set<OWLDataProperty> dataProperties = new LinkedHashSet<>();
    public final Set<OWLEntity> labelBearing = new LinkedHashSet<>();
    public final Set<OWLEntity> labelable = new LinkedHashSet<>();
    public final Set<OWLEntity> definable = new LinkedHashSet<>();
    public final Set<OWLEntity> declaredInClosure = new LinkedHashSet<>();

    private static final Pattern NUMERIC_ID_LOCAL = Pattern.compile("^([A-Za-z]+)_[0-9]+$");

    private OwnedSignature() {
    }

    public static OwnedSignature of(Set<OWLOntology> scope, Set<OWLOntology> closure) {
        OwnedSignature signature = new OwnedSignature();
        scope.forEach(ontology -> signature.all.addAll(OwlDocumentSignature.of(ontology)));
        for (OWLOntology ontology : scope) {
            ontology.getClassesInSignature().stream()
                    .filter(value -> !EntityVocabulary.isReserved(value))
                    .forEach(signature.classes::add);
        }
        Set<OWLEntity> declaredInScope = declarations(scope);
        Set<OWLEntity> declaredInClosure = new LinkedHashSet<>(declaredInScope);
        declaredInClosure.addAll(declarations(closure));
        signature.declaredInClosure.addAll(declaredInClosure);
        Set<OWLOntology> imported = new LinkedHashSet<>(closure);
        imported.removeAll(scope);
        Set<OWLEntity> declaredInImported = imported.isEmpty() ? Set.of() : declarations(imported);
        Set<String> scopeHosts = scopeHosts(scope, declaredInScope);
        Set<String> scopeStems = scopeOntologyStems(scope);
        String dominantClassPrefix = dominantClassPrefix(declaredInScope, signature.classes);
        Set<String> unresolvedPrefixes = unresolvedImportPrefixes(scope, closure);
        boolean hasUnresolvedImport = !unresolvedPrefixes.isEmpty();
        Set<String> scopePrefixes = hasUnresolvedImport ? scopeOntologyPrefixes(scope) : Set.of();
        Set<String> localNamespaces = hasUnresolvedImport
                ? localNamespaces(declaredInScope, scope, unresolvedPrefixes, scopePrefixes) : Set.of();
        for (OWLEntity entity : signature.all) {
            if (EntityVocabulary.isReserved(entity)) {
                continue;
            }
            if (entity.isOWLClass() || entity.isOWLObjectProperty() || entity.isOWLDataProperty()
                    || entity.isOWLNamedIndividual()) {
                signature.labelBearing.add(entity);
            }
            String iri = entity.getIRI().toString();
            if (!declaredInScope.contains(entity)) {
                if (declaredInClosure.contains(entity)) {
                    continue;
                }
                if (hasUnresolvedImport && !localNamespaces.contains(namespaceOf(iri))) {
                    continue;
                }
            } else if (!imported.isEmpty()
                    && declaredInImported.contains(entity)
                    && hasOntologyIri(scope)
                    && !belongsToOntologyNamespace(iri, scope)) {
                continue;
            } else if (hasUnresolvedImport
                    && !hasAnnotationInScope(entity, scope)
                    && matchesPrefix(iri, unresolvedPrefixes)
                    && !scopePrefixes.contains(namespaceOf(iri))) {
                continue;
            }
            if (entity.isOWLClass()) {
                signature.ownedClasses.add(entity.asOWLClass());
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLObjectProperty()) {
                signature.objectProperties.add(entity.asOWLObjectProperty());
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLDataProperty()) {
                signature.dataProperties.add(entity.asOWLDataProperty());
                signature.labelable.add(entity);
                signature.definable.add(entity);
            } else if (entity.isOWLNamedIndividual()) {
                signature.labelable.add(entity);
            } else if (entity.isOWLAnnotationProperty()) {
                if (!isExternalAnnotationStub(entity.asOWLAnnotationProperty(),
                        scopeHosts, scopeStems, dominantClassPrefix)) {
                    signature.definable.add(entity);
                }
            }
        }
        return signature;
    }

    private static Set<OWLEntity> declarations(Set<OWLOntology> ontologies) {
        Set<OWLEntity> declared = new LinkedHashSet<>();
        for (OWLOntology ontology : ontologies) {
            for (OWLDeclarationAxiom axiom : ontology.getAxioms(AxiomType.DECLARATION)) {
                declared.add(axiom.getEntity());
            }
        }
        return declared;
    }

    private static Set<String> unresolvedImportPrefixes(Set<OWLOntology> scope, Set<OWLOntology> closure) {
        Set<String> loadedIris = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                loadedIris.add(ontIri.get().toString());
            }
            var verIri = ont.getOntologyID().getVersionIRI();
            if (verIri.isPresent()) {
                loadedIris.add(verIri.get().toString());
            }
        }
        Set<String> unresolved = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLImportsDeclaration decl : ont.getImportsDeclarations()) {
                String raw = decl.getIRI().toString();
                if (!loadedIris.contains(raw)) {
                    unresolved.add(raw);
                    if (!raw.endsWith("/") && !raw.endsWith("#")) {
                        unresolved.add(raw + "/");
                        unresolved.add(raw + "#");
                    }
                }
            }
        }
        return unresolved;
    }

    private static Set<String> scopeOntologyPrefixes(Set<OWLOntology> scope) {
        Set<String> prefixes = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String raw = ontIri.get().toString();
                prefixes.add(namespaceOf(raw));
                if (!raw.endsWith("/") && !raw.endsWith("#")) {
                    prefixes.add(raw + "#");
                    prefixes.add(raw + "/");
                }
            }
        }
        return prefixes;
    }

    private static Set<String> localNamespaces(Set<OWLEntity> declaredInScope, Set<OWLOntology> scope,
            Set<String> unresolvedPrefixes, Set<String> scopePrefixes) {
        Set<String> namespaces = new LinkedHashSet<>(scopePrefixes);
        for (OWLEntity entity : declaredInScope) {
            String iri = entity.getIRI().toString();
            if (hasAnnotationInScope(entity, scope) && !matchesPrefix(iri, unresolvedPrefixes)) {
                namespaces.add(namespaceOf(iri));
            }
        }
        return namespaces;
    }

    private static boolean hasAnnotationInScope(OWLEntity entity, Set<OWLOntology> scope) {
        for (OWLOntology ont : scope) {
            if (!ont.getAnnotationAssertionAxioms(entity.getIRI()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPrefix(String iri, Set<String> prefixes) {
        for (String prefix : prefixes) {
            if (iri.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String namespaceOf(String iri) {
        int cut = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return cut >= 0 ? iri.substring(0, cut + 1) : iri;
    }

    private static Set<String> scopeHosts(Set<OWLOntology> scope, Set<OWLEntity> declaredInScope) {
        Set<String> hosts = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String host = hostOf(ontIri.get().toString());
                if (!host.isEmpty()) {
                    hosts.add(host);
                }
            }
        }
        if (hosts.isEmpty()) {
            for (OWLEntity e : declaredInScope) {
                if (e.isOWLClass() || e.isOWLObjectProperty() || e.isOWLDataProperty()) {
                    String host = hostOf(e.getIRI().toString());
                    if (!host.isEmpty()) {
                        hosts.add(host);
                    }
                }
            }
        }
        return hosts;
    }

    private static Set<String> scopeOntologyStems(Set<OWLOntology> scope) {
        Set<String> stems = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String path = pathOf(ontIri.get().toString());
                int slash = path.lastIndexOf('/');
                String seg = slash >= 0 ? path.substring(slash + 1) : path;
                seg = seg.replaceFirst("\\.(owl|rdf|ttl|ofn|omn|xml)$", "").toLowerCase(Locale.ROOT);
                if (!seg.isEmpty()) {
                    stems.add(seg);
                }
            }
        }
        return stems;
    }

    private static String dominantClassPrefix(Set<OWLEntity> declaredInScope, Set<OWLClass> classes) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        for (OWLEntity e : declaredInScope) {
            if (!e.isOWLClass() || e.isBuiltIn()) continue;
            total++;
            Matcher m = NUMERIC_ID_LOCAL.matcher(localName(e.getIRI().toString()));
            if (m.matches()) {
                counts.merge(m.group(1).toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        if (total < 5) {
            counts.clear();
            total = 0;
            for (OWLClass cls : classes) {
                if (cls.isBuiltIn()) continue;
                total++;
                Matcher m = NUMERIC_ID_LOCAL.matcher(localName(cls.getIRI().toString()));
                if (m.matches()) {
                    counts.merge(m.group(1).toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
            }
        }
        if (total < 5 || counts.isEmpty()) {
            return null;
        }
        String best = null;
        int bestCount = 0;
        for (var entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        return bestCount * 2 >= total ? best : null;
    }

    private static boolean isExternalAnnotationStub(OWLAnnotationProperty ap, Set<String> scopeHosts,
            Set<String> scopeStems, String dominantClassPrefix) {
        String iri = ap.getIRI().toString();
        String host = hostOf(iri);
        if (!scopeHosts.isEmpty() && !host.isEmpty() && !scopeHosts.contains(host)) {
            return true;
        }
        Matcher m = NUMERIC_ID_LOCAL.matcher(localName(iri));
        if (m.matches() && dominantClassPrefix != null) {
            String prefix = m.group(1).toLowerCase(Locale.ROOT);
            if (!prefix.equals(dominantClassPrefix) && !scopeStems.contains(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String hostOf(String iri) {
        try {
            String host = new URI(iri).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String pathOf(String iri) {
        try {
            String path = new URI(iri).getPath();
            return path == null ? "" : path;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean hasOntologyIri(Set<OWLOntology> ontologies) {
        for (OWLOntology ont : ontologies) {
            if (ont.getOntologyID().getOntologyIRI().isPresent()) {
                return true;
            }
        }
        return false;
    }

    private static boolean belongsToOntologyNamespace(String iri, Set<OWLOntology> ontologies) {
        for (OWLOntology ont : ontologies) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String raw = ontIri.get().toString();
                if (raw.endsWith("/") || raw.endsWith("#")) {
                    if (iri.startsWith(raw)) {
                        return true;
                    }
                } else if (iri.startsWith(raw + "#") || iri.startsWith(raw + "/")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String localName(String iri) {
        int cut = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return cut >= 0 ? iri.substring(cut + 1) : iri;
    }
}
