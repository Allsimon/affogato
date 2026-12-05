package org.affogato.parser.test;

import static org.assertj.core.api.Assertions.assertThat;

import org.affogato.parser.ParseException;
import org.affogato.parser.Parser;
import org.affogato.parser.SyntaxTree;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class TreeSyntaxTest {
    @ParameterizedTest
    @MethodSource("org.affogato.parser.test.Samples#all")
    void everyPrefixGivesWhatTheParserGives(String sample) {
        Samples.prefixes(sample).forEach(src -> assertThat(fromTree(src)).isEqualTo(parsed(src)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{ ..., a }: a",
                "{ ..., }: 1",
                "./a${b}/",
                "let inherit \"${a}\"; in 1",
                "let inherit ${\"a\"}; in 1",
                "{ a = \"x\" ; b = ./c${d} ; }",
                "\"a\" ? b",
                "f \"a\" ./b${c} ''d''",
                "./a ${b}",
                "./a${b} ${c}",
                "[ ./a/ ]",
                "f ./a/",
                "[ let a = 1; in a ]",
                "a.b or let",
                "{ a = \"b }",
                "1 /* c",
                "a == b == c",
                "f (",
                "",
                " # only a comment"
            })
    void whereTheGrammarsOrThePositionsDiffer(String src) {
        assertThat(fromTree(src)).isEqualTo(parsed(src));
    }

    private static Object parsed(String src) {
        try {
            return Parser.parseSyntax(src);
        } catch (ParseException e) {
            return e.getMessage() + " at " + e.offset;
        }
    }

    private static Object fromTree(String src) {
        try {
            return Parser.parseSyntax(SyntaxTree.parse(src));
        } catch (ParseException e) {
            return e.getMessage() + " at " + e.offset;
        }
    }
}
