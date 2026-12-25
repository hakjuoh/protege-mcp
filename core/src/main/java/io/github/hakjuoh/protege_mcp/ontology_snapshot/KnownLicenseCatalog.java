package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Canonical lookup for widely used SPDX / Creative Commons / OSI open-license URIs.
 * Purely standards-based and ontology-agnostic: unknown or custom license IRIs return
 * {@link Optional#empty()} so callers never fabricate license metadata.
 */
public final class KnownLicenseCatalog {

    public record LicenseInfo(String spdxId, String name, String description) {
    }

    private static final LicenseInfo CC_BY_4_0 = new LicenseInfo(
            "CC-BY-4.0",
            "Creative Commons Attribution 4.0 International",
            "Creative Commons Attribution 4.0 International license (SPDX: CC-BY-4.0).");
    private static final LicenseInfo CC_BY_3_0 = new LicenseInfo(
            "CC-BY-3.0",
            "Creative Commons Attribution 3.0 Unported",
            "Creative Commons Attribution 3.0 Unported license (SPDX: CC-BY-3.0).");
    private static final LicenseInfo CC_BY_SA_4_0 = new LicenseInfo(
            "CC-BY-SA-4.0",
            "Creative Commons Attribution Share Alike 4.0 International",
            "Creative Commons Attribution Share Alike 4.0 International license (SPDX: CC-BY-SA-4.0).");
    private static final LicenseInfo CC_BY_SA_3_0 = new LicenseInfo(
            "CC-BY-SA-3.0",
            "Creative Commons Attribution Share Alike 3.0 Unported",
            "Creative Commons Attribution Share Alike 3.0 Unported license (SPDX: CC-BY-SA-3.0).");
    private static final LicenseInfo CC_BY_NC_4_0 = new LicenseInfo(
            "CC-BY-NC-4.0",
            "Creative Commons Attribution Non Commercial 4.0 International",
            "Creative Commons Attribution Non Commercial 4.0 International license (SPDX: CC-BY-NC-4.0).");
    private static final LicenseInfo CC_BY_NC_SA_4_0 = new LicenseInfo(
            "CC-BY-NC-SA-4.0",
            "Creative Commons Attribution Non Commercial Share Alike 4.0 International",
            "Creative Commons Attribution Non Commercial Share Alike 4.0 International license (SPDX: CC-BY-NC-SA-4.0).");
    private static final LicenseInfo CC_BY_ND_4_0 = new LicenseInfo(
            "CC-BY-ND-4.0",
            "Creative Commons Attribution No Derivatives 4.0 International",
            "Creative Commons Attribution No Derivatives 4.0 International license (SPDX: CC-BY-ND-4.0).");
    private static final LicenseInfo CC0_1_0 = new LicenseInfo(
            "CC0-1.0",
            "Creative Commons Zero v1.0 Universal",
            "Creative Commons Zero v1.0 Universal public domain dedication (SPDX: CC0-1.0).");
    private static final LicenseInfo MIT = new LicenseInfo(
            "MIT",
            "MIT License",
            "MIT permissive open-source license (SPDX: MIT).");
    private static final LicenseInfo APACHE_2_0 = new LicenseInfo(
            "Apache-2.0",
            "Apache License 2.0",
            "Apache License, Version 2.0 (SPDX: Apache-2.0).");
    private static final LicenseInfo BSD_2_CLAUSE = new LicenseInfo(
            "BSD-2-Clause",
            "BSD 2-Clause \"Simplified\" License",
            "BSD 2-Clause Simplified License (SPDX: BSD-2-Clause).");
    private static final LicenseInfo BSD_3_CLAUSE = new LicenseInfo(
            "BSD-3-Clause",
            "BSD 3-Clause \"New\" or \"Revised\" License",
            "BSD 3-Clause Revised License (SPDX: BSD-3-Clause).");
    private static final LicenseInfo ISC = new LicenseInfo(
            "ISC",
            "ISC License",
            "ISC permissive open-source license (SPDX: ISC).");
    private static final LicenseInfo MPL_2_0 = new LicenseInfo(
            "MPL-2.0",
            "Mozilla Public License 2.0",
            "Mozilla Public License Version 2.0 (SPDX: MPL-2.0).");
    private static final LicenseInfo GPL_3_0 = new LicenseInfo(
            "GPL-3.0-only",
            "GNU General Public License v3.0 only",
            "GNU General Public License Version 3.0 (SPDX: GPL-3.0-only).");
    private static final LicenseInfo GPL_2_0 = new LicenseInfo(
            "GPL-2.0-only",
            "GNU General Public License v2.0 only",
            "GNU General Public License Version 2.0 (SPDX: GPL-2.0-only).");
    private static final LicenseInfo LGPL_3_0 = new LicenseInfo(
            "LGPL-3.0-only",
            "GNU Lesser General Public License v3.0 only",
            "GNU Lesser General Public License Version 3.0 (SPDX: LGPL-3.0-only).");
    private static final LicenseInfo AGPL_3_0 = new LicenseInfo(
            "AGPL-3.0-only",
            "GNU Affero General Public License v3.0 only",
            "GNU Affero General Public License Version 3.0 (SPDX: AGPL-3.0-only).");
    private static final LicenseInfo EPL_2_0 = new LicenseInfo(
            "EPL-2.0",
            "Eclipse Public License 2.0",
            "Eclipse Public License Version 2.0 (SPDX: EPL-2.0).");
    private static final LicenseInfo ODBL_1_0 = new LicenseInfo(
            "ODbL-1.0",
            "Open Data Commons Open Database License v1.0",
            "Open Data Commons Open Database License v1.0 (SPDX: ODbL-1.0).");
    private static final LicenseInfo OFL_1_1 = new LicenseInfo(
            "OFL-1.1",
            "SIL Open Font License 1.1",
            "SIL Open Font License 1.1 (SPDX: OFL-1.1).");

    private static final Map<String, LicenseInfo> BY_NORMALIZED_URI = Map.ofEntries(
            // Creative Commons
            Map.entry("creativecommons.org/licenses/by/4.0", CC_BY_4_0),
            Map.entry("creativecommons.org/licenses/by/3.0", CC_BY_3_0),
            Map.entry("creativecommons.org/licenses/by-sa/4.0", CC_BY_SA_4_0),
            Map.entry("creativecommons.org/licenses/by-sa/3.0", CC_BY_SA_3_0),
            Map.entry("creativecommons.org/licenses/by-nc/4.0", CC_BY_NC_4_0),
            Map.entry("creativecommons.org/licenses/by-nc-sa/4.0", CC_BY_NC_SA_4_0),
            Map.entry("creativecommons.org/licenses/by-nd/4.0", CC_BY_ND_4_0),
            Map.entry("creativecommons.org/publicdomain/zero/1.0", CC0_1_0),
            // SPDX
            Map.entry("spdx.org/licenses/cc-by-4.0", CC_BY_4_0),
            Map.entry("spdx.org/licenses/cc-by-3.0", CC_BY_3_0),
            Map.entry("spdx.org/licenses/cc-by-sa-4.0", CC_BY_SA_4_0),
            Map.entry("spdx.org/licenses/cc-by-sa-3.0", CC_BY_SA_3_0),
            Map.entry("spdx.org/licenses/cc-by-nc-4.0", CC_BY_NC_4_0),
            Map.entry("spdx.org/licenses/cc-by-nc-sa-4.0", CC_BY_NC_SA_4_0),
            Map.entry("spdx.org/licenses/cc-by-nd-4.0", CC_BY_ND_4_0),
            Map.entry("spdx.org/licenses/cc0-1.0", CC0_1_0),
            Map.entry("spdx.org/licenses/mit", MIT),
            Map.entry("spdx.org/licenses/apache-2.0", APACHE_2_0),
            Map.entry("spdx.org/licenses/bsd-2-clause", BSD_2_CLAUSE),
            Map.entry("spdx.org/licenses/bsd-3-clause", BSD_3_CLAUSE),
            Map.entry("spdx.org/licenses/isc", ISC),
            Map.entry("spdx.org/licenses/mpl-2.0", MPL_2_0),
            Map.entry("spdx.org/licenses/gpl-3.0-only", GPL_3_0),
            Map.entry("spdx.org/licenses/gpl-3.0", GPL_3_0),
            Map.entry("spdx.org/licenses/gpl-2.0-only", GPL_2_0),
            Map.entry("spdx.org/licenses/gpl-2.0", GPL_2_0),
            Map.entry("spdx.org/licenses/lgpl-3.0-only", LGPL_3_0),
            Map.entry("spdx.org/licenses/lgpl-3.0", LGPL_3_0),
            Map.entry("spdx.org/licenses/agpl-3.0-only", AGPL_3_0),
            Map.entry("spdx.org/licenses/agpl-3.0", AGPL_3_0),
            Map.entry("spdx.org/licenses/epl-2.0", EPL_2_0),
            Map.entry("spdx.org/licenses/odbl-1.0", ODBL_1_0),
            Map.entry("spdx.org/licenses/ofl-1.1", OFL_1_1),
            // OSI / upstream canonical URLs
            Map.entry("opensource.org/licenses/mit", MIT),
            Map.entry("opensource.org/license/mit", MIT),
            Map.entry("opensource.org/licenses/apache-2.0", APACHE_2_0),
            Map.entry("opensource.org/license/apache-2-0", APACHE_2_0),
            Map.entry("opensource.org/licenses/bsd-2-clause", BSD_2_CLAUSE),
            Map.entry("opensource.org/license/bsd-2-clause", BSD_2_CLAUSE),
            Map.entry("opensource.org/licenses/bsd-3-clause", BSD_3_CLAUSE),
            Map.entry("opensource.org/license/bsd-3-clause", BSD_3_CLAUSE),
            Map.entry("opensource.org/licenses/isc", ISC),
            Map.entry("opensource.org/licenses/mpl-2.0", MPL_2_0),
            Map.entry("opensource.org/licenses/gpl-3.0", GPL_3_0),
            Map.entry("opensource.org/licenses/lgpl-3.0", LGPL_3_0),
            Map.entry("opensource.org/licenses/epl-2.0", EPL_2_0),
            Map.entry("apache.org/licenses/license-2.0", APACHE_2_0),
            Map.entry("gnu.org/licenses/gpl-3.0", GPL_3_0),
            Map.entry("gnu.org/licenses/gpl-2.0", GPL_2_0),
            Map.entry("gnu.org/licenses/lgpl-3.0", LGPL_3_0),
            Map.entry("gnu.org/licenses/agpl-3.0", AGPL_3_0),
            Map.entry("mozilla.org/en-us/mpl/2.0", MPL_2_0),
            Map.entry("mozilla.org/mpl/2.0", MPL_2_0),
            Map.entry("eclipse.org/legal/epl-2.0", EPL_2_0),
            Map.entry("opendatacommons.org/licenses/odbl/1-0", ODBL_1_0),
            Map.entry("opendatacommons.org/licenses/odbl/1.0", ODBL_1_0));

    private KnownLicenseCatalog() {
    }

    /** Look up canonical SPDX metadata for a recognized license URI, or empty when unrecognized. */
    public static Optional<LicenseInfo> lookup(String uri) {
        if (uri == null || uri.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalize(uri);
        if (normalized == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_NORMALIZED_URI.get(normalized));
    }

    private static String normalize(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("https://")) {
            s = s.substring("https://".length());
        } else if (s.startsWith("http://")) {
            s = s.substring("http://".length());
        } else {
            return null;
        }
        if (s.startsWith("www.")) {
            s = s.substring("www.".length());
        }
        int query = s.indexOf('?');
        if (query >= 0) {
            s = s.substring(0, query);
        }
        int fragment = s.indexOf('#');
        if (fragment >= 0) {
            s = s.substring(0, fragment);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".html")) {
            s = s.substring(0, s.length() - ".html".length());
        } else if (s.endsWith(".txt")) {
            s = s.substring(0, s.length() - ".txt".length());
        } else if (s.endsWith(".php")) {
            s = s.substring(0, s.length() - ".php".length());
        }
        if (s.endsWith("/legalcode")) {
            s = s.substring(0, s.length() - "/legalcode".length());
        } else if (s.endsWith("/deed.en")) {
            s = s.substring(0, s.length() - "/deed.en".length());
        } else if (s.endsWith("/legalcode.en")) {
            s = s.substring(0, s.length() - "/legalcode.en".length());
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.isEmpty() ? null : s;
    }
}
