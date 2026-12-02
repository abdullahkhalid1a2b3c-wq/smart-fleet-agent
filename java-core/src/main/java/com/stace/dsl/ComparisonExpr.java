package com.stace.dsl;

import java.util.Objects;

/**
 * Immutable AST node representing a numeric metric comparison (e.g., {@code battery < 20}).
 *
 * Preconditions:
 * - metric must not be null or blank.
 * - operator must not be null.
 * - threshold must be a finite number (not NaN or infinite).
 *
 * Postconditions:
 * - Instances are strictly immutable.
 */
public final class ComparisonExpr implements ConditionExpr {

    /**
     * Supported relational comparison operators.
     */
    public enum Operator {
        LT("<"),
        LE("<="),
        GT(">"),
        GE(">="),
        EQ("=="),
        NE("!=");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String getSymbol() {
            return symbol;
        }

        /**
         * Parses a DSL operator symbol into its {@link Operator} enum constant.
         *
         * @param symbol operator token text
         * @return matching Operator
         * @throws IllegalArgumentException if symbol is null or unsupported
         */
        public static Operator fromSymbol(String symbol) {
            if (symbol == null) {
                throw new IllegalArgumentException("operator symbol cannot be null");
            }
            for (Operator op : values()) {
                if (op.symbol.equals(symbol)) {
                    return op;
                }
            }
            throw new IllegalArgumentException("Unsupported comparison operator: " + symbol);
        }
    }

    private final String metric;
    private final Operator operator;
    private final double threshold;

    /**
     * Constructs a ComparisonExpr AST node.
     *
     * @param metric    metric identifier (non-blank)
     * @param operator  comparison operator (non-null)
     * @param threshold numeric threshold (finite)
     */
    public ComparisonExpr(String metric, Operator operator, double threshold) {
        if (metric == null || metric.isBlank()) {
            throw new IllegalArgumentException("metric cannot be null or blank");
        }
        if (operator == null) {
            throw new IllegalArgumentException("operator cannot be null");
        }
        if (!Double.isFinite(threshold)) {
            throw new IllegalArgumentException("threshold must be finite");
        }
        this.metric = metric;
        this.operator = operator;
        this.threshold = threshold;
    }

    public String getMetric() {
        return metric;
    }

    public Operator getOperator() {
        return operator;
    }

    public double getThreshold() {
        return threshold;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ComparisonExpr that)) return false;
        return Double.compare(that.threshold, threshold) == 0
                && Objects.equals(metric, that.metric)
                && operator == that.operator;
    }

    @Override
    public int hashCode() {
        return Objects.hash(metric, operator, threshold);
    }

    @Override
    public String toString() {
        return metric + " " + operator.getSymbol() + " " + threshold;
    }
}
