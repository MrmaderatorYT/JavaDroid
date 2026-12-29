package com.ccs.javadroid.debug;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Names a source file the way a class file does: package path and file name.
 *
 * <p>A running class knows it came from {@code Main.kt} in {@code com.example},
 * not where that file is on this device. Matching on the bare name would stop in
 * every {@code Utils.java} of a project; matching on the line alone, as this
 * once did, stopped in every class there was.</p>
 */
public final class SourceKey {

    private static final Pattern PACKAGE = Pattern.compile(
            "(?m)^\\s*(?:@file:.*\\s)?package\\s+([\\w.`]+)");

    private SourceKey() {}

    public static String of(String packageName, String fileName) {
        return packageName == null || packageName.isEmpty() ? fileName
                : packageName.replace("`", "").replace('.', '/') + "/" + fileName;
    }

    /** For a class: its internal name ({@code a/b/C$D}) and SourceFile attribute. */
    public static String ofClass(String internalName, String sourceFile) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? sourceFile : internalName.substring(0, slash + 1) + sourceFile;
    }

    public static String of(File file) {
        String name = file.getName();
        try {
            return of(packageOf(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)), name);
        } catch (Exception unreadable) {
            return name;
        }
    }

    public static String packageOf(String source) {
        // The licence at the top of a file may well talk about a package.
        Matcher m = PACKAGE.matcher(source.replaceAll("(?s)/\\*.*?\\*/", ""));
        return m.find() ? m.group(1) : "";
    }
}
