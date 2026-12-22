package com.ccs.javadroid.analysis;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LineShapeTest {

    @Test
    public void methods() {
        assertTrue(LineShape.mayDeclareMethod("    void run() {"));
        assertTrue(LineShape.mayDeclareMethod("Map<String, List<Integer>> of (int a)"));
        assertTrue(LineShape.mayDeclareMethod("@Size(3) int count()"));
        assertFalse(LineShape.mayDeclareMethod("    run();"));
        assertFalse(LineShape.mayDeclareMethod("a.b().c()"));
        assertFalse(LineShape.mayDeclareMethod("(int) x"));
    }

    @Test
    public void variables() {
        assertTrue(LineShape.mayDeclareLocal("\t\tfinal byte[] x = y;"));
        assertTrue(LineShape.mayDeclareLocal("boolean ok;"));
        assertTrue(LineShape.mayDeclareLocal("String s=t"));
        assertFalse(LineShape.mayDeclareLocal("String s"));
        assertFalse(LineShape.mayDeclareLocal("return x;"));
        assertTrue(LineShape.hasOneLetterName("Foo f = g;"));
        assertFalse(LineShape.hasOneLetterName("Foo foo = g(a);"));
        assertTrue(LineShape.mayDeclareField("  protected int a;"));
        assertFalse(LineShape.mayDeclareField("  int a;"));
    }

    @Test
    public void textInAnyCase() {
        assertTrue(LineShape.containsIgnoreCase("x.GETinstance(", "getInstance"));
        assertFalse(LineShape.containsIgnoreCase("rando", "random"));
    }
}
