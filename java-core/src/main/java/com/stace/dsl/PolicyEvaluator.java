package com.stace.dsl;

import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Evaluates immutable {@link PolicyRule} ASTs against live {@link FleetTelemetry} and
 * {@link PickupRequest} state, or an explicit metric map.
 *
 * Preconditions:
 * - Rule, condition, and telemetry/metrics arguments must not be null.
 * - Any metric identifier referenced by a {@link ComparisonExpr} must exist in the evaluation context.
 *
 * Postconditions:
 * - Evaluation is pure and side-effect free; input DTOs and AST nodes are never mutated.
 */
public final class PolicyEvaluator {

    /**
     * Evaluates whether a single {@link PolicyRule} matches the given telemetry and optional pickup request.
     *
     * @param rule      policy rule to evaluate (non-null)
     * @param telemetry vehicle telemetry snapshot (non-null)
     * @param request   pickup request context (nullable if rule only inspects telemetry)
     * @return true if the rule's condition evaluates to true
     * @throws IllegalArgumentException if rule or telemetry is null, or a referenced metric is unavailable
     */
    public boolean matches(PolicyRule rule, FleetTelemetry telemetry, PickupRequest request) {
        if (rule == null) {
            throw new IllegalArgumentException("rule cannot be null");
        }
        Map<String, Double> metrics = extractMetrics(telemetry, request);
        return evaluateCondition(rule.getCondition(), metrics);
    }

    /**
     * Evaluates whether a single {@link PolicyRule} matches the given metric map.
     *
     * @param rule    policy rule to evaluate (non-null)
     * @param metrics map of metric name to numeric value (non-null)
     * @return true if the rule's condition evaluates to true
     * @throws IllegalArgumentException if rule or metrics is null, or a referenced metric is missing
     */
    public boolean matches(PolicyRule rule, Map<String, Double> metrics) {
        if (rule == null) {
            throw new IllegalArgumentException("rule cannot be null");
        }
        return evaluateCondition(rule.getCondition(), metrics);
    }

    /**
     * Evaluates a list of rules in order and returns the {@link DispatchAction} of the first matching rule.
     *
     * @param rules     ordered list of policy rules (non-null)
     * @param telemetry vehicle telemetry snapshot (non-null)
     * @param request   pickup request context (nullable)
     * @return Optional containing the first matching DispatchAction, or empty if none match
     */
    public Optional<DispatchAction> evaluateFirst(
            List<PolicyRule> rules,
            FleetTelemetry telemetry,
            PickupRequest request) {
        if (rules == null) {
            throw new IllegalArgumentException("rules cannot be null");
        }
        Map<String, Double> metrics = extractMetrics(telemetry, request);
        for (PolicyRule rule : rules) {
            if (rule == null) {
                throw new IllegalArgumentException("rules cannot contain null elements");
            }
            if (evaluateCondition(rule.getCondition(), metrics)) {
                return Optional.of(rule.getAction());
            }
        }
        return Optional.empty();
    }

    /**
     * Evaluates all rules in order and returns the {@link DispatchAction} for every matching rule.
     *
     * @param rules     ordered list of policy rules (non-null)
     * @param telemetry vehicle telemetry snapshot (non-null)
     * @param request   pickup request context (nullable)
     * @return unmodifiable list of matching DispatchActions
     */
    public List<DispatchAction> evaluateAll(
            List<PolicyRule> rules,
            FleetTelemetry telemetry,
            PickupRequest request) {
        if (rules == null) {
            throw new IllegalArgumentException("rules cannot be null");
        }
        Map<String, Double> metrics = extractMetrics(telemetry, request);
        List<DispatchAction> matched = new ArrayList<>();
        for (PolicyRule rule : rules) {
            if (rule == null) {
                throw new IllegalArgumentException("rules cannot contain null elements");
            }
            if (evaluateCondition(rule.getCondition(), metrics)) {
                matched.add(rule.getAction());
            }
        }
        return Collections.unmodifiableList(matched);
    }

    /**
     * Evaluates a {@link ConditionExpr} tree against a metric map.
     *
     * @param condition condition AST node (non-null)
     * @param metrics   metric values by identifier (non-null)
     * @return boolean evaluation result
     */
    public boolean evaluateCondition(ConditionExpr condition, Map<String, Double> metrics) {
        if (condition == null) {
            throw new IllegalArgumentException("condition cannot be null");
        }
        if (metrics == null) {
            throw new IllegalArgumentException("metrics cannot be null");
        }
        if (condition instanceof ComparisonExpr cmp) {
            Double actual = metrics.get(cmp.getMetric());
            if (actual == null) {
                throw new IllegalArgumentException("Unknown or missing metric: " + cmp.getMetric());
            }
            double target = cmp.getThreshold();
            return switch (cmp.getOperator()) {
                case LT -> actual < target;
                case LE -> actual <= target;
                case GT -> actual > target;
                case GE -> actual >= target;
                case EQ -> Double.compare(actual, target) == 0;
                case NE -> Double.compare(actual, target) != 0;
            };
        }
        if (condition instanceof LogicalExpr logical) {
            return switch (logical.getOperator()) {
                case AND -> evaluateCondition(logical.getLeft(), metrics)
                        && evaluateCondition(logical.getRight(), metrics);
                case OR -> evaluateCondition(logical.getLeft(), metrics)
                        || evaluateCondition(logical.getRight(), metrics);
            };
        }
        throw new IllegalArgumentException("Unsupported ConditionExpr: " + condition.getClass().getName());
    }

    /**
     * Extracts standard fleet and request metrics into an unmodifiable map.
     *
     * @param telemetry vehicle telemetry (non-null)
     * @param request   optional pickup request (nullable)
     * @return unmodifiable metric map
     */
    public static Map<String, Double> extractMetrics(FleetTelemetry telemetry, PickupRequest request) {
        if (telemetry == null) {
            throw new IllegalArgumentException("telemetry cannot be null");
        }
        Map<String, Double> metrics = new HashMap<>();
        metrics.put("battery", (double) telemetry.getBatteryPercent());
        metrics.put("battery_percent", (double) telemetry.getBatteryPercent());
        metrics.put("active_orders", (double) telemetry.getActiveOrderIds().size());
        metrics.put("latitude", telemetry.getLatitude());
        metrics.put("longitude", telemetry.getLongitude());

        if (request != null) {
            metrics.put("priority", (double) request.getPriority());
            metrics.put("pickup_lat", request.getPickupLat());
            metrics.put("pickup_lon", request.getPickupLon());
            metrics.put("dropoff_lat", request.getDropoffLat());
            metrics.put("dropoff_lon", request.getDropoffLon());
        }
        return Collections.unmodifiableMap(metrics);
    }
}
