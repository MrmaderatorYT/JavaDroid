package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.GradleScriptScanner.Token;
import com.ccs.javadroid.completion.Intentions.Intention;
import com.ccs.javadroid.completion.Intentions.Kind;
import com.ccs.javadroid.gradle.GradleVersionCatalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What Alt+Enter offers on a line of a build script: today's name for what
 * Gradle has renamed or dropped, one string for a dependency given in parts,
 * the catalog's entry for a library written out.
 */
final class GradleIntentions {

    private static final Map<String, String> CONFIGURATIONS = new HashMap<>();
    /** Properties the Android plugin renamed; the value stays as it is. */
    private static final Map<String, String> ANDROID = new HashMap<>();

    static {
        CONFIGURATIONS.put("compile", "implementation");
        CONFIGURATIONS.put("testCompile", "testImplementation");
        CONFIGURATIONS.put("androidTestCompile", "androidTestImplementation");
        CONFIGURATIONS.put("provided", "compileOnly");
        CONFIGURATIONS.put("runtime", "runtimeOnly");
        CONFIGURATIONS.put("testRuntime", "testRuntimeOnly");
        ANDROID.put("compileSdkVersion", "compileSdk");
        ANDROID.put("minSdkVersion", "minSdk");
        ANDROID.put("targetSdkVersion", "targetSdk");
    }

    private final CharSequence source;
    private final boolean kotlin;
    @Nullable private final GradleVersionCatalog catalog;
    private final int caret;
    /** The tokens of the line. */
    private final List<Token> t = new ArrayList<>();
    private final List<String> chain;
    private final List<Intention> out = new ArrayList<>();

    private GradleIntentions(CharSequence source, int caret, boolean kotlin, @Nullable GradleVersionCatalog catalog) {
        this.source = source;
        this.caret = caret;
        this.kotlin = kotlin;
        this.catalog = catalog;
        int from = caret;
        while (from > 0 && source.charAt(from - 1) != '\n') from--;
        int to = caret;
        while (to < source.length() && source.charAt(to) != '\n') to++;
        int code = from;
        while (code < to && Character.isWhitespace(source.charAt(code))) code++;
        GradleScriptScanner.Scan scan = GradleScriptScanner.scan(source, code, kotlin);
        chain = scan.chain;
        for (Token tok : scan.tokens) {
            if (tok.start >= from && tok.end <= to && tok.type != GradleScriptScanner.NEWLINE) t.add(tok);
        }
    }

    @NonNull
    static List<Intention> at(@NonNull CharSequence source, int caret, boolean kotlin,
                              @Nullable GradleVersionCatalog catalog) {
        try {
            GradleIntentions run = new GradleIntentions(source, Math.max(0, Math.min(caret, source.length())),
                    kotlin, catalog);
            if (run.t.size() > 1) run.line();
            return run.out;
        } catch (RuntimeException unfinished) {
            return new ArrayList<>();
        }
    }

    private void line() {
        Token head = t.get(0);
        Token next = t.get(1);
        if (head.type != GradleScriptScanner.IDENT) return;
        String block = chain.isEmpty() ? "" : chain.get(chain.size() - 1);
        if (block.equals("dependencies")) {
            String now = CONFIGURATIONS.get(head.text);
            if (now != null && (next.is("(") || next.type == GradleScriptScanner.STRING
                    || next.type == GradleScriptScanner.IDENT)) replace(head.start, head.end, now);
            inParts();
            fromCatalog();
        } else if (head.text.equals("jcenter") && block.equals("repositories") && next.is("(")) {
            replace(head.start, head.end, "mavenCentral");
        } else if (chain.contains("android") && ANDROID.containsKey(head.text)) {
            String now = ANDROID.get(head.text);
            if (!kotlin && next.type == GradleScriptScanner.NUMBER) {
                replace(head.start, head.end, now);
            } else if (t.size() == 4 && next.is("(") && t.get(2).type == GradleScriptScanner.NUMBER && t.get(3).is(")")) {
                replace(head.start, t.get(3).end, now + " = " + t.get(2).text);
            }
        }
    }

    private void replace(int from, int to, String by) {
        int length = by.length() - (to - from);
        int after = caret >= to ? caret + length : Math.min(caret, from + by.length());
        out.add(Intention.change(Kind.REPLACE_WITH, by, new int[][] {{from, to}}, by, after));
    }

    /** {@code group: 'a', name: 'b', version: '1'} is {@code 'a:b:1'}. */
    private void inParts() {
        Map<String, String> parts = new HashMap<>();
        int from = -1;
        int to = -1;
        char quote = '"';
        for (int i = 1; i + 2 < t.size() || i + 2 == t.size(); i++) {
            if (i + 2 >= t.size() || !t.get(i + 1).is(kotlin ? "=" : ":")) {
                // Only the parentheses may be left; anything more would be lost.
                if (i < t.size() && !t.get(i).is("(") && !t.get(i).is(")")) return;
                continue;
            }
            Token value = t.get(i + 2);
            if (t.get(i).type != GradleScriptScanner.IDENT || value.type != GradleScriptScanner.STRING
                    || value.text.indexOf('$') >= 0) return;
            if (from < 0) from = t.get(i).start;
            to = value.end;
            quote = value.quote;
            parts.put(t.get(i).text, value.text);
            i += i + 3 < t.size() && t.get(i + 3).is(",") ? 3 : 2;
        }
        String group = parts.remove("group");
        String name = parts.remove("name");
        String version = parts.remove("version");
        if (group == null || name == null || !parts.isEmpty()) return;
        Token last = t.get(t.size() - 1);
        if (last.end != to && !last.is(")")) return;
        replace(from, to, quote + group + ":" + name + (version == null ? "" : ":" + version) + quote);
    }

    private void fromCatalog() {
        if (catalog == null) return;
        for (Token tok : t) {
            if (tok.type != GradleScriptScanner.STRING) continue;
            for (GradleVersionCatalog.Item item : catalog.items) {
                // Another version would change what is built, not how it is written.
                if (item.kind != GradleVersionCatalog.Kind.LIBRARY || !item.description.equals(tok.text)) continue;
                replace(tok.start, tok.end, "libs." + item.accessor);
                return;
            }
        }
    }
}
