package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Which classes still need an import, and where a new one is written. */
public class ImportInserterTest {

    private static final String SOURCE =
            "package com.example.app;\n"
            + "\n"
            + "import java.util.List;\n"
            + "import java.util.concurrent.*;\n"
            + "import static java.util.Arrays.asList;\n"
            + "\n"
            + "public class Demo {\n"
            + "}\n";

    private static String added(String source, String name) {
        ImportInserter.Edit edit = ImportInserter.edit(source, name);
        return new StringBuilder(source).insert(edit.offset, edit.text).toString();
    }

    @Test
    public void anImportedClassNeedsNothing() {
        assertEquals(ImportInserter.Plan.NOT_NEEDED, ImportInserter.plan(SOURCE, "java.util.List"));
    }

    @Test
    public void aWildcardImportCoversItsPackage() {
        assertEquals(ImportInserter.Plan.NOT_NEEDED,
                ImportInserter.plan(SOURCE, "java.util.concurrent.Executor"));
        assertEquals("a wildcard does not reach into subpackages", ImportInserter.Plan.ADD,
                ImportInserter.plan(SOURCE, "java.util.concurrent.atomic.AtomicInteger"));
    }

    @Test
    public void javaLangAndTheFilesOwnPackageNeedNothing() {
        assertEquals(ImportInserter.Plan.NOT_NEEDED, ImportInserter.plan(SOURCE, "java.lang.String"));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, ImportInserter.plan(SOURCE, "com.example.app.Other"));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, ImportInserter.plan(SOURCE, "Unpackaged"));
    }

    @Test
    public void aStaticImportIsNotAnImportOfTheClass() {
        assertEquals(ImportInserter.Plan.ADD, ImportInserter.plan(SOURCE, "java.util.Arrays"));
    }

    @Test
    public void aSecondClassOfTheSameNameIsAConflict() {
        // java.awt.List cannot be imported next to java.util.List; it has to be written out.
        assertEquals(ImportInserter.Plan.CONFLICT, ImportInserter.plan(SOURCE, "java.awt.List"));
    }

    @Test
    public void anImportInsideTheClassBodyIsNotRead() {
        String source = "package p;\nclass A {\n    String s = \"import java.util.Map;\";\n"
                + "import java.util.Map;\n}\n";
        assertEquals(ImportInserter.Plan.ADD, ImportInserter.plan(source, "java.util.Map"));
    }

    @Test
    public void theNewImportStaysAboveTheStaticOnes() {
        assertEquals("package com.example.app;\n"
                + "\n"
                + "import java.util.ArrayList;\n"
                + "import java.util.List;\n"
                + "import java.util.concurrent.*;\n"
                + "import static java.util.Arrays.asList;\n"
                + "\n"
                + "public class Demo {\n"
                + "}\n", added(SOURCE, "java.util.ArrayList"));
    }

    @Test
    public void inASortedBlockTheNewImportTakesItsPlace() {
        String sorted = "package p;\n\nimport java.io.File;\nimport java.util.List;\nimport java.util.Map;\n\nclass A {}\n";
        assertEquals("package p;\n\nimport java.io.File;\nimport java.util.ArrayList;\n"
                        + "import java.util.List;\nimport java.util.Map;\n\nclass A {}\n",
                added(sorted, "java.util.ArrayList"));
        assertEquals("package p;\n\nimport android.os.Bundle;\nimport java.io.File;\n"
                        + "import java.util.List;\nimport java.util.Map;\n\nclass A {}\n",
                added(sorted, "android.os.Bundle"));
        assertEquals("package p;\n\nimport java.io.File;\nimport java.util.List;\n"
                        + "import java.util.Map;\nimport java.util.Set;\n\nclass A {}\n",
                added(sorted, "java.util.Set"));
    }

    @Test
    public void anUnsortedBlockIsLeftInItsOwnOrder() {
        assertEquals("import java.util.Map;\nimport java.io.File;\nimport java.util.ArrayList;\nclass A {}\n",
                added("import java.util.Map;\nimport java.io.File;\nclass A {}\n", "java.util.ArrayList"));
    }

    private static String withoutUnused(String source) {
        StringBuilder out = new StringBuilder(source);
        java.util.List<ImportInserter.Edit> edits = ImportInserter.unused(source);
        for (int i = edits.size() - 1; i >= 0; i--) {
            ImportInserter.Edit e = edits.get(i);
            out.replace(e.offset, e.offset + e.remove, e.text);
        }
        return out.toString();
    }

    @Test
    public void importsNothingRefersToAreFound() {
        String source = "package p;\n\nimport java.io.File;\nimport java.util.List;\nimport java.util.Map;\n"
                + "import static java.lang.Math.max;\nimport static java.lang.Math.min;\n\n"
                + "class A {\n    List<String> names;\n    int m = max(1, 2);\n}\n";
        assertEquals("package p;\n\nimport java.util.List;\nimport static java.lang.Math.max;\n\n"
                + "class A {\n    List<String> names;\n    int m = max(1, 2);\n}\n", withoutUnused(source));
    }

    @Test
    public void aWildcardOrAnImportUsedOnlyInJavadocStays() {
        String source = "import java.util.*;\nimport java.io.File;\n\n/** See {@link File}. */\nclass A {}\n";
        assertEquals(source, withoutUnused(source));
    }

    @Test
    public void anImportDoesNotCountAsAUseOfItself() {
        // "Map" occurs in the import line of HashMap's neighbour only as part of the statement.
        String source = "import java.util.Map;\nimport java.util.HashMap;\nclass A { HashMap<String, String> m; }\n";
        assertEquals("import java.util.HashMap;\nclass A { HashMap<String, String> m; }\n",
                withoutUnused(source));
    }

    @Test
    public void withNoImportsItGoesUnderThePackageLine() {
        assertEquals("package p;\n\nimport java.util.Map;\n\nclass A {}\n",
                added("package p;\n\nclass A {}\n", "java.util.Map"));
        assertEquals("package p;\n\nimport java.util.Map;\nclass A {}\n",
                added("package p;\nclass A {}\n", "java.util.Map"));
    }

    @Test
    public void withNoPackageItGoesAtTheTop() {
        assertEquals("import java.util.Map;\n\nclass A {}\n",
                added("class A {}\n", "java.util.Map"));
    }

    @Test
    public void onlyStaticImportsPutItAboveThem() {
        assertEquals("package p;\nimport java.util.Map;\n\nimport static java.lang.Math.max;\nclass A {}\n",
                added("package p;\nimport static java.lang.Math.max;\nclass A {}\n", "java.util.Map"));
    }

    @Test
    public void aFileThatEndsOnThePackageLineStillGetsItsOwnLine() {
        assertEquals("package p;\n\nimport java.util.Map;", added("package p;", "java.util.Map"));
    }
}
