package com.stace.dsl;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FleetPolicyErrorRecoveryTest {

    private final FleetPolicyParserService parserService = new FleetPolicyParserService();

    @Test
    void nullScriptReturnsGracefulSyntaxErrorWithoutThrowing() {
        PolicyParseResult result = parserService.parse(null);

        assertTrue(result.hasErrors());
        assertTrue(result.getRules().isEmpty());
        assertEquals(1, result.getSyntaxErrors().size());
        assertTrue(result.getSyntaxErrors().get(0).contains("line 0:0"));
    }

    @Test
    void emptyAndWhitespaceScriptsReturnNoRulesAndNoErrors() {
        PolicyParseResult emptyResult = parserService.parse("");
        PolicyParseResult blankResult = parserService.parse("   \r\n\t  ");

        assertFalse(emptyResult.hasErrors());
        assertTrue(emptyResult.getRules().isEmpty());
        assertFalse(blankResult.hasErrors());
        assertTrue(blankResult.getRules().isEmpty());
    }

    @Test
    void malformedScriptCollectsSyntaxErrorsWithLineAndColumnAndLeavesRulesEmpty() {
        String brokenScript = """
                rule missing_colon priority 10 when battery_pct < 15 then ROUTE_TO_CHARGER;
                rule bad_operator priority 5 : when speed_kmh === 90 then LOG_OVERSPEED_WARNING
                """;

        PolicyParseResult result = parserService.parse(brokenScript);

        assertTrue(result.hasErrors(), "Malformed script must report syntax errors");
        assertTrue(result.getRules().isEmpty(), "Rules must be empty when syntax errors exist");
        assertFalse(result.getSyntaxErrors().isEmpty());
        for (String err : result.getSyntaxErrors()) {
            assertTrue(err.startsWith("line "), "Error should include line coordinate: " + err);
        }
    }

    @Test
    void policyParseResultRejectsNullAndBlankInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyParseResult(null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyParseResult(List.of(), null));
        assertThrows(IllegalArgumentException.class,
                () -> new PolicyParseResult(List.of(), List.of("   ")));
    }
}
