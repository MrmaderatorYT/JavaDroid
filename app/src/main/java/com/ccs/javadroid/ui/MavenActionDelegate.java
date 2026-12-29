package com.ccs.javadroid.ui;

import android.app.Activity;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.project.ProjectManager;
import com.ccs.javadroid.ui.panels.BottomPanel;
import com.ccs.javadroid.maven.MavenDependencyResolver;
import com.ccs.javadroid.util.AppTheme;

/**
 * Fetches what a project depends on, whichever build tool it is written for.
 */
public final class MavenActionDelegate {

    public interface Callback {
        void runOnUiThread(@NonNull Runnable r);
        ProjectManager getProjectManager();
        AppTheme getTheme();
        void appendConsole(String text, int color);
        void switchBottomPanel(int panel);
        void setConsoleText(String text);
        Activity getActivity();
    }

    private static final int PANEL_RUN = BottomPanel.RUN.mode;

    private final Callback callback;
    private volatile boolean syncInProgress = false;

    public MavenActionDelegate(Callback callback) {
        this.callback = callback;
    }

    public boolean isSyncInProgress() { return syncInProgress; }

    public void syncDependencies() {
        ProjectManager pm = callback.getProjectManager();
        if (pm == null || !BuildSystem.isBuildable(pm.getProjectDir())) {
            Toast.makeText(callback.getActivity(), R.string.toast_no_build_script, Toast.LENGTH_SHORT).show();
            return;
        }
        if (syncInProgress) return;
        syncInProgress = true;
        callback.switchBottomPanel(PANEL_RUN);
        callback.setConsoleText("");
        BuildSystem.Kind kind = BuildSystem.detect(pm.getProjectDir());
        callback.appendConsole(callback.getActivity().getString(
                R.string.console_sync_build, BuildSystem.displayName(kind)), callback.getTheme().textDim);
        new Thread(() -> {
            try {
                BuildSystem.Model model = BuildSystem.model(pm.getProjectDir());
                reportWarnings(model);
                MavenDependencyResolver.resolve(pm.getProjectDir(), model.pom, line ->
                        callback.runOnUiThread(() -> callback.appendConsole("   " + line, callback.getTheme().textDim)));
                callback.runOnUiThread(() -> {
                    syncInProgress = false;
                    callback.appendConsole(callback.getActivity().getString(R.string.console_sync_done), callback.getTheme().successText);
                    Toast.makeText(callback.getActivity(), R.string.toast_sync_done, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                callback.runOnUiThread(() -> {
                    syncInProgress = false;
                    Toast.makeText(callback.getActivity(), e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        }, "maven-sync").start();
    }

    /** Surfaces anything the Gradle parser had to skip, so it is never silent. */
    private void reportWarnings(BuildSystem.Model model) {
        if (model.warnings.isEmpty()) return;
        for (String w : model.warnings) {
            callback.runOnUiThread(() ->
                    callback.appendConsole("   ⚠ " + w, callback.getTheme().errorText));
        }
    }
}
