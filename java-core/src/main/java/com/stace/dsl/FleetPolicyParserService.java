package com.stace.dsl;

import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Service that lexes and parses fleet policy DSL scripts into immutable {@link PolicyParseResult}
 * objects using ANTLR 4 with graceful syntax error collection.
 *
 * Preconditions:
 * - Accepts any string input, including empty, malformed, or {@code null} scripts.
 *
 * Postconditions:
 * - Never throws uncaught syntax exceptions or writes to stderr/console listeners.
 * - Syntax errors include line and column coordinates and are returned in {@link PolicyParseResult#getSyntaxErrors()}.
 * - When syntax errors are present, {@link PolicyParseResult#getRules()} is empty.
 */
public final class FleetPolicyParserService {

    /**
     * Parses a fleet policy DSL script.
     *
     * @param script raw DSL script text (may be null or empty)
     * @return immutable {@link PolicyParseResult} containing parsed rules or syntax errors
     */
    public PolicyParseResult parse(String script) {
        if (script == null) {
            return new PolicyParseResult(
                    Collections.emptyList(),
                    List.of("line 0:0 policy script cannot be null")
            );
        }

        List<String> syntaxErrors = new ArrayList<>();
        BaseErrorListener collectingListener = new BaseErrorListener() {
            @Override
            public void syntaxError(
                    Recognizer<?, ?> recognizer,
                    Object offendingSymbol,
                    int line,
                    int charPositionInLine,
                    String msg,
                    RecognitionException e) {
                syntaxErrors.add("line " + line + ":" + charPositionInLine + " " + msg);
            }
        };

        FleetPolicyLexer lexer = new FleetPolicyLexer(CharStreams.fromString(script));
        lexer.removeErrorListeners();
        lexer.addErrorListener(collectingListener);

        CommonTokenStream tokens = new CommonTokenStream(lexer);
        FleetPolicyParser parser = new FleetPolicyParser(tokens);
        parser.removeErrorListeners();
        parser.addErrorListener(collectingListener);

        FleetPolicyParser.PolicyScriptContext tree = parser.policyScript();
        if (!syntaxErrors.isEmpty()) {
            return new PolicyParseResult(Collections.emptyList(), syntaxErrors);
        }

        try {
            FleetPolicyAstBuilder astBuilder = new FleetPolicyAstBuilder();
            List<PolicyRule> rules = astBuilder.build(tree);
            return new PolicyParseResult(rules, Collections.emptyList());
        } catch (IllegalArgumentException ex) {
            return new PolicyParseResult(
                    Collections.emptyList(),
                    List.of("line 0:0 " + ex.getMessage())
            );
        }
    }
}
