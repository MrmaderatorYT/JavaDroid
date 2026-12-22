package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What a check says about a value further on, and which branches a {@code when} still lacks. */
public class KotlinSmartCastTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static final String TYPES =
            "\n\nsealed interface Shape { val id: Int }\n"
            + "class Circle(val radius: Double) : Shape { override val id = 1 }\n"
            + "data class Box<T>(val content: T) : Shape { override val id = 2 }\n"
            + "object Nothingness : Shape { override val id = 3 }\n"
            + "enum class Color { RED, GREEN, BLUE }\n"
            + "class Holder(val shape: Shape, var loose: Shape)\n";

    private static JavaCompletionEngine.Result at(String marked, File root) {
        int caret = marked.indexOf('|');
        assertTrue(caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, root, null,
                Collections.<JarIndex>emptyList(), false, null);
    }

    /** The statements of a function that is given an {@code x: Any?}, a shape, a color and a holder. */
    private static JavaCompletionEngine.Result in(String body) {
        // "||" is an operator, a lone "|" the caret.
        String marked = "package demo\n\nfun f(x: Any?, s: Shape, c: Color, h: Holder, q: Color?) {\n" + body + "\n}" + TYPES;
        int caret = -1;
        for (int i = 0; i < marked.length(); i++) {
            if (marked.charAt(i) != '|') continue;
            if (i + 1 < marked.length() && marked.charAt(i + 1) == '|') i++;
            else caret = i;
        }
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, null, null,
                Collections.<JarIndex>emptyList(), false, null);
    }

    private static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    private static Candidate find(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        return null;
    }

    private static void offers(String name, String body) {
        List<String> names = names(in(body));
        assertTrue(name + " missing after " + body + ": " + names, names.contains(name));
    }

    private static void lacks(String name, String body) {
        List<String> names = names(in(body));
        assertFalse(name + " wrongly offered after " + body, names.contains(name));
    }

    // ── Smart casts ─────────────────────────────────────────────────────────

    @Test
    public void insideTheIfThatChecked() {
        offers("substring", "if (x is String) {\n    x.|\n}");
        offers("substring", "if (x is String) println(x.|)");
        offers("radius", "if (s is Circle) {\n    val r = s.|\n}");
        lacks("substring", "if (x is String) {\n}\nx.|");
        lacks("substring", "if (x is String) {\n} else {\n    x.|\n}");
        lacks("substring", "x.|\nif (x is String) { }");
    }

    @Test
    public void theDeclaredTypesMembersStay() {
        offers("id", "if (s is Circle) s.|");
        offers("toLong", "if (s is Circle) s.id.|");
    }

    @Test
    public void behindAnd() {
        offers("substring", "if (x is String && x.|) { }");
        offers("substring", "val ok = x is String && x.|");
        offers("substring", "if (c == Color.RED && x is String) { x.| }");
        offers("substring", "if ((x is String) && c == Color.RED) { x.| }");
        lacks("substring", "if (x is String || c == Color.RED) { x.| }");
        lacks("substring", "if (x is String || x.|) { }");
    }

    @Test
    public void afterAGuard() {
        offers("substring", "if (x !is String) return\nx.|");
        offers("substring", "if (x !is String) {\n    println()\n    return\n}\nx.|");
        offers("substring", "if (x !is String || x.|) return");
        offers("substring", "if (x !is String) { } else { x.| }");
        offers("substring", "if (!(x is String)) throw Exception()\nx.|");
        offers("substring", "require(x is String)\nx.|");
        offers("substring", "x as String\nx.|");
        lacks("substring", "if (x !is String) println()\nx.|");
        lacks("substring", "if (x !is String && c == Color.RED) return\nx.|");
        lacks("substring", "if (c == Color.RED) { require(x is String) }\nx.|");
        lacks("substring", "x as? String\nx.|");
    }

    @Test
    public void inTheBranchesOfWhen() {
        offers("substring", "when (x) {\n    is String -> x.|\n}");
        offers("radius", "when (s) {\n    is Box<*> -> 1\n    is Circle -> {\n        s.|\n    }\n    else -> 0\n}");
        lacks("radius", "when (s) {\n    is Circle -> 1\n    else -> s.|\n}");
        lacks("radius", "when (s) {\n    is Circle, is Box<*> -> s.|\n}");
        offers("substring", "when {\n    x is String -> x.|\n}");
        offers("substring", "when (val y = x) {\n    is String -> y.|\n}");
        offers("radius", "when (h.shape) {\n    is Circle -> h.shape.|\n}");
    }

    @Test
    public void whatMayHaveChangedIsNotCast() {
        lacks("radius", "if (h.loose is Circle) h.loose.|");
        lacks("substring", "var y: Any = 1\nif (y is String) {\n    y = 2\n    y.|\n}");
    }

    @Test
    public void anotherVariableOfTheSameName() {
        lacks("substring", "x.let {\n    if (it is String) {\n        listOf(1).map { it.| }\n    }\n}");
        offers("substring", "x.let {\n    if (it is String) {\n        it.|\n    }\n}");
    }

    @Test
    public void thisIsCastToo() {
        String source = "package demo\n\nfun Shape.size() = when (this) {\n    is Circle -> rad|\n    else -> 0.0\n}" + TYPES;
        assertEquals("radius", names(at(source, null)).get(0));
        String dotted = "package demo\n\nfun Shape.size(): Double {\n    if (this !is Circle) return 0.0\n    return this.|\n}" + TYPES;
        assertTrue(names(at(dotted, null)).contains("radius"));
    }

    @Test
    public void theCheckedTypeGoesOnThroughTheChain() {
        offers("substring", "if (x is String) x.trim().|");
        offers("size", "if (x is List<*>) {\n    val n = x.|\n}");
        Candidate c = find(in("if (x is String) {\n    val t: String = |x\n}".replace("|x", "x|")), "x");
        assertEquals("String", c.typeText);
    }

    // ── when ────────────────────────────────────────────────────────────────

    @Test
    public void theEntriesOfAnEnum() {
        JavaCompletionEngine.Result r = in("when (c) {\n    Color.RED -> 1\n    gr|\n}");
        assertEquals("GREEN", r.items.get(0).name);
        assertEquals("Color.GREEN -> ", r.items.get(0).insertText);
        r = in("when (c) {\n    Color.RED -> 1\n    Colo|\n}");
        assertEquals("Color.GREEN", r.items.get(0).name);
    }

    @Test
    public void anEmptyLineOffersWhatIsMissingAndAllOfIt() {
        JavaCompletionEngine.Result r = in("when (c) {\n    Color.RED -> 1\n    |\n}");
        assertEquals("[all branches, GREEN, BLUE]", names(r).toString());
        assertFalse("Enter stays a new line", r.focused);
        assertEquals("Color.GREEN -> ${1:TODO()}\nColor.BLUE -> ${2:TODO()}$0", r.items.get(0).snippet);
        assertEquals("[]", names(in("when (c) {\n    Color.RED, Color.GREEN -> 1\n    Color.BLUE -> 2\n    |\n}")).toString());
        assertEquals("[BLUE]", names(in("when (c) {\n    Color.RED -> 1\n    Color.GREEN -> 2\n    |\n}")).toString());
        assertEquals("[]", names(in("when {\n    |\n}")).toString());
        assertEquals("[]", names(in("when (x) {\n    |\n}")).toString());
    }

    @Test
    public void theSubclassesOfASealedType() {
        JavaCompletionEngine.Result r = in("when (s) {\n    |\n}");
        assertEquals("[all branches, Circle, Box, Nothingness]", names(r).toString());
        assertEquals("is Circle -> ", find(r, "Circle").insertText);
        assertEquals("is Box<*> -> ", find(r, "Box").insertText);
        assertEquals("Nothingness -> ", find(r, "Nothingness").insertText);
        assertEquals("Circle -> ", in("when (s) {\n    is Ci|\n}").items.get(0).insertText);
        assertEquals("Box<*>", in("when (s) {\n    is Circle, is Bo| -> 1\n}").items.get(0).insertText);
    }

    @Test
    public void booleansAndNull() {
        assertEquals("[all branches, true, false]", names(in("when (c == Color.RED) {\n    |\n}")).toString());
        assertEquals("[all branches, RED, GREEN, BLUE, null]", names(in("when (q) {\n    |\n}")).toString());
    }

    @Test
    public void anEnumFromAnotherPackageComesWithItsImport() throws Exception {
        File root = temp.newFolder("project");
        File dir = new File(root, "src/main/kotlin/paint");
        assertTrue(dir.mkdirs());
        Files.write(new File(dir, "Paint.kt").toPath(),
                "package paint\n\nclass Paint(val tone: Tone) { enum class Tone { WARM, COLD } }\n"
                        .getBytes(StandardCharsets.UTF_8));
        String source = "package demo\n\nfun f(p: paint.Paint) = when (p.tone) {\n    WA|\n}\n";
        Candidate c = at(source, root).items.get(0);
        assertEquals("Paint.Tone.WARM -> ", c.insertText);
        assertEquals("paint.Paint", c.importName);
        source = "package demo\n\nimport paint.Paint.Tone\n\nfun f(p: Tone) = when (p) {\n    WA|\n}\n";
        c = at(source, root).items.get(0);
        assertEquals("Tone.WARM -> ", c.insertText);
        assertNull(c.importName);
    }

    @Test
    public void halfTypedChecksDoNoHarm() {
        for (String body : new String[] {"if (x is |", "if (x is String && |", "when (x) { is |", "x !is |",
                "when (x |", "if (!(x is String) |", "x as |", "when (s) {\n is Circle ->\n |"}) {
            in(body);
        }
    }
}
