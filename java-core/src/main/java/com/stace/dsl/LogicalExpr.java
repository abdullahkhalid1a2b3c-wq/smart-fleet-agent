package com.stace.dsl;

import java.util.Objects;

/**
 * Immutable AST node representing a binary logical combination ({@code AND}, {@code OR})
 * of two {@link ConditionExpr} operands.
 *
 * Preconditions:
 * - left must not be null.
 * - operator must not be null.
 * - right must not be null.
 *
 * Postconditions:
 * - Instances are strictly immutable.
 */
public final class LogicalExpr implements ConditionExpr {

    /**
     * Supported binary logical operators.
     */
    public enum Operator {
        AND("AND"),
        OR("OR");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String getSymbol() {
            return symbol;
        }

        /**
         * Parses a DSL logical operator keyword into its {@link Operator} enum constant.
         *
         * @param symbol operator keyword text
         * @return matching Operator
         * @throws IllegalArgumentException if symbol is null or unsupported
         */
        public static Operator fromSymbol(String symbol) {
            if (symbol == null) {
                throw new IllegalArgumentException("logical operator symbol cannot be null");
            }
            for (Operator op : values()) {
                if (op.symbol.equals(symbol)) {
                    return op;
                }
            }
            throw new IllegalArgumentException("Unsupported logical operator: " + symbol);
        }
    }

    private final ConditionExpr left;
    private final Operator operator;
    private final ConditionExpr right;

    /**
     * Constructs a LogicalExpr AST node.
     *
     * @param left     left-hand condition (non-null)
     * @param operator logical operator (non-null)
     * @param right    right-hand condition (non-null)
     */
    public LogicalExpr(ConditionExpr left, Operator operator, ConditionExpr right) {
        if (left == null) {
            throw new IllegalArgumentException("left condition cannot be null");
        }
        if (operator == null) {
            throw new IllegalArgumentException("logical operator cannot be null");
        }
        if (right == null) {
            throw new IllegalArgumentException("right condition cannot be null");
        }
        this.left = left;
        this.operator = operator;
        this.right = right;
    }

    public ConditionExpr getLeft() {
        return left;
    }

    public Operator getOperator() {
        return operator;
    }

    public ConditionExpr getRight() {
        return right;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LogicalExpr that)) return false;
        return Objects.equals(left, that.left)
                && operator == that.operator
                && Objects.equals(right, that.right);
    }

    @Override
    public int hashCode() {
        return Objects.hash(left, operator, right);
    }

    @Override
    public String toString() {
        return "(" + left + " " + operator.getSymbol() + " " + right + ")";
    }
}
