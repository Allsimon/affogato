package org.affogato.parser;

import static org.affogato.parser.Lexeme.Kind.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Classifies the source by its lexemes alone, so that it survives syntax errors; a lexing error ends it. */
public final class Highlighter {
    public enum Kind {
        KEYWORD,
        STRING,
        ESCAPE,
        INTERP,
        COMMENT,
        CONSTANT,
        BUILTIN,
        NUMBER,
        PATH,
        OPERATOR,
        ATTR,
        PARAM;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Span(int start, int end, Kind kind) {}

    private static final Set<Lexeme.Kind> KEYWORDS = Set.of(
            Lexeme.Kind.IF,
            Lexeme.Kind.THEN,
            Lexeme.Kind.ELSE,
            Lexeme.Kind.ASSERT,
            Lexeme.Kind.WITH,
            Lexeme.Kind.LET,
            Lexeme.Kind.IN,
            Lexeme.Kind.REC,
            Lexeme.Kind.INHERIT,
            Lexeme.Kind.OR_KW);
    private static final Set<String> CONSTANTS = Set.of("true", "false", "null");
    private static final Set<String> BUILTINS = Set.of(
            "abort",
            "baseNameOf",
            "break",
            "builtins",
            "derivation",
            "dirOf",
            "fetchGit",
            "fetchMercurial",
            "fetchTarball",
            "fetchTree",
            "fromTOML",
            "import",
            "isNull",
            "map",
            "placeholder",
            "removeAttrs",
            "scopedImport",
            "throw",
            "toString");

    private enum Mode {
        CODE,
        STRING,
        IND_STRING,
        PATH
    }

    /** {@code braces} tells, for each brace open in a CODE frame, whether it is a {@code ${}. */
    private record Frame(Mode mode, boolean interpolation, Deque<Boolean> braces) {}

    private final String src;
    private final List<Span> spans = new ArrayList<>();
    /** The tokens outside string literals, a string standing as its STR_OPEN, for the classification by neighbours. */
    private final List<Lexeme> tokens = new ArrayList<>();

    private final List<Kind> kinds = new ArrayList<>();

    private Highlighter(String src) {
        this.src = src;
    }

    /** The classified spans of {@code src}, sorted and disjoint; text in none of them is plain. */
    public static List<Span> highlight(String src) {
        return highlight(src, Tokenizer.tokenize(src));
    }

    /** As {@link #highlight(String)}, from the lexemes {@link Tokenizer#tokenize} gave for {@code src}. */
    public static List<Span> highlight(String src, List<Lexeme> lexemes) {
        Highlighter h = new Highlighter(src);
        h.walk(lexemes);
        h.classify();
        return h.merged();
    }

    /**
     * Classifies the lexemes up to the first error {@link Lexer} would raise, where the tokenizer recovers instead: a
     * bad character, the trailing slash it splits off a path, or the rest of an unterminated string.
     */
    private void walk(List<Lexeme> lexemes) {
        Deque<Frame> frames = new ArrayDeque<>();
        frames.push(new Frame(Mode.CODE, false, new ArrayDeque<>()));
        List<Lexeme> comments = new ArrayList<>();
        for (int i = 0; i < lexemes.size(); i++) {
            Lexeme l = lexemes.get(i);
            Frame f = frames.peek();
            if (f.mode() == Mode.PATH && l.kind() != Lexeme.Kind.PATH_TEXT && l.kind() != Lexeme.Kind.DOLLAR_CURLY) {
                frames.pop();
                f = frames.peek();
            }
            switch (f.mode()) {
                case CODE -> {
                    switch (l.kind()) {
                        case WHITESPACE -> {}
                        case COMMENT -> comments.add(l);
                        case BAD_CHARACTER -> {
                            int last = tokens.size() - 1;
                            if (last >= 0
                                    && src.startsWith("/", l.start())
                                    && l.end() == l.start() + 1
                                    && tokens.get(last).end() == l.start()
                                    && (type(last) == Lexeme.Kind.PATH || type(last) == Lexeme.Kind.HPATH)) {
                                tokens.remove(last);
                                kinds.remove(last);
                            }
                            return;
                        }
                        default -> {
                            for (Lexeme c : comments) spans.add(new Span(c.start(), c.end(), Kind.COMMENT));
                            comments.clear();
                            token(l, f, frames, i + 1 < lexemes.size() ? lexemes.get(i + 1) : null);
                        }
                    }
                }
                case STRING, IND_STRING -> {
                    switch (l.kind()) {
                        case STR_TEXT -> {
                            boolean rest = l.end() == src.length()
                                    && (f.mode() == Mode.STRING || src.startsWith("\'\'", l.start()));
                            if (rest) return;
                            spans.add(new Span(l.start(), l.end(), Kind.STRING));
                        }
                        case STR_ESCAPE -> spans.add(new Span(l.start(), l.end(), Kind.ESCAPE));
                        case DOLLAR_CURLY -> {
                            spans.add(new Span(l.start(), l.end(), Kind.INTERP));
                            frames.push(new Frame(Mode.CODE, true, new ArrayDeque<>()));
                        }
                        default -> {
                            spans.add(new Span(l.start(), l.end(), Kind.STRING));
                            frames.pop();
                        }
                    }
                }
                case PATH -> {
                    if (l.kind() == Lexeme.Kind.PATH_TEXT) {
                        spans.add(new Span(l.start(), l.end(), Kind.PATH));
                    } else {
                        spans.add(new Span(l.start(), l.end(), Kind.INTERP));
                        frames.push(new Frame(Mode.CODE, true, new ArrayDeque<>()));
                    }
                }
            }
        }
        for (Lexeme c : comments) spans.add(new Span(c.start(), c.end(), Kind.COMMENT));
    }

    private void token(Lexeme t, Frame f, Deque<Frame> frames, Lexeme next) {
        switch (t.kind()) {
            case STR_OPEN, IND_STR_OPEN -> {
                add(t, Kind.STRING);
                spans.add(new Span(t.start(), t.end(), Kind.STRING));
                frames.push(new Frame(
                        t.kind() == Lexeme.Kind.STR_OPEN ? Mode.STRING : Mode.IND_STRING, false, new ArrayDeque<>()));
            }
            case LBRACE -> {
                f.braces().push(false);
                add(t, null);
            }
            case DOLLAR_CURLY -> {
                f.braces().push(true);
                add(t, Kind.INTERP);
            }
            case RBRACE -> {
                if (f.braces().isEmpty() && f.interpolation()) {
                    add(t, Kind.INTERP);
                    frames.pop();
                } else {
                    add(t, !f.braces().isEmpty() && f.braces().pop() ? Kind.INTERP : null);
                }
            }
            case PATH, HPATH -> {
                add(t, null);
                if (next != null && next.kind() == Lexeme.Kind.DOLLAR_CURLY && next.start() == t.end())
                    frames.push(new Frame(Mode.PATH, false, null));
            }
            default -> add(t, null);
        }
    }

    private void add(Lexeme t, Kind kind) {
        tokens.add(t);
        kinds.add(kind);
    }

    private Lexeme.Kind type(int i) {
        return i >= 0 && i < tokens.size() ? tokens.get(i).kind() : null;
    }

    private void classify() {
        for (int i = 0; i < tokens.size(); i++) {
            switch (type(i)) {
                case ASSIGN -> attrPath(i);
                case INHERIT -> inherit(i);
                case COLON, AT -> {
                    if (type(i - 1) == ID) kinds.set(i - 1, Kind.PARAM);
                    if (type(i - 1) == RBRACE) formals(i - 1);
                    if (type(i) == AT && type(i + 1) == ID) kinds.set(i + 1, Kind.PARAM);
                }
                default -> {}
            }
        }
        for (int i = 0; i < tokens.size(); i++) {
            Lexeme t = tokens.get(i);
            if (kinds.get(i) == null) kinds.set(i, kind(t, type(i - 1) == Lexeme.Kind.DOT));
            if (kinds.get(i) != null && t.kind() != Lexeme.Kind.STR_OPEN && t.kind() != Lexeme.Kind.IND_STR_OPEN)
                spans.add(new Span(t.start(), t.end(), kinds.get(i)));
        }
    }

    /** {@link Kind#CONSTANT} or {@link Kind#BUILTIN} for a variable so named, else null. */
    public static Kind nameKind(String name) {
        if (CONSTANTS.contains(name)) return Kind.CONSTANT;
        return BUILTINS.contains(name) ? Kind.BUILTIN : null;
    }

    private Kind kind(Lexeme t, boolean selected) {
        return switch (t.kind()) {
            case ID -> selected ? null : nameKind(src.substring(t.start(), t.end()));
            case INT, FLOAT -> Kind.NUMBER;
            case PATH, HPATH, SPATH, URI -> Kind.PATH;
            default -> KEYWORDS.contains(t.kind()) ? Kind.KEYWORD : Kind.OPERATOR;
        };
    }

    /** Marks the names of {@code a.b.c =}, ending before {@code assign}. */
    private void attrPath(int assign) {
        for (int i = assign - 1; type(i) == ID || type(i) == STR_OPEN; i -= 2) {
            if (type(i) == ID) kinds.set(i, Kind.ATTR);
            if (type(i - 1) != DOT) return;
        }
    }

    private void inherit(int inherit) {
        int i = inherit + 1;
        if (type(i) == LPAREN) {
            for (int depth = 0; i < tokens.size(); i++) {
                if (type(i) == LPAREN) depth++;
                if (type(i) == RPAREN && --depth == 0) break;
            }
            i++;
        }
        for (; type(i) == ID || type(i) == STR_OPEN; i++) if (type(i) == ID) kinds.set(i, Kind.ATTR);
    }

    /** Marks the names of the formals whose closing brace is {@code close}. */
    private void formals(int close) {
        int depth = 0;
        for (int i = close; i >= 0; i--) {
            Lexeme.Kind t = type(i);
            if (t == RBRACE) depth++;
            if (t == LBRACE || t == DOLLAR_CURLY) depth--;
            if (depth == 0) return;
            if (depth == 1 && t == ID && (type(i - 1) == LBRACE || type(i - 1) == COMMA)) kinds.set(i, Kind.PARAM);
        }
    }

    private List<Span> merged() {
        spans.sort(Comparator.comparingInt(Span::start));
        List<Span> out = new ArrayList<>();
        for (Span s : spans) {
            if (s.start() == s.end()) continue;
            Span last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && last.end() == s.start() && last.kind() == s.kind())
                out.set(out.size() - 1, new Span(last.start(), s.end(), s.kind()));
            else out.add(s);
        }
        return out;
    }
}
