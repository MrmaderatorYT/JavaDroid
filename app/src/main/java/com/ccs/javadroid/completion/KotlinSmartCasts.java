package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Kind;
import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where in a source a value is known to be of a narrower type than declared.
 *
 * <p>After {@code if (x is String)} the compiler treats {@code x} as a
 * {@code String} inside the braces, and so does whoever types {@code x.}
 * there. This class reads a file's checks — {@code is} and {@code !is} in an
 * {@code if}, a {@code while}, a {@code when} or a {@code require}, on either
 * side of {@code &&} and {@code ||}, and {@code as} — and notes for each the
 * stretch of code it holds in.</p>
 *
 * <p>It works on tokens alone. Whether the name still means the same variable,
 * and whether the compiler would trust it not to change, is for the caller to
 * say.</p>
 */
final class KotlinSmartCasts {

    /** Within tokens {@code [from, to)} the value at {@code path} is a {@code type}. */
    static final class Fact {
        /** A name or a chain of them, {@code user.address}; {@code ?.} is written as a dot. */
        final String path;
        final String type;
        /** Index of the token that makes the check. */
        final int origin;
        final int from;
        final int to;

        Fact(String path, String type, int origin, int from, int to) {
            this.path = path;
            this.type = type;
            this.origin = origin;
            this.from = from;
            this.to = to;
        }

        @Override
        public String toString() {
            return path + " is " + type + " in " + from + ".." + to;
        }
    }

    private final Lexed lx;
    private final int size;
    private final List<Fact> facts = new ArrayList<>();

    private KotlinSmartCasts(Lexed lx) {
        this.lx = lx;
        this.size = lx.tokens.size() - 1;                      // without the end-of-file sentinel
    }

    @NonNull
    static KotlinSmartCasts of(@NonNull Lexed lx) {
        KotlinSmartCasts casts = new KotlinSmartCasts(lx);
        for (int i = 0; i < casts.size; i++) {
            Token tok = lx.at(i);
            try {
                if (tok.is("is")) casts.check(i);
                else if (tok.is("as")) casts.cast(i);
                else if (tok.is("when") && lx.at(i + 1).is("(")) casts.when(i);
            } catch (RuntimeException broken) {
                // Half-typed code around this one check; the others still stand.
            }
        }
        return casts;
    }

    /** What is known about {@code path} at token {@code index}, the most recent check first. */
    @NonNull
    List<Fact> at(@NonNull String path, int index) {
        List<Fact> out = Collections.emptyList();
        for (Fact f : facts) {
            if (index < f.from || index >= f.to || !f.path.equals(path)) continue;
            if (out.isEmpty()) out = new ArrayList<>();
            int at = 0;
            while (at < out.size() && out.get(at).from > f.from) at++;
            out.add(at, f);
        }
        return out;
    }

    /** The names and dots in tokens {@code [from, to)} as a path, or null when anything else is there. */
    @Nullable
    static String path(@NonNull Lexed lx, int from, int to) {
        if (from >= to || (to - from) % 2 == 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            Token tok = lx.at(i);
            if ((i - from) % 2 == 0) {
                if (!tok.isName() && !(i == from && tok.is("this"))) return null;
                sb.append(tok.text);
            } else {
                if (!tok.is(".") && !tok.is("?.")) return null;
                sb.append('.');
            }
        }
        return sb.toString();
    }

    // ── Checks ──────────────────────────────────────────────────────────────

    /** {@code path is Type} or {@code path !is Type} in an expression. */
    private void check(int is) {
        boolean negated = lx.at(is - 1).is("!") && lx.at(is - 1).end == lx.at(is).start;
        int first = negated ? is - 1 : is;
        // The condition of a branch of when (x) has no operand; when() reads those.
        Token before = lx.at(first - 1);
        if (first == 0 || lx.at(first).newlineBefore || !KotlinScope.endsOperand(before)) return;
        int from = pathStart(first - 1);
        if (from < 0) return;
        String path = path(lx, from, first);
        // An arrow after the type is a branch's: nothing can be checked to be a function type.
        int arrow = arrowFrom(is + 1, Math.min(size, is + 40));
        int to = KotlinSourceParser.typeEnd(lx, is + 1, arrow < 0 ? size : arrow);
        String type = KotlinSourceParser.typeText(lx.tokens, is + 1, to);
        if (path == null || type.isEmpty()) return;
        spread(from, to, !negated, path, type, is, 0);
    }

    /** {@code path as Type}: from there on it is one, or the code was not reached. */
    private void cast(int as) {
        if (lx.at(as + 1).is("?")) return;
        int from = as > 0 && KotlinScope.endsOperand(lx.at(as - 1)) ? pathStart(as - 1) : -1;
        if (from < 0) return;
        String path = path(lx, from, as);
        int to = KotlinSourceParser.typeEnd(lx, as + 1, size);
        String type = KotlinSourceParser.typeText(lx.tokens, as + 1, to);
        if (path == null || type.isEmpty()) return;
        // Only a cast that is certain to have run: not one in a branch or behind an operator.
        for (int i = from - 1; i >= 0; i--) {
            Token tok = lx.at(i);
            if (lx.match[i] >= 0 && lx.match[i] < i) {
                i = lx.match[i];
                continue;
            }
            if (tok.is("&&") || tok.is("||") || tok.is("?:") || tok.is("->") || tok.is("else")
                    || tok.is("if") || tok.is("import")) {
                return;
            }
            if (tok.is("{") || tok.is(";") || startsStatement(i + 1)) break;
        }
        add(path, type, as, to, blockEnd(as));
    }

    /** The branches of {@code when (path)} and {@code when (val name = …)}. */
    private void when(int when) {
        int open = when + 1;
        int close = lx.match[open];
        if (close < 0 || !lx.at(close + 1).is("{")) return;
        String path;
        if (lx.at(open + 1).is("val")) path = lx.at(open + 2).isName() ? lx.at(open + 2).text : null;
        else path = path(lx, open + 1, close);
        if (path == null) return;
        int end = lx.match[close + 1] >= 0 ? lx.match[close + 1] : size;
        int i = close + 2;
        while (i < end) {
            int arrow = arrowFrom(i, end);
            if (arrow < 0) return;
            int branchEnd = branchEnd(lx, arrow + 1, end);
            boolean negated = lx.at(i).is("!") && lx.at(i + 1).is("is");
            int is = negated ? i + 1 : i;
            if (lx.at(is).is("is")) {
                int to = KotlinSourceParser.typeEnd(lx, is + 1, arrow);
                String type = KotlinSourceParser.typeText(lx.tokens, is + 1, to);
                boolean alone = !lx.at(to).is(",");             // is A, is B -> could be either
                if (alone && !type.isEmpty()) {
                    if (!negated) add(path, type, is, to, branchEnd);
                    else if (to == arrow) add(path, type, is, branchEnd, end);
                }
            }
            i = Math.max(branchEnd, i + 1);
            while (i < end && lx.at(i).is(";")) i++;
        }
    }

    private int arrowFrom(int i, int end) {
        for (; i < end; i++) {
            if (lx.at(i).is("->")) return i;
            if (lx.match[i] > i) i = lx.match[i];
        }
        return -1;
    }

    // ── How far a check reaches ─────────────────────────────────────────────

    /**
     * The condition in tokens {@code [from, to)} says {@code path} is a
     * {@code type} when it comes out as {@code truth}. Notes that for the code
     * that only runs in that case: the rest of an {@code &&} or {@code ||},
     * the branch of the {@code if} it decides, what follows a guard.
     */
    private void spread(int from, int to, boolean truth, String path, String type, int origin, int hops) {
        if (hops > 6) return;
        boolean whole = true;                 // the expression around it says the same as a whole
        int left = from - 1;
        for (; left >= 0; left--) {
            Token tok = lx.at(left);
            if (lx.match[left] >= 0 && lx.match[left] < left) {
                left = lx.match[left];
                continue;
            }
            if (tok.is("||")) {
                if (truth) whole = false;
                else continue;
                break;
            }
            // a && x !is T || …: with a false nothing is known about x.
            if (tok.is("&&") && !truth) return;
            if (opens(tok) || ends(tok) || startsStatement(left + 1)) break;
        }
        while (left >= 0 && !whole && !opens(lx.at(left))) {
            left = lx.match[left] >= 0 && lx.match[left] < left ? lx.match[left] - 1 : left - 1;
        }

        int right = to;
        boolean operator = false;
        for (; right < size; right++) {
            Token tok = lx.at(right);
            if (tok.is("&&")) {
                if (!truth && !operator) return;
                operator = true;
            } else if (tok.is("||")) {
                if (truth) {
                    whole = false;
                    break;
                }
                operator = true;
            } else if (closes(tok) || ends(tok) || right > to && startsStatement(right)) {
                break;
            }
            if (lx.match[right] > right) right = lx.match[right];
        }
        if (operator) add(path, type, origin, to, right);
        if (!whole || left < 0) return;

        Token opener = lx.at(left);
        if (opener.is("(") && lx.match[left] == right) {
            Token head = lx.at(left - 1);
            if (left > 0 && head.is("if")) {
                branches(left - 1, right + 1, truth, path, type, origin);
            } else if (left > 0 && head.is("while")) {
                if (truth) add(path, type, origin, right + 1, bodyEnd(right + 1, size));
            } else if (left > 0 && (head.is("require") || head.is("check") || head.is("assert"))) {
                if (truth) add(path, type, origin, right + 1, blockEnd(left));
            } else if (left > 0 && head.is("!")) {
                spread(left - 1, right + 1, !truth, path, type, origin, hops + 1);
            } else if (left == 0 || !KotlinScope.endsOperand(head) && !head.isIdentifier()) {
                spread(left, right + 1, truth, path, type, origin, hops + 1);
            }
        } else if (truth && lx.at(right).is("->")) {
            // when { x is T -> … }; behind a comma it is one condition of several.
            int brace = enclosing(from, "{");
            if (brace > 0 && lx.at(brace - 1).is("when") && !opener.is(",")) {
                add(path, type, origin, right + 1, branchEnd(lx, right + 1, closeOf(brace)));
            }
        }
    }

    private void branches(int keyword, int then, boolean truth, String path, String type, int origin) {
        int thenEnd = thenEnd(then);
        boolean hasElse = lx.at(thenEnd).is("else");
        if (truth) {
            add(path, type, origin, then, thenEnd);
            return;
        }
        int end = thenEnd;
        if (hasElse) {
            end = bodyEnd(thenEnd + 1, size);
            add(path, type, origin, thenEnd + 1, end);
        }
        // if (x !is T) return: whoever gets past it has a T.
        if (leaves(then, thenEnd)) add(path, type, origin, end, blockEnd(keyword));
    }

    /** The end of what an {@code if} runs, up to its {@code else} when that is on the same statement. */
    private int thenEnd(int then) {
        if (lx.at(then).is("{")) return Math.min(size, closeOf(then) + 1);
        int end = lx.expressionEnd(then, size);
        for (int i = then; i < end; i++) {
            if (lx.at(i).is("else")) return i;
            if (lx.match[i] > i) i = lx.match[i];
        }
        return end;
    }

    /** The end of what a branch of a {@code when} runs, its arrow being right before {@code from}. */
    static int branchEnd(@NonNull Lexed lx, int from, int limit) {
        if (lx.at(from).is("{")) return Math.min(limit, lx.match[from] > from ? lx.match[from] + 1 : limit);
        int end = Math.min(limit, Math.max(from, lx.expressionEnd(from, limit)));
        for (int i = from; i < end; i++) {
            // "else" goes on with an if on the line above, but not when it has an arrow of its own.
            if (lx.at(i).is("else") && lx.at(i + 1).is("->")) return i;
            if (lx.match[i] > i) i = lx.match[i];
        }
        return end;
    }

    private int bodyEnd(int from, int limit) {
        if (lx.at(from).is("{")) return Math.min(limit, closeOf(from) + 1);
        return Math.min(limit, Math.max(from, lx.expressionEnd(from, limit)));
    }

    /** Whether the code in {@code [from, to)} ends by jumping out of the block around it. */
    private boolean leaves(int from, int to) {
        int start = from;
        if (lx.at(from).is("{")) {
            start = from + 1;
            for (int i = from + 1; i < to - 1; i++) {
                if (i > from + 1 && (startsStatement(i) || lx.at(i - 1).is(";"))) start = i;
                if (lx.match[i] > i) i = lx.match[i];
            }
        }
        Token tok = lx.at(start);
        return start < to && (tok.is("return") || tok.is("throw") || tok.is("break") || tok.is("continue")
                || tok.is("error") && lx.at(start + 1).is("("));
    }

    /** Notes the fact, up to the first place where the variable is given another value. */
    private void add(String path, String type, int origin, int from, int to) {
        int dot = path.indexOf('.');
        String head = dot < 0 ? path : path.substring(0, dot);
        for (int i = from; i < to; i++) {
            if (!lx.at(i).is(head) || !lx.at(i + 1).is("=")) continue;
            Token before = lx.at(i - 1);
            if (before.is(".") || before.is("?.") || before.is("(") || before.is(",")) continue;
            to = i;
        }
        if (from < to) facts.add(new Fact(path, type, origin, from, to));
    }

    // ── Reading tokens ──────────────────────────────────────────────────────

    /** Index of the first token of the path that ends at {@code last}, or -1. */
    private int pathStart(int last) {
        int i = last;
        while (true) {
            Token tok = lx.at(i);
            if (!tok.isName() && !tok.is("this")) return -1;
            Token before = lx.at(i - 1);
            if (i < 2 || !before.is(".") && !before.is("?.")) return i;
            i -= 2;
        }
    }

    private boolean startsStatement(int i) {
        return i > 0 && i < size && lx.at(i).newlineBefore && !KotlinLexer.continuesLine(lx.at(i - 1))
                && !KotlinLexer.startsContinuation(lx.at(i));
    }

    private static boolean opens(Token tok) {
        return tok.is("(") || tok.is("[") || tok.is("{") || tok.kind == Kind.TEMPLATE_OPEN;
    }

    private static boolean closes(Token tok) {
        return tok.is(")") || tok.is("]") || tok.is("}") || tok.kind == Kind.TEMPLATE_CLOSE;
    }

    /** A token no condition goes across. */
    private static boolean ends(Token tok) {
        return tok.is(",") || tok.is(";") || tok.is("->") || tok.is("=") || tok.is("?:") || tok.is("return")
                || tok.is("else");
    }

    /** The bracket that is open around the token at {@code index}, if it is this one; otherwise -1. */
    private int enclosing(int index, String bracket) {
        for (int i = index - 1; i >= 0; i--) {
            if (closes(lx.at(i)) && lx.match[i] >= 0) i = lx.match[i];
            else if (opens(lx.at(i))) return lx.at(i).is(bracket) ? i : -1;
        }
        return -1;
    }

    private int closeOf(int open) {
        return lx.match[open] > open ? lx.match[open] : size;
    }

    /** Where the block around the token at {@code index} ends, its closing brace included: a caret may stand at it. */
    private int blockEnd(int index) {
        for (int i = index - 1; i >= 0; i--) {
            if (closes(lx.at(i)) && lx.match[i] >= 0) i = lx.match[i];
            else if (lx.at(i).is("{")) return closeOf(i) + 1;
        }
        return size + 1;
    }
}
