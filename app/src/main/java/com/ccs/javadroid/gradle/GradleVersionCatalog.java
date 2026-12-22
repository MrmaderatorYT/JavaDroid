package com.ccs.javadroid.gradle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A project's {@code gradle/libs.versions.toml}: the names it gives to
 * libraries, bundles, plugins and versions, and how a script writes them.
 *
 * <p>Gradle turns every alias into a chain of properties on {@code libs}, with
 * {@code -}, {@code _} and {@code .} all becoming dots: {@code androidx-core-ktx}
 * is {@code libs.androidx.core.ktx}. The part of TOML that catalogs use is read
 * here directly; a line that is not understood, as one being typed is not, is
 * left out and the rest still counts.</p>
 */
public final class GradleVersionCatalog {

    public enum Kind { LIBRARY, BUNDLE, PLUGIN, VERSION }

    /** One alias of the catalog. */
    public static final class Item {
        public final Kind kind;
        /** What follows {@code libs.}: {@code androidx.core.ktx}, {@code plugins.kotlin.android}. */
        public final String accessor;
        /** What it stands for: a coordinate, a plugin's id, a version, a bundle's contents. */
        public final String description;

        Item(Kind kind, String accessor, String description) {
            this.kind = kind;
            this.accessor = accessor;
            this.description = description;
        }

        @Override
        public String toString() {
            return "libs." + accessor + " = " + description;
        }
    }

    private static final int MAX_BYTES = 1_000_000;
    private static final int LEVELS_UP = 6;

    private static final class Cached {
        final long stamp;
        final GradleVersionCatalog catalog;

        Cached(long stamp, GradleVersionCatalog catalog) {
            this.stamp = stamp;
            this.catalog = catalog;
        }
    }

    private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();

    public final List<Item> items = new ArrayList<>();

    private GradleVersionCatalog() {}

    /** The catalog of the build that {@code script} belongs to, or null when it has none. */
    @Nullable
    public static GradleVersionCatalog of(@Nullable File script) {
        File dir = script == null ? null : script.getAbsoluteFile().getParentFile();
        for (int i = 0; dir != null && i < LEVELS_UP; i++, dir = dir.getParentFile()) {
            File toml = new File(dir, "gradle/libs.versions.toml");
            if (toml.isFile()) return read(toml);
            // A settings script marks the top of the build; what lies above is another project.
            if (new File(dir, "settings.gradle").isFile() || new File(dir, "settings.gradle.kts").isFile()) {
                return null;
            }
        }
        return null;
    }

    @Nullable
    private static GradleVersionCatalog read(File toml) {
        String key = toml.getPath();
        long stamp = toml.lastModified() * 31 + toml.length();
        Cached hit = CACHE.get(key);
        if (hit != null && hit.stamp == stamp) return hit.catalog;
        if (toml.length() > MAX_BYTES) return null;
        try (FileInputStream in = new FileInputStream(toml)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            GradleVersionCatalog catalog = parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
            if (CACHE.size() > 16) CACHE.clear();
            CACHE.put(key, new Cached(stamp, catalog));
            return catalog;
        } catch (IOException unreadable) {
            return null;
        }
    }

    @NonNull
    public static GradleVersionCatalog parse(@NonNull String toml) {
        Map<String, Map<String, String>> sections = new LinkedHashMap<>();
        Map<String, String> current = null;
        for (String entry : entries(toml)) {
            if (entry.startsWith("[")) {
                int close = entry.indexOf(']');
                String name = close < 0 ? "" : entry.substring(1, close).trim();
                current = sections.get(name);
                if (current == null) sections.put(name, current = new LinkedHashMap<>());
                continue;
            }
            int eq = entry.indexOf('=');
            if (eq <= 0 || current == null) continue;
            String alias = unquote(entry.substring(0, eq).trim());
            String value = entry.substring(eq + 1).trim();
            if (!alias.isEmpty() && !value.isEmpty()) current.put(alias, value);
        }

        GradleVersionCatalog out = new GradleVersionCatalog();
        Map<String, String> versions = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : section(sections, "versions").entrySet()) {
            versions.put(e.getKey(), version(e.getValue(), versions));
        }
        for (Map.Entry<String, String> e : section(sections, "libraries").entrySet()) {
            String module = coordinate(e.getValue(), versions);
            if (module != null) out.items.add(new Item(Kind.LIBRARY, accessor(e.getKey()), module));
        }
        for (Map.Entry<String, String> e : section(sections, "bundles").entrySet()) {
            StringBuilder names = new StringBuilder();
            for (String name : split(inside(e.getValue()))) {
                if (names.length() > 0) names.append(", ");
                names.append(unquote(name));
            }
            out.items.add(new Item(Kind.BUNDLE, "bundles." + accessor(e.getKey()), names.toString()));
        }
        for (Map.Entry<String, String> e : section(sections, "plugins").entrySet()) {
            String id = plugin(e.getValue(), versions);
            if (id != null) out.items.add(new Item(Kind.PLUGIN, "plugins." + accessor(e.getKey()), id));
        }
        for (Map.Entry<String, String> e : versions.entrySet()) {
            out.items.add(new Item(Kind.VERSION, "versions." + accessor(e.getKey()), e.getValue()));
        }
        return out;
    }

    /**
     * The coordinates behind {@code libs.<accessor>}: one for a library, one
     * for each library of a bundle.
     *
     * @return null when the catalog has no such library or bundle, or a bundle
     *         names a library that is not there
     */
    @Nullable
    public List<String> coordinates(@NonNull String accessor) {
        for (Item item : items) {
            if (!item.accessor.equals(accessor)) continue;
            List<String> out = new ArrayList<>();
            if (item.kind == Kind.LIBRARY) {
                out.add(item.description);
                return out;
            }
            if (item.kind != Kind.BUNDLE) return null;
            for (String alias : split(item.description)) {
                String module = library(accessor(alias));
                if (module == null) return null;
                out.add(module);
            }
            return out;
        }
        return null;
    }

    @Nullable
    private String library(String accessor) {
        for (Item item : items) {
            if (item.kind == Kind.LIBRARY && item.accessor.equals(accessor)) return item.description;
        }
        return null;
    }

    private static Map<String, String> section(Map<String, Map<String, String>> sections, String name) {
        Map<String, String> found = sections.get(name);
        return found == null ? new LinkedHashMap<String, String>() : found;
    }

    private static String accessor(String alias) {
        return alias.replace('-', '.').replace('_', '.');
    }

    /** {@code "group:name:1.0"}, or a table with {@code module} or {@code group} and {@code name}. */
    @Nullable
    private static String coordinate(String value, Map<String, String> versions) {
        if (!value.startsWith("{")) return quoted(value) ? unquote(value) : null;
        Map<String, String> table = table(value);
        String module = unquote(table.get("module"));
        if (module.isEmpty()) {
            String group = unquote(table.get("group"));
            String name = unquote(table.get("name"));
            if (group.isEmpty() || name.isEmpty()) return null;
            module = group + ":" + name;
        }
        return withVersion(module, table, versions);
    }

    @Nullable
    private static String plugin(String value, Map<String, String> versions) {
        if (!value.startsWith("{")) return quoted(value) ? unquote(value) : null;
        Map<String, String> table = table(value);
        String id = unquote(table.get("id"));
        return id.isEmpty() ? null : withVersion(id, table, versions);
    }

    private static String withVersion(String name, Map<String, String> table, Map<String, String> versions) {
        String ref = table.get("version.ref");
        String version = ref != null ? versions.get(unquote(ref))
                : table.containsKey("version") ? version(table.get("version"), versions) : null;
        return version == null || version.isEmpty() ? name : name + ":" + version;
    }

    /** A version: a string, a reference to one, or a rich version, of which the one Gradle would pick is taken. */
    private static String version(String value, Map<String, String> versions) {
        if (!value.startsWith("{")) return unquote(value);
        Map<String, String> table = table(value);
        if (table.containsKey("ref")) {
            String referred = versions.get(unquote(table.get("ref")));
            return referred == null ? "" : referred;
        }
        for (String key : new String[] {"prefer", "strictly", "require"}) {
            if (table.containsKey(key)) return unquote(table.get(key));
        }
        return "";
    }

    // ── The part of TOML that is needed ─────────────────────────────────────

    /** The file as section headers and assignments, comments gone, a value over several lines joined. */
    private static List<String> entries(String toml) {
        List<String> out = new ArrayList<>();
        StringBuilder entry = new StringBuilder();
        int depth = 0;
        for (String raw : toml.split("\r?\n", -1)) {
            String line = withoutComment(raw).trim();
            // A new assignment while brackets are open: the one above was never finished.
            // Only arrays may span lines, and what they hold here is quoted.
            if (depth > 0 && line.matches("\\[[\\w.-]+]|[\\w.-]+\\s*=.*")) {
                entry.setLength(0);
                depth = 0;
            }
            if (line.isEmpty()) continue;
            boolean header = depth == 0 && line.startsWith("[");
            if (entry.length() > 0) entry.append(' ');
            entry.append(line);
            if (!header) depth += balance(line);
            if (depth <= 0) {
                out.add(entry.toString());
                entry.setLength(0);
                depth = 0;
            }
        }
        return out;
    }

    private static int balance(String line) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                depth--;
            }
        }
        return depth;
    }

    private static String withoutComment(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    /** {@code { a = "x", b.c = "y" }} as a map; the values keep their quotes. */
    private static Map<String, String> table(String value) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : split(inside(value))) {
            int eq = pair.indexOf('=');
            if (eq > 0) out.put(pair.substring(0, eq).trim().replaceAll("\\s*\\.\\s*", "."), pair.substring(eq + 1).trim());
        }
        return out;
    }

    private static String inside(String bracketed) {
        String t = bracketed.trim();
        if (t.length() < 2 || t.charAt(0) != '[' && t.charAt(0) != '{') return "";
        return t.substring(1, t.length() - 1);
    }

    /** Splits at the commas that are in no string and no bracket. */
    private static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        char quote = 0;
        int from = 0;
        for (int i = 0; i <= text.length(); i++) {
            char c = i < text.length() ? text.charAt(i) : ',';
            if (i < text.length() && quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '[' || c == '{') depth++;
            else if (c == ']' || c == '}') depth--;
            else if (c == ',' && (depth == 0 || i == text.length())) {
                String part = text.substring(from, i).trim();
                if (!part.isEmpty()) out.add(part);
                from = i + 1;
            }
        }
        return out;
    }

    private static boolean quoted(String value) {
        return value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                && value.charAt(value.length() - 1) == value.charAt(0);
    }

    private static String unquote(@Nullable String value) {
        if (value == null) return "";
        return quoted(value) ? value.substring(1, value.length() - 1) : value;
    }
}
