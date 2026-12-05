package org.affogato.lsp.test;

import static org.affogato.lsp.Evaluator.MODULE_ARGUMENTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.affogato.lsp.Evaluator;
import org.affogato.lsp.Json;
import org.affogato.lsp.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerTest {
    private static final String URI = "file:///p/default.nix";
    private static final String DOCUMENT = "{\"textDocument\":{\"uri\":\"" + URI + "\"}}";

    private Server server = new Server();
    private int id;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    private static List<Object> names(Object symbols) {
        return list(symbols).stream().map(s -> map(s).get("name")).toList();
    }

    private static Map<String, Object> range(long startLine, long start, long endLine, long end) {
        return Map.of(
                "start", Map.of("line", startLine, "character", start),
                "end", Map.of("line", endLine, "character", end));
    }

    private List<Map<String, Object>> send(String method, String params) {
        return server.handle(Json.parse(
                "{\"jsonrpc\":\"2.0\",\"id\":" + (++id) + ",\"method\":\"" + method + "\",\"params\":" + params + "}"));
    }

    private Object result(String method, String params) {
        return send(method, params).getFirst().get("result");
    }

    private List<Map<String, Object>> open(String text) {
        return server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":"
                + "{\"textDocument\":{\"uri\":\"" + URI + "\",\"languageId\":\"nix\",\"version\":1,\"text\":"
                + Json.write(text) + "}}}"));
    }

    private static String at(int line, int character) {
        return "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"position\":{\"line\":" + line + ",\"character\":"
                + character + "}}";
    }

    @Test
    void initializesWithItsCapabilities() {
        assertThat(map(map(result("initialize", "{\"capabilities\":{}}")).get("capabilities")))
                .containsKeys("definitionProvider", "renameProvider", "documentFormattingProvider");
    }

    @Test
    void publishesTheLintersDiagnostics() {
        Map<String, Object> published = open("let unused = 1; in 2\n").getFirst();
        assertThat(published).containsEntry("method", "textDocument/publishDiagnostics");
        List<Object> diagnostics = list(map(published.get("params")).get("diagnostics"));
        assertThat(diagnostics).hasSize(1);
        assertThat(map(diagnostics.getFirst()))
                .containsEntry("code", "unused-let-binding")
                .containsEntry("severity", 2L)
                .containsEntry("range", range(0, 4, 0, 10));
    }

    @Test
    void resolvesAVariableToItsBinding() {
        open("let\n  name = 1;\nin\nname + name\n");
        assertThat(map(result("textDocument/definition", at(3, 1))).get("range"))
                .isEqualTo(range(1, 2, 1, 6));
    }

    @Test
    void renamesADefinitionAndItsUses() {
        open("let a = 1; in { inherit a; b = a; }\n");
        Object result = result(
                "textDocument/rename",
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"position\":{\"line\":0,\"character\":4},"
                        + "\"newName\":\"x\"}");
        assertThat(list(map(map(result).get("changes")).get(URI))).hasSize(3);
    }

    @Test
    void preparesToRenameALocalNameOnly() {
        open("let abc = 1; in abc + map\n");
        assertThat(result("textDocument/prepareRename", at(0, 17)))
                .isEqualTo(Map.of("range", range(0, 16, 0, 19), "placeholder", "abc"));
        assertThat(result("textDocument/prepareRename", at(0, 23))).isNull();
    }

    @Test
    void findsTheReferences() {
        open("x: [ x x (x: x) ]\n");
        Object references = result(
                "textDocument/references",
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"position\":{\"line\":0,\"character\":0},"
                        + "\"context\":{\"includeDeclaration\":false}}");
        assertThat(list(references)).hasSize(2);
    }

    @Test
    void highlightsTheDefinitionAndItsUses() {
        open("let a = 1; in [ a (a: a) a ]\n");
        assertThat(list(result("textDocument/documentHighlight", at(0, 16))))
                .containsExactly(
                        Map.of("range", range(0, 4, 0, 5), "kind", 3L),
                        Map.of("range", range(0, 16, 0, 17), "kind", 2L),
                        Map.of("range", range(0, 25, 0, 26), "kind", 2L));
    }

    @Test
    void completesTheNamesInScope() {
        open("let foo = 1; bar = 2; in f\n");
        List<Object> labels = list(result("textDocument/completion", at(0, 26))).stream()
                .map(i -> map(i).get("label"))
                .toList();
        assertThat(labels).contains("foo", "bar");
    }

    @Test
    void completesTheGlobalsAndKeywords() {
        open("let map = 1; in f\n");
        List<Map<String, Object>> items = list(result("textDocument/completion", at(0, 17))).stream()
                .map(ServerTest::map)
                .toList();
        assertThat(items)
                .contains(
                        Map.of("label", "import", "kind", 3L, "detail", "builtin"),
                        Map.of("label", "null", "kind", 21L, "detail", "builtin"),
                        Map.of("label", "inherit", "kind", 14L))
                .filteredOn(i -> i.get("label").equals("map"))
                .containsExactly(Map.of("label", "map", "kind", 6L));
    }

    private List<Object> labels(int line, int character) {
        return list(result("textDocument/completion", at(line, character))).stream()
                .map(i -> map(i).get("label"))
                .toList();
    }

    private List<Object> flakeLabels(String text, int character) {
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":"
                + "{\"textDocument\":{\"uri\":\"file:///p/flake.nix\",\"languageId\":\"nix\",\"version\":1,\"text\":"
                + Json.write(text) + "}}}"));
        return list(result(
                        "textDocument/completion",
                        "{\"textDocument\":{\"uri\":\"file:///p/flake.nix\"},\"position\":{\"line\":0,\"character\":"
                                + character + "}}"))
                .stream()
                .map(i -> map(i).get("label"))
                .toList();
    }

    @Test
    void completesAndDefinesTheNamesOfALocalWith() {
        open("let s = { a = 1; t = { b = 2; }; map = 3; }; a = 0; in with s; with t; [ b a map c ]\n");
        assertThat(labels(0, 74)).contains("a", "b", "s", "t").doesNotHaveDuplicates();
        assertThat(map(result("textDocument/definition", at(0, 73)))).containsEntry("range", range(0, 23, 0, 24));
        assertThat(map(result("textDocument/definition", at(0, 75)))).containsEntry("range", range(0, 45, 0, 46));
        assertThat(result("textDocument/definition", at(0, 77))).isNull();
        assertThat(result("textDocument/definition", at(0, 81))).isNull();
        open("with { x = 1; }; y\n");
        assertThat(labels(0, 18)).contains("x");
        open("let s.a = { x = 1; }; in with (s.a); y\n");
        assertThat(labels(0, 38)).contains("x");
    }

    @Test
    void goesToTheAttributeASelectionNames() {
        open("let x = { a.b = 1; \"c\" = { d = 2; }; }; y = x; in [ y.a.b x.\"c\".d (x ? c) y.e ]\n");
        assertThat(map(result("textDocument/definition", at(0, 56)))).containsEntry("range", range(0, 12, 0, 13));
        assertThat(map(result("textDocument/definition", at(0, 54)))).containsEntry("range", range(0, 10, 0, 11));
        assertThat(map(result("textDocument/definition", at(0, 64)))).containsEntry("range", range(0, 27, 0, 28));
        assertThat(map(result("textDocument/definition", at(0, 61)))).containsEntry("range", range(0, 19, 0, 22));
        assertThat(map(result("textDocument/definition", at(0, 71)))).containsEntry("range", range(0, 19, 0, 22));
        assertThat(result("textDocument/definition", at(0, 76))).isNull();
    }

    @Test
    void completesTheAttributesOfALocalSet() {
        open("let x = { a = 1; b.c = 2; \"d\" = 3; ${e} = 4; inherit f; }; in x.\n");
        assertThat(labels(0, 64)).containsExactly("a", "b", "d", "f");
        open("rec { x = { a.b = 1; a = { c = 2; }; }; y = x; z = y.a.; }\n");
        assertThat(labels(0, 55)).containsExactly("b", "c");
        open("let s = { a = { b = 1; }; }; inherit (s) a; in a.\n");
        assertThat(labels(0, 49)).containsExactly("b");
        open("let y = { b = 1; }; x = { inherit y; }; in x.y.\n");
        assertThat(labels(0, 47)).containsExactly("b");
    }

    @Test
    void completesKeywordSnippetsWhenTheClientTakesThem() {
        open("x\n");
        assertThat(list(result("textDocument/completion", at(0, 1))))
                .noneMatch(i -> map(i).get("kind").equals(15L));
        result(
                "initialize",
                "{\"capabilities\":{\"textDocument\":{\"completion\":{\"completionItem\":{\"snippetSupport\":true}}}}}");
        open("x\n");
        assertThat(list(result("textDocument/completion", at(0, 1))))
                .contains(Map.of(
                        "label",
                        "let … in",
                        "kind",
                        15L,
                        "filterText",
                        "let",
                        "insertText",
                        "let\n  ${1:name} = ${2:value};\nin\n${0}",
                        "insertTextFormat",
                        2L));
    }

    @Test
    void completesTheSchemaOfAFlake() {
        assertThat(flakeLabels("{ d }", 3)).containsExactly("description", "inputs", "outputs", "nixConfig");
        assertThat(flakeLabels("{ inputs.a.u }", 12)).containsExactly("url", "flake", "follows", "inputs");
        assertThat(flakeLabels("{ inputs = { a = { u }; }; }", 20)).contains("follows");
        assertThat(flakeLabels("{ outputs = { self }: { p }; }", 25)).contains("packages", "devShells");
        assertThat(flakeLabels("{ outputs = { self }: { packages.x }; }", 34)).contains("x86_64-linux");
        assertThat(flakeLabels("{ outputs = { self }: { nixosModules.x }; }", 38))
                .doesNotContain("x86_64-linux");
    }

    @Test
    void completesTheInputsOfAFlake() {
        String flake =
                "{ inputs.a.url = \"x\"; inputs = { b.url = \"y\"; }; outputs = { self, a, n }@inputs: inputs.a; }";
        assertThat(flakeLabels(flake, flake.indexOf("n }"))).containsExactly("b");
        assertThat(flakeLabels(flake, flake.indexOf("n }") + 1)).containsExactly("b");
        assertThat(flakeLabels(flake, flake.indexOf("inputs.a;") + 7)).containsExactly("self", "a", "b");
    }

    @Test
    void completesTheAttributesOfBuiltins() {
        open("let a = 1; in builtins.ma\n");
        assertThat(list(result("textDocument/completion", at(0, 25))))
                .contains(
                        Map.of("label", "mapAttrs", "kind", 3L, "detail", "builtin"),
                        Map.of("label", "true", "kind", 21L, "detail", "builtin"))
                .doesNotContain(Map.of("label", "a", "kind", 6L));
        open("x.builtins.\n");
        assertThat(list(result("textDocument/completion", at(0, 11))))
                .doesNotContain(Map.of("label", "mapAttrs", "kind", 3L, "detail", "builtin"));
        open("builtins: builtins.\n");
        assertThat(list(result("textDocument/completion", at(0, 19))))
                .contains(Map.of("label", "builtins", "kind", 6L))
                .doesNotContain(Map.of("label", "mapAttrs", "kind", 3L, "detail", "builtin"));
    }

    private static final class Nixpkgs implements Evaluator {
        final List<List<String>> asked = new ArrayList<>();
        String expression;
        boolean reset;

        @Override
        public List<String> names(List<String> path) {
            asked.add(path);
            return path.equals(List.of("slow")) ? null : List.of("hello", "help2man", "lib");
        }

        @Override
        public List<Attribute> describeAll(List<List<String>> paths) {
            return paths.stream().map(this::describe).toList();
        }

        Runnable described;

        @Override
        public void whenDescribed(List<List<String>> paths, Runnable then) {
            described = then;
        }

        @Override
        public Attribute describe(List<String> path) {
            asked.add(path);
            return switch (String.join(".", path)) {
                case "slow" -> null;
                case "stdenv.hostPlatform.system" ->
                    new Attribute("string", "\"x86_64-linux\"", null, null, null, null, null, null, null, null, 0, 0);
                case MODULE_ARGUMENTS + ".inputs.agenix.packages.x86_64-linux.default" ->
                    new Attribute("derivation", null, "agenix", "0.15", null, null, null, null, null, null, 0, 0);
                case "unstable.hello" ->
                    new Attribute("derivation", null, "hello", "2.13", null, null, null, null, null, null, 0, 0);
                case "hello" ->
                    new Attribute(
                            "derivation",
                            null,
                            "hello",
                            "2.12",
                            "Greets",
                            "https://h",
                            null,
                            null,
                            null,
                            "/p/hello.nix",
                            3,
                            1);
                case "lib.inc" ->
                    new Attribute("lambda", null, null, null, null, null, "Adds one.", null, null, "/p/lib.nix", 5, 9);
                case "lib" -> new Attribute("set", null, null, null, null, null, null, null, null, null, 0, 0);
                default -> new Attribute(null, null, null, null, null, null, null, null, null, null, 0, 0);
            };
        }

        final List<List<String>> options = new ArrayList<>();
        Map<String, String> optionSets;

        @Override
        public List<String> optionNames(List<String> path) {
            options.add(path);
            return path.equals(List.of("services", "web")) ? List.of("enable", "hosts") : List.of();
        }

        @Override
        public Attribute describeOption(List<String> path) {
            options.add(path);
            return path.equals(List.of("services", "web", "enable"))
                    ? new Attribute(
                            "option",
                            "boolean",
                            null,
                            null,
                            "Whether to serve.",
                            null,
                            null,
                            "false",
                            null,
                            "/m.nix",
                            3,
                            5)
                    : new Attribute(null, null, null, null, null, null, null, null, null, null, 0, 0);
        }

        @Override
        public void configureOptions(Map<String, String> expressions) {
            optionSets = expressions;
        }

        final Map<String, Map<String, String>> projects = new LinkedHashMap<>();
        Nixpkgs project;
        String devenvOptions;

        @Override
        public String devenvOptions(String root) {
            return devenvOptions;
        }

        @Override
        public Evaluator project(String key, Map<String, String> options) {
            projects.put(key, options);
            if (project == null) project = new Nixpkgs();
            return project;
        }

        final Map<String, String> flakes = new LinkedHashMap<>();
        Nixpkgs flake;

        @Override
        public Evaluator flake(String key, String expression) {
            flakes.put(key, expression);
            if (flake == null) flake = new Nixpkgs();
            return flake;
        }

        Progress progress;

        @Override
        public void progress(Progress progress) {
            this.progress = progress;
        }

        Failures failures;

        @Override
        public void failures(Failures failures) {
            this.failures = failures;
        }

        @Override
        public void configure(String expression) {
            this.expression = expression;
        }

        @Override
        public void reset() {
            reset = true;
        }

        String saved;

        @Override
        public void saved(String path) {
            saved = path;
        }
    }

    @Test
    void completesTheAttributesOfNixpkgs() {
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        open("{ pkgs, ... }: pkgs.python3Packages.hel\n");
        assertThat(map(result("textDocument/completion", at(0, 39))))
                .containsEntry("isIncomplete", false)
                .containsEntry(
                        "items",
                        List.of(
                                Map.of(
                                        "label",
                                        "hello",
                                        "kind",
                                        5L,
                                        "data",
                                        Map.of("path", List.of("python3Packages", "hello"))),
                                Map.of(
                                        "label",
                                        "help2man",
                                        "kind",
                                        5L,
                                        "data",
                                        Map.of("path", List.of("python3Packages", "help2man")))));
        open("lib.\n");
        result("textDocument/completion", at(0, 4));
        open("pkgs.slow.\n");
        assertThat(map(result("textDocument/completion", at(0, 10))))
                .containsEntry("isIncomplete", true)
                .containsEntry("items", List.of());
        assertThat(nixpkgs.asked).containsExactly(List.of("python3Packages"), List.of("lib"), List.of("slow"));
        open("let pkgs = { a = 1; }; in pkgs.\n");
        assertThat(list(result("textDocument/completion", at(0, 31)))).isNotEmpty();
        assertThat(nixpkgs.asked).hasSize(3);
    }

    @Test
    void describesTheAttributesOfNixpkgs() {
        server = new Server(new Nixpkgs());
        open("{ pkgs, lib }: [ pkgs.hello lib.inc pkgs.none ]\n");
        assertThat(map(result("textDocument/hover", at(0, 23))))
                .containsEntry("contents", Map.of("kind", "markdown", "value", "`hello` 2.12\n\nGreets\n\nhttps://h"))
                .containsEntry("range", range(0, 22, 0, 27));
        assertThat(map(map(result("textDocument/hover", at(0, 33))).get("contents")))
                .containsEntry("value", "`lambda`\n\nAdds one.");
        assertThat(result("textDocument/hover", at(0, 42))).isNull();
        assertThat(result("textDocument/definition", at(0, 23)))
                .isEqualTo(Map.of("uri", "file:///p/hello.nix", "range", range(2, 0, 2, 0)));
        assertThat(result("textDocument/definition", at(0, 18)))
                .isEqualTo(Map.of("uri", URI, "range", range(0, 2, 0, 6)));
    }

    @Test
    void describesTheArgumentsOfAPackage() {
        server = new Server(new Nixpkgs());
        open("{ lib, hello, mine }: lib.getExe hello mine\n");
        Map<String, Object> hello = Map.of("uri", "file:///p/hello.nix", "range", range(2, 0, 2, 0));
        assertThat(result("textDocument/definition", at(0, 8))).isEqualTo(hello);
        assertThat(result("textDocument/definition", at(0, 34))).isEqualTo(hello);
        assertThat(map(result("textDocument/hover", at(0, 34))))
                .containsEntry("contents", Map.of("kind", "markdown", "value", "`hello` 2.12\n\nGreets\n\nhttps://h"))
                .containsEntry("range", range(0, 33, 0, 38));
        assertThat(result("textDocument/definition", at(0, 40)))
                .isEqualTo(Map.of("uri", URI, "range", range(0, 14, 0, 18)));
        open("{ config, lib, hello, ... }: lib.getExe hello\n");
        assertThat(result("textDocument/definition", at(0, 41)))
                .isEqualTo(Map.of("uri", URI, "range", range(0, 15, 0, 20)));
    }

    @Test
    void hintsTheVersionsOfPackages() {
        server = new Server(new Nixpkgs());
        open("{ pkgs, lib }: [ pkgs.hello pkgs.slow lib.inc pkgs.none ]\n");
        assertThat(result(
                        "textDocument/inlayHint",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}"))
                .isEqualTo(List.of(Map.of(
                        "position", Map.of("line", 0L, "character", 27L), "label", "2.12", "paddingLeft", true)));
    }

    @Test
    void hintsTheVersionsOfPackagesOfALetBoundNixpkgs() {
        server = new Server(new Nixpkgs());
        String hints = "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}";
        for (String pkgs : List.of(
                "nixpkgs.legacyPackages.x86_64-linux",
                "inputs.nixpkgs.legacyPackages.${system}",
                "import nixpkgs { inherit system; }",
                "(import <nixpkgs> { })")) {
            String text = "let pkgs = " + pkgs + "; in pkgs.hello\n";
            open(text);
            assertThat(result("textDocument/inlayHint", hints))
                    .as(pkgs)
                    .isEqualTo(List.of(Map.of(
                            "position",
                            Map.of("line", 0L, "character", (long) text.length() - 1),
                            "label",
                            "2.12",
                            "paddingLeft",
                            true)));
        }
        for (String pkgs : List.of("nixpkgs.packages.x86_64-linux", "callPackage ./. { }", "{ hello = 1; }")) {
            open("let pkgs = " + pkgs + "; in pkgs.hello\n");
            assertThat(list(result("textDocument/inlayHint", hints))).as(pkgs).isEmpty();
        }
    }

    @Test
    void describesTheNamesThatAWithOfNixpkgsBrings() {
        server = new Server(new Nixpkgs());
        open("{ pkgs, lib }: with pkgs; [ hello (with lib; inc) map none (x: x) ]\n");
        assertThat(map(map(result("textDocument/hover", at(0, 29))).get("contents")))
                .containsEntry("value", "`hello` 2.12\n\nGreets\n\nhttps://h");
        assertThat(map(map(result("textDocument/hover", at(0, 46))).get("contents")))
                .containsEntry("value", "`lambda`\n\nAdds one.");
        assertThat((String) map(map(result("textDocument/hover", at(0, 52))).get("contents"))
                        .get("value"))
                .startsWith("```nix\nbuiltins.map f list\n```");
        assertThat(result("textDocument/hover", at(0, 56))).isNull();
        assertThat(result("textDocument/hover", at(0, 66))).isNull();
        assertThat(result("textDocument/definition", at(0, 29)))
                .isEqualTo(Map.of("uri", "file:///p/hello.nix", "range", range(2, 0, 2, 0)));
        assertThat(result(
                        "textDocument/inlayHint",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}"))
                .isEqualTo(List.of(Map.of(
                        "position", Map.of("line", 0L, "character", 33L), "label", "2.12", "paddingLeft", true)));
    }

    @Test
    void describesTheSelectionsFromANameThatAWithOfNixpkgsBrings() {
        server = new Server(new Nixpkgs());
        open("{ pkgs }: with pkgs; [ unstable.hello unstable.none ]\n");
        assertThat(result(
                        "textDocument/inlayHint",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}"))
                .isEqualTo(List.of(Map.of(
                        "position", Map.of("line", 0L, "character", 37L), "label", "2.13", "paddingLeft", true)));
        assertThat(map(map(result("textDocument/hover", at(0, 33))).get("contents")))
                .containsEntry("value", "`hello` 2.13");
        assertThat(result("textDocument/hover", at(0, 48))).isNull();
    }

    @Test
    void describesTheArgumentsOfAModule() {
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        String selection = "inputs.agenix.packages.${pkgs.stdenv.hostPlatform.system}.default";
        open("{ config, pkgs, inputs, ... }: { a = [ " + selection + " ]; }\n");
        int end = 39 + selection.length();
        assertThat(result(
                        "textDocument/inlayHint",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}"))
                .isEqualTo(List.of(Map.of(
                        "position",
                        Map.of("line", 0L, "character", (long) end),
                        "label",
                        "0.15",
                        "paddingLeft",
                        true)));
        assertThat(map(map(result("textDocument/hover", at(0, end - 2))).get("contents")))
                .containsEntry("value", "`agenix` 0.15");
        open("{ config, inputs, ... }: { a = inputs.\n");
        assertThat(map(result("textDocument/completion", at(0, 38))))
                .extracting(c -> list(c.get("items")).getFirst())
                .isEqualTo(Map.of(
                        "label",
                        "hello",
                        "kind",
                        5L,
                        "data",
                        Map.of("path", List.of(MODULE_ARGUMENTS, "inputs", "hello"))));
        nixpkgs.asked.clear();
        open("{ inputs }: inputs.agenix.packages.x.default\n");
        assertThat(result("textDocument/hover", at(0, 40))).isNull();
        assertThat(nixpkgs.asked).isEmpty();
    }

    @Test
    void completesTheNamesThatAWithOfNixpkgsBrings() {
        server = new Server(new Nixpkgs());
        open("{ pkgs, help }: with pkgs; [ hel\n");
        Map<String, Object> completion = map(result("textDocument/completion", at(0, 32)));
        assertThat(completion).containsEntry("isIncomplete", false);
        assertThat(list(completion.get("items")))
                .contains(
                        Map.of("label", "help", "kind", 6L),
                        Map.of("label", "hello", "kind", 5L, "data", Map.of("path", List.of("hello"))),
                        Map.of("label", "help2man", "kind", 5L, "data", Map.of("path", List.of("help2man"))));
    }

    @Test
    void completesTheOptionsOfAModule() {
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        open("{ config, lib, ... }: { services.web.en\n");
        Map<String, Object> completion = map(result("textDocument/completion", at(0, 39)));
        assertThat(completion)
                .containsEntry("isIncomplete", false)
                .containsEntry(
                        "items",
                        List.of(Map.of(
                                "label",
                                "enable",
                                "kind",
                                10L,
                                "data",
                                Map.of("path", List.of("services", "web", "enable"), "option", true))));
        assertThat(map(result(
                        "completionItem/resolve",
                        Json.write(list(completion.get("items")).getFirst()))))
                .containsEntry("detail", "boolean");
        open("{ lib, ... }: { services = lib.mkIf true { web.e }; }\n");
        result("textDocument/completion", at(0, 48));
        open("{ a, b }: { services.web.e\n");
        assertThat(result("textDocument/completion", at(0, 26))).isInstanceOf(List.class);
        open("{ lib, ... }: let x = { services.web.e\n");
        assertThat(result("textDocument/completion", at(0, 38))).isInstanceOf(List.class);
        assertThat(nixpkgs.options)
                .containsExactly(
                        List.of("services", "web"), List.of("services", "web", "enable"), List.of("services", "web"));
    }

    @Test
    void completesTheOptionsOfASetStillOpen() {
        server = new Server(new Nixpkgs());
        open("{ lib, ... }: {\n  services = lib.mkIf (true) { web.e\n  x = [ \"}\" ];\n");
        assertThat(list(map(result("textDocument/completion", at(1, 36))).get("items")))
                .extracting(i -> map(i).get("label"))
                .containsExactly("enable");
    }

    @Test
    void describesTheOptionsOfAModule() {
        server = new Server(new Nixpkgs());
        open("{ config, ... }: { config.services.\"web\".enable = true; }\n");
        assertThat(map(map(result("textDocument/hover", at(0, 42))).get("contents")))
                .containsEntry("value", "`services.web.enable` boolean\n\nWhether to serve.\n\n*Default:* `false`");
        assertThat(result("textDocument/definition", at(0, 42)))
                .isEqualTo(Map.of("uri", "file:///m.nix", "range", range(2, 4, 2, 4)));
        assertThat(result("textDocument/hover", at(0, 22))).isNull();
    }

    @Test
    void listsTheOptionsOfAGroup() {
        server = new Server(new Nixpkgs());
        open("{ config, ... }: { services.web.enable = true; }\n");
        assertThat(map(map(result("textDocument/hover", at(0, 28))).get("contents")))
                .containsEntry("value", "`services.web`\n\n`enable`, `hosts`");
        assertThat(result("textDocument/hover", at(0, 20))).isNull();
    }

    @Test
    void configuresTheOptionSets() {
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        result("initialize", "{\"initializationOptions\":{\"options\":{\"nixos\":{\"expr\":\"o\"},\"x\":1}}}");
        assertThat(nixpkgs.optionSets).isEqualTo(Map.of("nixos", "o"));
    }

    @Test
    void warnsOfAFailedEvaluation() {
        Nixpkgs nixpkgs = new Nixpkgs();
        List<Map<String, Object>> sent = new ArrayList<>();
        server = new Server(nixpkgs, sent::add);
        result("initialize", "{\"capabilities\":{}}");
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}"));

        nixpkgs.failures.failed("Evaluating nixpkgs", "input 'github:NixOS/nixpkgs' is not in the Nix store");

        assertThat(sent)
                .containsExactly(Map.of(
                        "jsonrpc",
                        "2.0",
                        "method",
                        "window/showMessage",
                        "params",
                        Map.of(
                                "type",
                                2L,
                                "message",
                                "Evaluating nixpkgs failed: input 'github:NixOS/nixpkgs' is not in the Nix store")));
    }

    @Test
    void showsTheEvaluationsUnderWayToAClientThatTakesProgress() {
        Nixpkgs nixpkgs = new Nixpkgs();
        List<Map<String, Object>> sent = new ArrayList<>();
        server = new Server(nixpkgs, sent::add);
        result("initialize", "{\"capabilities\":{}}");
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}"));
        assertThat(nixpkgs.progress).isNull();

        result("initialize", "{\"capabilities\":{\"window\":{\"workDoneProgress\":true}}}");
        assertThat(nixpkgs.progress).isNull();
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}"));
        Runnable end = nixpkgs.progress.begin("Evaluating nixpkgs");
        String token = "affogato-progress-1";
        assertThat(sent)
                .containsExactly(
                        Map.of(
                                "jsonrpc",
                                "2.0",
                                "id",
                                token,
                                "method",
                                "window/workDoneProgress/create",
                                "params",
                                Map.of("token", token)),
                        Map.of(
                                "jsonrpc",
                                "2.0",
                                "method",
                                "$/progress",
                                "params",
                                Map.of(
                                        "token",
                                        token,
                                        "value",
                                        Map.of("kind", "begin", "title", "Evaluating nixpkgs"))));
        sent.clear();
        end.run();
        assertThat(sent)
                .containsExactly(Map.of(
                        "jsonrpc",
                        "2.0",
                        "method",
                        "$/progress",
                        "params",
                        Map.of("token", token, "value", Map.of("kind", "end"))));
        assertThat(server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"id\":\"" + token + "\",\"result\":null}")))
                .isEmpty();
    }

    @Test
    void asksTheClientToRefreshTheHintsOnceEvaluated() {
        Nixpkgs nixpkgs = new Nixpkgs();
        List<Map<String, Object>> sent = new ArrayList<>();
        server = new Server(nixpkgs, sent::add);
        result("initialize", "{\"capabilities\":{\"workspace\":{\"inlayHint\":{\"refreshSupport\":true}}}}");
        open("{ pkgs }: [ pkgs.hello pkgs.slow ]\n");
        String hints = "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 1, 0)) + "}";
        assertThat(list(result("textDocument/inlayHint", hints))).hasSize(1);
        Runnable described = nixpkgs.described;
        nixpkgs.described = null;
        result("textDocument/inlayHint", hints);
        assertThat(nixpkgs.described).isNull();
        described.run();
        assertThat(sent)
                .containsExactly(Map.of("jsonrpc", "2.0", "id", "affogato-1", "method", "workspace/inlayHint/refresh"));
        result("textDocument/inlayHint", hints);
        assertThat(nixpkgs.described).isNotNull();
    }

    @Test
    void resolvesTheCompletionsOfNixpkgs() {
        server = new Server(new Nixpkgs());
        open("{ pkgs, ... }: pkgs.hel\n");
        Map<String, Object> item =
                map(list(map(result("textDocument/completion", at(0, 23))).get("items"))
                        .getFirst());
        assertThat(item).containsEntry("data", Map.of("path", List.of("hello")));
        assertThat(map(result("completionItem/resolve", Json.write(item))))
                .containsEntry("detail", "2.12")
                .containsEntry("documentation", Map.of("kind", "markdown", "value", "Greets"));
    }

    @Test
    void configuresAndResetsTheEvaluator() {
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        result("initialize", "{\"initializationOptions\":{\"nixpkgs\":{\"expr\":\"import ./. { }\"}}}");
        assertThat(nixpkgs.expression).isEqualTo("import ./. { }");
        open("1\n");
        server.handle(
                Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didSave\",\"params\":" + DOCUMENT + "}"));
        assertThat(nixpkgs.saved).isEqualTo(java.net.URI.create(URI).getPath());
        assertThat(nixpkgs.reset).isFalse();
    }

    @Test
    void listsTheBindingsAsSymbols() {
        open("{\n  a = 1;\n  b.c = { d = 2; };\n}\n");
        List<Object> symbols = list(result("textDocument/documentSymbol", DOCUMENT));
        assertThat(names(symbols)).containsExactly("a", "b.c");
        assertThat(names(map(symbols.getLast()).get("children"))).containsExactly("d");
    }

    @Test
    void growsTheSelectionThroughTheTree() {
        open("{ a = [ b c ]; }");
        Object selection = list(result(
                        "textDocument/selectionRange",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"positions\":[{\"line\":0,\"character\":8}]}"))
                .getFirst();
        List<Object> ranges = new ArrayList<>();
        for (; selection != null; selection = map(selection).get("parent"))
            ranges.add(map(selection).get("range"));
        assertThat(ranges)
                .containsExactly(range(0, 8, 0, 9), range(0, 6, 0, 13), range(0, 2, 0, 14), range(0, 0, 0, 16));
    }

    @Test
    void linksThePathsAndUrls() {
        open("[ ./pkgs/a.nix ../b ./${x} <nixpkgs> https://a.org \"https://b.org/c?d=1\" \"see https://c.org\" ]");
        assertThat(list(result("textDocument/documentLink", DOCUMENT)))
                .containsExactly(
                        Map.of("range", range(0, 2, 0, 14), "target", "file:///p/pkgs/a.nix"),
                        Map.of("range", range(0, 15, 0, 19), "target", "file:///b"),
                        Map.of("range", range(0, 37, 0, 50), "target", "https://a.org"),
                        Map.of("range", range(0, 52, 0, 71), "target", "https://b.org/c?d=1"));
    }

    private void openFile(String uri, String text) {
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":"
                + "{\"textDocument\":{\"uri\":\"" + uri + "\",\"languageId\":\"nix\",\"version\":1,\"text\":"
                + Json.write(text) + "}}}"));
    }

    private static String atIn(String uri, int character) {
        return "{\"textDocument\":{\"uri\":\"" + uri + "\"},\"position\":{\"line\":0,\"character\":" + character
                + "},\"context\":{\"includeDeclaration\":true},\"newName\":\"baz\"}";
    }

    @Test
    void findsAndRenamesTheSelectionsOfAnAttributeOtherFilesImport(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("lib"));
        Files.writeString(dir.resolve("lib/default.nix"), "{ x }: { foo = 1; bar = 2; }");
        String b = "let l = import ./lib; in l.foo + (import ./lib/default.nix { }).foo + l.bar";
        Files.writeString(dir.resolve("b.nix"), b);
        Files.createDirectories(dir.resolve(".git"));
        Files.writeString(dir.resolve(".git/c.nix"), "(import ../lib).foo");
        result("initialize", "{\"capabilities\":{},\"rootUri\":\"" + dir.toUri() + "\"}");
        String lib = dir.resolve("lib/default.nix").toUri().toString();
        String bUri = dir.resolve("b.nix").toUri().toString();
        openFile(lib, "{ x }: { foo = 1; bar = 2; }");

        assertThat(list(result("textDocument/references", atIn(lib, 9))))
                .containsExactly(
                        Map.of("uri", lib, "range", range(0, 9, 0, 12)),
                        Map.of("uri", bUri, "range", range(0, 27, 0, 30)),
                        Map.of("uri", bUri, "range", range(0, 64, 0, 67)));
        assertThat(map(result("textDocument/prepareRename", atIn(lib, 9)))).containsEntry("placeholder", "foo");
        Map<String, Object> changes =
                map(map(result("textDocument/rename", atIn(lib, 9))).get("changes"));
        assertThat(changes.keySet()).containsExactly(lib, bUri);
        assertThat(list(changes.get(bUri))).hasSize(2);

        openFile(bUri, b);
        assertThat(result("textDocument/definition", atIn(bUri, 28)))
                .isEqualTo(Map.of("uri", lib, "range", range(0, 9, 0, 12)));
        assertThat(list(result("textDocument/references", atIn(bUri, 72)))).hasSize(2);
    }

    @Test
    void takesTheOptionsOfADevenvProjectInItsModules(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("devenv.yaml"), "inputs: {}\n");
        Files.writeString(dir.resolve("devenv.lock"), "{}");
        Files.createDirectories(dir.resolve("nix"));
        Files.writeString(dir.resolve("devenv.nix"), "{ pkgs, ... }: { imports = [ ./nix ]; }");
        Files.writeString(dir.resolve("nix/default.nix"), "{ pkgs, ... }: { imports = [ ../sub.nix ]; }");
        Nixpkgs nixpkgs = new Nixpkgs();
        nixpkgs.devenvOptions = "(import ./.devenv/bootstrap/default.nix { }).project.options";
        server = new Server(nixpkgs);
        String text = "{ config, ... }: { services.web.e";
        for (String file : List.of("sub.nix", "configuration.nix", "devenv.nix")) {
            String uri = dir.resolve(file).toUri().toString();
            openFile(uri, text);
            result("textDocument/completion", atIn(uri, 33));
        }
        String key = "devenv:" + dir;
        assertThat(nixpkgs.projects).isEqualTo(Map.of(key, Map.of("devenv", nixpkgs.devenvOptions)));
        assertThat(nixpkgs.project.options).hasSize(2);
        assertThat(nixpkgs.options).hasSize(1);

        String uri = dir.resolve("devenv.nix").toUri().toString();
        Map<String, Object> item =
                map(list(map(result("textDocument/completion", atIn(uri, 33))).get("items"))
                        .getFirst());
        assertThat(map(item.get("data"))).containsEntry("uri", uri);
        result("completionItem/resolve", Json.write(item));
        assertThat(nixpkgs.project.options).last().isEqualTo(List.of("services", "web", "enable"));

        nixpkgs.devenvOptions = null;
        result("textDocument/completion", atIn(uri, 33));
        assertThat(nixpkgs.projects.get(key)).isEmpty();
    }

    @Test
    void takesTheNixpkgsALockedFlakePinsInItsFiles(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("flake.nix"), "{ outputs = _: { }; }");
        Files.writeString(dir.resolve("flake.lock"), """
            {"nodes": {
              "root": {"inputs": {"pkgs": ["utils", "nixpkgs"], "utils": "utils"}},
              "utils": {"inputs": {"nixpkgs": "nixpkgs_2"}, "locked": {"type": "github", "repo": "utils"}},
              "nixpkgs_2": {"locked": {"type": "github", "owner": "NixOS", "repo": "nixpkgs"}}},
             "root": "root", "version": 7}
            """);
        Files.createDirectories(dir.resolve("sub/inner"));
        Files.writeString(dir.resolve("sub/inner/flake.nix"), "{ outputs = _: { }; }");
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        String text = "{ pkgs, ... }: pkgs.hel";
        for (String file : List.of("flake.nix", "sub/default.nix", "sub/inner/default.nix")) {
            String uri = dir.resolve(file).toUri().toString();
            openFile(uri, text);
            result("textDocument/completion", atIn(uri, text.length()));
        }
        assertThat(nixpkgs.flakes)
                .isEqualTo(Map.of(
                        "flake:" + dir,
                        "import (builtins.fetchTree (builtins.fromJSON (builtins.readFile \""
                                + dir.resolve("flake.lock") + "\")).nodes.\"nixpkgs_2\".locked) { }"));
        assertThat(nixpkgs.flake.asked).hasSize(2);
        assertThat(nixpkgs.asked).hasSize(1);
    }

    @Test
    void takesTheNixpkgsADevenvLockPinsInTheFilesOutsideItsModules(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("devenv.nix"), "{ ... }: { }");
        Files.writeString(dir.resolve("devenv.lock"), """
            {"nodes": {
              "root": {"inputs": {"nixpkgs": "nixpkgs"}},
              "nixpkgs": {"locked": {"type": "github", "owner": "cachix", "repo": "devenv-nixpkgs"}}},
             "root": "root", "version": 7}
            """);
        Nixpkgs nixpkgs = new Nixpkgs();
        server = new Server(nixpkgs);
        String text = "{ hello }: hel";
        for (String file : List.of("package.nix", "devenv.nix")) {
            String uri = dir.resolve(file).toUri().toString();
            openFile(uri, text);
            result("textDocument/completion", atIn(uri, text.length()));
        }
        assertThat(nixpkgs.flakes)
                .isEqualTo(Map.of(
                        "flake:" + dir,
                        "import (builtins.fetchTree (builtins.fromJSON (builtins.readFile \""
                                + dir.resolve("devenv.lock") + "\")).nodes.\"nixpkgs\".locked) { }"));
        assertThat(nixpkgs.projects).containsOnlyKeys("devenv:" + dir);
    }

    @Test
    void takesAnyFileOfADevenvProjectAsAModule(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("devenv.yaml"), "inputs: {}\n");
        Files.writeString(dir.resolve("devenv.nix"), "{ ... }: { imports = [ ./sub.nix ./ignored.nix ]; }");
        Nixpkgs nixpkgs = new Nixpkgs();
        nixpkgs.devenvOptions = "options";
        server = new Server(nixpkgs);
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put("sub.nix", "{ services.web.e");
        texts.put("ignored.nix", "_: { services.web.e");
        texts.put("devenv.nix", "{ ... }: { services.web.e");
        texts.put("configuration.nix", "{ ... }: { services.web.e");
        texts.forEach((file, text) -> {
            String uri = dir.resolve(file).toUri().toString();
            openFile(uri, text);
            result("textDocument/completion", atIn(uri, text.length()));
        });
        assertThat(nixpkgs.project.options).hasSize(3);
        assertThat(nixpkgs.options).isEmpty();
    }

    @Test
    void goesToTheFileAPathNamesAndToTheDefaultNixOfADirectory(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("foo"));
        Files.writeString(dir.resolve("foo/default.nix"), "{ }: 1");
        String uri = dir.resolve("default.nix").toUri().toString();
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":"
                + "{\"textDocument\":{\"uri\":\"" + uri + "\",\"languageId\":\"nix\",\"version\":1,\"text\":"
                + Json.write("{ callPackage }: [ (callPackage ./foo { }) ./foo/default.nix ./bar.nix ]") + "}}}"));
        String foo = "file://" + dir.resolve("foo/default.nix");
        String position = "{\"textDocument\":{\"uri\":\"" + uri + "\"},\"position\":{\"line\":0,\"character\":";
        Map<String, Object> top =
                Map.of("start", Map.of("line", 0L, "character", 0L), "end", Map.of("line", 0L, "character", 0L));
        assertThat(result("textDocument/definition", position + "33}}")).isEqualTo(Map.of("uri", foo, "range", top));
        assertThat(result("textDocument/definition", position + "45}}")).isEqualTo(Map.of("uri", foo, "range", top));
        assertThat(result("textDocument/definition", position + "63}}"))
                .isEqualTo(Map.of("uri", "file://" + dir.resolve("bar.nix"), "range", top));
        assertThat(list(result("textDocument/documentLink", "{\"textDocument\":{\"uri\":\"" + uri + "\"}}")))
                .first()
                .isEqualTo(Map.of("range", range(0, 32, 0, 37), "target", foo));
    }

    @Test
    void foldsWhatSpansLines() {
        open("{\n  a = [\n    1\n  ];\n}\n");
        assertThat(list(result("textDocument/foldingRange", DOCUMENT)))
                .containsExactlyInAnyOrder(
                        Map.of("startLine", 0L, "endLine", 4L), Map.of("startLine", 1L, "endLine", 3L));
    }

    @Test
    void formatsTheDocument() {
        open("{a=1;}");
        assertThat(map(list(result("textDocument/formatting", DOCUMENT)).getFirst())
                        .get("newText"))
                .isEqualTo("{ a = 1; }\n");
    }

    private Object formatRange(int startLine, int start, int endLine, int end) {
        return result(
                "textDocument/rangeFormatting",
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":"
                        + Json.write(range(startLine, start, endLine, end))
                        + ",\"options\":{\"tabSize\":2,\"insertSpaces\":true}}");
    }

    @Test
    void formatsTheBindingsARangeTouches() {
        open("{\n  a   =   1;\n  b=f  1;\n  d   = 3;\n}\n");
        assertThat(list(formatRange(2, 3, 2, 3)))
                .containsExactly(Map.of("range", range(2, 0, 2, 9), "newText", "  b = f 1;"));
        assertThat(list(formatRange(1, 4, 2, 4)))
                .containsExactly(Map.of("range", range(1, 0, 2, 9), "newText", "  a = 1;\n  b = f 1;"));
        assertThat(list(formatRange(0, 0, 0, 0)))
                .containsExactly(
                        Map.of("range", range(0, 0, 5, 0), "newText", "{\n  a = 1;\n  b = f 1;\n  d = 3;\n}\n"));
    }

    @Test
    void formatsTheInnermostBinding() {
        open("{\n  a = {\n    b   =   1;\n    c   =   2;\n  };\n}\n");
        assertThat(list(formatRange(2, 5, 2, 5)))
                .containsExactly(Map.of("range", range(2, 0, 2, 14), "newText", "    b = 1;"));
        open("{\n  a = 1;\n}\n");
        assertThat(list(formatRange(1, 3, 1, 3))).isEmpty();
    }

    @Test
    void formatsWithTheSettingsAndTheTabSize() {
        server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"workspace/didChangeConfiguration\","
                + "\"params\":{\"settings\":{\"affogato\":{\"width\":10}}}}"));
        open("{a=1;b=2;}");
        String params =
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"options\":{\"tabSize\":4,\"insertSpaces\":true}}";
        assertThat(map(list(result("textDocument/formatting", params)).getFirst())
                        .get("newText"))
                .isEqualTo("{\n    a = 1;\n    b = 2;\n}\n");
    }

    @Test
    void pullsTheConfigurationFromTheClient() {
        result("initialize", "{\"capabilities\":{\"workspace\":{\"configuration\":true}}}");
        open("let unused = 1; in x: 2\n");
        Map<String, Object> request = server.handle(
                        Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}"))
                .getFirst();
        assertThat(request)
                .containsEntry("method", "workspace/configuration")
                .containsEntry("params", Map.of("items", List.of(Map.of("section", "affogato"))));
        List<Map<String, Object>> published = server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"id\":"
                + Json.write(request.get("id")) + ",\"result\":[{\"rules\":[\"unused-lambda-arg\"]}]}"));
        List<Object> diagnostics = list(map(published.getFirst().get("params")).get("diagnostics"));
        assertThat(diagnostics.stream().map(d -> map(d).get("code"))).containsExactly("unused-lambda-arg");
        assertThat(server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"workspace/didChangeConfiguration\","
                                + "\"params\":{\"settings\":null}}"))
                        .getFirst())
                .containsEntry("method", "workspace/configuration");
    }

    @Test
    void republishesTheDiagnosticsOfTheConfiguredRules() {
        open("let unused = 1; in x: 2\n");
        List<Map<String, Object>> published =
                server.handle(Json.parse("{\"jsonrpc\":\"2.0\",\"method\":\"workspace/didChangeConfiguration\","
                        + "\"params\":{\"settings\":{\"affogato\":{\"rules\":[\"unused-lambda-arg\"]}}}}"));
        List<Object> diagnostics = list(map(published.getFirst().get("params")).get("diagnostics"));
        assertThat(diagnostics.stream().map(d -> map(d).get("code"))).containsExactly("unused-lambda-arg");
    }

    @Test
    void classifiesTheTokens() {
        open("let\n  a = ''\n    x\n  '';\nin a\n");
        List<Object> data =
                list(map(result("textDocument/semanticTokens/full", DOCUMENT)).get("data"));
        assertThat(data.size() % 5).isZero();
        assertThat(data.subList(0, 5)).containsExactly(0L, 0L, 3L, 0L, 0L);
        long lines = 0;
        for (int i = 0; i < data.size(); i += 5) lines += (Long) data.get(i);
        assertThat(lines).isEqualTo(4);
    }

    @Test
    void reportsTheLanguageOfEachString() {
        open("{ installPhase = ''make''; config = /* json */ \"{}\"; name = \"x\"; }\n");
        List<Object> injections = list(result("affogato/injections", DOCUMENT));
        assertThat(injections)
                .containsExactly(
                        Map.of("range", range(0, 19, 0, 23), "kind", "shell", "value", "shell"),
                        Map.of("range", range(0, 48, 0, 50), "kind", "named", "value", "json"));
    }

    @Test
    void offersTheFixAndTheSuppressionsOfAFinding() {
        open("[\n  (let unused = 1; in 2)\n]\n");
        List<Object> actions = list(result(
                "textDocument/codeAction",
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(1, 7, 1, 7))
                        + ",\"context\":{\"diagnostics\":[]}}"));
        assertThat(actions.stream().map(a -> map(a).get("title")))
                .contains(
                        "Fix unused-let-binding",
                        "Suppress unused-let-binding on this line",
                        "Suppress unused-let-binding in this file");
        Object suppress = actions.stream()
                .filter(a -> map(a).get("title").equals("Suppress unused-let-binding on this line"))
                .findFirst()
                .orElseThrow();
        Object edit = list(map(map(map(suppress).get("edit")).get("changes")).get(URI))
                .getFirst();
        assertThat(map(edit))
                .containsEntry("range", range(1, 0, 1, 0))
                .containsEntry("newText", "  # affogato: ignore unused-let-binding\n");
    }

    @Test
    void fixesAllWhenAskedForTheSourceAction() {
        open("let unused = 1; in 2\n");
        List<Object> actions = list(result(
                "textDocument/codeAction",
                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 0, 0, 0))
                        + ",\"context\":{\"diagnostics\":[],\"only\":[\"source.fixAll\"]}}"));
        assertThat(actions).hasSize(1);
        assertThat(map(actions.getFirst())).containsEntry("kind", "source.fixAll");
        Object edit = list(map(map(map(actions.getFirst()).get("edit")).get("changes"))
                        .get(URI))
                .getFirst();
        assertThat(map(edit)).containsEntry("newText", "2\n");
    }

    @Test
    void offersTheKindsTheClientAsksFor() {
        open("let unused = { a.b = 1; }; in 2\n");
        String request = "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 15, 0, 15))
                + ",\"context\":{\"diagnostics\":[],\"only\":";
        assertThat(list(result(
                                "textDocument/codeAction",
                                request + "[\"quickfix\",\"refactor.rewrite\",\"source.fixAll\"]}}"))
                        .stream()
                        .map(a -> map(a).get("kind")))
                .contains("source.fixAll", "refactor.rewrite");
        assertThat(list(result("textDocument/codeAction", request + "[\"refactor\"]}}")).stream()
                        .map(a -> map(a).get("kind")))
                .containsOnly("refactor.rewrite");
    }

    @Test
    void expandsAndCollapsesABinding() {
        open("{ a.b = 1; }\n");
        Map<String, Object> expand = map(list(result(
                        "textDocument/codeAction",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 2, 0, 2))
                                + ",\"context\":{\"diagnostics\":[]}}"))
                .getFirst());
        assertThat(expand).containsEntry("title", "Expand the binding").containsEntry("kind", "refactor.rewrite");
        assertThat(list(map(map(expand.get("edit")).get("changes")).get(URI)))
                .containsExactly(Map.of("range", range(0, 2, 0, 10), "newText", "a = { b = 1; };"));
        open("{ a = { b = 1; }; }\n");
        assertThat(list(result(
                                "textDocument/codeAction",
                                "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 2, 0, 2))
                                        + ",\"context\":{\"diagnostics\":[]}}"))
                        .stream()
                        .map(a -> map(a).get("title")))
                .containsExactly("Collapse the binding", "Quote the attribute name");
    }

    @Test
    void togglesTheQuotesOfAString() {
        open("{ a = \"x\\n${y}\"; }\n");
        Map<String, Object> toggle = map(list(result(
                        "textDocument/codeAction",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 7, 0, 7))
                                + ",\"context\":{\"diagnostics\":[]}}"))
                .getFirst());
        assertThat(toggle).containsEntry("title", "Use ''...'' quotes");
        assertThat(list(map(map(toggle.get("edit")).get("changes")).get(URI)))
                .containsExactly(Map.of("range", range(0, 6, 0, 15), "newText", "''x\n${y}''"));
    }

    private List<Object> rewrites(int line, int character) {
        return list(result(
                        "textDocument/codeAction",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":"
                                + Json.write(range(line, character, line, character))
                                + ",\"context\":{\"diagnostics\":[]}}"))
                .stream()
                .filter(a -> "refactor.rewrite".equals(map(a).get("kind")))
                .toList();
    }

    private static List<Object> edits(Object action) {
        return list(map(map(map(action).get("edit")).get("changes")).get(URI));
    }

    @Test
    void quotesAnAttributeName() {
        open("{ a.b = 1; inherit c; }\n");
        List<Object> actions = rewrites(0, 4);
        assertThat(actions).extracting(a -> map(a).get("title")).contains("Quote the attribute name");
        Object quote = actions.stream()
                .filter(a -> map(a).get("title").equals("Quote the attribute name"))
                .findFirst()
                .orElseThrow();
        assertThat(edits(quote)).containsExactly(Map.of("range", range(0, 4, 0, 5), "newText", "\"b\""));
        assertThat(edits(rewrites(0, 19).getFirst()))
                .containsExactly(Map.of("range", range(0, 19, 0, 20), "newText", "\"c\""));
    }

    @Test
    void unquotesAnAttributeNameThatIsAnIdentifier() {
        open("{ \"a-b'\" = x.\"c\"; inherit \"d\"; }\n");
        assertThat(rewrites(0, 3)).extracting(a -> map(a).get("title")).containsExactly("Unquote the attribute name");
        assertThat(edits(rewrites(0, 3).getFirst()))
                .containsExactly(Map.of("range", range(0, 2, 0, 8), "newText", "a-b'"));
        assertThat(edits(rewrites(0, 14).getFirst()))
                .containsExactly(Map.of("range", range(0, 13, 0, 16), "newText", "c"));
        assertThat(edits(rewrites(0, 27).getFirst()))
                .containsExactly(Map.of("range", range(0, 26, 0, 29), "newText", "d"));
    }

    @Test
    void keepsTheQuotesOfAnAttributeNameThatIsNoIdentifier() {
        open("{ \"1a\" = 1; \"if\" = 2; \"a b\" = 3; \"a${b}\" = 4; }\n");
        assertThat(rewrites(0, 3)).isEmpty();
        assertThat(rewrites(0, 13)).isEmpty();
        assertThat(rewrites(0, 23)).isEmpty();
        assertThat(rewrites(0, 34)).isEmpty();
    }

    @Test
    void offersNoActionAwayFromAFinding() {
        open("let unused = 1; in 2\n");
        assertThat(list(result(
                        "textDocument/codeAction",
                        "{\"textDocument\":{\"uri\":\"" + URI + "\"},\"range\":" + Json.write(range(0, 19, 0, 20))
                                + ",\"context\":{\"diagnostics\":[]}}")))
                .isEmpty();
    }

    @Test
    void answersAnUnknownRequestWithAnError() {
        assertThat(send("textDocument/hover", at(0, 0)).getFirst()).containsKey("error");
    }

    @Test
    void servesFramedMessagesUntilExit() throws Exception {
        String initialize = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
        String exit = "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        Server.serve(
                new ByteArrayInputStream(
                        (frame(initialize) + frame(exit) + frame(initialize)).getBytes(StandardCharsets.UTF_8)),
                out,
                null);

        String output = out.toString(StandardCharsets.UTF_8);
        assertThat(output).startsWith("Content-Length: ").contains("\"capabilities\"");
        assertThat(output.split("Content-Length", -1)).hasSize(2);
    }

    @Test
    void lintsOnlyTheLastOfTheChangesWaitingAndSkipsCancelledRequests() throws Exception {
        String open = "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":"
                + "{\"uri\":\"" + URI + "\",\"languageId\":\"nix\",\"version\":1,\"text\":\"1\"}}}";
        String change = "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didChange\",\"params\":{\"textDocument\":"
                + "{\"uri\":\"" + URI + "\",\"version\":2},\"contentChanges\":[{\"text\":\"let a = 1; in 2\"}]}}";
        String hover = "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"textDocument/hover\",\"params\":" + at(0, 0) + "}";
        String cancel = "{\"jsonrpc\":\"2.0\",\"method\":\"$/cancelRequest\",\"params\":{\"id\":5}}";
        String symbols =
                "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"textDocument/documentSymbol\",\"params\":" + DOCUMENT + "}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        Server.serve(
                new ByteArrayInputStream(
                        (frame(open) + frame(change) + frame(symbols) + frame(change) + frame(hover) + frame(cancel))
                                .getBytes(StandardCharsets.UTF_8)),
                out,
                null);

        String output = out.toString(StandardCharsets.UTF_8);
        assertThat(output.split("publishDiagnostics", -1)).hasSize(3);
        assertThat(output)
                .contains("\"name\":\"a\"")
                .contains("\"id\":5,\"error\":{")
                .contains("\"code\":-32800");
    }

    @Test
    void answersInvalidJsonWithAParseErrorAndGoesOn() throws Exception {
        String initialize = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        Server.serve(
                new ByteArrayInputStream((frame("{\"id\":") + frame(initialize)).getBytes(StandardCharsets.UTF_8)),
                out,
                null);

        String output = out.toString(StandardCharsets.UTF_8);
        assertThat(output).contains("\"id\":null", "-32700", "\"capabilities\"");
    }

    @Test
    void answersWhatIsNoRequestWithAnInvalidRequestError() {
        for (String message : List.of("[1]", "1", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":2}")) {
            Map<String, Object> reply = server.handle(Json.parse(message)).getFirst();
            assertThat(reply).containsEntry("id", null);
            assertThat(map(reply.get("error"))).containsEntry("code", -32600L);
        }
    }

    private static String frame(String body) {
        return "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + body;
    }
}
