package com.stace.dsl;

import java.util.Objects;

/**
 * Immutable AST node representing a single {@code WHEN <condition> THEN <action>;} policy rule.
 *
 * Preconditions:
 * - condition must not be null.
 * - action must not be null.
 *
 * Postconditions:
 * - Instances are strictly immutable.
 */
public final class PolicyRule {
    private final ConditionExpr condition;
    private final DispatchAction action;

    /**
     * Constructs a PolicyRule AST node.
     *
     * @param condition rule trigger condition (non-null)
     * @param action    action to execute when condition matches (non-null)
     */
    public PolicyRule(ConditionExpr condition, DispatchAction action) {
        if (condition == null) {
            throw new IllegalArgumentException("condition cannot be null");
        }
        if (action == null) {
            throw new IllegalArgumentException("action cannot be null");
        }
        this.condition = condition;
        this.action = action;
    }

    public ConditionExpr getCondition() {
        return condition;
    }

    public DispatchAction getAction() {
        return action;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PolicyRule that)) return false;
        return Objects.equals(condition, that.condition)
                && Objects.equals(action, that.action);
    }

    @Override
    public int hashCode() {
        return Objects.hash(condition, action);
    }

    @Override
    public String toString() {
        return "WHEN " + condition + " THEN " + action + ";";
    }
}
