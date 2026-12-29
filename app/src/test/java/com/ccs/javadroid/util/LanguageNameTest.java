package com.ccs.javadroid.util;

import com.ccs.javadroid.util.languages.LanguageFiles;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LanguageNameTest {

    @Test public void theStatusBarNamesTheLanguageOfTheFile() {
        assertEquals("Java", LanguageFiles.displayName("Main.java"));
        assertEquals("XML", LanguageFiles.displayName("pom.xml"));
        assertEquals("Kotlin", LanguageFiles.displayName("App.KT"));
        // A build script is highlighted as Gradle, whichever language it is in.
        assertEquals("Gradle", LanguageFiles.displayName("build.gradle.kts"));
        assertEquals("Groovy", LanguageFiles.displayName("Hello.groovy"));
        assertEquals("", LanguageFiles.displayName("LICENSE"));
    }
}
