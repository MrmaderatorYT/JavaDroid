package com.ccs.javadroid.swing;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Manages extraction and location of the bundled Swing compatibility runtime. */
public final class SwingManager {
    private static final String SWING_COMPAT_JAR = "swing-compat.jar";
    private SwingManager() {}

    /** Always refresh the small bundled jar so an APK update cannot reuse stale code. */
    public static synchronized File ensureSwingCompatJar(Context context) throws IOException {
        File cacheDir = new File(context.getCacheDir(), "swing");
        if (!cacheDir.isDirectory() && !cacheDir.mkdirs() && !cacheDir.isDirectory()) {
            throw new IOException("Cannot create directory: " + cacheDir.getAbsolutePath());
        }
        File jarFile = new File(cacheDir, SWING_COMPAT_JAR);
        File temp = File.createTempFile("swing-compat-", ".tmp", cacheDir);
        try {
            try (InputStream in = context.getAssets().open(SWING_COMPAT_JAR);
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                out.getFD().sync();
            }
            if (temp.length() == 0) throw new IOException("Bundled Swing runtime is empty");
            try {
                Files.move(temp.toPath(), jarFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                // Both paths are in the same private directory; Android's rename is atomic.
                if (!temp.renameTo(jarFile)) throw new IOException("Cannot replace Swing runtime", unsupported);
            }
            return jarFile;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
