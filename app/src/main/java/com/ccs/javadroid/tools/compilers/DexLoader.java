package com.ccs.javadroid.tools.compilers;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import dalvik.system.DexClassLoader;

/** Turns the converter's output into something classes can be loaded from. */
public final class DexLoader {

    private DexLoader() {}

    /** @return null when there is nothing in {@code dexDir} to load */
    public static DexClassLoader load(Context context, File dexDir, File nativeLibraries) throws IOException {
        // A program with its libraries can need more than one: a single file
        // holds no more than 65536 methods.
        File[] converted = dexDir.listFiles((dir, name) -> name.endsWith(".dex"));
        if (converted == null || converted.length == 0) return null;

        File store = context.getDir("dex", Context.MODE_PRIVATE);
        File[] earlier = store.listFiles();
        // What a program that is still running has loaded stays loaded.
        if (earlier != null) for (File old : earlier) EcjCompiler.deleteRecursive(old);

        File own = new File(store, "run_" + System.nanoTime());
        File optimized = new File(own, "opt");
        if (!optimized.mkdirs()) throw new IOException("Cannot create " + optimized);
        StringBuilder path = new StringBuilder();
        for (File file : converted) {
            File copy = new File(own, file.getName());
            Files.copy(file.toPath(), copy.toPath());
            // Android 14 refuses to load one that could still be written to.
            copy.setReadOnly();
            if (path.length() > 0) path.append(File.pathSeparator);
            path.append(copy.getAbsolutePath());
        }
        return new DexClassLoader(path.toString(), optimized.getAbsolutePath(),
                nativeLibraries == null ? null : nativeLibraries.getAbsolutePath(), context.getClassLoader());
    }
}
