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

    private PolicyEffects() {
    }

    /** One concrete policy rule application recorded during tool execution. */
    public record Entry(String rule, String effect, List<String> items) {
        public Entry {
            if (rule == null || rule.isBlank()) {
                throw new IllegalArgumentException("rule must be non-blank");
            }
            if (effect == null || effect.isBlank()) {
                throw new IllegalArgumentException("effect must be non-blank");
            }
            items = items == null ? List.of() : List.copyOf(items);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("rule", rule);
            map.put("effect", effect);
            map.put("items", items);
            return map;
        }
    }

    /** Accumulates deduplicated policy effects in deterministic insertion order. */
    public static final class Builder {
        private final Map<String, EntryAccumulator> entries = new LinkedHashMap<>();

        public Builder record(String rule, String effect, String item) {
            if (item == null || item.isBlank()) {
                return this;
            }
            return record(rule, effect, List.of(item));
        }

        public Builder record(String rule, String effect, Collection<String> items) {
            if (rule == null || rule.isBlank() || effect == null || effect.isBlank()
                    || items == null || items.isEmpty()) {
                return this;
            }
            String key = rule + "\u0000" + effect;
            EntryAccumulator acc = entries.computeIfAbsent(
                    key, ignored -> new EntryAccumulator(rule, effect));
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
                if (rule instanceof String r && effect instanceof String e
                        && rawItems instanceof Collection<?> col) {
                    List<String> items = new ArrayList<>(col.size());
                    for (Object item : col) {
                        if (item != null) {
                            items.add(String.valueOf(item));
                        }
                    }
                    record(r, e, items);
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
                    out.add(new Entry(acc.rule, acc.effect, List.copyOf(acc.items)).toMap());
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
        if (builder == null) {
            return;
        }
        if (disabled != null && !disabled.isEmpty()) {
            builder.record("validation.structural.disabled", EFFECT_SKIPPED, disabled);
        }
        if (severityOverrides != null && !severityOverrides.isEmpty()) {
            List<String> overrides = new ArrayList<>(severityOverrides.size());
            severityOverrides.forEach((id, sev) -> {
                if (id != null && !id.isBlank() && sev != null && !sev.isBlank()) {
                    overrides.add(id + "=" + sev);
                }
            });
            builder.record("validation.structural.severity_overrides", EFFECT_SEVERITY_OVERRIDDEN, overrides);
        }
    }

    /** Extract any applied governance waiver rule IDs from a QC stage result map. */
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
                        if (ruleId instanceof String r && !r.isBlank()) {
                            String item = focus instanceof String f && !f.isBlank() ? r + ":" + f : r;
                            builder.record("validation.waivers", EFFECT_WAIVED, item);
                        }
                    }
                }
            }
        }
    }

    /** Reusable strict JSON Schema for the optional {@code policy_effects} output array. */
    public static Map<String, Object> outputSchema() {
        Map<String, Object> itemProps = new LinkedHashMap<>();
        itemProps.put("rule", Map.of("type", "string", "minLength", 1, "maxLength", 128));
        itemProps.put("effect", Map.of("type", "string", "minLength", 1, "maxLength", 64));
        itemProps.put("items", Map.of(
                "type", "array",
                "items", Map.of("type", "string", "minLength", 1, "maxLength", 512),
                "maxItems", 200));
        Map<String, Object> entrySchema = new LinkedHashMap<>();
        entrySchema.put("type", "object");
        entrySchema.put("properties", Collections.unmodifiableMap(itemProps));
        entrySchema.put("required", List.of("rule", "effect", "items"));
        entrySchema.put("additionalProperties", false);

        Map<String, Object> arraySchema = new LinkedHashMap<>();
        arraySchema.put("type", "array");
        arraySchema.put("items", Collections.unmodifiableMap(entrySchema));
        arraySchema.put("maxItems", 64);
        return Collections.unmodifiableMap(arraySchema);
    }

    private static final class EntryAccumulator {
        final String rule;
        final String effect;
        final Set<String> items = new LinkedHashSet<>();

        EntryAccumulator(String rule, String effect) {
            this.rule = rule;
            this.effect = effect;
        }
    }
}
