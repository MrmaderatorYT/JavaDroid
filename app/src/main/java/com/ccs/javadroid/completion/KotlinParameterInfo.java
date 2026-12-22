package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinLexer.Kind;
import com.ccs.javadroid.completion.KotlinLexer.Lexed;
import com.ccs.javadroid.completion.KotlinLexer.Token;
import com.ccs.javadroid.completion.KotlinTypes.Member;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the Kotlin call around the caret expects: the Kotlin side of
 * {@link ParameterInfo}, whose result it returns.
 *
 * <p>Parameters read the way they are declared, {@code name: Type}, with
 * {@code = …} after those that may be left out. An argument written with its
 * name points at that parameter wherever it stands.</p>
 */
final class KotlinParameterInfo {

    private KotlinParameterInfo() {}

    @Nullable
    static ParameterInfo at(@NonNull CharSequence source, int caret, @Nullable File projectRoot,
                            @Nullable ProjectIndex javaProject, @Nullable List<JarIndex> jars,
                            boolean platformIndexed, @Nullable ClassLoader loader) {
        try {
            Lexed lx = KotlinLexer.lex(source);
            int[] call = enclosingCall(lx, caret);
            if (call == null) return null;
            int open = call[0];
            // Names are looked up as of the parenthesis: the caret itself may be inside a string.
            KotlinCompletionEngine engine = KotlinCompletionEngine.analysis(source, lx.at(open).end, lx,
                    KotlinSourceParser.parse(source, lx), projectRoot, javaProject, jars, platformIndexed, loader);
            List<ParameterInfo.Signature> signatures = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Member m : engine.calleeCandidates(open)) {
                ParameterInfo.Signature s = signature(m, lx.at(open - 1).text);
                if (seen.add(s.toString())) signatures.add(s);
            }
            if (signatures.isEmpty()) return null;
            Collections.sort(signatures, (a, b) -> a.parameters.size() - b.parameters.size());
            Token first = lx.at(call[2]);
            String name = first.isName() && lx.at(call[2] + 1).is("=") && lx.at(call[2] + 1).start < caret
                    ? first.text : null;
            return new ParameterInfo(signatures, call[1], name, lx.at(open).start);
        } catch (RuntimeException unfinished) {
            return null;
        }
    }

    private static ParameterInfo.Signature signature(Member m, String name) {
        List<String> parameters = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int vararg = -1;
        for (int i = 0; i < m.paramTypes.size(); i++) {
            String parameter = i < m.paramNames.size() ? m.paramNames.get(i) : "";
            String type = KotlinTypes.display(m.paramTypes.get(i));
            StringBuilder text = new StringBuilder();
            if (m.vararg && (m.varargIndex() == i)) {
                vararg = i;
                text.append("vararg ");
            }
            text.append(parameter);
            if (!type.isEmpty()) text.append(parameter.isEmpty() ? "" : ": ").append(type);
            if (i < m.paramDefaults.size() && m.paramDefaults.get(i)) text.append(" = …");
            parameters.add(text.toString());
            // A Java method's parameters cannot be named in a call.
            names.add(m.isJava() ? "" : parameter);
        }
        return new ParameterInfo.Signature(name, parameters, names, vararg);
    }

    /**
     * The call the caret is directly inside: the index of its parenthesis,
     * which argument the caret is in, and the token that argument starts at.
     */
    @Nullable
    private static int[] enclosingCall(Lexed lx, int caret) {
        if (lx.inComment(caret)) return null;
        int i = lx.firstAtOrAfter(caret) - 1;
        int commas = 0;
        int start = i + 1;                                 // of the argument, once a comma is passed
        for (; i >= 0; i--) {
            Token tok = lx.at(i);
            if (lx.match[i] >= 0 && lx.match[i] < i) {
                if (tok.end <= caret) i = lx.match[i];
                continue;
            }
            if (tok.is(">") && lx.openAngle(i) > 0) {
                i = lx.openAngle(i);
            } else if (tok.is(",")) {
                if (commas++ == 0) start = i + 1;
            } else if (tok.is("(")) {
                if (isCall(lx, i)) return new int[] {i, commas, commas == 0 ? i + 1 : start};
                Token head = lx.at(i - 1);
                if (head.is("for") || KotlinScope.isDeclarationParameters(lx, i)) return null;
                commas = 0;                                // grouping, an if's condition: look further out
            } else if (tok.is("[") || tok.kind == Kind.TEMPLATE_OPEN) {
                commas = 0;
            } else if (tok.is("{") || tok.is(";")) {
                return null;                               // a lambda or a body: statements of its own
            }
        }
        return null;
    }

    private static boolean isCall(Lexed lx, int open) {
        if (open == 0 || lx.at(open).newlineBefore || KotlinScope.isDeclarationParameters(lx, open)) return false;
        Token before = lx.at(open - 1);
        if (before.is(">")) {
            int angle = lx.openAngle(open - 1);
            return angle > 0 && lx.at(angle - 1).isName();
        }
        return before.isName() || before.is("this") || before.is("super");
    }
}
