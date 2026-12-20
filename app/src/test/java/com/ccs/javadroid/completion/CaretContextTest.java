package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Reading the place the caret is in: what kind of thing can be typed there. */
public class CaretContextTest {

    private static CaretContext at(String marked) {
        int caret = marked.indexOf('|');
        return CaretContext.analyze(marked.substring(0, caret) + marked.substring(caret + 1), caret);
    }

    private static CaretContext inMethod(String statement) {
        return at("package p;\nclass A extends B {\n    int field;\n"
                + "    void run(String arg) {\n        int local = 0;\n        " + statement + "\n    }\n}\n");
    }

    @Test
    public void theKindOfPlace() {
        assertEquals(CaretContext.Kind.CODE, inMethod("lo|").kind);
        assertEquals(CaretContext.Kind.MEMBER, inMethod("arg.|").kind);
        assertEquals(CaretContext.Kind.MEMBER, inMethod("arg.tri|").kind);
        assertEquals(CaretContext.Kind.METHOD_REFERENCE, inMethod("run(String::val|").kind);
        assertEquals(CaretContext.Kind.NEW, inMethod("Object o = new Str|").kind);
        assertEquals(CaretContext.Kind.NAME, inMethod("String na|").kind);
        assertEquals(CaretContext.Kind.ANNOTATION, at("class A {\n    @Over|\n}").kind);
        assertEquals(CaretContext.Kind.CLASS_BODY, at("class A {\n    pri|\n}").kind);
        assertEquals(CaretContext.Kind.TOP_LEVEL, at("package p;\npub|").kind);
        assertEquals(CaretContext.Kind.IMPORT, at("import java.ut|").kind);
        assertEquals(CaretContext.Kind.TYPE_ONLY, at("class A implements Runn| {}").kind);
    }

    @Test
    public void insideCommentsAndLiteralsThereIsNothingToComplete() {
        assertEquals(CaretContext.Kind.NONE, inMethod("// a comm|").kind);
        assertEquals(CaretContext.Kind.NONE, inMethod("/* block| */").kind);
        assertEquals(CaretContext.Kind.NONE, inMethod("String s = \"tex|\";").kind);
        assertEquals(CaretContext.Kind.NONE, inMethod("long big = 10|;").kind);
        assertEquals("after the string is closed it is code again",
                CaretContext.Kind.MEMBER, inMethod("\"text\".len|").kind);
    }

    @Test
    public void thePrefixAndTheRestOfTheWord() {
        CaretContext ctx = inMethod("arg.sub|string(1)");
        assertEquals("sub", ctx.prefix);
        assertEquals(6, ctx.suffixLength);
        assertEquals("", inMethod("arg.|").prefix);
    }

    @Test
    public void whatIsInScopeAtTheCaret() {
        CaretContext ctx = inMethod("for (int i = 0; i < 3; i++) { String inner = arg; | }");
        assertEquals("int", variable(ctx, "local"));
        assertEquals("String", variable(ctx, "arg"));
        assertEquals("int", variable(ctx, "i"));
        assertEquals("String", variable(ctx, "inner"));
        assertNull("a field is not a local", variable(ctx, "field"));
        assertEquals(1, ctx.enclosing.size());
        assertEquals("p.A", ctx.enclosing.get(0).qualifiedName);
    }

    @Test
    public void aVariableGoesOutOfScopeWithItsBlock() {
        CaretContext ctx = inMethod("{ int gone = 1; }\n        for (int i = 0; i < 1; i++) { }\n        |");
        assertNull(variable(ctx, "gone"));
        assertNull(variable(ctx, "i"));
        assertEquals("int", variable(ctx, "local"));
    }

    @Test
    public void staticCodeIsMarkedAsSuch() {
        assertTrue(at("class A { static void f() { x| } }").staticContext);
        assertTrue(!at("class A { void f() { x| } }").staticContext);
    }

    private static String variable(CaretContext ctx, String name) {
        String found = null;
        for (CaretContext.Variable v : ctx.variables) if (v.name.equals(name)) found = v.type;
        return found;
    }
}
