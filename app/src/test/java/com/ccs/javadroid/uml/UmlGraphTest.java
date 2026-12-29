package com.ccs.javadroid.uml;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class UmlGraphTest {

    @Test
    public void testFromPlantUmlBasic() {
        String puml = "@startuml\n"
                + "class Animal {\n"
                + "  - age: int\n"
                + "  + speak(): void\n"
                + "}\n"
                + "class Dog extends Animal {\n"
                + "  + bark(): void\n"
                + "}\n"
                + "interface Flyable {\n"
                + "  + fly(): void\n"
                + "}\n"
                + "class Bird extends Animal implements Flyable {\n"
                + "}\n"
                + "@enduml";

        UmlGraph g = UmlGraph.fromPlantUml(puml);
        assertNotNull(g);
        assertEquals(4, g.types().size());

        UmlGraph.Type animal = null, dog = null, flyable = null, bird = null;
        for (UmlGraph.Type t : g.types()) {
            if ("Animal".equals(t.name)) animal = t;
            if ("Dog".equals(t.name)) dog = t;
            if ("Flyable".equals(t.name)) flyable = t;
            if ("Bird".equals(t.name)) bird = t;
        }

        assertNotNull(animal);
        assertNotNull(dog);
        assertNotNull(flyable);
        assertNotNull(bird);

        assertEquals(2, animal.members.size());
        assertEquals(UmlGraph.Kind.CLASS, animal.kind);
        assertEquals(UmlGraph.Kind.INTERFACE, flyable.kind);

        List<UmlGraph.Relation> rels = g.relations();
        assertTrue(rels.size() >= 3);
    }

    @Test
    public void testFromPlantUmlRelations() {
        String puml = "@startuml\n"
                + "User \"1\" --> \"*\" Order\n"
                + "Dog --|> Animal\n"
                + "Bird ..|> Flyable\n"
                + "@enduml";

        UmlGraph g = UmlGraph.fromPlantUml(puml);
        assertNotNull(g);
        assertEquals(6, g.types().size());
        assertEquals(3, g.relations().size());
    }

    private static UmlGraph project(String... namesAndSources) throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("uml").toFile();
        for (int i = 0; i < namesAndSources.length; i += 2) {
            java.io.File f = new java.io.File(dir, namesAndSources[i]);
            java.nio.file.Files.write(f.toPath(), namesAndSources[i + 1].getBytes("UTF-8"));
            f.deleteOnExit();
        }
        dir.deleteOnExit();
        return UmlGraph.scan(dir, 100);
    }

    private static UmlGraph.Type type(UmlGraph g, String name) {
        for (UmlGraph.Type t : g.types()) if (t.name.equals(name)) return t;
        throw new AssertionError(name);
    }

    private static String rows(UmlGraph.Type t) {
        StringBuilder sb = new StringBuilder();
        for (UmlGraph.Member m : t.members) {
            sb.append(m.visibility).append(m.isStatic ? "$" : "").append(m.label()).append(':').append(m.type).append('\n');
        }
        return sb.toString();
    }

    private static String lines(UmlGraph g) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (UmlGraph.Relation r : g.relations()) out.add(r.from.name + " " + r.link + " " + r.to.name + r.multiplicity);
        return String.join("; ", out);
    }

    @Test
    public void javaMembersWithAccessAndParameters() throws Exception {
        UmlGraph g = project("A.java", "package a; interface S { double area(int k); }\n"
                + "abstract class A implements S { private int n; static B b; java.util.List<C> cs; A(int n) {}\n"
                + " protected abstract void go(String s); }\nrecord B(int x) {}\nenum C { ONE; int v; }");
        assertEquals("+area(int k):double\n", rows(type(g, "S")));
        assertEquals("-n:int\n~$b:B\n~cs:List<C>\n#go(String s):void\n", rows(type(g, "A")));
        assertEquals(UmlGraph.Kind.ABSTRACT, type(g, "A").kind);
        assertEquals("A ASSOCIATION B1; A ASSOCIATION C*; A IMPLEMENTS S", lines(g));
        assertEquals(1, type(g, "B").members.size());
        assertEquals(2, type(g, "C").members.size());
    }

    @Test
    public void groovyAndScala() throws Exception {
        UmlGraph g = project(
                "P.groovy", "package p\ntrait Named { String name }\nclass Person implements Named {\n  int age\n  List<Person> kids\n  Address home\n  def greet(String who) { who }\n}\nclass Address { String street }\n",
                "S.scala", "package s\nsealed trait Shape { def area: Double }\ncase class Circle(r: Double, at: Option[Point]) extends Shape {\n  def area: Double = r\n  private val hidden = 1\n}\ncase class Point(x: Int, y: Int)\nobject Main {\n  def run(p: Point): Unit = ()\n}\n");
        assertEquals(UmlGraph.Kind.INTERFACE, type(g, "Named").kind);
        assertEquals(UmlGraph.Kind.INTERFACE, type(g, "Shape").kind);
        assertEquals(UmlGraph.Kind.OBJECT, type(g, "Main").kind);
        assertEquals("Circle ASSOCIATION Point0..1; Circle IMPLEMENTS Shape; Person ASSOCIATION Address1; Person IMPLEMENTS Named", lines(g));
        assertTrue(rows(type(g, "Main")), rows(type(g, "Main")).contains("+run(p: Point):Unit"));
        assertTrue(rows(type(g, "Circle")), rows(type(g, "Circle")).contains("+at:Option[Point]"));
        assertTrue(rows(type(g, "Person")), rows(type(g, "Person")).contains("greet(String who)"));
    }

    @Test
    public void kotlinHasMembersToo() throws Exception {
        UmlGraph g = project("K.kt", "package k\ninterface I\nopen class Base(val id: Int)\nclass K(private val b: Point?) : Base(1), I {\n"
                + "  fun go(n: Int): String = \"\"\n  companion object { fun make(): K = K(null) }\n}\nclass Point\nobject Solo");
        assertEquals("-b:Point?\n+go(n: Int):String\n+$make():K\n", rows(type(g, "K")));
        assertEquals("K ASSOCIATION Point0..1; K EXTENDS Base; K IMPLEMENTS I", lines(g));
    }

    @Test
    public void optionsChooseWhatIsShown() throws Exception {
        UmlGraph g = project("A.java", "package a; class A { private int n; public B b; public int getN() { return n; } public void run(int k) {} class Inner {} }",
                "B.java", "package b; public class B {} class Alone {}");
        UmlOptions o = new UmlOptions();
        assertEquals("the getter of a shown field says nothing new", "-n:int\n+b:B\n+run(…):void\n", rows(type(g.shown(o), "A")));
        o.parameters = true;
        o.nonPublic = false;
        o.memberTypes = false;
        assertEquals("a getter of a hidden field is all there is to see of it", "+b:\n+getN():\n+run(int k):\n", rows(type(g.shown(o), "A")));
        o.nested = false;
        o.unrelated = false;
        assertEquals(2, g.shown(o).types().size());
        o.unrelated = true;
        o.hiddenPackages.add("b");
        assertEquals(1, g.shown(o).types().size());
        o.focus = "B";
        assertEquals(2, g.shown(o).types().size());
        assertEquals("the graph itself is not touched", 4, g.types().size());
    }

    @Test
    public void plantUmlRoundTrip() throws Exception {
        UmlGraph g = project("A.java", "package a; abstract class A { private int n; static java.util.Map<String, B> b; abstract int go(int a, B x); } class B extends A { }",
                "M.scala", "object M { def f: Int = 1 }");
        UmlGraph back = UmlGraph.fromPlantUml(g.toPlantUml());
        assertEquals(g.toPlantUml(), back.toPlantUml());
        assertNotNull(type(back.withFilesOf(g), "B").file);
    }

    @Test
    public void unrelatedClassesDoNotMakeOneLongRow() throws Exception {
        UmlGraph g = UmlGraph.empty();
        for (int i = 0; i < 30; i++) g.addType("T" + i, UmlGraph.Kind.CLASS);
        UmlLayout l = UmlLayout.of(g, (s, b) -> s.length() * 7f);
        assertTrue(l.width + " x " + l.height, l.width < 3000);
        java.util.Set<String> places = new java.util.HashSet<>();
        for (UmlGraph.Type t : g.types()) places.add(t.x + "," + t.y);
        assertEquals(30, places.size());
    }
}
