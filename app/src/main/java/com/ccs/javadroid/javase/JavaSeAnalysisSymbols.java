package com.ccs.javadroid.javase;

import android.content.Context;
import android.content.res.AssetFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Installs the build-generated Java SE 21 symbol archive in app-private storage. */
public final class JavaSeAnalysisSymbols {
    private static final String NAME = "javase-21-symbols.jar";
    private static final Object LOCK = new Object();
    private JavaSeAnalysisSymbols() {}

    public static File ensure(Context context) throws IOException {
        synchronized (LOCK) {
            File dir = new File(context.getCacheDir(), "javase-analysis");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
            File jar = new File(dir, NAME);
            long expected = -1;
            try (AssetFileDescriptor descriptor = context.getAssets().openFd(NAME)) {
                expected = descriptor.getLength();
            } catch (IOException ignored) {}
            if (expected > 0 && jar.isFile() && jar.length() == expected) return jar;
            File part = new File(dir, NAME + ".part");
            try (InputStream in = context.getAssets().open(NAME);
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            if (expected > 0 && part.length() != expected) throw new IOException("Invalid Java SE symbols asset");
            if (jar.exists() && !jar.delete()) throw new IOException("Cannot replace " + jar);
            if (!part.renameTo(jar)) throw new IOException("Cannot install Java SE symbols");
            return jar;
        }
    }
}
