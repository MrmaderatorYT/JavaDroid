package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import com.ccs.javadroid.completion.ScriptLexer.Kind;
import com.ccs.javadroid.completion.ScriptLexer.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The names visible at the end of a list of tokens: variables, parameters,
 * loop variables, the parameters of closures.
 *
 * <p>Braces open and close a scope. Scala also ends one with its indentation,
 * so there a name goes away at the first line that begins left of where it was
 * declared.</p>
 */
final class ScriptScope {

    enum From { WRITTEN, VALUE, ELEMENT, LAMBDA, PATTERN }

    static final class Local {
        final String name;
        final From from;
        /** As written, when it is. */
        String type = "";
        /** Where the value, the iterated expression or the lambda starts. */
        int at = -1;
        int index;
        int count = 1;
        boolean parameter;
        /** A local function: its parameter list, for showing. */
        String signature;
        private final int column;

        Local(String name, From from, int column) {
            this.name = name;
            this.from = from;
            this.column = column;
        }
    }

    private static final Set<String> NOT_TYPES = new HashSet<>(Arrays.asList(
            "return", "new", "in", "as", "else", "throw", "assert", "case", "instanceof", "import", "package",
            "extends", "implements", "class", "interface", "trait", "enum", "if", "while", "for", "switch", "try",
            "do", "yield", "match", "with", "throws", "def", "val", "this", "super"));
    private static final Set<String> MODIFIERS = new HashSet<>(Arrays.asList(
            "final", "static", "private", "protected", "public", "abstract", "synchronized"));

    private final List<Token> t;
    private final boolean scala;
    private final Deque<List<Local>> scopes = new ArrayDeque<>();
    /** Parameters waiting for the brace that opens their body. */
    private final List<Local> pending = new ArrayList<>();
    private final Deque<Boolean> classBraces = new ArrayDeque<>();

    private ScriptScope(List<Token> tokens, boolean scala) {
        this.t = tokens;
        this.scala = scala;
    }

    /** Innermost first; a name declared twice appears once. */
    @NonNull
    static List<Local> locals(@NonNull List<Token> tokens, boolean scala) {
        ScriptScope scope = new ScriptScope(tokens, scala);
        scope.scopes.push(new ArrayList<>());
        scope.run();
        List<Local> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<Local> waiting = new ArrayList<>(scope.pending);
        for (int i = waiting.size() - 1; i >= 0; i--) if (seen.add(waiting.get(i).name)) out.add(waiting.get(i));
        for (List<Local> level : scope.scopes) {
            for (int i = level.size() - 1; i >= 0; i--) if (seen.add(level.get(i).name)) out.add(level.get(i));
        }
        return out;
    }

    private Token at(int i) {
        return ScriptLexer.get(t, i);
    }

    private void run() {
        boolean classAhead = false;
        for (int i = 0; i < t.size(); i++) {
            Token k = at(i);
            if (scala && k.first && !k.is("}") && !k.is(")") && !k.is("{")) {
                scopes.peek().removeIf(l -> l.column > k.column);
                pending.removeIf(l -> l.column > k.column);
            }
            if (k.kind == Kind.SYMBOL) {
                switch (k.text) {
                    case "{":
                        scopes.push(new ArrayList<>(pending));
                        pending.clear();
                        classBraces.push(classAhead);
                        classAhead = false;
                        if (!scala) groovyClosure(i);
                        break;
                    case "}":
                        if (scopes.size() > 1) scopes.pop();
                        if (!classBraces.isEmpty()) classBraces.pop();
                        pending.clear();
                        break;
                    case "=>":
                        if (scala) scalaLambda(i);
                        break;
                    case "<-":
                        if (scala) bind(i, i + 1, From.ELEMENT);
                        break;
                    default:
                        break;
                }
                continue;
            }
            if (!k.word() || at(i - 1).is(".")) continue;
            if (k.is("class") || k.is("interface") || k.is("trait") || k.is("enum") || k.is("object")) {
                if (at(i + 1).word()) classAhead = true;
                continue;
            }
            if (scala) scalaDeclaration(i);
            else groovyDeclaration(i);
        }
    }

    /** Whether the innermost brace is a class's: names there are members, not locals. */
    private boolean inClassBody() {
        return !classBraces.isEmpty() && classBraces.peek();
    }

    private Local add(String name, From from, int column) {
        Local local = new Local(name, from, column);
        scopes.peek().add(local);
        return local;
    }

    // ── Scala ───────────────────────────────────────────────────────────────

    private int lineColumn(int i) {
        while (i > 0 && !at(i).first) i--;
        return at(i).column;
    }

    private void scalaDeclaration(int i) {
        Token k = at(i);
        int column = lineColumn(i);
        if (k.is("val") || k.is("var")) {
            if (inClassBody() || at(i - 1).is("(") || at(i - 1).is(",")) return;
            if (at(i + 1).is("(")) {                                  // val (a, b) = pair
                int close = ScriptLexer.close(t, i + 1);
                if (at(close + 1).is("=")) names(i + 1, close, From.PATTERN, close + 2, column);
                return;
            }
            if (!at(i + 1).word()) return;
            int[] pos = {i + 2};
            String type = "";
            if (at(pos[0]).is(":")) {
                pos[0]++;
                type = ScriptParser.typeName(t, pos, true);
            }
            // Its own value cannot use it.
            if (!at(pos[0]).is("=") || finished(pos[0] + 1)) {
                Local local = add(at(i + 1).text, type.isEmpty() ? From.VALUE : From.WRITTEN, column);
                local.type = type;
                local.at = pos[0] + 1;
            }
            return;
        }
        if (k.is("def")) {
            int j = i + 2;
            if (at(j).is("[")) j = ScriptLexer.close(t, j) + 1;
            int first = j;
            List<Local> parameters = new ArrayList<>();
            while (at(j).is("(")) {
                int close = ScriptLexer.close(t, j);
                scalaParameters(j + 1, close, column + 1, parameters);
                j = close + 1;
            }
            int[] pos = {j};
            String type = "";
            if (at(j).is(":")) {
                pos[0]++;
                type = ScriptParser.typeName(t, pos, true);
            }
            if (!inClassBody() && scopes.size() > 1 && at(i + 1).word()) {
                Local local = add(at(i + 1).text, type.isEmpty() ? From.VALUE : From.WRITTEN, column);
                local.type = type;
                local.at = pos[0] + 1;
                local.signature = first < j ? "()" : "";
            }
            if (at(pos[0]).is("=") && at(pos[0] + 1).is("{") || at(pos[0]).is("{")) {
                pending.clear();
                pending.addAll(parameters);
            } else {
                scopes.peek().addAll(parameters);
            }
            return;
        }
        // class Point(x: Int, y: Int): seen all through the body, as private members are.
        if (k.is("case") && at(i + 1).word() && at(i + 2).is(":")) {
            int[] pos = {i + 3};
            String type = ScriptParser.typeName(t, pos, true);
            if (at(pos[0]).is("=>") || at(pos[0]).is("if")) {
                Local local = add(at(i + 1).text, From.WRITTEN, column + 1);
                local.type = type;
            }
        }
    }

    /** Whether the expression beginning at {@code from} is over before the caret. */
    private boolean finished(int from) {
        return ScriptTyper.expressionEnd(t, from) < t.size();
    }

    private void scalaParameters(int i, int close, int column, List<Local> out) {
        for (; i < close; i++) {
            if (at(i).word() && at(i + 1).is(":")) {
                int[] pos = {i + 2};
                if (at(pos[0]).is("=>")) pos[0]++;
                Local local = new Local(at(i).text, From.WRITTEN, column);
                local.type = ScriptParser.typeName(t, pos, true);
                local.parameter = true;
                out.add(local);
                i = Math.max(i, pos[0] - 1);
            }
            while (i < close && !at(i).is(",")) {
                i = at(i).is("(") || at(i).is("[") || at(i).is("{") ? ScriptLexer.close(t, i) + 1 : i + 1;
            }
        }
    }

    /** {@code x =>}, {@code (a, b) =>}, {@code case (k, v) =>}, {@code case Some(x) =>}. */
    private void scalaLambda(int arrow) {
        int last = arrow - 1;
        // A guard stands between the pattern and the arrow.
        int from = last;
        while (from > 0 && !at(from).is("{") && !at(from).is("(") && !at(from).is("case")
                && !at(from).is(",") && !at(from).is(";") && arrow - from < 40) {
            from = at(from).is(")") || at(from).is("]") ? ScriptLexer.open(t, from) - 1 : from - 1;
            if (from < 0) return;
        }
        boolean pattern = at(from).is("case");
        int column = lineColumn(arrow) + (pattern ? 1 : 0);
        if (pattern) {
            if (at(from + 1).is("(")) {
                names(from + 1, ScriptLexer.close(t, from + 1), From.LAMBDA, from, column);
                return;
            }
            if (at(from + 1).word() && at(from + 2).is("(")) {        // case Circle(r)
                int close = ScriptLexer.close(t, from + 2);
                int index = 0;
                int count = commas(from + 2, close) + 1;
                for (int i = from + 3; i < close; i++) {
                    if (at(i).is(",")) index++;
                    if (!at(i).word() || !Character.isLowerCase(at(i).text.charAt(0)) || at(i + 1).is("(")) continue;
                    Local local = add(at(i).text, From.PATTERN, column);
                    local.type = at(from + 1).text;
                    local.at = from;
                    local.index = index;
                    local.count = count;
                }
                return;
            }
            if (at(from + 1).word() && at(from + 2).is("=>") && !at(from + 1).is("_")
                    && Character.isLowerCase(at(from + 1).text.charAt(0))) {
                add(at(from + 1).text, From.LAMBDA, column).at = from;
            }
            return;
        }
        if (at(last).is(")")) {
            int open = ScriptLexer.open(t, last);
            if (open < 0) return;
            List<Local> typed = new ArrayList<>();
            scalaParameters(open + 1, last, column, typed);
            if (!typed.isEmpty()) scopes.peek().addAll(typed);
            else names(open, last, From.LAMBDA, open, column);
        } else if (at(last).word() && !at(last).is("_") && !at(last - 1).is(":")) {
            add(at(last).text, From.LAMBDA, column).at = last;
        }
    }

    private int commas(int open, int close) {
        int count = 0;
        for (int i = open + 1; i < close; i++) {
            if (at(i).is(",")) count++;
            if (at(i).is("(")) i = ScriptLexer.close(t, i);
        }
        return count;
    }

    private void names(int open, int close, From from, int at, int column) {
        int count = commas(open, close) + 1;
        int index = 0;
        for (int i = open + 1; i < close; i++) {
            if (at(i).is(",")) index++;
            if (!at(i).word() || at(i).is("_")) continue;
            Local local = add(at(i).text, from, column);
            local.at = at;
            local.index = index;
            local.count = count;
        }
    }

    private void bind(int arrow, int value, From from) {
        int last = arrow - 1;
        int column = lineColumn(arrow);
        if (at(last).is(")")) {
            int open = ScriptLexer.open(t, last);
            if (open >= 0) names(open, last, from, value, column);
        } else if (at(last).word() && !at(last).is("_")) {
            add(at(last).text, from, column).at = value;
        }
    }

    // ── Groovy ──────────────────────────────────────────────────────────────

    private void groovyClosure(int brace) {
        // { a, String b -> … }
        int i = brace + 1;
        int depth = 0;
        int arrow = -1;
        for (int j = i; j < t.size() && j < i + 60; j++) {
            Token k = at(j);
            if (k.is("(") || k.is("<") || k.is("[")) depth++;
            else if (k.is(")") || k.is(">") || k.is("]")) depth--;
            else if (k.is("{") || k.is("}") || k.is(";")) break;
            else if (k.is("->") && depth <= 0) {
                arrow = j;
                break;
            } else if (j > i && k.first && !at(j - 1).is(",")) break;
        }
        if (arrow < 0) {
            if (isClosure(brace)) {
                Local it = add("it", From.LAMBDA, 0);
                it.at = brace;
            }
            return;
        }
        List<Local> parameters = groovyParameters(i, arrow);
        for (int p = 0; p < parameters.size(); p++) {
            Local local = parameters.get(p);
            local.index = p;
            local.count = parameters.size();
            if (local.at < 0) local.at = brace;
        }
        scopes.peek().addAll(parameters);
    }

    /** A brace after a call or a name, rather than after {@code )} of an if or a method. */
    private boolean isClosure(int brace) {
        Token before = at(brace - 1);
        if (before.is(")")) {
            int name = ScriptLexer.open(t, brace - 1) - 1;
            Token n = at(name);
            if (n.is("if") || n.is("for") || n.is("while") || n.is("switch") || n.is("catch") || n.is("synchronized")) {
                return false;
            }
            // "void run() {" declares; "list.each() {" calls.
            return at(name - 1).is(".") || at(name - 1).is("?.") || at(name - 1).is("*.") || !at(name - 1).word();
        }
        if (before.word()) {
            if (before.is("else") || before.is("try") || before.is("finally") || before.is("do")) return false;
            for (int i = brace - 1; i >= 0; i--) {                    // class A extends B {
                if (at(i).is("class") || at(i).is("interface") || at(i).is("trait") || at(i).is("enum")) return false;
                if (at(i).first) break;
            }
            return true;
        }
        return before.is("=") || before.is("(") || before.is(",") || before.is(":");
    }

    private List<Local> groovyParameters(int i, int close) {
        List<Local> out = new ArrayList<>();
        while (i < close) {
            while (at(i).is("final") || at(i).is("@")) i += at(i).is("@") ? 2 : 1;
            int[] pos = {i};
            String type = "";
            if (at(i).is("def")) pos[0]++;
            else if (i + 1 < close && !at(i + 1).is(",") && !at(i + 1).is("=")) {
                type = ScriptParser.typeName(t, pos, false);
            }
            if (at(pos[0]).is("...")) {
                pos[0]++;
                type += "[]";
            }
            if (at(pos[0]).word() && pos[0] < close) {
                Local local = new Local(at(pos[0]).text, type.isEmpty() ? From.LAMBDA : From.WRITTEN, 0);
                local.type = type;
                local.parameter = true;
                out.add(local);
            }
            i = Math.max(pos[0], i + 1);
            while (i < close && !at(i).is(",")) {
                i = at(i).is("(") || at(i).is("[") || at(i).is("{") ? ScriptLexer.close(t, i) + 1 : i + 1;
            }
            i++;
        }
        return out;
    }

    private void groovyDeclaration(int i) {
        Token k = at(i);
        if (k.is("for") && at(i + 1).is("(")) {                       // for (x in xs), for (T x : xs)
            for (int j = i + 2; j < i + 24 && j < t.size() && !at(j).is(")") && !at(j).is(";"); j++) {
                if (!at(j).is("in") && !at(j).is(":")) continue;
                int[] pos = {i + 2};
                String type = at(j - 2).is("def") || at(j - 2).is("(") || at(j - 2).is("var") ? ""
                        : ScriptParser.typeName(t, pos, false);
                Local local = new Local(at(j - 1).text, type.isEmpty() ? From.ELEMENT : From.WRITTEN, 0);
                local.type = type;
                local.at = j + 1;
                pending.add(local);
                return;
            }
            return;
        }
        if (k.is("catch") && at(i + 1).is("(")) {
            pending.addAll(groovyParameters(i + 2, ScriptLexer.close(t, i + 1)));
            return;
        }
        if (NOT_TYPES.contains(k.text) && !k.is("def")) return;
        if (MODIFIERS.contains(k.text)) return;
        Token before = at(i - 1);
        boolean starts = k.first || before.is(";") || before.is("{") || before.is("}") || before.is("->")
                || MODIFIERS.contains(before.text) || before.is("(") && at(i - 2).is("for");
        if (!starts) return;
        int[] pos = {i};
        String type = "";
        if (k.is("def") || k.is("var")) {
            pos[0]++;
            if (at(pos[0]).is("(")) {                                 // def (a, b) = [1, 2]
                int close = ScriptLexer.close(t, pos[0]);
                names(pos[0], close, From.PATTERN, close + 2, 0);
                return;
            }
            if (at(pos[0] + 1).word() && !at(pos[0] + 1).first) type = ScriptParser.typeName(t, pos, false);
        } else {
            type = ScriptParser.typeName(t, pos, false);
            if (at(pos[0]).first) return;
        }
        Token name = at(pos[0]);
        if (!name.word() || NOT_TYPES.contains(name.text) || MODIFIERS.contains(name.text)) {
            // A constructor: Name(…) {
            if (inClassBody() && name.is("(")) pending.addAll(groovyParameters(pos[0] + 1, ScriptLexer.close(t, pos[0])));
            return;
        }
        Token after = at(pos[0] + 1);
        if (after.is("(")) {
            pending.clear();
            pending.addAll(groovyParameters(pos[0] + 2, ScriptLexer.close(t, pos[0] + 1)));
            return;
        }
        if (inClassBody()) return;
        if (after == ScriptLexer.END) return;                         // the name is being typed
        if (!after.is("=") && !after.is(";") && !after.is(",") && !after.first && !after.is("}")) return;
        if (after.is("=") && !finished(pos[0] + 2)) return;
        Local local = add(name.text, type.isEmpty() ? From.VALUE : From.WRITTEN, 0);
        local.type = type;
        local.at = after.is("=") ? pos[0] + 2 : -1;
    }
}
