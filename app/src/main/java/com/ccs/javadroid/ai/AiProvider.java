package com.ccs.javadroid.ai;

import java.util.regex.Pattern;

/** The services the assistant can talk to. */
public enum AiProvider {

    // Regular expressions, the first that a model matches winning.
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta",
            "https://aistudio.google.com/apikey", new GeminiDialect(),
            "gemini-flash-latest", "gemini-[\\d.]+-flash", "gemini-.*flash.*"),
    CLAUDE("Anthropic Claude", "https://api.anthropic.com/v1",
            "https://platform.claude.com/settings/keys", new ClaudeDialect(),
            "claude-opus-5-6", "claude-opus-.*"),
    OPENAI("OpenAI", "https://api.openai.com/v1",
            "https://platform.openai.com/api-keys", new ResponsesDialect(),
            "gpt-[\\d.]+-sol", "gpt-[\\d.]+", "gpt-.*"),
    // Reserves credit for the longest answer it may have to give, so an account
    // with little of it is refused everything unless told where to stop.
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1",
            "https://openrouter.ai/keys", new OpenAiDialect(16_000), "openrouter/auto"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com",
            "https://platform.deepseek.com/api_keys", new DeepSeekDialect(),
            "deepseek-flash", "deepseek-.*"),
    MISTRAL("Mistral", "https://api.mistral.ai/v1",
            "https://console.mistral.ai/api-keys", new OpenAiDialect(0),
            "mistral-medium-latest", "mistral-.*-latest"),
    GROQ("Groq", "https://api.groq.com/openai/v1",
            "https://console.groq.com/keys", new OpenAiDialect(0), "openai/gpt-oss-120b"),
    /** Ollama, LM Studio, llama.cpp and whatever else speaks like OpenAI. */
    CUSTOM(null, null, null, new OpenAiDialect(0));

    /** Null for the one the user names. */
    public final String title;
    final String address;
    /** Where keys are given out, or null. */
    public final String keyPage;
    final AiDialect dialect;
    private final Pattern[] preferred;

    AiProvider(String title, String address, String keyPage, AiDialect dialect, String... preferred) {
        this.title = title;
        this.address = address;
        this.keyPage = keyPage;
        this.dialect = dialect;
        this.preferred = new Pattern[preferred.length];
        for (int i = 0; i < preferred.length; i++) this.preferred[i] = Pattern.compile(preferred[i]);
    }

    /** The one to begin with out of those the service has, or "". */
    String choose(java.util.List<AiDialect.Model> models) {
        for (Pattern p : preferred) {
            for (AiDialect.Model m : models) if (p.matcher(m.id).matches()) return m.id;
        }
        return models.isEmpty() ? "" : models.get(0).id;
    }

    /** What to ask for before the service has said what it has. */
    String unlisted() {
        switch (this) {
            case GEMINI: return "gemini-flash-latest";
            case CLAUDE: return "claude-opus-5-6";
            case OPENAI: return "gpt-6.2-sol";
            case OPENROUTER: return "openrouter/auto";
            case DEEPSEEK: return "deepseek-flash";
            case MISTRAL: return "mistral-medium-latest";
            case GROQ: return "openai/gpt-oss-120b";
            default: return "";
        }
    }
}
