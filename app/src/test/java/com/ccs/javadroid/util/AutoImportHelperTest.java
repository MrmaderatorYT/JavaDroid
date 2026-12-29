package com.ccs.javadroid.util;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;

public class AutoImportHelperTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static Set<String> missing(File root, String source) {
        Set<String> names = new TreeSet<>();
        for (AutoImportHelper.ImportSuggestion s : AutoImportHelper.findMissingImports(
                AutoImportHelperTest.class.getClassLoader(), root, source)) {
            names.add(s.fullImport);
        }
        return names;
    }

    @Test public void missingClassIsSuggested() {
        assertEquals(Set.of("java.util.ArrayList", "java.util.List"),
                missing(null, "class A { List<String> l = new ArrayList<>(); }"));
    }

    @Test public void wildcardCoversItsClasses() {
        assertEquals(Set.of(), missing(null, "import java.util.concurrent.atomic.*;\n"
                + "class A { AtomicInteger n = new AtomicInteger(); LongAdder a; }"));
    }

    @Test public void wildcardDoesNotCoverSubpackages() {
        assertEquals(Set.of("java.util.concurrent.atomic.AtomicInteger"), missing(null,
                "import java.util.concurrent.*;\nclass A { AtomicInteger n; }"));
    }

    @Test public void wildcardWinsOverTheCommonTable() {
        assertEquals(Set.of(), missing(null, "import java.sql.*;\nclass A { Date d; }"));
    }

    @Test public void nestedClassFromAStaticWildcard() {
        assertEquals(Set.of(), missing(null,
                "import static java.util.Map.*;\nclass A { Entry<String, String> e; }"));
    }

    @Test public void projectClasses() throws Exception {
        File src = folder.newFolder("src", "main", "java", "shop");
        Files.write(new File(src, "Basket.java").toPath(),
                "package shop;\npublic class Basket {}\n".getBytes("UTF-8"));
        File root = folder.getRoot();
        assertEquals(Set.of("shop.Basket"), missing(root, "package app;\nclass A { Basket b; }"));
        assertEquals(Set.of(), missing(root, "package app;\nimport shop.*;\nclass A { Basket b; }"));
        assertEquals(Set.of(), missing(root, "package shop;\nclass A { Basket b; }"));
    }
}
