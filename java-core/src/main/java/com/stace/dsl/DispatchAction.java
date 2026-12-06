package com.stace.dsl;

import java.util.Objects;

/**
 * Immutable AST node representing a {@code DISPATCH "<TARGET>"} action.
 *
 * Preconditions:
 * - target must not be null or blank.
 *
 * Postconditions:
 * - Instances are strictly immutable.
 */
public final class DispatchAction {
    private final String target;

    /**
     * Constructs a DispatchAction AST node.
     *
     * @param target dispatch target identifier (non-null, non-blank)
     */
    public DispatchAction(String target) {
        if (target == null || target.isBlank()) {
            throw new IllegalArgumentException("dispatch target cannot be null or blank");
        }
        this.target = target;
    }

    public String getTarget() {
        return target;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DispatchAction that)) return false;
        return Objects.equals(target, that.target);
    }

    @Override
    public int hashCode() {
        return Objects.hash(target);
    }

    @Override
    public String toString() {
        return "DISPATCH \"" + target + "\"";
    }
}
