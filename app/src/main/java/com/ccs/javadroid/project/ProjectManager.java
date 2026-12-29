package com.ccs.javadroid.project;

import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.FileEncoding;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

public class ProjectManager {

    private File projectRoot;
    private final Context context;

    public ProjectManager(Context context) {
        this.context = context;
        projectRoot = new File(context.getFilesDir(), "project");
        projectRoot.mkdirs();
    }

    public void setProjectRoot(File root) {
        if (root != null) {
            projectRoot = root;
            projectRoot.mkdirs();
        }
    }

    public File getProjectDir() {
        return projectRoot;
    }

    public boolean isMavenProject() {
        return new File(projectRoot, "pom.xml").exists();
    }

    /** True when the project is driven by a Gradle build script. */
    public boolean isGradleProject() {
        return com.ccs.javadroid.gradle.GradlePaths.isGradleProject(projectRoot);
    }

    /**
     * True when the project follows the {@code src/main/java/<package>} layout —
     * that is, either build system. Used to decide where new sources go.
     */
    public boolean hasStandardLayout() {
        return isMavenProject() || isGradleProject();
    }

    public List<File> getJavaFiles() {
        return ProjectScanner.listJavaSources(projectRoot);
    }

    /** Sources in any supported language — see {@link ProjectScanner#listAllSources}. */
    public List<File> getSourceFiles() {
        return ProjectScanner.listAllSources(projectRoot);
    }

    public List<File> getProjectTreeFiles() {
        return ProjectScanner.listTreeFiles(projectRoot);
    }

    public File createFile(String name, String template) throws IOException {
        if (!name.contains(".")) {
            name += ".java";
        }
        File dir = projectRoot;
        if (hasStandardLayout()) {
            // Routed by extension: a .kt file lands in src/main/kotlin, anything
            // else in src/main/java. Putting Kotlin under src/main/java compiles
            // here but is the wrong layout for any desktop IDE opening it later.
            dir = ProjectLayoutHelper.mainSourcePackageDir(projectRoot, name);
        }
        File file = new File(dir, name);
        if (file.createNewFile()) {
            writeFile(file, template);
            return file;
        }
        return null;
    }

    public boolean deleteFile(File file) {
        boolean ok = deleteRecursive(file);
        // A delete may take a whole directory with it, so nothing kept is trusted.
        if (ok) com.ccs.javadroid.analysis.ProblemsWorkspaceAnalyzer.invalidateWorkspace();
        return ok;
    }

    private boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return file.delete();
    }

    /**
     * Checks whether the given file resides on external/shared storage.
     * Internal app storage (getFilesDir, getCacheDir) does NOT require
     * MANAGE_EXTERNAL_STORAGE, so the check should be skipped for those paths.
     */
    private boolean isExternalFile(File file) {
        try {
            String path = file.getCanonicalPath();
            String internal = context.getFilesDir().getCanonicalPath();
            String cache = context.getCacheDir().getCanonicalPath();
            return !path.startsWith(internal) && !path.startsWith(cache);
        } catch (Exception e) {
            return true; // assume external if we can't determine
        }
    }

    public String readFile(File file) throws IOException {
        return FileEncoding.decode(java.nio.file.Files.readAllBytes(file.toPath()),
                new AppPreferences(context).getFileEncoding());
    }

    public void writeFile(File file, String content) throws IOException {
        byte[] bytes = FileEncoding.encode(content, new AppPreferences(context).getFileEncoding(), start(file));
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); }
        // Every route that changes a file goes through here, which makes it the
        // one place that reliably knows this file is no longer what the last
        // analysis read. Only this file is dropped — the rest of the project did
        // not change.
        com.ccs.javadroid.analysis.ProblemsWorkspaceAnalyzer.invalidateFile(file);
    }

    /** The first bytes of a file, where an encoding leaves its mark; null when there is no file. */
    private static byte[] start(File file) throws IOException {
        if (!file.isFile()) return null;
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            byte[] start = new byte[3];
            int read = Math.max(0, in.read(start));
            return java.util.Arrays.copyOf(start, read);
        }
    }
}
