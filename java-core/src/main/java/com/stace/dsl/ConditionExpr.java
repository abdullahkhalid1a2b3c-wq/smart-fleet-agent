package com.stace.dsl;

/**
 * Sealed AST marker interface for boolean condition expressions in a fleet policy rule.
 *
 * Preconditions:
 * - Implementations must be strictly immutable and validate all fields on construction.
 *
 * Postconditions:
 * - Condition trees are thread-safe and free of representation exposure.
 */
public sealed interface ConditionExpr permits ComparisonExpr, LogicalExpr {
}
