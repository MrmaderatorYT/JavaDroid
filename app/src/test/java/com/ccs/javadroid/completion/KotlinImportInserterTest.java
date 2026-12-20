package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Which Kotlin imports a suggestion needs, and where they go. */
public class KotlinImportInserterTest {

    private static String apply(String source, String name) {
        ImportInserter.Edit e = KotlinImportInserter.edit(source, name);
        return source.substring(0, e.offset) + e.text + source.substring(e.offset + e.remove);
    }

    @Test
    public void defaultPackagesNeedNoImport() {
        String src = "package demo\n\nfun f() {}\n";
        assertEquals(ImportInserter.Plan.NOT_NEEDED, KotlinImportInserter.plan(src, "kotlin.collections.List"));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, KotlinImportInserter.plan(src, "java.lang.Thread"));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, KotlinImportInserter.plan(src, "kotlin.text.Regex"));
    }

    @Test
    public void aliasedJavaClassNeedsNoImport() {
        assertEquals(ImportInserter.Plan.NOT_NEEDED,
                KotlinImportInserter.plan("package demo\n", "java.util.ArrayList"));
    }

    @Test
    public void otherClassesAreAdded() {
        assertEquals(ImportInserter.Plan.ADD,
                KotlinImportInserter.plan("package demo\n\nclass A\n", "java.time.LocalDate"));
    }

    @Test
    public void samePackageNeedsNoImport() {
        assertEquals(ImportInserter.Plan.NOT_NEEDED,
                KotlinImportInserter.plan("package demo.app\n\nclass A\n", "demo.app.Helper"));
    }

    @Test
    public void alreadyImportedOrStarred() {
        String src = "package demo\n\nimport java.time.LocalDate\nimport java.io.*\n\nclass A\n";
        assertEquals(ImportInserter.Plan.NOT_NEEDED, KotlinImportInserter.plan(src, "java.time.LocalDate"));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, KotlinImportInserter.plan(src, "java.io.File"));
    }

    @Test
    public void sameSimpleNameIsAConflict() {
        String src = "package demo\n\nimport java.awt.List\n\nclass A\n";
        assertEquals(ImportInserter.Plan.CONFLICT, KotlinImportInserter.plan(src, "demo.other.List"));
    }

    @Test
    public void aliasTakesTheName() {
        String src = "package demo\n\nimport java.time.LocalDate as Day\n\nclass A\n";
        assertEquals(ImportInserter.Plan.CONFLICT, KotlinImportInserter.plan(src, "demo.Day"));
        assertEquals(ImportInserter.Plan.CONFLICT, KotlinImportInserter.plan(src, "java.time.LocalDate"));
    }

    @Test
    public void insertedAfterTheLastImportWithoutSemicolon() {
        String src = "package demo\n\nimport java.io.File\n\nclass A\n";
        assertEquals("package demo\n\nimport java.io.File\nimport java.time.LocalDate\n\nclass A\n",
                apply(src, "java.time.LocalDate"));
    }

    @Test
    public void insertedBelowThePackage() {
        String src = "package demo\n\nclass A\n";
        assertEquals("package demo\n\nimport java.time.LocalDate\n\nclass A\n",
                apply(src, "java.time.LocalDate").replace("\n\n\n", "\n\n"));
    }

    @Test
    public void insertedAtTheTopWithoutPackage() {
        assertEquals("import java.time.LocalDate\n\nclass A\n", apply("class A\n", "java.time.LocalDate"));
    }

    @Test
    public void fileAnnotationStaysFirst() {
        String src = "@file:JvmName(\"Util\")\n\nfun f() {}\n";
        String out = apply(src, "java.time.LocalDate");
        assertEquals(0, out.indexOf("@file:JvmName"));
        assertEquals(true, out.indexOf("import java.time.LocalDate") > 0);
    }

    @Test
    public void commentsAboveAreSkipped() {
        String src = "/* header\n * comment */\npackage demo\n\nimport a.B\n\nclass A\n";
        assertEquals("/* header\n * comment */\npackage demo\n\nimport a.B\nimport c.D\n\nclass A\n",
                apply(src, "c.D"));
    }
}
