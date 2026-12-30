package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.profiles.OWLProfileReport;
import org.semanticweb.owlapi.profiles.OWLProfileViolation;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.profiles.violations.UndeclaredEntityViolation;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Shared OWL 2 profile checking, violation attribution, and closure flattening service. */
public final class ProfileQcService {

    private ProfileQcService() {
    }

    public static String normalizeProfile(String raw) {
        return ValidationSupport.normalizeOwlProfile(raw, true);
    }

    public static Profiles profileFor(String normalized) {
        if (normalized == null) {
            return null;
        }
        return switch (normalized) {
            case "DL" -> Profiles.OWL2_DL;
            case "EL" -> Profiles.OWL2_EL;
            case "QL" -> Profiles.OWL2_QL;
            case "RL" -> Profiles.OWL2_RL;
            default -> null;
        };
    }

    public static OWLOntology flatten(OWLOntology source) {
        return flatten(source.getOntologyID(), source.getImportsClosure());
    }

    /**
     * Checks {@code source} against {@code profile} on an isolated flattened closure copy so
     * imported declarations are visible and axiom-less OWLAPI violations never throw.
     */
    public static Set<OWLAxiom> ownedViolatingAxioms(OWLOntology source, Profiles profile) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(profile, "profile");
        OWLOntology flattened = flatten(source);
        OWLProfileReport report = profile.checkOntology(flattened);
        Set<OWLAxiom> ownedAxioms = source.getAxioms();
        Set<OWLAxiom> violating = new LinkedHashSet<>();
        for (OWLProfileViolation violation : report.getViolations()) {
            OWLAxiom ax = violationAxiomOrNull(violation);
            if (ax != null && ownedAxioms.contains(ax)) {
                violating.add(ax);
            }
        }
        return Collections.unmodifiableSet(violating);
    }

    public static OWLOntology flatten(OWLOntologyID activeId, Collection<OWLOntology> closure) {
        OWLOntologyManager manager = OwlManagers.create();
        try {
            OWLOntology copy = manager.createOntology(activeId);
            for (OWLOntology member : closure) {
                manager.addAxioms(copy, member.getAxioms());
                member.getAnnotations().forEach(annotation -> manager.applyChange(
                        new AddOntologyAnnotation(copy, annotation)));
            }
            return copy;
        } catch (OWLOntologyCreationException error) {
            throw new IllegalStateException("could not flatten the profile snapshot", error);
        }
    }

    public static QcStageExecution profile(OWLOntology root, String profileName, int limit) {
        if (root == null) {
            throw new IllegalArgumentException("root must not be null");
        }
        return profileSnapshot(flatten(root), root.getAxioms(), root.getAnnotations(),
                profileName, limit);
    }

    public static QcStageExecution profileSnapshot(OWLOntology flattened, Set<OWLAxiom> ownedAxioms,
            Set<OWLAnnotation> ownedHeaderAnnotations, String profileName, int limit) {
        if (flattened == null || ownedAxioms == null || ownedHeaderAnnotations == null) {
            throw new IllegalArgumentException("flattened, ownedAxioms, and ownedHeaderAnnotations must not be null");
        }
        if (limit < 0 || limit > 10_000) {
            throw new IllegalArgumentException("limit must be between 0 and 10000");
        }
        final Profiles profile;
        final String normalized;
        try {
            normalized = normalizeProfile(profileName);
            profile = profileFor(normalized);
        } catch (IllegalArgumentException invalid) {
            return QcStageExecution.error("profile", invalid.getMessage(),
                    Map.of("owl_profile", String.valueOf(profileName)));
        }
        if (profile == null) {
            return QcStageExecution.skipped("profile",
                    "profile check skipped (owl_profile=" + profileName + ")");
        }
        try {
            OWLProfileReport closure = profile.checkOntology(flattened);
            List<OWLProfileViolation> owned = partitionOwnedViolations(
                    closure, ownedAxioms, ownedHeaderAnnotations, null);
            int imported = closure.getViolations().size() - owned.size();
            List<String> examples = owned.stream().map(Object::toString)
                    .sorted().limit(limit).toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("profile", normalized);
            details.put("in_profile", closure.isInProfile());
            details.put("owned_in_profile", owned.isEmpty());
            details.put("violations", owned.size());
            details.put("imported_violations", imported);
            details.put("examples", examples);
            if (owned.size() > examples.size()) {
                details.put("truncated", owned.size() - examples.size());
            }
            return new QcStageExecution("profile",
                    owned.isEmpty() ? QcStageVerdict.PASS : QcStageVerdict.FAIL,
                    null, details);
        } catch (RuntimeException error) {
            return QcStageExecution.error("profile", "OWL profile check failed: " + message(error),
                    Map.of("error", message(error)));
        }
    }

    /**
     * Evaluate conformance against all four decidable OWL 2 profiles ({@code EL}, {@code QL},
     * {@code RL}, {@code DL}) on one pre-flattened ontology snapshot.
     */
    public static Map<String, Object> allProfilesSnapshot(OWLOntology flattened,
            Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedHeaderAnnotations, int limit) {
        Map<String, Object> byProfile = new LinkedHashMap<>();
        List<String> conforming = new ArrayList<>();
        List<String> ownedConforming = new ArrayList<>();
        for (String profileName : ValidationSupport.DECIDABLE_OWL_PROFILES) {
            QcStageExecution exec = profileSnapshot(
                    flattened, ownedAxioms, ownedHeaderAnnotations, profileName, limit);
            Map<String, Object> details = exec.details() == null
                    ? Map.of("profile", profileName, "error", exec.message())
                    : exec.details();
            byProfile.put(profileName, details);
            if (Boolean.TRUE.equals(details.get("in_profile"))) {
                conforming.add(profileName);
            }
            if (Boolean.TRUE.equals(details.get("owned_in_profile"))) {
                ownedConforming.add(profileName);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profiles", byProfile);
        out.put("conforming_profiles", List.copyOf(conforming));
        out.put("owned_conforming_profiles", List.copyOf(ownedConforming));
        return out;
    }

    public static Map<String, Object> profileCheck(Profiles profile, String profileName,
            OWLOntology snapshot, Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedAnnotations,
            int limit, Set<String> identityOut) {
        OWLProfileReport report = profile.checkOntology(snapshot);
        int[] importedCount = { 0 };
        List<OWLProfileViolation> ownedViolations = partitionOwnedViolations(
                report, ownedAxioms, ownedAnnotations, importedCount);
        List<String> samples = new ArrayList<>();
        for (OWLProfileViolation v : ownedViolations) {
            if (samples.size() >= Math.max(0, limit)) {
                break;
            }
            samples.add(String.valueOf(v));
        }
        boolean ownedInProfile = ownedViolations.isEmpty();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", "owl_profile");
        m.put("severity", "error");
        m.put("title", "Conformance to OWL 2 " + profileName);
        m.put("in_profile", report.isInProfile());
        m.put("owned_in_profile", ownedInProfile);
        m.put("count", ownedViolations.size());
        m.put("identity_digest", QcFindingIdentity.digest(ownedViolations.stream()
                .map(violation -> "profile\u0000" + violation.getClass().getName() + "\u0000" + violation)
                .toList()));
        if (identityOut != null) {
            for (OWLProfileViolation violation : ownedViolations) {
                identityOut.add(violation.getClass().getName() + "|" + violation);
            }
        }
        if (importedCount[0] > 0) {
            m.put("imported_violations", importedCount[0]);
        }
        m.put("suggestion", ownedInProfile
                ? (report.isInProfile() ? "In profile."
                        : "The audited scope's own axioms and header are in profile; the " + importedCount[0]
                                + " remaining violation(s) are inherited from imported ontologies "
                                + "(their axioms or their ontology headers).")
                : "Remove or rewrite the offending owned axioms or header annotations, or target a "
                        + "less restrictive profile.");
        m.put("examples", samples);
        if (ownedViolations.size() > samples.size()) {
            m.put("truncated", ownedViolations.size() - samples.size());
        }
        return m;
    }

    private static List<OWLProfileViolation> partitionOwnedViolations(OWLProfileReport report,
            Set<OWLAxiom> ownedAxioms, Set<OWLAnnotation> ownedHeaderAnnotations, int[] importedCountOut) {
        Set<OWLEntity> ownedHeaderSignature = new HashSet<>();
        for (OWLAnnotation annotation : ownedHeaderAnnotations) {
            ownedHeaderSignature.addAll(annotation.getSignature());
        }
        List<OWLProfileViolation> owned = new ArrayList<>();
        int imported = 0;
        for (OWLProfileViolation v : report.getViolations()) {
            OWLAxiom ax = violationAxiomOrNull(v);
            boolean isOwned = ax != null ? ownedAxioms.contains(ax)
                    : axiomlessIsOwned(v, ownedHeaderSignature);
            if (isOwned) {
                owned.add(v);
            } else {
                imported++;
            }
        }
        if (importedCountOut != null) {
            importedCountOut[0] = imported;
        }
        return owned;
    }

    private static OWLAxiom violationAxiomOrNull(OWLProfileViolation violation) {
        try {
            return violation.getAxiom();
        } catch (IllegalStateException absent) {
            return null;
        }
    }

    private static boolean axiomlessIsOwned(OWLProfileViolation violation,
            Set<OWLEntity> ownedHeaderSignature) {
        if (violation instanceof UndeclaredEntityViolation undeclared) {
            return ownedHeaderSignature.contains(undeclared.getEntity());
        }
        return true;
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
