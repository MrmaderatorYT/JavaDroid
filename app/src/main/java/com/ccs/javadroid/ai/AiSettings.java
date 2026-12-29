package com.ccs.javadroid.ai;

import android.content.Context;
import android.content.SharedPreferences;

import com.ccs.javadroid.util.SecureValueStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Which service the assistant uses, and the key and model for each of them. */
public final class AiSettings {

    /** Named when Gemini was the only one; keys are already stored under it. */
    private static final String PREFERENCES = "gemini_settings";

    private final Context context;
    private final SharedPreferences prefs;

    public AiSettings(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String slot(AiProvider provider, String what) {
        return provider.name().toLowerCase(Locale.ROOT) + "_" + what;
    }

    public AiProvider provider() {
        try {
            return AiProvider.valueOf(prefs.getString("provider", AiProvider.GEMINI.name()));
        } catch (IllegalArgumentException unknown) {
            return AiProvider.GEMINI;
        }
    }

    public void setProvider(AiProvider provider) { prefs.edit().putString("provider", provider.name()).apply(); }

    // ── Key ─────────────────────────────────────────────────────────────────

    public String key(AiProvider provider) {
        String slot = slot(provider, "api_key");
        String stored = SecureValueStore.get(context, PREFERENCES, slot);
        if (stored != null) return stored;
        // Not encrypted, so from a version that did not do that yet.
        String plain = prefs.getString(slot, "");
        if (plain.startsWith("v1:")) return "";
        if (!plain.isEmpty()) SecureValueStore.put(context, PREFERENCES, slot, plain);
        return plain;
    }

    /** @return false when the device would not store it, which the user has to be told */
    public boolean setKey(AiProvider provider, String key) {
        return SecureValueStore.put(context, PREFERENCES, slot(provider, "api_key"), key);
    }

    /** Whether there is enough to ask the chosen service anything. */
    public boolean isReady() {
        AiProvider provider = provider();
        return provider == AiProvider.CUSTOM ? !address(provider).isEmpty() : !key(provider).trim().isEmpty();
    }

    /**
     * Tidies a pasted key: people paste with quotes, a {@code KEY=} prefix, or a
     * trailing newline, and every one of those reaches the service as part of it.
     */
    public static String tidyKey(String pasted) {
        String key = pasted == null ? "" : pasted.trim();
        int equals = key.indexOf('=');
        if (equals > 0 && key.substring(0, equals).matches("(?i)[a-z_ ]*key")) key = key.substring(equals + 1).trim();
        while (key.length() > 1 && "\"'`".indexOf(key.charAt(0)) >= 0
                && key.charAt(key.length() - 1) == key.charAt(0)) {
            key = key.substring(1, key.length() - 1).trim();
        }
        return key.replaceAll("\\s", "");
    }

    // ── Address ─────────────────────────────────────────────────────────────

    public String address(AiProvider provider) {
        return provider.address != null ? provider.address : prefs.getString("custom_address", "");
    }

    /** @return the address as it will be used */
    public String setCustomAddress(String typed) {
        String address = tidyAddress(typed);
        prefs.edit().putString("custom_address", address).apply();
        return address;
    }

    /** People paste the page they were reading about, or leave out the parts a browser fills in. */
    static String tidyAddress(String typed) {
        String address = typed == null ? "" : typed.trim().replaceFirst("/+$", "")
                .replaceFirst("/(chat/completions|models)$", "");
        if (address.isEmpty()) return "";
        if (!address.contains("://")) {
            boolean here = address.matches("(localhost|127\\.0\\.0\\.1)(:.*|/.*)?");
            address = (here ? "http://" : "https://") + address;
        }
        return address.matches("https?://[^/]+") ? address + "/v1" : address;
    }

    // ── Models ──────────────────────────────────────────────────────────────

    /** Those the service listed the last time it was asked; may be empty. */
    List<AiDialect.Model> models(AiProvider provider) {
        List<AiDialect.Model> out = new ArrayList<>();
        for (String line : prefs.getString(slot(provider, "model_cache"), "").split("\n")) {
            if (line.isEmpty()) continue;
            int tab = line.indexOf('\t');
            out.add(tab < 0 ? new AiDialect.Model(line, line)
                    : new AiDialect.Model(line.substring(0, tab), line.substring(tab + 1)));
        }
        return out;
    }

    void setModels(AiProvider provider, List<AiDialect.Model> models) {
        StringBuilder lines = new StringBuilder();
        for (AiDialect.Model m : models) lines.append(m.id).append('\t').append(m.name).append('\n');
        prefs.edit().putString(slot(provider, "model_cache"), lines.toString()).apply();
    }

    public String model() { return model(provider()); }

    /**
     * The chosen model, or a working one when there is no such choice or it is no
     * longer offered: a retired model would fail every message.
     */
    public String model(AiProvider provider) {
        String chosen = prefs.getString(slot(provider, "model"), "");
        List<AiDialect.Model> known = models(provider);
        if (known.isEmpty()) return chosen.isEmpty() ? provider.unlisted() : chosen;
        // Typed in by hand, it may be one the listing leaves out.
        if (!chosen.isEmpty() && prefs.getBoolean(slot(provider, "model_typed"), false)) return chosen;
        for (AiDialect.Model m : known) if (m.id.equals(chosen)) return chosen;
        return provider.choose(known);
    }

    public void setModel(AiProvider provider, String model, boolean typed) {
        prefs.edit().putString(slot(provider, "model"), model)
                .putBoolean(slot(provider, "model_typed"), typed).apply();
    }

    public String modelName() {
        String id = model();
        for (AiDialect.Model m : models(provider())) if (m.id.equals(id)) return m.name;
        return id;
    }
}
