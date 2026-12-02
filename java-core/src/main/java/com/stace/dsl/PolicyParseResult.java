package com.stace.dsl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable result of parsing a fleet policy DSL script, containing parsed
 * {@link PolicyRule} ASTs and any collected syntax error messages.
 *
 * Preconditions:
 * - rules must not be null and must contain no null elements.
 * - syntaxErrors must not be null and must contain no null or blank elements.
 *
 * Postconditions:
 * - Both {@code rules} and {@code syntaxErrors} are defensively copied and wrapped
 *   in {@link Collections#unmodifiableList(List)}, guaranteeing zero representation exposure.
 */
public final class PolicyParseResult {
    private final List<PolicyRule> rules;
    private final List<String> syntaxErrors;

    /**
     * Constructs an immutable PolicyParseResult.
     *
     * @param rules        list of parsed policy rules (non-null, no null elements)
     * @param syntaxErrors list of syntax error descriptions (non-null, no null/blank elements)
     */
    public PolicyParseResult(List<PolicyRule> rules, List<String> syntaxErrors) {
        if (rules == null) {
            throw new IllegalArgumentException("rules cannot be null");
        }
        if (syntaxErrors == null) {
            throw new IllegalArgumentException("syntaxErrors cannot be null");
        }
        List<PolicyRule> rulesCopy = new ArrayList<>(rules.size());
        for (PolicyRule rule : rules) {
            if (rule == null) {
                throw new IllegalArgumentException("rules cannot contain null elements");
            }
            rulesCopy.add(rule);
        }
        List<String> errorsCopy = new ArrayList<>(syntaxErrors.size());
        for (String err : syntaxErrors) {
            if (err == null || err.isBlank()) {
                throw new IllegalArgumentException("syntaxErrors cannot contain null or blank elements");
            }
            errorsCopy.add(err);
        }
        this.rules = Collections.unmodifiableList(rulesCopy);
        this.syntaxErrors = Collections.unmodifiableList(errorsCopy);
    }

    public List<PolicyRule> getRules() {
        return rules;
    }

    public List<String> getSyntaxErrors() {
        return syntaxErrors;
    }

    public boolean hasErrors() {
        return !syntaxErrors.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PolicyParseResult that)) return false;
        return Objects.equals(rules, that.rules)
                && Objects.equals(syntaxErrors, that.syntaxErrors);
    }

    @Override
    public int hashCode() {
        return Objects.hash(rules, syntaxErrors);
    }

    @Override
    public String toString() {
        return "PolicyParseResult{rules=" + rules.size() + ", syntaxErrors=" + syntaxErrors.size() + "}";
    }
}
