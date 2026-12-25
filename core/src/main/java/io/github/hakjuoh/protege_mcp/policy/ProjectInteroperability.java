package io.github.hakjuoh.protege_mcp.policy;

import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/** Stable identifiers pinned by the ontology RO-Crate interoperability profiles. */
public final class ProjectInteroperability {

    public static final String PROFILE_IRI =
            "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9";
    public static final String PROFILE_NAME = "Ontology Project RO-Crate Profile";
    public static final String PROFILE_VERSION = "0.9.0";
    public static final String DEFAULT_RO_CRATE_FORMAT = "ro-crate-1.1";
    public static final String OWL2_SPEC = "https://www.w3.org/TR/owl2-overview/";
    /** Self-describing protege-mcp release profile, declared on release-crate roots. */
    public static final String RELEASE_PROFILE =
            "https://hakjuoh.github.io/protege-mcp/profiles/ontology-release/0.9";
    public static final String RELEASE_PROFILE_NAME = "Ontology Release RO-Crate Profile";
    public static final String RELEASE_PROFILE_VERSION = "0.9.0";

    private ProjectInteroperability() {
    }

    public static RoCrateVersion roCrateVersion(String format) {
        return RoCrateVersion.fromFormat(format);
    }
}
