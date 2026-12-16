package io.github.hakjuoh.protege_mcp.contracts;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Stable identity of the policy-controlled ontology project being evaluated. */
public record ProjectCoordinates(
        @JsonProperty("project_id") String projectId,
        @JsonProperty("plugin_version") String pluginVersion,
        @JsonProperty("root_ontology") String rootOntology,
        @JsonProperty("modules") List<String> modules) {

    public ProjectCoordinates {
        projectId = ContractValues.nonBlank(projectId, "project_id");
        pluginVersion = ContractValues.nonBlank(pluginVersion, "plugin_version");
        rootOntology = ContractValues.absoluteIri(rootOntology, "root_ontology");
        modules = ContractValues.strings(modules, "modules", true);
        for (String module : modules) {
            ContractValues.absoluteIri(module, "modules entry");
        }
    }
}
