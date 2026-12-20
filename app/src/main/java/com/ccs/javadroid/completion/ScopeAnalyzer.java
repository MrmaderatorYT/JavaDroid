package com.ccs.javadroid.completion;

import androidx.annotation.Nullable;

import com.ccs.javadroid.util.languages.ast.JavaToken;

import java.util.ArrayList;
import java.util.List;

/**
 * Walks the tokens up to the caret and fills in a {@link CaretContext}.
 *
 * <p>One pass, front to back, keeping a stack of the blocks that are open.
 * A variable is added to the block it is declared in and disappears when the
 * block closes, so what is left on the stack when the caret is reached is
 * exactly what is in scope there — which a search of the whole file for
 * "Type name" could never tell, and is why a variable from another method
 * used to be offered as if it were local.</p>
 */
final class ScopeAnalyzer {

    private static final int TYPE = 0;
    private static final int METHOD = 1;
    private static final int BLOCK = 2;
    private static final int ARRAY = 3;
    private static final int ANONYMOUS = 4;

    private static final class Frame {
        int kind;
        String name;
        String anonymousSuper;
        boolean isStatic;
        String returnType;
        int parenBase;
        final List<CaretContext.Variable> vars = new ArrayList<>();
    }

    private final CaretContext ctx;
    private final List<JavaToken> t;
    private final int caret;

    private final List<Frame> frames = new ArrayList<>();
    /** Declared inside parentheses, waiting for the block they belong to. */
    private final List<CaretContext.Variable> pending = new ArrayList<>();
    private final List<Integer> parens = new ArrayList<>();
    private int lastClosedParenOpen = -1;
    private String pendingTypeName;
    private String packageName = "";

    /** Type shared by the declarators of the statement being read: {@code int a, b}. */
    private String declaratorType;
    private Frame declaratorFrame;
    private int declaratorParens;

    ScopeAnalyzer(CaretContext ctx, int caret) {
        this.ctx = ctx;
        this.t = ctx.tokens;
        this.caret = caret;
    }

    void run() {
        locatePrefix();
        readPackage();
        for (int i = 0; i <= ctx.prev; i++) step(i);
        describeScope();
        classify();
    }

    // ── The prefix ──────────────────────────────────────────────────────────

    private void locatePrefix() {
        int last = -1;
        for (int i = 0; i < t.size() - 1; i++) {
            if (t.get(i).start >= caret) break;
            last = i;
        }
        ctx.prev = last;
        if (last < 0) return;
        JavaToken tok = t.get(last);
        boolean word = tok.kind == JavaToken.Kind.IDENTIFIER || tok.kind == JavaToken.Kind.KEYWORD;
        if (word && caret <= tok.end) {
            ctx.prefix = tok.text.substring(0, caret - tok.start);
            ctx.prefixStart = tok.start;
            ctx.suffixLength = tok.end - caret;
            ctx.prev = last - 1;
        }
    }

    private void readPackage() {
        for (int i = 0; i < t.size() - 1 && i < 64; i++) {
            if (Tokens.isKeyword(t, i, "package")) {
                StringBuilder sb = new StringBuilder();
                for (int k = i + 1; k < t.size() - 1; k++) {
                    JavaToken tok = t.get(k);
                    if (tok.isIdentifier() || tok.is(".")) sb.append(tok.text);
                    else break;
                }
                packageName = sb.toString();
                return;
            }
            if (Tokens.startsTypeDeclaration(t, i)) return;
        }
    }

    // ── The forward pass ────────────────────────────────────────────────────

    @Nullable
    private Frame top() {
        return frames.isEmpty() ? null : frames.get(frames.size() - 1);
    }

    private int parenBase() {
        Frame top = top();
        return top == null ? 0 : top.parenBase;
    }

    private void step(int i) {
        JavaToken tok = t.get(i);

        if (Tokens.startsTypeDeclaration(t, i)) {
            int nameAt = tok.kind == JavaToken.Kind.AT ? i + 2 : i + 1;
            if (Tokens.isIdent(t, nameAt) && nameAt <= ctx.prev) {
                pendingTypeName = t.get(nameAt).text;
            }
        }

        if (tok.kind == JavaToken.Kind.OPERATOR) {
            switch (tok.text) {
                case "(":
                    parens.add(i);
                    break;
                case ")":
                    lastClosedParenOpen = parens.isEmpty() ? -1 : parens.remove(parens.size() - 1);
                    break;
                case "{":
                    openBrace(i);
                    break;
                case "}":
                    closeBrace();
                    break;
                case ";":
                    if (parens.size() <= parenBase()) {
                        pending.clear();
                        declaratorType = null;
                        // "class Foo;" never opened a body.
                        pendingTypeName = null;
                    }
                    break;
                case ",":
                    nextDeclarator(i);
                    break;
                case "->":
                    lambdaParameters(i);
                    break;
                default:
                    break;
            }
            return;
        }
        declaration(i);
    }

    private void openBrace(int i) {
        Frame frame = new Frame();
        frame.parenBase = parens.size();
        Frame top = top();
        JavaToken before = i > 0 ? t.get(i - 1) : null;

        if (pendingTypeName != null) {
            frame.kind = TYPE;
            frame.name = pendingTypeName;
            pendingTypeName = null;
            pending.clear();                             // record components are fields
        } else if (before != null && before.is("->")) {
            frame.kind = BLOCK;
            adopt(frame);
        } else if (top != null && top.kind == ARRAY) {
            frame.kind = ARRAY;
        } else if (top == null) {
            frame.kind = BLOCK;
        } else if (top.kind == TYPE || top.kind == ANONYMOUS) {
            if (before != null && (before.is("=") || before.is("]") || before.is("(") || before.is(","))) {
                frame.kind = ARRAY;
            } else if (before != null && before.is(")") && anonymousClass(frame)) {
                frame.kind = ANONYMOUS;
            } else {
                frame.kind = METHOD;
                frame.isStatic = headerHasStatic(i);
                frame.returnType = returnTypeBefore(i);
                adopt(frame);
            }
        } else {
            if (before != null && (before.is("=") || before.is("]"))) {
                frame.kind = ARRAY;
            } else if (before != null && before.is(")") && anonymousClass(frame)) {
                frame.kind = ANONYMOUS;
            } else {
                frame.kind = BLOCK;
                adopt(frame);
            }
        }
        declaratorType = null;
        frames.add(frame);
    }

    /** Moves what was declared in the header — parameters, a loop variable — into its block. */
    private void adopt(Frame frame) {
        frame.vars.addAll(pending);
        pending.clear();
    }

    private void closeBrace() {
        if (!frames.isEmpty()) {
            Frame closed = frames.remove(frames.size() - 1);
            // Parentheses left open inside a block that has ended were never
            // going to be closed; forgetting them keeps the rest in step.
            while (parens.size() > closed.parenBase) parens.remove(parens.size() - 1);
        }
        pending.clear();
        declaratorType = null;
    }

    /** {@code new Type(args) {}: the brace opens a class body, not a block. */
    private boolean anonymousClass(Frame frame) {
        int open = lastClosedParenOpen;
        if (open < 1) return false;
        int j = open - 1;
        if (Tokens.is(t, j, ">") || Tokens.is(t, j, ">>")) {
            j = Tokens.matchAngleBackward(t, j) - 1;
            if (j < 0) return false;
        }
        if (!Tokens.isIdent(t, j)) return false;
        while (j >= 2 && Tokens.is(t, j - 1, ".") && Tokens.isIdent(t, j - 2)) j -= 2;
        if (!Tokens.isKeyword(t, j - 1, "new")) return false;
        frame.anonymousSuper = Tokens.typeText(t, j, open);
        return true;
    }

    /** Whether the member whose body opens at {@code brace} is declared {@code static}. */
    private boolean headerHasStatic(int brace) {
        for (int k = brace - 1; k >= 0; k--) {
            JavaToken tok = t.get(k);
            if (tok.is(")")) {
                int open = Tokens.matchBackward(t, k);
                if (open < 0) return false;
                k = open;
                continue;
            }
            if (tok.is(";") || tok.is("{") || tok.is("}")) return false;
            if (tok.isKeyword("static")) return true;
        }
        return false;
    }

    /** The return type written before the method whose body opens at {@code brace}. */
    @Nullable
    private String returnTypeBefore(int brace) {
        int k = brace - 1;
        while (k >= 0 && !t.get(k).is(")")) {
            JavaToken tok = t.get(k);
            if (tok.is(";") || tok.is("{") || tok.is("}")) return null;
            k--;
        }
        if (k < 0) return null;
        int open = Tokens.matchBackward(t, k);
        if (open < 2 || !Tokens.isIdent(t, open - 1)) return null;
        if (Tokens.isKeyword(t, open - 2, "void")) return "void";
        int typeStart = Tokens.typeStartBackward(t, open - 2);
        return typeStart < 0 ? null : Tokens.typeText(t, typeStart, open - 1);
    }

    /** A declaration {@code Type name} starting at token {@code i}, if there is one. */
    private void declaration(int i) {
        JavaToken tok = t.get(i);
        if (!tok.isIdentifier() && !Tokens.isPrimitive(t, i)) return;
        Frame top = top();
        if (top == null || top.kind == ARRAY) return;
        boolean inParens = parens.size() > top.parenBase;
        boolean classLevel = top.kind == TYPE || top.kind == ANONYMOUS;
        if (classLevel && !inParens) return;             // fields come from the parser

        boolean pattern = false;
        if (i > 0) {
            JavaToken before = t.get(i - 1);
            pattern = before.isKeyword("instanceof");
            boolean starts = before.is(";") || before.is("{") || before.is("}") || before.is("(")
                    || before.is(",") || before.is("->") || before.is(":")
                    || before.isKeyword("final") || pattern
                    || Tokens.annotationEndsAt(t, i - 1);
            if (!starts) return;
        }

        int typeEnd = Tokens.readType(t, i);
        if (typeEnd < 0) return;
        int end = typeEnd;
        while (Tokens.is(t, end, "|")) {                 // catch (A | B e)
            int next = Tokens.readType(t, end + 1);
            if (next < 0) return;
            end = next;
        }
        if (!Tokens.isIdent(t, end) || end > ctx.prev) return;

        int after = end + 1;
        boolean declared = pattern || Tokens.is(t, after, "=") || Tokens.is(t, after, ";")
                || Tokens.is(t, after, ",") || Tokens.is(t, after, ":") || Tokens.is(t, after, ")");
        if (!declared) return;

        String type = Tokens.typeText(t, i, typeEnd);
        // Contextual keywords read as identifiers: "yield value;" is not a declaration.
        if (type.equals("yield") || type.equals("record") || type.equals("sealed")
                || type.equals("permits")) {
            return;
        }

        int initFrom = -1;
        boolean elementOf = false;
        if (Tokens.is(t, after, "=")) {
            initFrom = after + 1;
        } else if (Tokens.is(t, after, ":")) {
            initFrom = after + 1;
            elementOf = true;
        }
        CaretContext.Variable variable = new CaretContext.Variable(t.get(end).text, type,
                inParens && classLevel, initFrom, elementOf);
        if (inParens) {
            pending.add(variable);
        } else {
            top.vars.add(variable);
            declaratorType = type;
            declaratorFrame = top;
            declaratorParens = parens.size();
        }
    }

    /** {@code int a = 1, b}: the name after the comma shares the statement's type. */
    private void nextDeclarator(int comma) {
        Frame top = top();
        if (declaratorType == null || top == null || top != declaratorFrame
                || parens.size() != declaratorParens) {
            return;
        }
        int name = comma + 1;
        if (!Tokens.isIdent(t, name) || name > ctx.prev) return;
        boolean ends = Tokens.is(t, name + 1, "=") || Tokens.is(t, name + 1, ",")
                || Tokens.is(t, name + 1, ";");
        if (!ends) return;
        top.vars.add(new CaretContext.Variable(t.get(name).text, declaratorType, false,
                Tokens.is(t, name + 1, "=") ? name + 2 : -1, false));
    }

    /** Parameters of a lambda that names them without types. */
    private void lambdaParameters(int arrow) {
        if (arrow < 1) return;
        if (Tokens.isIdent(t, arrow - 1)) {
            // "case RED -> …" has the same shape and declares nothing.
            int k = arrow - 1;
            while (k >= 0 && (Tokens.isIdent(t, k) || Tokens.is(t, k, ",") || Tokens.is(t, k, "."))) k--;
            if (Tokens.isKeyword(t, k, "case")) return;
            pending.add(new CaretContext.Variable(t.get(arrow - 1).text, null, true, -1, false));
            return;
        }
        if (!Tokens.is(t, arrow - 1, ")")) return;
        int open = lastClosedParenOpen;
        if (open < 0) return;
        List<String> names = new ArrayList<>();
        for (int k = open + 1; k < arrow - 1; k++) {
            boolean expectName = (k - open) % 2 == 1;
            if (expectName && Tokens.isIdent(t, k)) names.add(t.get(k).text);
            else if (!expectName && Tokens.is(t, k, ",")) continue;
            else return;                                 // typed parameters: already declared
        }
        for (String name : names) {
            pending.add(new CaretContext.Variable(name, null, true, -1, false));
        }
    }

    // ── What the stack says ─────────────────────────────────────────────────

    private void describeScope() {
        String qualified = packageName;
        boolean decided = false;
        for (Frame frame : frames) {
            if (frame.kind == TYPE) {
                qualified = qualified.isEmpty() ? frame.name : qualified + "." + frame.name;
                ctx.enclosing.add(new CaretContext.Enclosing(qualified, null));
            } else if (frame.kind == ANONYMOUS) {
                ctx.enclosing.add(new CaretContext.Enclosing(null, frame.anonymousSuper));
            }
            ctx.variables.addAll(frame.vars);
        }
        ctx.variables.addAll(pending);

        for (int i = frames.size() - 1; i >= 0 && !decided; i--) {
            Frame frame = frames.get(i);
            if (frame.kind == METHOD) {
                ctx.staticContext = frame.isStatic;
                ctx.methodReturnType = frame.returnType;
                decided = true;
            } else if (frame.kind == TYPE || frame.kind == ANONYMOUS) {
                decided = true;
            }
        }
    }

    private void classify() {
        int p = ctx.prev;
        Frame top = top();
        if (p < 0) {
            ctx.kind = CaretContext.Kind.TOP_LEVEL;
            return;
        }
        JavaToken before = t.get(p);
        int statement = statementStart(p);

        if (frames.isEmpty()) {
            if (Tokens.isKeyword(t, statement, "import")) {
                importStatement(statement, p);
                return;
            }
            if (Tokens.isKeyword(t, statement, "package")) {
                ctx.kind = CaretContext.Kind.NONE;
                return;
            }
        }

        if (before.is(".") || before.is("::")) {
            if (p == 0 || t.get(p - 1).kind == JavaToken.Kind.NUMBER) {
                ctx.kind = CaretContext.Kind.NONE;
                return;
            }
            ctx.receiverTo = p;
            ctx.receiverFrom = ExpressionTyper.receiverStart(t, p - 1);
            ctx.kind = before.is(".") ? CaretContext.Kind.MEMBER : CaretContext.Kind.METHOD_REFERENCE;
            return;
        }
        if (before.isKeyword("new")) {
            ctx.kind = CaretContext.Kind.NEW;
            if (Tokens.is(t, p - 1, "=") && Tokens.isIdent(t, p - 2)) {
                ctx.assignedVariable = t.get(p - 2).text;
            }
            ctx.afterReturn = Tokens.isKeyword(t, p - 1, "return");
            return;
        }
        if (before.kind == JavaToken.Kind.AT) {
            ctx.kind = CaretContext.Kind.ANNOTATION;
            return;
        }
        if (before.isKeyword("extends") || before.isKeyword("implements")
                || before.isKeyword("throws") || before.isKeyword("instanceof")
                || (before.is("(") && Tokens.isKeyword(t, p - 1, "catch"))) {
            ctx.kind = CaretContext.Kind.TYPE_ONLY;
            return;
        }
        if (before.isKeyword("class") || before.isKeyword("interface") || before.isKeyword("enum")
                || before.isKeyword("void") || before.isKeyword("package")) {
            ctx.kind = CaretContext.Kind.NONE;           // a name nobody has written yet
            return;
        }

        if (namesADeclaration(p, top)) return;

        ctx.afterBlock = before.is("}");
        ctx.statementStart = before.is(";") || before.is("{") || before.is("}") || before.is(")")
                || before.is("->") || before.is(":") || before.isKeyword("else")
                || before.isKeyword("do") || before.isKeyword("try") || before.isKeyword("finally");
        if (before.is("=") && Tokens.isIdent(t, p - 1)) ctx.assignedVariable = t.get(p - 1).text;
        ctx.afterReturn = before.isKeyword("return");

        if (top == null) {
            ctx.kind = CaretContext.Kind.TOP_LEVEL;
        } else if (top.kind == TYPE || top.kind == ANONYMOUS) {
            boolean inParens = parens.size() > top.parenBase;
            if (inParens) {
                // A parameter list: only a type can start here.
                ctx.kind = CaretContext.Kind.TYPE_ONLY;
            } else if (statementHasAssignment(statement, p)) {
                // A field initializer is an expression, though it sits in a class body.
                ctx.kind = CaretContext.Kind.CODE;
                ctx.statementStart = false;
                ctx.staticContext = statementHasKeyword(statement, p, "static");
            } else {
                ctx.kind = CaretContext.Kind.CLASS_BODY;
            }
        } else {
            ctx.kind = CaretContext.Kind.CODE;
        }
    }

    /**
     * Whether the caret is where the name of a new variable, field or
     * parameter goes — after a type, at the start of a declaration.
     *
     * <p>Nothing that already exists belongs in that list. Offering the
     * identifiers of the file there is how a popup ends up fighting the user
     * for every new name they try to type.</p>
     */
    private boolean namesADeclaration(int p, @Nullable Frame top) {
        JavaToken before = t.get(p);
        boolean typeEnd = before.isIdentifier() || Tokens.isPrimitive(t, p) || before.is("]")
                || before.is(">") || before.is(">>") || before.is(">>>");
        if (!typeEnd) return false;
        int typeStart = Tokens.typeStartBackward(t, p);
        if (typeStart < 0) return false;
        String type = Tokens.typeText(t, typeStart, p + 1);

        if (type.equals("yield") || type.equals("sealed") || type.equals("non")) return false;
        if (type.equals("record")) {
            ctx.kind = CaretContext.Kind.NONE;
            return true;
        }
        if (type.equals("permits")) {
            ctx.kind = CaretContext.Kind.TYPE_ONLY;
            return true;
        }

        JavaToken edge = typeStart > 0 ? t.get(typeStart - 1) : null;
        if (edge != null && (edge.isKeyword("class") || edge.isKeyword("interface")
                || edge.isKeyword("enum") || Tokens.isIdent(t, typeStart - 1, "record"))) {
            // "class Foo ext|": the header continues.
            ctx.inTypeHeader = true;
            ctx.kind = top == null ? CaretContext.Kind.TOP_LEVEL
                    : (top.kind == TYPE || top.kind == ANONYMOUS)
                            ? CaretContext.Kind.CLASS_BODY : CaretContext.Kind.CODE;
            return true;
        }

        boolean classLevel = top != null && (top.kind == TYPE || top.kind == ANONYMOUS);
        boolean inParens = parens.size() > parenBase();
        boolean boundary;
        if (edge == null) {
            boundary = true;
        } else if (edge.is(";") || edge.is("{") || edge.is("}")) {
            boundary = true;
        } else if (edge.kind == JavaToken.Kind.KEYWORD
                && (Tokens.modifierBit(edge) != 0 || edge.text.equals("instanceof"))) {
            boundary = true;
        } else if (Tokens.annotationEndsAt(t, typeStart - 1)) {
            boundary = true;
        } else if (edge.is("(")) {
            // A parameter of a method being declared, or the variable of a
            // for / catch / try header. Anywhere else "(a b" is a call argument
            // that is simply not finished.
            boundary = classLevel || Tokens.isKeyword(t, typeStart - 2, "for")
                    || Tokens.isKeyword(t, typeStart - 2, "catch")
                    || Tokens.isKeyword(t, typeStart - 2, "try");
        } else if (edge.is(",")) {
            boundary = classLevel && inParens;
        } else {
            boundary = false;
        }
        if (!boundary) return false;
        if (top == null) return false;                    // nothing is declared outside a type

        ctx.kind = CaretContext.Kind.NAME;
        ctx.declaredType = type;
        return true;
    }

    private void importStatement(int statement, int p) {
        ctx.kind = CaretContext.Kind.IMPORT;
        int from = statement + 1;
        if (Tokens.isKeyword(t, from, "static")) {
            ctx.importStatic = true;
            from++;
        }
        StringBuilder sb = new StringBuilder();
        for (int k = from; k <= p; k++) {
            JavaToken tok = t.get(k);
            if (tok.isIdentifier() || tok.is(".")) {
                sb.append(tok.text);
            } else {
                ctx.kind = CaretContext.Kind.NONE;        // not a name any more
                return;
            }
        }
        String qualifier = sb.toString();
        if (qualifier.endsWith(".")) qualifier = qualifier.substring(0, qualifier.length() - 1);
        else if (!qualifier.isEmpty()) {
            // "import java util" — two names with no dot between them.
            ctx.kind = CaretContext.Kind.NONE;
            return;
        }
        ctx.importQualifier = qualifier;
    }

    /** Index of the first token of the statement that the token at {@code p} belongs to. */
    private int statementStart(int p) {
        for (int k = p; k >= 0; k--) {
            JavaToken tok = t.get(k);
            if (tok.is(";") || tok.is("{") || tok.is("}")) return k + 1;
        }
        return 0;
    }

    private boolean statementHasAssignment(int from, int to) {
        int depth = 0;
        for (int k = from; k <= to; k++) {
            JavaToken tok = t.get(k);
            if (tok.is("(")) depth++;
            else if (tok.is(")")) depth--;
            else if (depth == 0 && tok.is("=")) return true;
        }
        return false;
    }

    private boolean statementHasKeyword(int from, int to, String keyword) {
        for (int k = from; k <= to; k++) {
            if (t.get(k).isKeyword(keyword)) return true;
        }
        return false;
    }
}
