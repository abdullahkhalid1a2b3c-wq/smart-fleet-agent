package com.stace.dsl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ANTLR 4 parse-tree visitor that converts a {@link FleetPolicyParser.PolicyScriptContext}
 * into an immutable list of {@link PolicyRule} AST nodes.
 *
 * Preconditions:
 * - The parse tree should be produced by {@link FleetPolicyParser} from a syntactically valid script.
 *
 * Postconditions:
 * - Returns strictly immutable AST nodes with no references to ANTLR parse-tree objects.
 */
public final class FleetPolicyAstBuilder extends FleetPolicyBaseVisitor<Object> {

    /**
     * Builds an immutable list of {@link PolicyRule}s from a parsed policy script.
     *
     * @param ctx root parse tree context (non-null)
     * @return unmodifiable list of parsed {@link PolicyRule} instances
     * @throws IllegalArgumentException if ctx is null
     */
    public List<PolicyRule> build(FleetPolicyParser.PolicyScriptContext ctx) {
        if (ctx == null) {
            throw new IllegalArgumentException("PolicyScriptContext cannot be null");
        }
        List<PolicyRule> rules = new ArrayList<>();
        for (FleetPolicyParser.PolicyRuleContext ruleCtx : ctx.policyRule()) {
            PolicyRule rule = visitPolicyRule(ruleCtx);
            if (rule != null) {
                rules.add(rule);
            }
        }
        return Collections.unmodifiableList(rules);
    }

    @Override
    public List<PolicyRule> visitPolicyScript(FleetPolicyParser.PolicyScriptContext ctx) {
        return build(ctx);
    }

    @Override
    public PolicyRule visitPolicyRule(FleetPolicyParser.PolicyRuleContext ctx) {
        if (ctx == null || ctx.condition() == null || ctx.action() == null) {
            return null;
        }
        ConditionExpr condition = (ConditionExpr) visit(ctx.condition());
        DispatchAction action = (DispatchAction) visit(ctx.action());
        if (condition == null || action == null) {
            return null;
        }
        return new PolicyRule(condition, action);
    }

    @Override
    public ConditionExpr visitParenCondition(FleetPolicyParser.ParenConditionContext ctx) {
        if (ctx == null || ctx.condition() == null) {
            return null;
        }
        return (ConditionExpr) visit(ctx.condition());
    }

    @Override
    public ConditionExpr visitAndCondition(FleetPolicyParser.AndConditionContext ctx) {
        return buildLogical(ctx.condition(0), LogicalExpr.Operator.AND, ctx.condition(1));
    }

    @Override
    public ConditionExpr visitOrCondition(FleetPolicyParser.OrConditionContext ctx) {
        return buildLogical(ctx.condition(0), LogicalExpr.Operator.OR, ctx.condition(1));
    }

    private ConditionExpr buildLogical(
            FleetPolicyParser.ConditionContext leftCtx,
            LogicalExpr.Operator operator,
            FleetPolicyParser.ConditionContext rightCtx) {
        if (leftCtx == null || rightCtx == null) {
            return null;
        }
        ConditionExpr left = (ConditionExpr) visit(leftCtx);
        ConditionExpr right = (ConditionExpr) visit(rightCtx);
        if (left == null || right == null) {
            return null;
        }
        return new LogicalExpr(left, operator, right);
    }

    @Override
    public ConditionExpr visitComparisonCondition(FleetPolicyParser.ComparisonConditionContext ctx) {
        if (ctx == null || ctx.IDENTIFIER() == null || ctx.compOp() == null || ctx.NUMBER() == null) {
            return null;
        }
        String metric = ctx.IDENTIFIER().getText();
        ComparisonExpr.Operator op = ComparisonExpr.Operator.fromSymbol(ctx.compOp().getText());
        double threshold = Double.parseDouble(ctx.NUMBER().getText());
        return new ComparisonExpr(metric, op, threshold);
    }

    @Override
    public DispatchAction visitDispatchActionRule(FleetPolicyParser.DispatchActionRuleContext ctx) {
        if (ctx == null || ctx.STRING() == null) {
            return null;
        }
        String raw = ctx.STRING().getText();
        String unquoted = (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\""))
                ? raw.substring(1, raw.length() - 1)
                : raw;
        return new DispatchAction(unquoted);
    }
}
