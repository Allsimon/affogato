package org.affogato.parser;

import java.util.ArrayList;
import java.util.List;
import org.affogato.parser.Ast.Pos;
import org.affogato.parser.Lexeme.Kind;
import org.affogato.parser.Syntax.*;
import org.affogato.parser.SyntaxTree.Node;

/**
 * The tree {@link Parser#parseSyntax(String)} gives, or the error it raises, read off a {@link SyntaxTree}, positions
 * included: where {@link Parser} ends a node at {@code prev.end()}, so does {@link #end}.
 */
final class TreeSyntax {
    /** What {@link TreeParser} accepts and {@link Parser} does not, or where this reading is not sure to match. */
    private static final class Unsure extends RuntimeException {
        Unsure() {
            super(null, null, false, false);
        }
    }

    private static final Unsure UNSURE = new Unsure();

    private static final TokenType[] TYPES = new TokenType[Kind.values().length];

    static {
        for (Kind kind : Kind.values())
            for (TokenType type : TokenType.values()) if (type.name().equals(kind.name())) TYPES[kind.ordinal()] = type;
    }

    private final String src;
    private final Lexer lexer;
    /** {@link Parser}'s {@code prev.end()}. */
    private int end;

    private TreeSyntax(String src) {
        this.src = src;
        this.lexer = new Lexer(src);
    }

    /** The tree of {@code tree}'s source, or null where only {@link Parser} can tell. */
    static Syntax.Node of(SyntaxTree tree) {
        if (tree.hasErrors() || tree.root().children().size() != 1) return null;
        try {
            return new TreeSyntax(tree.source()).expr(tree.root().children().getFirst());
        } catch (Unsure | ParseException e) {
            return null;
        }
    }

    /**
     * The error {@link Parser} raises on {@code tree}'s source, which has errors: the token at the first of them, as
     * both grammars decide alike up to there; null where only {@link Parser} can tell, as on what the lexer rejects.
     */
    static ParseException error(SyntaxTree tree) {
        Scan scan = new Scan(tree.source());
        if (!scan.visit(tree.root()) && scan.error == null || scan.unsure) return null;
        if (scan.offending == null)
            return new ParseException(
                    "syntax error, unexpected end of file", tree.source().length());
        Node t = scan.offending;
        if (TYPES[t.token.ordinal()] == null || scan.splitPath(t) || listedLet(t)) return null;
        return new ParseException("syntax error, unexpected '" + tree.text(t) + "'", t.start);
    }

    /** A {@code let} without a brace where {@link Parser} takes it and fails on the next token, as in a list. */
    private static boolean listedLet(Node token) {
        Node wrapper = token.parent;
        return token.token == Kind.LET
                && wrapper != null
                && wrapper.error
                && wrapper.parent != null
                && (wrapper.parent.kind == NodeKind.LIST || wrapper.parent.kind == NodeKind.SELECT);
    }

    /** Finds the first error and the token it is at, noting what {@link Parser} rejects before the tree does. */
    private static final class Scan {
        final String src;
        Node error;
        Node offending;
        boolean unsure;

        Scan(String src) {
            this.src = src;
        }

        /** Whether the offending token is found. */
        boolean visit(Node n) {
            if (n.token != null && splitPath(n)) {
                unsure = true;
                return true;
            }
            if (error != null) {
                if (n.token == null) return visitChildren(n);
                offending = n;
                return true;
            }
            if (n.error) {
                error = n;
                for (Node p = n.parent; p != null; p = p.parent) {
                    if (p.kind == NodeKind.INTERPOLATION || p.kind == NodeKind.DYNAMIC_ATTR) break;
                    if (p.kind == NodeKind.STRING || p.kind == NodeKind.IND_STRING || p.kind == NodeKind.PATH) {
                        unsure = true;
                        return true;
                    }
                }
                if (n.children.isEmpty()) return false;
                Node first = n;
                while (first.token == null && !first.children.isEmpty()) first = first.children.getFirst();
                if (first.token == null) return false;
                offending = first;
                return true;
            }
            if (n.kind != null && lenient(n)) {
                unsure = true;
                return true;
            }
            return visitChildren(n);
        }

        /** A path {@link Tokenizer} cut before its trailing slash, which the lexer rejects as a whole. */
        private boolean splitPath(Node token) {
            return (token.token == Kind.PATH || token.token == Kind.HPATH)
                    && token.end < src.length()
                    && src.charAt(token.end) == '/';
        }

        private boolean visitChildren(Node n) {
            for (Node child : n.children) if (visit(child)) return true;
            return false;
        }

        /** Where {@link TreeParser} and {@link Parser} disagree on what is an error. */
        private boolean lenient(Node n) {
            List<Node> c = n.children;
            return switch (n.kind) {
                case FORMALS -> {
                    for (int i = 0; i < c.size() - 1; i++)
                        if (c.get(i).token == Kind.ELLIPSIS && c.get(i + 1).token != Kind.RBRACE) yield true;
                    yield false;
                }
                case INHERIT -> {
                    for (Node name : c)
                        if (name.error
                                || name.kind == NodeKind.STRING
                                        && name.children.stream().anyMatch(p -> p.kind == NodeKind.INTERPOLATION))
                            yield true;
                    yield false;
                }
                case PATH ->
                    !adjacent(c)
                            || c.size() > 1
                                    && c.getLast().token == Kind.PATH_TEXT
                                    && src.charAt(c.getLast().end - 1) == '/';
                default -> false;
            };
        }
    }

    private Token token(Node leaf) {
        TokenType type = leaf.token == null ? null : TYPES[leaf.token.ordinal()];
        if (type == null) throw UNSURE;
        end = leaf.end;
        return new Token(type, src.substring(leaf.start, leaf.end), leaf.start, leaf.end, false);
    }

    private Pos from(int start) {
        return new Pos(start, end);
    }

    private Syntax.Node expr(Node n) {
        if (n.kind == null) throw UNSURE;
        List<Node> c = n.children();
        int start = n.start;
        return switch (n.kind) {
            case VAR -> {
                Token t = token(c.getFirst());
                yield new Ident(from(start), t);
            }
            case INT -> {
                Token t = token(c.getFirst());
                yield new IntLit(from(start), t);
            }
            case FLOAT -> {
                Token t = token(c.getFirst());
                yield new FloatLit(from(start), t);
            }
            case URI -> {
                Token t = token(c.getFirst());
                yield new Uri(from(start), t);
            }
            case SEARCH_PATH -> {
                Token t = token(c.getFirst());
                yield new SearchPath(from(start), t);
            }
            case STRING, IND_STRING -> string(n);
            case PATH -> path(n);
            case PAREN -> paren(n);
            case ATTR_SET -> {
                int i = 0;
                Token rec = c.get(i).token == Kind.LBRACE ? null : token(c.get(i++));
                Token open = token(c.get(i++));
                List<Binding> binds = new ArrayList<>();
                while (i < c.size() - 1) binds.add(binding(c.get(i++)));
                Token close = token(c.get(i));
                yield new AttrSet(from(start), rec, open, small(binds), close);
            }
            case LIST -> {
                Token open = token(c.getFirst());
                List<Syntax.Node> items = new ArrayList<>();
                for (int i = 1; i < c.size() - 1; i++) items.add(expr(c.get(i)));
                Token close = token(c.getLast());
                yield new ListExpr(from(start), open, small(items), close);
            }
            case SELECT -> {
                Syntax.Node target = expr(c.get(0));
                Token dot = token(c.get(1));
                List<Sel> path = attrPath(c.get(2), dot);
                Token or = c.size() > 3 ? token(c.get(3)) : null;
                Syntax.Node fallback = or != null ? expr(c.get(4)) : null;
                yield new Select(from(start), target, path, or, fallback);
            }
            case HAS_ATTR -> {
                Syntax.Node target = expr(c.get(0));
                Token question = token(c.get(1));
                Pos pos = from(start);
                yield new HasAttr(pos, target, question, attrPath(c.get(2), null));
            }
            case APPLY -> {
                Syntax.Node fn = expr(c.getFirst());
                List<Syntax.Node> args = new ArrayList<>(c.size() - 1);
                for (int i = 1; i < c.size(); i++) args.add(expr(c.get(i)));
                yield new Call(from(start), fn, small(args));
            }
            case LAMBDA -> lambda(n);
            case LET -> {
                Token let = token(c.getFirst());
                List<Binding> binds = new ArrayList<>();
                int i = 1;
                while (c.get(i).token != Kind.IN) binds.add(binding(c.get(i++)));
                Token in = token(c.get(i));
                Syntax.Node body = expr(c.get(i + 1));
                yield new Let(from(start), let, small(binds), in, body);
            }
            case WITH -> {
                Token with = token(c.get(0));
                Syntax.Node scope = expr(c.get(1));
                Token semi = token(c.get(2));
                Syntax.Node body = expr(c.get(3));
                yield new With(from(start), with, scope, semi, body);
            }
            case ASSERT -> {
                Token assert_ = token(c.get(0));
                Syntax.Node cond = expr(c.get(1));
                Token semi = token(c.get(2));
                Syntax.Node body = expr(c.get(3));
                yield new Assert(from(start), assert_, cond, semi, body);
            }
            case IF -> {
                Token if_ = token(c.get(0));
                Syntax.Node cond = expr(c.get(1));
                Token then_ = token(c.get(2));
                Syntax.Node then = expr(c.get(3));
                Token else_ = token(c.get(4));
                Syntax.Node otherwise = expr(c.get(5));
                yield new If(from(start), if_, cond, then_, then, else_, otherwise);
            }
            case BINARY -> {
                Syntax.Node left = expr(c.get(0));
                Token op = token(c.get(1));
                Syntax.Node right = expr(c.get(2));
                yield new BinOp(from(start), left, op, right);
            }
            case NEGATE -> {
                Token minus = token(c.get(0));
                Syntax.Node operand = expr(c.get(1));
                yield new Negate(from(start), minus, operand);
            }
            case NOT -> {
                Token not = token(c.get(0));
                Syntax.Node operand = expr(c.get(1));
                yield new Not(from(start), not, operand);
            }
            default -> throw UNSURE;
        };
    }

    private Paren paren(Node n) {
        List<Node> c = n.children();
        Token open = token(c.get(0));
        Syntax.Node e = expr(c.get(1));
        Token close = token(c.get(2));
        return new Paren(from(n.start), open, e, close);
    }

    private Syntax.Node lambda(Node n) {
        List<Node> c = n.children();
        Token arg = null;
        Token at = null;
        Formals formals = null;
        int i = 0;
        if (c.get(i).kind == NodeKind.PARAM) {
            arg = token(c.get(i++).children().getFirst());
            if (c.get(i).token == Kind.AT) {
                at = token(c.get(i++));
                formals = formals(c.get(i++));
            }
        } else {
            formals = formals(c.get(i++));
            if (c.get(i).token == Kind.AT) {
                at = token(c.get(i++));
                arg = token(c.get(i++).children().getFirst());
            }
        }
        Token colon = token(c.get(i++));
        Syntax.Node body = expr(c.get(i));
        return new Lambda(from(n.start), arg, at, formals, colon, body);
    }

    private Formals formals(Node n) {
        List<Node> c = n.children();
        Token open = token(c.getFirst());
        List<Formal> list = new ArrayList<>();
        Token ellipsis = null;
        for (int i = 1; i < c.size() - 1; i++) {
            Node item = c.get(i);
            if (item.token == Kind.ELLIPSIS) {
                if (i != c.size() - 2) throw UNSURE;
                ellipsis = token(item);
                continue;
            }
            if (item.kind != NodeKind.FORMAL) throw UNSURE;
            List<Node> f = item.children();
            Token name = token(f.getFirst());
            Token question = f.size() > 1 ? token(f.get(1)) : null;
            Syntax.Node fallback = question != null ? expr(f.get(2)) : null;
            Pos pos = new Pos(name.start(), end);
            Token comma = i + 1 < c.size() - 1 && c.get(i + 1).token == Kind.COMMA ? token(c.get(++i)) : null;
            list.add(new Formal(pos, name, question, fallback, comma));
        }
        Token close = token(c.getLast());
        return new Formals(open, small(list), ellipsis, close);
    }

    private Binding binding(Node n) {
        List<Node> c = n.children();
        if (n.kind == NodeKind.BINDING) {
            List<Sel> path = attrPath(c.get(0), null);
            Token assign = token(c.get(1));
            Syntax.Node value = expr(c.get(2));
            Token semi = token(c.get(3));
            return new Assign(from(n.start), path, assign, value, semi);
        }
        if (n.kind != NodeKind.INHERIT) throw UNSURE;
        Token inherit = token(c.getFirst());
        int i = 1;
        Paren from = c.get(i).kind == NodeKind.PAREN ? paren(c.get(i++)) : null;
        List<AttrNode> names = new ArrayList<>();
        while (i < c.size() - 1) {
            AttrNode name = attr(c.get(i++));
            if (!Parser.isStatic(name)) throw UNSURE;
            names.add(name);
        }
        return new Inherit(inherit, from, small(names), token(c.getLast()));
    }

    /** The attributes of {@code path}, the first after {@code dot}. */
    private List<Sel> attrPath(Node path, Token dot) {
        List<Node> c = path.children();
        if (c.size() == 1) return List.of(new Sel(dot, attr(c.getFirst())));
        List<Sel> sels = new ArrayList<>((c.size() + 1) / 2);
        sels.add(new Sel(dot, attr(c.getFirst())));
        for (int i = 1; i < c.size(); i += 2) {
            Token d = token(c.get(i));
            sels.add(new Sel(d, attr(c.get(i + 1))));
        }
        return small(sels);
    }

    private AttrNode attr(Node n) {
        List<Node> c = n.children();
        return switch (n.kind) {
            case ATTR_NAME -> {
                Token t = token(c.getFirst());
                yield new Ident(from(n.start), t);
            }
            case STRING -> string(n);
            case DYNAMIC_ATTR -> {
                Token open = token(c.get(0));
                Syntax.Node e = expr(c.get(1));
                Token close = token(c.get(2));
                yield new Dyn(from(n.start), open, e, close);
            }
            default -> throw UNSURE;
        };
    }

    /** As {@link Parser}'s {@code parseString} and {@code parseIndString}: the lexer cuts the literal parts. */
    private Str string(Node n) {
        List<Node> c = n.children();
        boolean indented = n.kind == NodeKind.IND_STRING;
        Token open = token(c.getFirst());
        lexer.pos = open.end();
        List<Part> parts = new ArrayList<>();
        int child = 1;
        while (true) {
            int partStart = lexer.pos;
            Lexer.Part p = indented ? lexer.indStringPart() : lexer.stringPart();
            if (p.kind() == Lexer.PartKind.END) break;
            if (p.kind() == Lexer.PartKind.LIT) {
                parts.add(new Lit(partStart, lexer.pos, p.text(), p.hasIndentation()));
            } else {
                while (c.get(child).kind != NodeKind.INTERPOLATION) child++;
                parts.add(interpolation(c.get(child++)));
            }
        }
        int close = lexer.pos;
        Token closing = indented
                ? new Token(TokenType.IND_STR_OPEN, "''", close - 2, close, false)
                : new Token(TokenType.STR_OPEN, "\"", close - 1, close, false);
        end = lexer.next().start();
        return new Str(from(n.start), open, small(parts), closing);
    }

    /** As {@link Parser}'s {@code parsePath}, which ends the node after the token that follows it. */
    private Syntax.Node path(Node n) {
        List<Node> c = n.children();
        if (!adjacent(c)) throw UNSURE;
        Node head = c.getFirst();
        TokenType type = TYPES[head.token.ordinal()];
        String text = src.substring(head.start, head.end);
        if (c.size() == 1) {
            end = head.end;
            return new Path(from(n.start), new Token(type, text, head.start, head.end, false), List.of());
        }
        Token t = new Token(type, text, head.start, head.end, true);
        lexer.pos = head.end;
        List<Part> parts = new ArrayList<>();
        String last = text;
        int child = 1;
        while (true) {
            int partStart = lexer.pos;
            Lexer.Part p = lexer.pathPart();
            if (p.kind() == Lexer.PartKind.END) break;
            if (p.kind() == Lexer.PartKind.LIT) {
                parts.add(new Lit(partStart, lexer.pos, p.text(), false));
                last = p.text();
            } else {
                while (c.get(child).kind != NodeKind.INTERPOLATION) child++;
                parts.add(interpolation(c.get(child++)));
                last = "";
            }
        }
        if (last.endsWith("/")) throw UNSURE;
        lexer.next();
        end = lexer.pos;
        return new Path(from(n.start), t, small(parts));
    }

    /** Leaves the lexer after the closing brace, as {@link Parser}'s {@code parseInterpolation}. */
    private Interp interpolation(Node n) {
        List<Node> c = n.children();
        int at = lexer.pos;
        Token open = new Token(TokenType.DOLLAR_CURLY, "${", at - 2, at, false);
        Syntax.Node e = expr(c.get(1));
        Token close = token(c.get(2));
        lexer.pos = close.end();
        return new Interp(open, e, close);
    }

    /** Whether the parts of a path follow each other, as {@link TreeParser} takes a {@code ${} after a blank too. */
    private static boolean adjacent(List<Node> parts) {
        for (int i = 1; i < parts.size(); i++) if (parts.get(i).start != parts.get(i - 1).end) return false;
        return true;
    }

    private static <T> List<T> small(List<T> l) {
        return switch (l.size()) {
            case 0 -> List.of();
            case 1 -> List.of(l.getFirst());
            case 2 -> List.of(l.get(0), l.get(1));
            default -> List.copyOf(l);
        };
    }
}
