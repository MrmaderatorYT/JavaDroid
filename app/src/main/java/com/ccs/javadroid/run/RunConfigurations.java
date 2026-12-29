package com.ccs.javadroid.run;

import android.content.Context;

import com.ccs.javadroid.util.AppPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * The run configurations of a project, kept in it so that they travel with it.
 *
 * <p>The first is always the one that runs whatever is open.</p>
 */
public final class RunConfigurations {

    public final List<RunConfiguration> all = new ArrayList<>();
    private int selected;
    private final File file;

    RunConfigurations(File file) { this.file = file; }

    public static RunConfigurations of(Context context, File project) {
        RunConfigurations out = new RunConfigurations(new File(project, ".javadroid/run.json"));
        RunConfiguration current = new RunConfiguration(RunConfiguration.Kind.CURRENT, "");
        // What used to be set for all projects at once.
        AppPreferences before = new AppPreferences(context);
        current.arguments = before.getProgramArgs();
        current.environment = before.getEnvVars();
        out.read(current);
        return out;
    }

    void read(RunConfiguration current) {
        try {
            if (file.isFile()) {
                JSONObject json = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                JSONArray list = json.getJSONArray("configurations");
                for (int i = 0; i < list.length(); i++) all.add(RunConfiguration.read(list.getJSONObject(i)));
                selected = json.optInt("selected");
            }
        } catch (IOException | JSONException unreadable) {
            all.clear();
        }
        if (all.isEmpty() || all.get(0).kind != RunConfiguration.Kind.CURRENT) all.add(0, current);
        if (selected < 0 || selected >= all.size()) selected = 0;
    }

    public RunConfiguration selected() { return all.get(selected); }

    public void select(RunConfiguration configuration) { selected = Math.max(0, all.indexOf(configuration)); }

    public void remove(RunConfiguration configuration) {
        RunConfiguration chosen = selected();
        if (configuration.kind != RunConfiguration.Kind.CURRENT) all.remove(configuration);
        select(chosen);
    }

    public void save() throws IOException {
        JSONArray list = new JSONArray();
        for (RunConfiguration c : all) list.put(c.write());
        String text;
        try {
            text = new JSONObject().put("selected", selected).put("configurations", list).toString(2);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        File folder = file.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create " + folder);
        File next = new File(folder, "run.json.tmp");
        Files.write(next.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
