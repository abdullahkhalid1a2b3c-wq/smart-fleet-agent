package com.stace.dsl;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PolicyParseResultRepExposureTest {

    @Test
    void returnedSyntaxErrorsListIsUnmodifiable() {
        PolicyParseResult result = new PolicyParseResult(
                List.of(),
                List.of("line 1:0 unexpected token")
        );

        assertThrows(UnsupportedOperationException.class,
                () -> result.getSyntaxErrors().add("injected error"));
    }

    @Test
    void returnedRulesListIsUnmodifiable() {
        PolicyParseResult result = new PolicyParseResult(List.of(), List.of());

        assertThrows(UnsupportedOperationException.class,
                () -> result.getRules().clear());
    }

    @Test
    void mutatingSourceListAfterConstructionDoesNotAffectResult() {
        List<String> mutableErrors = new ArrayList<>();
        mutableErrors.add("line 2:5 missing semicolon");

        PolicyParseResult result = new PolicyParseResult(List.of(), mutableErrors);
        mutableErrors.add("line 9:1 mutated after construction");
        mutableErrors.clear();

        assertEquals(1, result.getSyntaxErrors().size());
        assertEquals("line 2:5 missing semicolon", result.getSyntaxErrors().get(0));
    }
}
