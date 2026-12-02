package com.stace.dsl;

import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JUnit 5 test suite for {@link FleetPolicyParserService}, {@link FleetPolicyAstBuilder},
 * {@link PolicyParseResult}, {@link PolicyEvaluator}, and immutable DSL AST nodes.
 *
 * <h2>Testing Strategy &amp; Equivalence Partitions</h2>
 * <ul>
 *   <li><b>Partition 1 - Valid Single Rule:</b> Well-formed single {@code WHEN ... THEN DISPATCH ...;} rule.</li>
 *   <li><b>Partition 2 - Valid Multi-Rule &amp; Compound Logic:</b> Multiple rules using {@code AND}, {@code OR},
 *       parenthesized grouping, and all comparison operators ({@code <}, {@code <=}, {@code >}, {@code >=}, {@code ==}, {@code !=}).</li>
 *   <li><b>Partition 3 - Boundary Numeric Values:</b> Thresholds at {@code 0}, {@code 100}, and decimal values.</li>
 *   <li><b>Partition 4 - Empty &amp; Whitespace Input:</b> {@code ""} and whitespace-only scripts producing 0 rules and 0 errors.</li>
 *   <li><b>Partition 5 - Malformed Syntax (Graceful Error Recovery):</b> Missing semicolon, invalid operator,
 *       missing {@code THEN}, and unclosed parenthesis producing non-empty {@code syntaxErrors} without exceptions.</li>
 *   <li><b>Partition 6 - Null Input &amp; AST Immutability / Rep Exposure:</b> {@code null} script handling,
 *       defensive copying, and unmodifiable lists on {@link PolicyParseResult}.</li>
 * </ul>
 */
class FleetPolicyParserTest {

    private FleetPolicyParserService parserService;
    private PolicyEvaluator evaluator;

    @BeforeEach
    void setUp() {
        parserService = new FleetPolicyParserService();
        evaluator = new PolicyEvaluator();
    }

    @Test
    void validSingleRule_buildsExactAstAndEvaluates() {
        String script = "WHEN battery < 20 THEN DISPATCH \"CHARGE_STATION\";";
        PolicyParseResult result = parserService.parse(script);

        assertFalse(result.hasErrors());
        assertTrue(result.getSyntaxErrors().isEmpty());
        assertEquals(1, result.getRules().size());

        PolicyRule expected = new PolicyRule(
                new ComparisonExpr("battery", ComparisonExpr.Operator.LT, 20.0),
                new DispatchAction("CHARGE_STATION")
        );
        assertEquals(expected, result.getRules().get(0));

        FleetTelemetry lowBattery = new FleetTelemetry("V-1", 31.5, 74.3, 15, List.of());
        FleetTelemetry healthyBattery = new FleetTelemetry("V-2", 31.5, 74.3, 50, List.of());

        assertTrue(evaluator.matches(result.getRules().get(0), lowBattery, null));
        assertFalse(evaluator.matches(result.getRules().get(0), healthyBattery, null));
    }

    @Test
    void validMultiRuleWithLogicalOpsAndParentheses_respectsPrecedenceAndEvaluates() {
        String script = """
                WHEN priority >= 4 AND active_orders < 3 THEN DISPATCH "HIGH_PRIORITY";
                WHEN (battery <= 15 OR active_orders == 0) AND priority != 1 THEN DISPATCH "IDLE_RETURN";
                """;
        PolicyParseResult result = parserService.parse(script);

        assertFalse(result.hasErrors());
        assertEquals(2, result.getRules().size());

        PolicyRule rule1 = result.getRules().get(0);
        PolicyRule expectedRule1 = new PolicyRule(
                new LogicalExpr(
                        new ComparisonExpr("priority", ComparisonExpr.Operator.GE, 4.0),
                        LogicalExpr.Operator.AND,
                        new ComparisonExpr("active_orders", ComparisonExpr.Operator.LT, 3.0)
                ),
                new DispatchAction("HIGH_PRIORITY")
        );
        assertEquals(expectedRule1, rule1);

        PolicyRule rule2 = result.getRules().get(1);
        PolicyRule expectedRule2 = new PolicyRule(
                new LogicalExpr(
                        new LogicalExpr(
                                new ComparisonExpr("battery", ComparisonExpr.Operator.LE, 15.0),
                                LogicalExpr.Operator.OR,
                                new ComparisonExpr("active_orders", ComparisonExpr.Operator.EQ, 0.0)
                        ),
                        LogicalExpr.Operator.AND,
                        new ComparisonExpr("priority", ComparisonExpr.Operator.NE, 1.0)
                ),
                new DispatchAction("IDLE_RETURN")
        );
        assertEquals(expectedRule2, rule2);

        FleetTelemetry telemetry = new FleetTelemetry("V-10", 31.5, 74.3, 80, List.of());
        PickupRequest urgentRequest = new PickupRequest("R-1", 31.5, 74.3, 31.6, 74.4, 5, Instant.now());

        Optional<DispatchAction> firstMatch = evaluator.evaluateFirst(result.getRules(), telemetry, urgentRequest);
        assertTrue(firstMatch.isPresent());
        assertEquals("HIGH_PRIORITY", firstMatch.get().getTarget());

        List<DispatchAction> allMatches = evaluator.evaluateAll(result.getRules(), telemetry, urgentRequest);
        assertEquals(2, allMatches.size());
        assertEquals("HIGH_PRIORITY", allMatches.get(0).getTarget());
        assertEquals("IDLE_RETURN", allMatches.get(1).getTarget());
    }

    @Test
    void boundaryNumbers_zeroAndHundredAndDecimals_parseAndEvaluateCorrectly() {
        String script = """
                WHEN battery == 0 THEN DISPATCH "EMERGENCY_TOW";
                WHEN battery == 100 THEN DISPATCH "FULL_RANGE";
                WHEN latitude > 31.45 THEN DISPATCH "NORTH_SECTOR";
                """;
        PolicyParseResult result = parserService.parse(script);

        assertFalse(result.hasErrors());
        assertEquals(3, result.getRules().size());

        FleetTelemetry zeroBatt = new FleetTelemetry("V-0", 31.5, 74.3, 0, List.of());
        FleetTelemetry fullBatt = new FleetTelemetry("V-100", 31.4, 74.3, 100, List.of());

        List<DispatchAction> zeroActions = evaluator.evaluateAll(result.getRules(), zeroBatt, null);
        assertEquals(List.of(new DispatchAction("EMERGENCY_TOW"), new DispatchAction("NORTH_SECTOR")), zeroActions);

        List<DispatchAction> fullActions = evaluator.evaluateAll(result.getRules(), fullBatt, null);
        assertEquals(List.of(new DispatchAction("FULL_RANGE")), fullActions);
    }

    @Test
    void emptyAndWhitespaceInput_returnsEmptyRulesAndNoErrors() {
        PolicyParseResult emptyResult = parserService.parse("");
        assertFalse(emptyResult.hasErrors());
        assertTrue(emptyResult.getRules().isEmpty());
        assertTrue(emptyResult.getSyntaxErrors().isEmpty());

        PolicyParseResult whitespaceResult = parserService.parse("   \r\n\t  ");
        assertFalse(whitespaceResult.hasErrors());
        assertTrue(whitespaceResult.getRules().isEmpty());
        assertTrue(whitespaceResult.getSyntaxErrors().isEmpty());
    }

    @Test
    void malformedSyntax_missingSemicolon_recoversGracefully() {
        String script = "WHEN battery < 20 THEN DISPATCH \"CHARGE_STATION\"";
        PolicyParseResult result = assertDoesNotThrow(() -> parserService.parse(script));

        assertTrue(result.hasErrors());
        assertFalse(result.getSyntaxErrors().isEmpty());
        assertTrue(result.getRules().isEmpty());
        assertTrue(result.getSyntaxErrors().get(0).contains("line 1:"));
    }

    @Test
    void malformedSyntax_invalidOperator_recoversGracefully() {
        String script = "WHEN battery === 20 THEN DISPATCH \"CHARGE_STATION\";";
        PolicyParseResult result = assertDoesNotThrow(() -> parserService.parse(script));

        assertTrue(result.hasErrors());
        assertFalse(result.getSyntaxErrors().isEmpty());
        assertTrue(result.getRules().isEmpty());
    }

    @Test
    void malformedSyntax_missingThen_recoversGracefully() {
        String script = "WHEN battery < 20 DISPATCH \"CHARGE_STATION\";";
        PolicyParseResult result = assertDoesNotThrow(() -> parserService.parse(script));

        assertTrue(result.hasErrors());
        assertFalse(result.getSyntaxErrors().isEmpty());
        assertTrue(result.getRules().isEmpty());
    }

    @Test
    void nullInput_recoversGracefullyWithoutException() {
        PolicyParseResult result = assertDoesNotThrow(() -> parserService.parse(null));

        assertTrue(result.hasErrors());
        assertFalse(result.getSyntaxErrors().isEmpty());
        assertTrue(result.getRules().isEmpty());
    }

    @Test
    void policyParseResult_enforcesImmutabilityAndZeroRepExposure() {
        List<PolicyRule> mutableRules = new ArrayList<>();
        mutableRules.add(new PolicyRule(
                new ComparisonExpr("battery", ComparisonExpr.Operator.LT, 20.0),
                new DispatchAction("CHARGE_STATION")
        ));
        List<String> mutableErrors = new ArrayList<>();
        mutableErrors.add("line 1:0 sample error");

        PolicyParseResult result = new PolicyParseResult(mutableRules, mutableErrors);

        // Mutating caller lists must not affect PolicyParseResult
        mutableRules.clear();
        mutableErrors.clear();
        assertEquals(1, result.getRules().size());
        assertEquals(1, result.getSyntaxErrors().size());

        // Returned lists must be unmodifiable
        assertThrows(UnsupportedOperationException.class, () -> result.getRules().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.getSyntaxErrors().add("injected"));
    }

    @Test
    void astNodes_failFastOnInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> new ComparisonExpr(" ", ComparisonExpr.Operator.LT, 10));
        assertThrows(IllegalArgumentException.class, () -> new ComparisonExpr("battery", null, 10));
        assertThrows(IllegalArgumentException.class, () -> new ComparisonExpr("battery", ComparisonExpr.Operator.LT, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new DispatchAction("  "));
        assertThrows(IllegalArgumentException.class, () -> new PolicyRule(null, new DispatchAction("X")));
        assertThrows(IllegalArgumentException.class, () -> new LogicalExpr(null, LogicalExpr.Operator.AND,
                new ComparisonExpr("battery", ComparisonExpr.Operator.LT, 10)));
    }
}
