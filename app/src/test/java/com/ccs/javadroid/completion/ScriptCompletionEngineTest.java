package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Completion of Groovy and Scala. The caret is where the bar is. */
public class ScriptCompletionEngineTest {

    private static JavaCompletionEngine.Result at(boolean scala, String text, String... others) {
        List<ScriptParser.ScriptFile> files = new ArrayList<>();
        for (String other : others) files.add(ScriptParser.parse(other, scala));
        int caret = text.indexOf('‸');
        return ScriptCompletionEngine.complete(text.replace("‸", ""), caret, scala, files, null,
                Collections.<JarIndex>emptyList(), false, ScriptCompletionEngineTest.class.getClassLoader());
    }

    private static JavaCompletionEngine.Result groovy(String text, String... others) {
        return at(false, text, others);
    }

    private static JavaCompletionEngine.Result scala(String text, String... others) {
        return at(true, text, others);
    }

    private static List<String> names(JavaCompletionEngine.Result r) {
        List<String> out = new ArrayList<>();
        for (Candidate c : r.items) out.add(c.name);
        return out;
    }

    private static Candidate named(JavaCompletionEngine.Result r, String name) {
        for (Candidate c : r.items) if (c.name.equals(name)) return c;
        throw new AssertionError(name + " not in " + names(r));
    }

    private static void has(JavaCompletionEngine.Result r, String... wanted) {
        for (String name : wanted) assertTrue(name + " not in " + names(r), names(r).contains(name));
    }

    private static void lacks(JavaCompletionEngine.Result r, String... unwanted) {
        for (String name : unwanted) assertFalse(name + " in " + names(r), names(r).contains(name));
    }

    // ── Groovy ──────────────────────────────────────────────────────────────

    @Test
    public void groovyStringHasBothLibraries() {
        JavaCompletionEngine.Result r = groovy("def s = 'abc'\ns.‸");
        has(r, "toUpperCase", "length", "toInteger", "bytes");
        has(groovy("'abc'.cap‸"), "capitalize");
    }

    @Test
    public void groovyListAndIt() {
        has(groovy("def xs = ['a', 'b']\nxs.‸"), "each", "collect", "findAll", "add", "size");
        has(groovy("def xs = ['a', 'b']\nxs.each { it.‸ }"), "toUpperCase");
        has(groovy("def xs = ['a', 'b']\nxs.each { x -> x.‸ }"), "toUpperCase");
        has(groovy("def xs = ['a', 'b']\nxs.findAll { it.length() > 1 }.collect { it.size() }.each { it.‸ }"),
                "times", "intValue");
        assertEquals("each { $0 }", named(groovy("[1].ea‸"), "each").snippet);
    }

    @Test
    public void groovyMap() {
        has(groovy("def m = [a: 1, b: 2]\nm.each { k, v -> k.‸ }"), "toUpperCase");
        has(groovy("def m = [a: 1, b: 2]\nm.each { it.‸ }"), "key", "value");
        has(groovy("Map<String, List<Integer>> m = [:]\nm['a'].‸"), "each", "add");
    }

    @Test
    public void groovyGettersAreProperties() {
        JavaCompletionEngine.Result r = groovy("def f = new File('a')\nf.‸");
        has(r, "name", "parentFile", "text", "eachLine");
        assertTrue(names(r).indexOf("name") < names(r).indexOf("getName"));
    }

    @Test
    public void groovyClassMembers() {
        String person = "class Person {\n  String name\n  int age\n  private secret = 1\n  String greet(String who) { who }\n}\n";
        JavaCompletionEngine.Result r = groovy(person + "def p = new Person(name: 'A')\np.‸");
        has(r, "name", "age", "greet");
        lacks(r, "secret");
        assertEquals("(String who)", named(r, "greet").tail);
        has(groovy(person + "new Person().name.‸"), "toUpperCase");
        has(groovy(person + "new Person().greet('x').‸"), "toUpperCase");
        has(groovy("class Person {\n  String name\n  void m() {\n    na‸\n  }\n}"), "name");
    }

    @Test
    public void groovyOtherFilesAndImports() {
        JavaCompletionEngine.Result r = groovy("package app\ndef c = new Cir‸", "package shapes\nclass Circle {}");
        assertEquals("shapes.Circle", named(r, "Circle").importName);
        assertEquals("java.util.concurrent.ConcurrentHashMap",
                named(groovy("def m = new ConcurrentHa‸"), "ConcurrentHashMap").importName);
        assertEquals("Groovy imports java.util itself", null, named(groovy("def m = new HashM‸"), "HashMap").importName);
    }

    @Test
    public void groovyLocalsParametersAndScopes() {
        has(groovy("def total(int count) {\n  def size = 2\n  si‸\n}"), "size");
        has(groovy("def total(int count) {\n  co‸\n}"), "count");
        lacks(groovy("def total(int count) {\n  def size = 2\n}\nsi‸"), "size");
        has(groovy("for (x in ['a']) {\n  x.‸\n}"), "toUpperCase");
        has(groovy("def helper() { 'a' }\nhel‸"), "helper");
        has(groovy("def helper() { return 'a' }\nprintln x\npri‸"), "println", "private");
    }

    @Test
    public void groovyStringsAndComments() {
        assertTrue(groovy("def s = 'to‸'").items.isEmpty());
        assertTrue(groovy("// pri‸").items.isEmpty());
        has(groovy("def xs = [1]\nprintln \"count: ${xs.‸}\""), "size");
        has(groovy("def total = 1\nprintln \"count: $to‸\""), "total");
    }

    @Test
    public void groovyStaticAndPackages() {
        has(groovy("Math.‸"), "max", "PI");
        lacks(groovy("Math.‸"), "with");
        has(groovy("import java.util.‸"), "concurrent", "ArrayList", "*");
        has(groovy("Integer.par‸"), "parseInt");
    }

    // ── Scala ───────────────────────────────────────────────────────────────

    @Test
    public void scalaListAndLambdas() {
        JavaCompletionEngine.Result r = scala("val xs = List(\"a\", \"b\")\nxs.‸");
        has(r, "map", "filter", "foreach", "head", "mkString");
        assertEquals("(f: String => B)", named(r, "map").tail);
        has(scala("val xs = List(\"a\")\nxs.map(_.‸)"), "toUpperCase", "toInt");
        has(scala("val xs = List(\"a\")\nxs.map(x => x.‸)"), "toUpperCase");
        has(scala("val xs = List(\"a\")\nxs.map(_.length).map(n => n.‸)"), "toDouble", "abs");
        has(scala("val xs = List(\"a\")\nxs.map(x => x.length).head.‸"), "toDouble");
        has(scala("val xs = List(\"a\")\nxs.filter(_.isEmpty).‸"), "map");
        assertEquals("List[String]", named(scala("val xs = List(\"a\")\nxs.fil‸"), "filter").typeText);
    }

    @Test
    public void scalaMapAndTuples() {
        has(scala("val m = Map(\"a\" -> 1)\nm.get(\"a\").‸"), "getOrElse", "map", "isDefined");
        has(scala("val m = Map(\"a\" -> 1)\nm.foreach { case (k, v) => k.‸ }"), "toUpperCase");
        has(scala("val m = Map(\"a\" -> 1)\nfor ((k, v) <- m) v.‸"), "toDouble");
        has(scala("val p = (1, \"a\")\np._2.‸"), "toUpperCase");
    }

    @Test
    public void scalaClassesObjectsAndCases() {
        String shapes = "case class Circle(r: Double, name: String) {\n  def area: Double = r * r\n  private val hidden = 1\n}\n"
                + "object Circle {\n  val Unit1 = 1\n  def of(r: Double): Circle = Circle(r, \"\")\n}\n";
        JavaCompletionEngine.Result r = scala(shapes + "val c = Circle(1, \"x\")\nc.‸");
        has(r, "r", "name", "area", "copy");
        lacks(r, "hidden", "of");
        JavaCompletionEngine.Result companion = scala(shapes + "Circle.‸");
        has(companion, "of", "Unit1");
        lacks(companion, "area");
        has(scala(shapes + "Circle.of(1).name.‸"), "toUpperCase");
        has(scala(shapes + "def f(c: Circle) = c match {\n  case Circle(r, n) => n.‸\n}"), "toUpperCase");
    }

    @Test
    public void scalaIndentedBodies() {
        String text = "class Counter(start: Int):\n  private var count = start\n  def add(step: Int): Int =\n"
                + "    val next = count + step\n    ne‸\n";
        has(scala(text), "next");
        has(scala(text.replace("ne‸", "st‸")), "step", "start");
        has(scala(text.replace("ne‸", "cou‸")), "count");
        lacks(scala(text.replace("ne‸", "next\n  def other =\n    ste‸")), "step");
    }

    @Test
    public void scalaTypesAfterAColon() {
        JavaCompletionEngine.Result r = scala("def f(x: Str‸");
        has(r, "String");
        lacks(r, "strictfp");
        has(scala("val xs: List[Str‸"), "String");
        assertEquals("scala.collection.mutable.ListBuffer", named(scala("val b = ListBuf‸"), "ListBuffer").importName);
    }

    @Test
    public void scalaRangesAndLoops() {
        has(scala("for (i <- 1 to 10) i.‸"), "toDouble");
        has(scala("(1 to 10).‸"), "map", "by");
        has(scala("s\"${\"a\".‸}\""), "toUpperCase");
    }

    @Test
    public void scalaOverrides() {
        Candidate c = named(scala("trait Shape { def area(k: Int): Double }\nclass A extends Shape {\n  override def ar‸\n}"), "area");
        assertEquals("area(k: Int): Double = {\n  $0\n\\}", c.snippet);
        has(scala("class A {\n  override def to‸\n}"), "toString");
    }

    @Test
    public void scalaNameBeingDeclaredIsLeftAlone() {
        assertTrue(scala("val na‸").items.isEmpty());
        assertFalse(scala("class Na‸").focused);
    }

    /** Nothing half-written may throw. */
    @Test
    public void everyPrefixOfAFileIsSurvivable() {
        String g = "package a\nimport java.util.List as L\n@Foo(x = 1)\nclass A<T extends B> extends C implements D, E {\n"
                + "  static final int X = 1\n  def m(a, int b = 2, String... c) throws IOException { a.each { x, y -> \"${x.y}\" } }\n}\n"
                + "def (p, q) = [1, 2]\nfor (int i = 0; i < 3; i++) { println i }\nx = y ?: z ? [a: 1] : [:]\n";
        String s = "package a.b\nimport a.{B, C => D, _}\nsealed trait T[+A] extends U with V[Int, (A, B) => C] {\n"
                + "  def f[X](a: A = 1)(implicit b: => B): Either[A, B] = a match { case Some((x, _)) if x > 1 => { y } }\n}\n"
                + "enum Color:\n  case Red, Green(1)\n\nval (a, b) = xs.foldLeft(0)((n, x) => n + x.size)\n"
                + "for { x <- xs; y = x if y > 1 } yield s\"$x ${y.z}\"\n";
        for (int i = 0; i <= g.length(); i++) assertNotNull(groovy(g.substring(0, i) + "‸" + g.substring(i)));
        for (int i = 0; i <= s.length(); i++) assertNotNull(scala(s.substring(0, i) + "‸" + s.substring(i)));
        for (int i = 0; i <= g.length(); i++) assertNotNull(groovy(g.substring(0, i) + ".‸"));
        for (int i = 0; i <= s.length(); i++) assertNotNull(scala(s.substring(0, i) + ".‸"));
    }
}
