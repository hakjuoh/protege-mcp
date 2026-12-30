package io.github.hakjuoh.protege_mcp.policy;

import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.error;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.message;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.rawString;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPaths.isPortableAbsolute;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPaths.requireDirectory;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPaths.requireRegularFile;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPaths.resolveAsset;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitor;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import io.github.hakjuoh.protege_mcp.contracts.JsonMaps;

/** Domain-level semantic validation, glob expansion, and sidecar overlap checks for project policy. */
final class ProjectPolicySemanticValidator {

    private ProjectPolicySemanticValidator() {
    }

    static void semanticValidation(Map<String, Object> policy, Path policyPath, Path projectRoot,
            Collection<String> installedReasoners,
            boolean inferRoCrateVersion, boolean forbidExternalPaths,
            Map<String, List<Path>> assets,
            List<PolicyIssue> issues) {
        semanticValidation(policy, policyPath, projectRoot, installedReasoners, inferRoCrateVersion,
                forbidExternalPaths, false, assets, issues);
    }

    /**
     * Bootstrap-tolerant variant: {@code deferInteropManifest} skips ONLY the
     * interoperability-manifest existence/content checks, so a first-run crate
     * generation can proceed before any manifest exists. QC and other callers use
     * the strict form.
     */
    static void semanticValidation(Map<String, Object> policy, Path policyPath, Path projectRoot,
            Collection<String> installedReasoners,
            boolean inferRoCrateVersion, boolean forbidExternalPaths,
            boolean deferInteropManifest,
            Map<String, List<Path>> assets,
            List<PolicyIssue> issues) {
        if (projectRoot == null) {
            return;
        }
        boolean authoredAllowExternal = JsonMaps.optBool(JsonMaps.object(policy, "filesystem"),
                "allow_external_paths", false);
        if (forbidExternalPaths && authoredAllowExternal) {
            issues.add(error("external_paths_forbidden", "filesystem.allow_external_paths",
                    "The caller forbids external paths; filesystem.allow_external_paths must be false."));
        }
        boolean allowExternal = authoredAllowExternal && !forbidExternalPaths;
        AssetScanBudget assetBudget = new AssetScanBudget();

        // A policy governs the project rooted beside .protege-mcp, not whichever ontology happens
        // to be active in Protege.  root_ontology remains the legacy interoperability entry point;
        // switching to a project module or imported ontology must not invalidate the project.

        validateRegex(policy, issues);
        validateTermReferences(policy, issues);
        Path interopManifest = validateInteroperabilityAssets(policy, projectRoot, assets, issues,
                deferInteropManifest);
        validateModules(policy, projectRoot, allowExternal, assets, issues);
        validateWorkspace(policy, projectRoot, assets, issues);
        resolveFallbackRootArtifact(policy, projectRoot, allowExternal, assets);
        validateReasoner(policy, installedReasoners, issues);
        validateValidationAssets(policy, projectRoot, allowExternal, assets, issues, assetBudget);
        validateReleasePath(policy, projectRoot, allowExternal, assets, issues);
        validateGovernanceBlocks(policy, policyPath, projectRoot, assets, issues);
        if (interopManifest != null && !deferInteropManifest) {
            RoCrateProjectManifest.inspect(interopManifest, policy, issues,
                    inferRoCrateVersion);
        }
    }

    private static void validateWorkspace(Map<String, Object> policy, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        if (!(policy.get("workspace") instanceof Map<?, ?>)) return;
        Map<String, Object> workspace = JsonMaps.object(policy, "workspace");
        List<Path> files = new ArrayList<>();
        int index = 0;
        for (String configured : JsonMaps.rawStrings(workspace.get("files"))) {
            Path resolved = resolveAsset(configured, projectRoot, false, true,
                    "workspace.files[" + index++ + "]", issues);
            if (resolved != null && requireRegularFile(resolved,
                    "workspace.files[" + (index - 1) + "]", issues)) files.add(resolved);
        }
        Set<Path> declared = new LinkedHashSet<>(files);
        Set<String> ontologyIris = new LinkedHashSet<>();
        int ontologyIndex = 0;
        for (Map<String, Object> ontology : JsonMaps.objects(workspace.get("ontologies"))) {
            String ontologyIri = rawString(ontology, "iri");
            if (!ontologyIris.add(ontologyIri)) {
                issues.add(error("workspace_ontology_duplicate",
                        "workspace.ontologies[" + ontologyIndex + "].iri",
                        "Each ontology IRI must have exactly one workspace binding row: "
                                + ontologyIri));
            }
            int documentIndex = 0;
            for (String configured : JsonMaps.rawStrings(ontology.get("documents"))) {
                String field = "workspace.ontologies[" + ontologyIndex + "].documents["
                        + documentIndex++ + "]";
                Path resolved = resolveAsset(configured, projectRoot, false, true, field, issues);
                if (resolved != null && requireRegularFile(resolved, field, issues)
                        && !declared.contains(resolved)) {
                    issues.add(error("workspace_document_not_member", field,
                            "Ontology documents must also be listed in workspace.files: " + configured));
                }
            }
            ontologyIndex++;
        }
        if (!files.isEmpty()) assets.put("workspace_files", List.copyOf(files));
    }

    private static Path validateInteroperabilityAssets(Map<String, Object> policy, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        return validateInteroperabilityAssets(policy, projectRoot, assets, issues, false);
    }

    private static Path validateInteroperabilityAssets(Map<String, Object> policy, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues,
            boolean deferInteropManifest) {
        if (!(policy.get("interoperability") instanceof Map<?, ?>)) {
            List<String> stages = JsonMaps.rawStrings(
                    JsonMaps.object(policy, "validation").get("required_stages"));
            if (stages.contains("interoperability")) {
                issues.add(error("interoperability_required_for_stage",
                        "validation.required_stages",
                        "Stage 'interoperability' requires an 'interoperability' block in project.yaml."));
            }
            return null;
        }
        Map<String, Object> interoperability = JsonMaps.object(policy, "interoperability");
        Path rootArtifact = resolveAsset(rawString(interoperability, "root_artifact"), projectRoot,
                false, true, "interoperability.root_artifact", issues);
        if (rootArtifact != null && requireRegularFile(rootArtifact,
                "interoperability.root_artifact", issues)) {
            assets.put("root_artifact", List.of(rootArtifact));
        }

        Map<String, Object> metadata = JsonMaps.object(interoperability, "metadata");
        boolean roCrateEnabled = Boolean.TRUE.equals(interoperability.get("ro_crate"));
        boolean manifestOptional = deferInteropManifest || !roCrateEnabled;
        // Bootstrap or ro_crate=false: resolve without failing when the manifest does not yet exist on disk,
        // while still attaching and validating it whenever present.
        Path manifest = resolveAsset(rawString(metadata, "path"), projectRoot,
                false, !manifestOptional, "interoperability.metadata.path", issues);
        if (manifest != null) {
            if (manifestOptional) {
                if (Files.isRegularFile(manifest) || deferInteropManifest) {
                    assets.put("interoperability_manifest", List.of(manifest));
                    return manifest;
                }
                return null;
            }
            if (requireRegularFile(manifest, "interoperability.metadata.path", issues)) {
                assets.put("interoperability_manifest", List.of(manifest));
                return manifest;
            }
        }
        return null;
    }

    /**
     * When {@code interoperability} is omitted, still resolve {@code root_artifact} from the
     * matching {@code workspace.ontologies} binding, matching {@code modules[]} declaration, or a
     * singleton {@code workspace.files} entry so headless workspaces can load the root ontology
     * without requiring RO-Crate metadata.
     */
    private static void resolveFallbackRootArtifact(Map<String, Object> policy, Path projectRoot,
            boolean allowExternal, Map<String, List<Path>> assets) {
        if (assets.containsKey("root_artifact")) {
            return;
        }
        String rootIri = rawString(policy, "root_ontology");
        if (rootIri != null && policy.get("workspace") instanceof Map<?, ?>) {
            Map<String, Object> workspace = JsonMaps.object(policy, "workspace");
            for (Map<String, Object> ontology : JsonMaps.objects(workspace.get("ontologies"))) {
                if (rootIri.equals(rawString(ontology, "iri"))) {
                    List<String> docs = JsonMaps.rawStrings(ontology.get("documents"));
                    if (docs.size() == 1) {
                        List<PolicyIssue> scratch = new ArrayList<>();
                        Path resolved = resolveAsset(docs.get(0), projectRoot, false, true,
                                "workspace.ontologies", scratch);
                        if (resolved != null && Files.isRegularFile(resolved)) {
                            assets.put("root_artifact", List.of(resolved));
                            return;
                        }
                    }
                }
            }
        }
        if (rootIri != null) {
            for (Map<String, Object> module : JsonMaps.objects(policy.get("modules"))) {
                if (rootIri.equals(rawString(module, "ontology_iri"))) {
                    List<PolicyIssue> scratch = new ArrayList<>();
                    Path resolved = resolveAsset(rawString(module, "path"), projectRoot,
                            allowExternal, true, "modules", scratch);
                    if (resolved != null && Files.isRegularFile(resolved)) {
                        assets.put("root_artifact", List.of(resolved));
                        return;
                    }
                }
            }
        }
        List<Path> workspaceFiles = assets.getOrDefault("workspace_files", List.of());
        if (workspaceFiles.size() == 1) {
            assets.put("root_artifact", List.of(workspaceFiles.get(0)));
        }
    }

    private static void validateRegex(Map<String, Object> policy, List<PolicyIssue> issues) {
        Map<String, Object> iri = JsonMaps.object(policy, "iri_policy");
        String regex = rawString(iri, "pattern");
        if (regex != null) {
            try {
                Pattern.compile(regex);
            } catch (PatternSyntaxException e) {
                issues.add(error("regex_invalid", "iri_policy.pattern", "Invalid Java regex: "
                        + e.getDescription()));
            }
        }
    }

    private static void validateTermReferences(Map<String, Object> policy, List<PolicyIssue> issues) {
        Map<String, Object> prefixes = JsonMaps.object(policy, "prefixes");
        Map<String, Object> annotations = JsonMaps.object(policy, "annotations");
        List<String> refs = new ArrayList<>();
        refs.addAll(JsonMaps.rawStrings(annotations.get("required")));
        Map<String, Object> labels = JsonMaps.object(annotations, "labels");
        refs.addAll(JsonMaps.rawStrings(labels.get("properties")));
        Map<String, Object> definitions = JsonMaps.object(annotations, "definitions");
        refs.addAll(JsonMaps.rawStrings(definitions.get("properties")));
        Map<String, Object> lifecycle = JsonMaps.object(policy, "lifecycle");
        String statusProperty = rawString(lifecycle, "status_property");
        if (statusProperty != null) refs.add(statusProperty);
        refs.addAll(JsonMaps.rawStrings(lifecycle.get("replaced_by_properties")));
        validateTermReferenceList(refs, prefixes, "annotations", issues);

        Map<String, Object> search = JsonMaps.object(policy, "entity_search");
        List<String> preferredProperties = JsonMaps.rawStrings(search.get("preferred_properties"));
        List<String> synonymProperties = JsonMaps.rawStrings(search.get("synonym_properties"));
        List<String> searchRefs = new ArrayList<>(preferredProperties);
        searchRefs.addAll(synonymProperties);
        validateTermReferenceList(searchRefs, prefixes, "entity_search", issues);
        List<String> effectivePreferred = search.containsKey("preferred_properties")
                ? preferredProperties : EntitySearchPolicy.DEFAULT_PREFERRED_PROPERTIES;
        List<String> effectiveSynonyms = search.containsKey("synonym_properties")
                ? synonymProperties : EntitySearchPolicy.DEFAULT_SYNONYM_PROPERTIES;
        Set<String> preferredIris = effectivePreferred.stream()
                .map(ref -> expandTermReference(ref, prefixes)).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<String> synonymIris = effectiveSynonyms.stream()
                .map(ref -> expandTermReference(ref, prefixes)).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        preferredIris.retainAll(synonymIris);
        if (!preferredIris.isEmpty()) {
            issues.add(error("search_property_overlap", "entity_search",
                    "A lexical property cannot be both preferred and synonym: "
                            + String.join(", ", preferredIris.stream().sorted().toList())));
        }
        validateLanguageOrder(search, "preferred_languages", issues);
        validateLanguageOrder(search, "fallback_languages", issues);
        Set<String> preferredLanguages = normalizedLanguages(search.get("preferred_languages"));
        Set<String> fallbackLanguages = normalizedLanguages(search.get("fallback_languages"));
        preferredLanguages.retainAll(fallbackLanguages);
        if (!preferredLanguages.isEmpty()) {
            issues.add(error("search_language_overlap", "entity_search",
                    "A language cannot be both preferred and fallback: "
                            + String.join(", ", preferredLanguages.stream().sorted().toList())));
        }
        if ((!JsonMaps.rawStrings(search.get("preferred_languages")).isEmpty()
                || !JsonMaps.rawStrings(search.get("fallback_languages")).isEmpty())
                && search.containsKey("preferred_properties")
                && search.containsKey("synonym_properties")
                && preferredProperties.isEmpty() && synonymProperties.isEmpty()) {
            issues.add(error("search_properties_required", "entity_search",
                    "Language preferences require at least one preferred or synonym property."));
        }
        if ((!JsonMaps.rawStrings(labels.get("required_languages")).isEmpty()
                || JsonMaps.optBool(labels, "one_preferred_per_language", false))
                && JsonMaps.rawStrings(labels.get("properties")).isEmpty()) {
            issues.add(error("label_properties_required", "annotations.labels.properties",
                    "Label language/cardinality rules require at least one label property."));
        }
        if ((JsonMaps.optBool(definitions, "required", false)
                || !JsonMaps.rawStrings(definitions.get("required_languages")).isEmpty())
                && JsonMaps.rawStrings(definitions.get("properties")).isEmpty()) {
            issues.add(error("definition_properties_required", "annotations.definitions.properties",
                    "Definition rules require at least one definition property."));
        }
        if (statusProperty != null) {
            Set<String> allowed = JsonMaps.rawStrings(lifecycle.get("allowed_values")).stream()
                    .map(v -> v.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
            for (String deprecated : JsonMaps.rawStrings(lifecycle.get("deprecated_values"))) {
                if (!allowed.contains(deprecated.trim().toLowerCase(Locale.ROOT))) {
                    issues.add(error("lifecycle_deprecated_not_allowed", "lifecycle.deprecated_values",
                            "Deprecated lifecycle value must also appear in allowed_values: " + deprecated));
                }
            }
            if (JsonMaps.optBool(lifecycle, "require_replacement", true)
                    && JsonMaps.rawStrings(lifecycle.get("replaced_by_properties")).isEmpty()) {
                issues.add(error("lifecycle_replacement_properties_required",
                        "lifecycle.replaced_by_properties",
                        "require_replacement=true requires at least one replacement property."));
            }
        }
    }

    private static void validateTermReferenceList(List<String> refs, Map<String, Object> prefixes,
            String path, List<PolicyIssue> issues) {
        for (String ref : refs) {
            int colon = ref.indexOf(':');
            if (colon <= 0 || colon == ref.length() - 1) {
                issues.add(error("term_reference_invalid", path,
                        "Annotation property reference must be an absolute IRI or declared CURIE: " + ref));
                continue;
            }
            String prefix = ref.substring(0, colon);
            boolean explicitAbsolute = Set.of("http", "https", "urn", "file")
                    .contains(prefix.toLowerCase(Locale.ROOT));
            if (!explicitAbsolute && !prefixes.containsKey(prefix)) {
                issues.add(error("prefix_unknown", path, "CURIE uses undeclared prefix '"
                        + prefix + "': " + ref));
            }
        }
    }

    private static String expandTermReference(String ref, Map<String, Object> prefixes) {
        if (ref == null) return null;
        int colon = ref.indexOf(':');
        if (colon <= 0 || colon == ref.length() - 1) return null;
        String prefix = ref.substring(0, colon);
        if (Set.of("http", "https", "urn", "file").contains(prefix.toLowerCase(Locale.ROOT))) {
            return ref;
        }
        Object base = prefixes.get(prefix);
        return base instanceof String ? base + ref.substring(colon + 1) : null;
    }

    private static void validateLanguageOrder(Map<String, Object> search, String key,
            List<PolicyIssue> issues) {
        List<String> languages = JsonMaps.rawStrings(search.get(key));
        if (languages.size() > EntitySearchPolicy.MAX_LANGUAGE_PRIORITIES) {
            issues.add(error("search_language_limit", "entity_search." + key,
                    "At most " + EntitySearchPolicy.MAX_LANGUAGE_PRIORITIES
                            + " language priorities are allowed."));
        }
        if (normalizedLanguages(languages).size() != languages.size()) {
            issues.add(error("search_language_duplicate", "entity_search." + key,
                    "Language priority lists are case-insensitively unique."));
        }
    }

    private static Set<String> normalizedLanguages(Object value) {
        Set<String> normalized = new LinkedHashSet<>();
        for (String language : JsonMaps.rawStrings(value)) {
            normalized.add(language.toLowerCase(Locale.ROOT));
        }
        return normalized;
    }

    private static void validateModules(Map<String, Object> policy, Path projectRoot,
            boolean allowExternal, Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        Set<String> iris = new LinkedHashSet<>();
        Set<Path> paths = new LinkedHashSet<>();
        int index = 0;
        for (Map<String, Object> module : JsonMaps.objects(policy.get("modules"))) {
            String iri = rawString(module, "ontology_iri");
            if (!iris.add(iri)) {
                issues.add(error("module_ontology_duplicate", "modules[" + index + "].ontology_iri",
                        "More than one module declares " + iri + "."));
            }
            Path resolved = resolveAsset(rawString(module, "path"), projectRoot, allowExternal,
                    true, "modules[" + index + "].path", issues);
            if (resolved != null && requireRegularFile(resolved,
                    "modules[" + index + "].path", issues)) {
                if (!paths.add(resolved)) {
                    issues.add(error("module_path_duplicate", "modules[" + index + "].path",
                            "More than one module resolves to " + resolved + "."));
                }
                assets.computeIfAbsent("modules", k -> new ArrayList<>()).add(resolved);
                try {
                    ModuleDocumentInspector.Inspection inspection =
                            ModuleDocumentInspector.inspect(resolved);
                    if (!iri.equals(inspection.ontologyIri())) {
                        issues.add(error("module_ontology_iri_mismatch",
                                "modules[" + index + "].ontology_iri",
                                "Module file " + resolved + " declares ontology IRI "
                                        + (inspection.ontologyIri() == null ? "(anonymous)"
                                                : inspection.ontologyIri())
                                        + " instead of policy value " + iri + "."));
                    }
                } catch (ModuleDocumentInspector.DocumentTooLargeException tooLarge) {
                    issues.add(error("module_document_too_large", "modules[" + index + "].path",
                            "Module file exceeds the bounded policy-inspection size limit of "
                                    + ModuleDocumentInspector.MAX_DOCUMENT_BYTES + " bytes."));
                } catch (IOException e) {
                    issues.add(error("module_document_invalid", "modules[" + index + "].path",
                            "Could not inspect module file " + resolved + ": " + e.getMessage()));
                }
            }
            index++;
        }
    }

    private static void validateReasoner(Map<String, Object> policy, Collection<String> installed,
            List<PolicyIssue> issues) {
        Map<String, Object> reasoning = JsonMaps.object(policy, "reasoning");
        boolean requiredByStage = JsonMaps.rawStrings(
                JsonMaps.object(policy, "validation").get("required_stages")).contains("reasoner");
        if (!JsonMaps.optBool(reasoning, "required", false) && !requiredByStage
                && rawString(reasoning, "reasoner") == null) {
            return;
        }
        String selected = rawString(reasoning, "reasoner");
        if (selected == null) {
            issues.add(error("reasoner_unspecified", "reasoning.reasoner",
                    "A required reasoner stage must name the reasoner used for reproducible QC."));
            return;
        }
        if (installed == null) {
            // A null registry means a headless caller with no installed-reasoner inventory; the
            // adapter that executes QC checks availability. The pure-syntax reasoner_unspecified
            // check above must still run so headless and plugin validation agree on validity.
            return;
        }
        ReasonerNames.Resolution resolution = ReasonerNames.resolveNames(selected, installed);
        if (resolution.ambiguous()) {
            issues.add(error("reasoner_ambiguous", "reasoning.reasoner", "Reasoner reference '"
                    + selected + "' matches more than one installed reasoner ("
                    + String.join(", ", resolution.candidateNames())
                    + "). Use a full display name that identifies one installed reasoner; if plugins"
                    + " expose the same display name, disable all but one."));
        } else if (!resolution.unique()) {
            issues.add(error("reasoner_unavailable", "reasoning.reasoner", "Required reasoner '"
                    + selected + "' is not installed. Installed reasoners: "
                    + (installed.isEmpty() ? "none" : String.join(", ", installed)) + "."));
        }
    }

    private static void validateValidationAssets(Map<String, Object> policy,
            Path projectRoot, boolean allowExternal, Map<String, List<Path>> assets,
            List<PolicyIssue> issues, AssetScanBudget assetBudget) {
        Map<String, Object> validation = JsonMaps.object(policy, "validation");
        expandPaths(JsonMaps.object(validation, "invariants"), "invariants", ".rq", projectRoot,
                allowExternal, assets, issues, assetBudget);
        expandPaths(JsonMaps.object(validation, "shacl"), "shacl", null, projectRoot,
                allowExternal, assets, issues, assetBudget);
        Map<String, Object> cqs = JsonMaps.object(validation, "competency_questions");
        List<Map<String, Object>> cqSuites = JsonMaps.objects(cqs.get("suites"));
        if (!cqSuites.isEmpty()) {
            List<Path> cqSuitePaths = new ArrayList<>();
            Set<String> seenCqIds = new LinkedHashSet<>();
            int idx = 0;
            for (Map<String, Object> suite : cqSuites) {
                String prefix = "validation.competency_questions.suites[" + idx + "]";
                String id = rawString(suite, "id");
                if (id != null && !seenCqIds.add(id)) {
                    issues.add(error("duplicate_suite_id", prefix + ".id",
                            "Competency question suite id '" + id + "' is declared more than once."));
                }
                String suiteConv = rawString(suite, "convention");
                String suitePath = rawString(suite, "path");
                if (suitePath != null) {
                    Path resolved = resolveAsset(suitePath, projectRoot, allowExternal, true,
                            prefix + ".path", issues);
                    if (resolved != null && requireDirectory(resolved, prefix + ".path", issues)) {
                        cqSuitePaths.add(resolved);
                    }
                } else if (JsonMaps.rawStrings(validation.get("required_stages")).contains("cqs")) {
                    issues.add(error("cq_path_required", prefix + ".path",
                            "Competency question suite requires a directory path in " + prefix + ".path."));
                }
                idx++;
            }
            if (!cqSuitePaths.isEmpty()) {
                assets.put("cqs", new ArrayList<>(new LinkedHashSet<>(cqSuitePaths)));
            }
        } else {
            String cqPath = rawString(cqs, "path");
            String convention = rawString(cqs, "convention");
            if (cqPath != null) {
                Path resolved = resolveAsset(cqPath, projectRoot, allowExternal, true,
                        "validation.competency_questions.path", issues);
                if (resolved != null
                        && requireDirectory(resolved, "validation.competency_questions.path", issues)) {
                    assets.put("cqs", List.of(resolved));
                }
            } else if (JsonMaps.rawStrings(validation.get("required_stages")).contains("cqs")) {
                issues.add(error("cq_path_required", "validation.competency_questions.path",
                        "Convention 'robot-sparql-dir' reads competency questions from a directory; set "
                                + "validation.competency_questions.path."));
            }
        }
    }

    private static void expandPaths(Map<String, Object> block, String key, String extension,
            Path projectRoot, boolean allowExternal,
            Map<String, List<Path>> assets, List<PolicyIssue> issues,
            AssetScanBudget assetBudget) {
        List<Path> resolved = new ArrayList<>();
        int index = 0;
        for (String configured : JsonMaps.rawStrings(block.get("paths"))) {
            String field = "validation." + key + ".paths[" + index + "]";
            if (containsGlobMeta(configured)) {
                resolved.addAll(expandGlob(configured, projectRoot, allowExternal, field, issues,
                        assetBudget));
            } else {
                Path path = resolveAsset(configured, projectRoot, allowExternal, true, field, issues);
                if (path != null && requireRegularFile(path, field, issues)) {
                    resolved.add(path);
                }
            }
            index++;
        }
        resolved.sort(Comparator.comparing(Path::toString));
        resolved = new ArrayList<>(new LinkedHashSet<>(resolved));
        if (extension != null) {
            for (Path path : resolved) {
                if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extension)) {
                    issues.add(error("asset_extension_invalid", "validation." + key,
                            key + " asset must end in " + extension + ": " + path));
                }
            }
        }
        if (!block.isEmpty() && resolved.isEmpty()) {
            issues.add(error("asset_pattern_empty", "validation." + key + ".paths",
                    "No files matched the configured " + key + " paths."));
        }
        if (!resolved.isEmpty()) {
            assets.put(key, resolved);
        }
    }

    /** Glob metacharacters that mark where a pattern stops being a literal directory path. */
    private static boolean containsGlobMeta(String value) {
        return value.matches(".*[*?\\[\\]{}].*");
    }

    private static List<Path> expandGlob(String configured, Path projectRoot,
            boolean allowExternal, String field, List<PolicyIssue> issues,
            AssetScanBudget assetBudget) {
        if (assetBudget.exhausted) {
            assetBudget.report(field, issues);
            return Collections.emptyList();
        }
        final Path lexical;
        final List<String> segments = new ArrayList<>();
        try {
            if (isPortableAbsolute(configured)) {
                issues.add(error("glob_absolute_unsupported", field,
                        "Glob paths must be project-relative: " + configured));
                return Collections.emptyList();
            }
            lexical = projectRoot.resolve(configured).normalize();
            for (Path name : Path.of(configured)) {
                segments.add(name.toString());
            }
        } catch (InvalidPathException e) {
            issues.add(error("glob_invalid", field, "Invalid glob path '" + configured + "': " + message(e)));
            return Collections.emptyList();
        }
        if (!allowExternal && !lexical.startsWith(projectRoot)) {
            issues.add(error("path_outside_project", field, "Path escapes project_root: " + configured));
            return Collections.emptyList();
        }
        // Walk only the pattern's wildcard-free base directory: walking all of projectRoot made the
        // visited cap fire on any realistic repo (.git alone can exceed it) no matter how narrow the
        // glob was. A configured segment that does not exist yet stays in the pattern, so a glob
        // into a missing directory still reports asset_pattern_empty rather than a scan failure.
        int firstMeta = 0;
        while (firstMeta < segments.size() && !containsGlobMeta(segments.get(firstMeta))) {
            firstMeta++;
        }
        Path base = projectRoot;
        int consumed = 0;
        while (consumed < firstMeta) {
            Path next = base.resolve(segments.get(consumed)).normalize();
            if (!Files.isDirectory(next)) {
                break;
            }
            base = next;
            consumed++;
        }
        // Match RELATIVE to the walk base using only the user-authored pattern remainder, so glob
        // metacharacters in the project's own directory path (e.g. "onto [v2]") never poison the
        // compiled pattern. Authored separators are '/', which the glob syntax also uses.
        String remainder = String.join("/", segments.subList(consumed, segments.size()));
        PathMatcher matcher;
        try {
            matcher = FileSystems.getDefault().getPathMatcher("glob:" + remainder);
        } catch (RuntimeException e) {
            issues.add(error("glob_invalid", field, "Invalid glob '" + configured + "': " + message(e)));
            return Collections.emptyList();
        }
        List<Path> matches = new ArrayList<>();
        final Path walkBase;
        try {
            walkBase = base.toRealPath();
            if (!allowExternal && !walkBase.startsWith(projectRoot)) {
                issues.add(error("symlink_escape", field,
                        "Glob base resolves outside project_root: " + base));
                return Collections.emptyList();
            }
        } catch (IOException e) {
            issues.add(error("glob_read_failed", field,
                    "Could not resolve glob base: " + message(e)));
            return Collections.emptyList();
        }
        try {
            Files.walkFileTree(walkBase, Collections.<FileVisitOption>emptySet(),
                    64, new FileVisitor<>() {
                        @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                            return !assetBudget.visit() ? FileVisitResult.TERMINATE
                                    : FileVisitResult.CONTINUE;
                        }
                        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                                throws IOException {
                            if (!assetBudget.visit()) {
                                return FileVisitResult.TERMINATE;
                            }
                            if (matcher.matches(walkBase.relativize(file)) && attrs.isRegularFile()) {
                                Path real = file.toRealPath();
                                if (allowExternal || real.startsWith(projectRoot)) {
                                    matches.add(real);
                                } else {
                                    issues.add(error("symlink_escape", field,
                                            "Matched file resolves outside project_root: " + file));
                                }
                            }
                            return FileVisitResult.CONTINUE;
                        }
                        @Override public FileVisitResult visitFileFailed(Path file, IOException exc) {
                            return assetBudget.visit() ? FileVisitResult.CONTINUE
                                    : FileVisitResult.TERMINATE;
                        }
                        @Override public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            issues.add(error("glob_read_failed", field, "Could not scan assets: " + message(e)));
        }
        if (assetBudget.exhausted) assetBudget.report(field, issues);
        return matches;
    }

    private static void validateReleasePath(Map<String, Object> policy, Path projectRoot,
            boolean allowExternal, Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        String output = rawString(JsonMaps.object(policy, "release"), "output_dir");
        if (output == null) {
            return;
        }
        Path resolved = resolveAsset(output, projectRoot, allowExternal, false,
                "release.output_dir", issues);
        if (resolved != null && (!Files.exists(resolved)
                || requireDirectory(resolved, "release.output_dir", issues))) {
            assets.put("release_output", List.of(resolved));
        }
    }

    private static void validateGovernanceBlocks(Map<String, Object> policy, Path policyPath, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        Set<String> providerIds = new LinkedHashSet<>();
        Set<String> enabledProviderIds = new LinkedHashSet<>();
        for (Map<String, Object> provider : JsonMaps.objects(
                JsonMaps.object(policy, "external_terms").get("providers"))) {
            String id = rawString(provider, "id");
            if (id != null && !providerIds.add(id)) {
                issues.add(error("provider_id_duplicate", "external_terms.providers",
                        "Provider id '" + id + "' is declared more than once."));
            }
            if (id != null && JsonMaps.optBool(provider, "enabled", false)) enabledProviderIds.add(id);
        }
        int evidenceIndex = 0;
        for (String id : JsonMaps.rawStrings(JsonMaps.object(JsonMaps.object(policy, "validation"),
                "provider_evidence").get("providers"))) {
            if (!providerIds.contains(id)) {
                issues.add(error("provider_id_unknown",
                        "validation.provider_evidence.providers[" + evidenceIndex + "]",
                        "Provider-evidence stage references undeclared provider '" + id + "'."));
            } else if (!enabledProviderIds.contains(id)) {
                issues.add(error("provider_disabled_for_evidence",
                        "validation.provider_evidence.providers[" + evidenceIndex + "]",
                        "Provider-evidence stage references disabled provider '" + id + "'."));
            }
            evidenceIndex++;
        }

        Map<String, Object> mappings = JsonMaps.object(policy, "mappings");
        Path resolvedMapping = validateDedicatedSidecar(rawString(mappings, "path"),
                projectRoot, policyPath, assets, "mappings.path", "mapping_path_collision",
                "Mapping output must be a dedicated sidecar and cannot reuse the policy or another "
                        + "declared project asset path.",
                true, List.of(), issues);
        if (resolvedMapping != null && Files.exists(resolvedMapping)
                && Files.isRegularFile(resolvedMapping)) {
            assets.put("mapping_store", List.of(resolvedMapping));
        }
        validateDedicatedSidecar(rawString(mappings, "candidates_path"),
                projectRoot, policyPath, assets, "mappings.candidates_path",
                "mapping_candidates_path_collision",
                "Candidate mapping store must be a dedicated sidecar separate from the "
                        + "canonical mapping store and other declared project assets.",
                true, resolvedMapping == null ? List.of() : List.of(resolvedMapping), issues);
        Map<String, Object> prefixes = JsonMaps.object(policy, "prefixes");
        validateTermReferenceList(JsonMaps.rawStrings(mappings.get("allowed_predicates")),
                prefixes, "mappings.allowed_predicates", issues);
        int ruleIndex = 0;
        for (Map<String, Object> rule : JsonMaps.objects(mappings.get("many_to_one_rules"))) {
            String path = "mappings.many_to_one_rules[" + ruleIndex++ + "]";
            validateTermReferenceList(List.of(rawString(rule, "predicate")),
                    prefixes, path + ".predicate", issues);
            validateTermReferenceList(JsonMaps.rawStrings(rule.get("subject_ontologies")),
                    prefixes, path + ".subject_ontologies", issues);
            validateTermReferenceList(JsonMaps.rawStrings(rule.get("target_ontologies")),
                    prefixes, path + ".target_ontologies", issues);
            if (JsonMaps.rawStrings(rule.get("subject_ontologies")).isEmpty()
                    && JsonMaps.rawStrings(rule.get("subject_providers")).isEmpty()
                    && JsonMaps.rawStrings(rule.get("target_ontologies")).isEmpty()) {
                issues.add(error("mapping_scope_empty", path,
                        "A many-to-one rule must name a non-empty subject ontology/provider or target scope."));
            }
            int providerIndex = 0;
            for (String id : JsonMaps.rawStrings(rule.get("subject_providers"))) {
                if (!providerIds.contains(id)) {
                    issues.add(error("provider_id_unknown",
                            path + ".subject_providers[" + providerIndex + "]",
                            "Many-to-one rule references undeclared provider '" + id + "'."));
                }
                providerIndex++;
            }
        }

        Map<String, Object> jobs = JsonMaps.object(policy, "jobs");
        int active = ((Number) jobs.get("active_per_principal")).intValue();
        int retainedPrincipal =
                ((Number) jobs.get("retained_per_principal")).intValue();
        int retainedBackend =
                ((Number) jobs.get("retained_per_backend")).intValue();
        if (retainedPrincipal < active) {
            issues.add(error("job_retention_below_active",
                    "jobs.retained_per_principal",
                    "retained_per_principal must be at least active_per_principal."));
        }
        if (retainedBackend < retainedPrincipal) {
            issues.add(error("job_backend_retention_below_principal",
                    "jobs.retained_per_backend",
                    "retained_per_backend must be at least retained_per_principal."));
        }

        validateTestSuites(policy, projectRoot, assets, issues);
        validateConflictSuites(policy, projectRoot, assets, issues);
        validateDuplicateSuiteIds(policy, issues);
    }

    private static void validateDuplicateSuiteIds(Map<String, Object> policy, List<PolicyIssue> issues) {
        Map<String, Object> validation = JsonMaps.object(policy, "validation");
        Set<String> globalIds = new LinkedHashSet<>();
        Set<String> cqIds = new LinkedHashSet<>();
        for (Map<String, Object> suite : JsonMaps.objects(
                JsonMaps.object(validation, "competency_questions").get("suites"))) {
            String id = rawString(suite, "id");
            if (id != null && cqIds.add(id)) {
                globalIds.add(id);
            }
        }
        Set<String> testIds = new LinkedHashSet<>();
        for (Map<String, Object> suite : JsonMaps.objects(
                JsonMaps.object(validation, "test_suites").get("suites"))) {
            String id = rawString(suite, "id");
            if (id != null && testIds.add(id) && !globalIds.add(id)) {
                issues.add(error("duplicate_suite_id", "validation.test_suites.suites",
                        "Suite id '" + id + "' is duplicated across validation suites."));
            }
        }
        Set<String> conflictIds = new LinkedHashSet<>();
        for (Map<String, Object> suite : JsonMaps.objects(
                JsonMaps.object(validation, "conflict_suites").get("suites"))) {
            String id = rawString(suite, "id");
            if (id != null && conflictIds.add(id) && !globalIds.add(id)) {
                issues.add(error("duplicate_suite_id", "validation.conflict_suites.suites",
                        "Suite id '" + id + "' is duplicated across validation suites."));
            }
        }
    }

    private static void validateTestSuites(Map<String, Object> policy, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        Map<String, Object> validation = JsonMaps.object(policy, "validation");
        Map<String, Object> testSuites = JsonMaps.object(validation, "test_suites");
        if (testSuites.isEmpty()) {
            return;
        }
        Set<String> seenIds = new LinkedHashSet<>();
        List<Path> dataPaths = new ArrayList<>();
        List<Path> shaclPaths = new ArrayList<>();
        List<Path> cqPaths = new ArrayList<>();
        int idx = 0;
        for (Map<String, Object> suite : JsonMaps.objects(testSuites.get("suites"))) {
            String prefix = "validation.test_suites.suites[" + idx + "]";
            String id = rawString(suite, "id");
            if (id != null && !seenIds.add(id)) {
                issues.add(error("duplicate_suite_id", prefix + ".id",
                        "Test suite id '" + id + "' is declared more than once."));
            }
            int dataIdx = 0;
            for (String dp : JsonMaps.rawStrings(suite.get("data_paths"))) {
                Path resolved = resolveAsset(dp, projectRoot, false, true,
                        prefix + ".data_paths[" + dataIdx + "]", issues);
                if (resolved != null && requireRegularFile(resolved,
                        prefix + ".data_paths[" + dataIdx + "]", issues)) {
                    dataPaths.add(resolved);
                }
                dataIdx++;
            }
            int shaclIdx = 0;
            for (String sp : JsonMaps.rawStrings(suite.get("shacl_paths"))) {
                Path resolved = resolveAsset(sp, projectRoot, false, true,
                        prefix + ".shacl_paths[" + shaclIdx + "]", issues);
                if (resolved != null && requireRegularFile(resolved,
                        prefix + ".shacl_paths[" + shaclIdx + "]", issues)) {
                    shaclPaths.add(resolved);
                }
                shaclIdx++;
            }
            String cqConv = rawString(suite, "cq_convention");
            String cqPath = rawString(suite, "cq_path");
            if (cqPath != null) {
                Path resolved = resolveAsset(cqPath, projectRoot, false, true,
                        prefix + ".cq_path", issues);
                if (resolved != null) {
                    boolean ok = "robot-sparql-dir".equals(cqConv)
                            ? requireDirectory(resolved, prefix + ".cq_path", issues)
                            : requireRegularFile(resolved, prefix + ".cq_path", issues);
                    if (ok) {
                        cqPaths.add(resolved);
                    }
                }
            }
            idx++;
        }
        if (!dataPaths.isEmpty()) {
            assets.put("test_suite_data", new ArrayList<>(new LinkedHashSet<>(dataPaths)));
        }
        if (!shaclPaths.isEmpty()) {
            assets.put("test_suite_shacl", new ArrayList<>(new LinkedHashSet<>(shaclPaths)));
        }
        if (!cqPaths.isEmpty()) {
            assets.put("test_suite_cqs", new ArrayList<>(new LinkedHashSet<>(cqPaths)));
        }
    }

    private static void validateConflictSuites(Map<String, Object> policy, Path projectRoot,
            Map<String, List<Path>> assets, List<PolicyIssue> issues) {
        Map<String, Object> validation = JsonMaps.object(policy, "validation");
        Map<String, Object> conflictSuites = JsonMaps.object(validation, "conflict_suites");
        if (conflictSuites.isEmpty()) {
            return;
        }
        Set<String> seenIds = new LinkedHashSet<>();
        List<Path> suitePaths = new ArrayList<>();
        List<Path> shaclPaths = new ArrayList<>();
        int idx = 0;
        for (Map<String, Object> suite : JsonMaps.objects(conflictSuites.get("suites"))) {
            String prefix = "validation.conflict_suites.suites[" + idx + "]";
            String id = rawString(suite, "id");
            if (id != null && !seenIds.add(id)) {
                issues.add(error("conflict_suite_id_duplicate", prefix + ".id",
                        "Conflict suite id '" + id + "' is declared more than once."));
            }
            String suitePath = rawString(suite, "path");
            if (suitePath != null) {
                Path resolved = resolveAsset(suitePath, projectRoot, false, true,
                        prefix + ".path", issues);
                if (resolved != null && requireRegularFile(resolved, prefix + ".path", issues)) {
                    suitePaths.add(resolved);
                }
            }
            int shaclIdx = 0;
            for (String sp : JsonMaps.rawStrings(suite.get("shacl_paths"))) {
                Path resolved = resolveAsset(sp, projectRoot, false, true,
                        prefix + ".shacl_paths[" + shaclIdx + "]", issues);
                if (resolved != null && requireRegularFile(resolved,
                        prefix + ".shacl_paths[" + shaclIdx + "]", issues)) {
                    shaclPaths.add(resolved);
                }
                shaclIdx++;
            }
            idx++;
        }
        if (!suitePaths.isEmpty()) {
            assets.put("conflict_suites", new ArrayList<>(new LinkedHashSet<>(suitePaths)));
        }
        if (!shaclPaths.isEmpty()) {
            assets.put("conflict_shacl", new ArrayList<>(new LinkedHashSet<>(shaclPaths)));
        }
    }

    private static Path validateDedicatedSidecar(String configuredPath, Path projectRoot,
            Path policyPath, Map<String, List<Path>> assets, String field, String collisionCode,
            String collisionMessage, boolean checkRegularFile, List<Path> extraForbidden,
            List<PolicyIssue> issues) {
        if (configuredPath == null) {
            return null;
        }
        Path resolved = resolveAsset(configuredPath, projectRoot, false, false, field, issues);
        if (resolved == null) {
            return null;
        }
        Path norm = resolved.toAbsolutePath().normalize();
        boolean collides = conflictsWithReservedPath(resolved, policyPath, assets);
        if (!collides && extraForbidden != null) {
            for (Path forbidden : extraForbidden) {
                if (forbidden != null && norm.equals(forbidden.toAbsolutePath().normalize())) {
                    collides = true;
                    break;
                }
            }
        }
        if (collides) {
            issues.add(error(collisionCode, field, collisionMessage));
            return null;
        }
        if (checkRegularFile && Files.exists(resolved)) {
            requireRegularFile(resolved, field, issues);
        }
        return resolved;
    }

    private static boolean conflictsWithReservedPath(Path candidate, Path policyPath,
            Map<String, List<Path>> assets) {
        Path normalized = candidate.toAbsolutePath().normalize();
        if (policyPath != null && pathsOverlap(normalized,
                policyPath.toAbsolutePath().normalize())) return true;
        return assets.values().stream().flatMap(Collection::stream)
                .map(path -> path.toAbsolutePath().normalize())
                .anyMatch(path -> pathsOverlap(normalized, path));
    }

    private static boolean pathsOverlap(Path left, Path right) {
        if (left.equals(right) || left.startsWith(right) || right.startsWith(left)) return true;
        if (!Files.exists(left, LinkOption.NOFOLLOW_LINKS)
                || !Files.exists(right, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            return Files.isSameFile(left, right);
        } catch (IOException cannotProveDistinct) {
            return true;
        }
    }

    private static final class AssetScanBudget {
        private int visited;
        private boolean exhausted;
        private boolean reported;

        private boolean visit() {
            if (exhausted) return false;
            exhausted = ++visited > ProjectPolicyLoader.MAX_ASSET_FILES;
            return !exhausted;
        }

        private void report(String field, List<PolicyIssue> issues) {
            if (reported) return;
            reported = true;
            issues.add(error("asset_scan_limit", field,
                    "Cumulative asset scan exceeded " + ProjectPolicyLoader.MAX_ASSET_FILES
                            + " files/directories; narrow the configured globs."));
        }
    }
}
