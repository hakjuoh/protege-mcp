package io.github.hakjuoh.protege_mcp.core.policy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Uniform structured report of concrete effects applied by {@code project.yaml} during a tool
 * invocation. Tools omit {@link #FIELD} when no policy rule affected execution.
 */
public final class PolicyEffects {

    public static final String FIELD = "policy_effects";

    public static final String EFFECT_SKIPPED = "skipped";
    public static final String EFFECT_SEVERITY_OVERRIDDEN = "severity_overridden";
    public static final String EFFECT_DEFAULTED = "defaulted";
    public static final String EFFECT_WAIVED = "waived";
    public static final String EFFECT_ENFORCED = "enforced";

    public static final String DEFAULT_DISABLED_REASON =
            "Disabled in project.yaml (validation.structural.disabled)";
    public static final String DEFAULT_SEVERITY_OVERRIDE_REASON =
            "Severity overridden in project.yaml (validation.structural.severity_overrides)";
    public static final String DEFAULT_INCLUDE_QUALITY_SMELLS_REASON =
            "Enabled in project.yaml (validation.structural.include_quality_smells)";
    public static final String DEFAULT_WAIVER_REASON =
            "Waived in project.yaml (validation.waivers)";
    public static final String DEFAULT_OWL_PROFILE_REASON =
            "Defaulted from project.yaml (reasoning.owl_profile)";
    public static final String DEFAULT_CQ_REASON =
            "Defaulted from project.yaml (validation.competency_questions)";
    public static final String DEFAULT_REUSE_LEDGER_REASON =
            "Verified external IRIs enforced from project.yaml (external_terms)";

    private PolicyEffects() {
    }

    /** One concrete policy rule application recorded during tool execution. */
    public record Entry(String rule, String effect, List<String> items, String reason) {
        public Entry(String rule, String effect, List<String> items) {
            this(rule, effect, items, null);
        }

        public Entry {
            if (rule == null || rule.isBlank()) {
                throw new IllegalArgumentException("rule must be non-blank");
            }
            if (effect == null || effect.isBlank()) {
                throw new IllegalArgumentException("effect must be non-blank");
            }
            items = items == null ? List.of() : List.copyOf(items);
            reason = reason == null || reason.isBlank() ? null : reason.trim();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("rule", rule);
            map.put("effect", effect);
            map.put("items", items);
            if (reason != null) {
                map.put("reason", reason);
            }
            return map;
        }
    }

    /** Accumulates deduplicated policy effects in deterministic insertion order. */
    public static final class Builder {
        private final Map<String, EntryAccumulator> entries = new LinkedHashMap<>();

        public Builder record(String rule, String effect, String item) {
            return record(rule, effect, item, null);
        }

        public Builder record(String rule, String effect, String item, String reason) {
            if (item == null || item.isBlank()) {
                return this;
            }
            return record(rule, effect, List.of(item), reason);
        }

        public Builder record(String rule, String effect, Collection<String> items) {
            return record(rule, effect, items, null);
        }

        public Builder record(String rule, String effect, Collection<String> items, String reason) {
            if (rule == null || rule.isBlank() || effect == null || effect.isBlank()
                    || items == null || items.isEmpty()) {
                return this;
            }
            String normalizedReason = reason == null || reason.isBlank() ? null : reason.trim();
            String key = rule + "\u0000" + effect + "\u0000"
                    + (normalizedReason == null ? "" : normalizedReason);
            EntryAccumulator acc = entries.computeIfAbsent(
                    key, ignored -> new EntryAccumulator(rule, effect, normalizedReason));
            for (String item : items) {
                if (item != null && !item.isBlank()) {
                    acc.items.add(item);
                }
            }
            return this;
        }

        public Builder addAll(List<Map<String, Object>> rawEffects) {
            if (rawEffects == null || rawEffects.isEmpty()) {
                return this;
            }
            for (Map<String, Object> row : rawEffects) {
                if (row == null) {
                    continue;
                }
                Object rule = row.get("rule");
                Object effect = row.get("effect");
                Object rawItems = row.get("items");
                String reason = row.get("reason") instanceof String s && !s.isBlank() ? s : null;
                if (rule instanceof String r && effect instanceof String e
                        && rawItems instanceof Collection<?> col) {
                    List<String> items = new ArrayList<>(col.size());
                    for (Object item : col) {
                        if (item != null) {
                            items.add(String.valueOf(item));
                        }
                    }
                    record(r, e, items, reason);
                }
            }
            return this;
        }

        public boolean isEmpty() {
            for (EntryAccumulator acc : entries.values()) {
                if (!acc.items.isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        public List<Map<String, Object>> buildMaps() {
            List<Map<String, Object>> out = new ArrayList<>();
            for (EntryAccumulator acc : entries.values()) {
                if (!acc.items.isEmpty()) {
                    out.add(new Entry(acc.rule, acc.effect, List.copyOf(acc.items), acc.reason).toMap());
                }
            }
            return Collections.unmodifiableList(out);
        }

        /** Attach {@link #FIELD} to {@code target} only when at least one effect was recorded. */
        public void putInto(Map<String, Object> target) {
            Objects.requireNonNull(target, "target");
            List<Map<String, Object>> built = buildMaps();
            if (!built.isEmpty()) {
                target.put(FIELD, built);
            }
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Record configured {@code validation.structural} disabled checks and severity overrides. */
    public static void recordStructural(Builder builder, Collection<String> disabled,
            Map<String, String> severityOverrides) {
        recordStructural(builder, disabled, Map.of(), severityOverrides);
    }

    /**
     * Record configured {@code validation.structural} disabled checks (with per-check reasons)
     * and severity overrides.
     */
    public static void recordStructural(Builder builder, Collection<String> disabled,
            Map<String, String> disabledReasons, Map<String, String> severityOverrides) {
        recordStructural(builder, disabled, disabledReasons, severityOverrides, false);
    }

    /**
     * Record configured {@code validation.structural} quality-smell toggle, disabled checks
     * (with per-check reasons), and severity overrides.
     */
    public static void recordStructural(Builder builder, Collection<String> disabled,
            Map<String, String> disabledReasons, Map<String, String> severityOverrides,
            boolean includeQualitySmells) {
        if (builder == null) {
            return;
        }
        if (includeQualitySmells) {
            builder.record("validation.structural.include_quality_smells", EFFECT_ENFORCED,
                    "true", DEFAULT_INCLUDE_QUALITY_SMELLS_REASON);
        }
        if (disabled != null && !disabled.isEmpty()) {
            for (String id : disabled) {
                if (id == null || id.isBlank()) {
                    continue;
                }
                String configured = disabledReasons == null ? null : disabledReasons.get(id);
                String reason = configured != null && !configured.isBlank()
                        ? configured
                        : DEFAULT_DISABLED_REASON;
                builder.record("validation.structural.disabled", EFFECT_SKIPPED, id, reason);
            }
        }
        if (severityOverrides != null && !severityOverrides.isEmpty()) {
            List<String> overrides = new ArrayList<>(severityOverrides.size());
            severityOverrides.forEach((id, sev) -> {
                if (id != null && !id.isBlank() && sev != null && !sev.isBlank()) {
                    overrides.add(id + "=" + sev);
                }
            });
            builder.record("validation.structural.severity_overrides", EFFECT_SEVERITY_OVERRIDDEN,
                    overrides, DEFAULT_SEVERITY_OVERRIDE_REASON);
        }
    }

    /** Extract any applied governance waiver entries (including individual reasons) from QC stages. */
    public static void recordGovernanceWaivers(Builder builder, Collection<?> stageMaps) {
        if (builder == null || stageMaps == null) {
            return;
        }
        for (Object stageObj : stageMaps) {
            if (!(stageObj instanceof Map<?, ?> stage)) {
                continue;
            }
            if (!"governance".equals(stage.get("stage"))) {
                continue;
            }
            Object detailsObj = stage.get("details");
            if (!(detailsObj instanceof Map<?, ?> details)) {
                continue;
            }
            Object checksObj = details.get("checks");
            if (!(checksObj instanceof Collection<?> checks)) {
                continue;
            }
            for (Object checkObj : checks) {
                if (!(checkObj instanceof Map<?, ?> check)) {
                    continue;
                }
                Object waiversObj = check.get("waivers");
                if (!(waiversObj instanceof Collection<?> waivers)) {
                    continue;
                }
                for (Object waiverObj : waivers) {
                    if (waiverObj instanceof Map<?, ?> waiver) {
                        Object ruleId = waiver.get("rule_id");
                        Object focus = waiver.get("focus_iri");
                        Object rawReason = waiver.get("reason");
                        if (ruleId instanceof String r && !r.isBlank()) {
                            String item = focus instanceof String f && !f.isBlank() ? r + ":" + f : r;
                            String reason = rawReason instanceof String s && !s.isBlank()
                                    ? s.trim()
                                    : DEFAULT_WAIVER_REASON;
                            builder.record("validation.waivers", EFFECT_WAIVED, item, reason);
                        }
                    }
                }
            }
        }
    }

    /** Reusable strict JSON Schema for the optional {@code policy_effects} output array. */
    public static Map<String, Object> outputSchema() {
        Map<String, Object> ruleSchema = new LinkedHashMap<>();
        ruleSchema.put("type", "string");
        ruleSchema.put("minLength", 1);
        ruleSchema.put("maxLength", 128);
        ruleSchema.put("description",
                "Dot-separated project.yaml policy section or rule path that took effect "
                        + "(e.g. validation.structural.disabled, validation.structural.severity_overrides, "
                        + "validation.waivers, reasoning.owl_profile).");

        Map<String, Object> effectSchema = new LinkedHashMap<>();
        effectSchema.put("type", "string");
        effectSchema.put("minLength", 1);
        effectSchema.put("maxLength", 64);
        effectSchema.put("description",
                "Concrete action taken by the tool under that policy rule "
                        + "(e.g. skipped, severity_overridden, waived, defaulted, enforced).");

        Map<String, Object> itemsSchema = new LinkedHashMap<>();
        itemsSchema.put("type", "array");
        itemsSchema.put("items", Map.of("type", "string", "minLength", 1, "maxLength", 512));
        itemsSchema.put("maxItems", 200);
        itemsSchema.put("description",
                "Specific check IDs, finding keys, or setting values affected by this policy rule.");

        Map<String, Object> reasonSchema = new LinkedHashMap<>();
        reasonSchema.put("type", "string");
        reasonSchema.put("minLength", 1);
        reasonSchema.put("maxLength", 512);
        reasonSchema.put("description",
                "Factual reason why this policy effect occurred, including any project-configured "
                        + "rationale from project.yaml.");

        Map<String, Object> itemProps = new LinkedHashMap<>();
        itemProps.put("rule", Collections.unmodifiableMap(ruleSchema));
        itemProps.put("effect", Collections.unmodifiableMap(effectSchema));
        itemProps.put("items", Collections.unmodifiableMap(itemsSchema));
        itemProps.put("reason", Collections.unmodifiableMap(reasonSchema));

        Map<String, Object> entrySchema = new LinkedHashMap<>();
        entrySchema.put("type", "object");
        entrySchema.put("description",
                "One project.yaml policy rule application that affected this tool call.");
        entrySchema.put("properties", Collections.unmodifiableMap(itemProps));
        entrySchema.put("required", List.of("rule", "effect", "items"));
        entrySchema.put("additionalProperties", false);

        Map<String, Object> arraySchema = new LinkedHashMap<>();
        arraySchema.put("type", "array");
        arraySchema.put("description",
                "Concrete effects applied by the active project.yaml policy during this tool call "
                        + "(omitted when no policy rule affected execution).");
        arraySchema.put("items", Collections.unmodifiableMap(entrySchema));
        arraySchema.put("maxItems", 64);
        return Collections.unmodifiableMap(arraySchema);
    }

    private static final class EntryAccumulator {
        final String rule;
        final String effect;
        final String reason;
        final Set<String> items = new LinkedHashSet<>();

        EntryAccumulator(String rule, String effect, String reason) {
            this.rule = rule;
            this.effect = effect;
            this.reason = reason;
        }
    }
}
