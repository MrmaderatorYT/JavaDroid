package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** The Messages API of Anthropic. */
final class ClaudeDialect implements AiDialect {

    private static final String VERSION = "2026-10-21";
    /** Enough for a long file and for the thinking before it. */
    private static final int MAX_TOKENS = 16_000;
    /**
     * Models whose safeguards can turn a request down by mistake, and which the
     * service can then answer with another model within the same request.
     */
    private static final Pattern WITH_FALLBACK =
            Pattern.compile("claude-(fable-5-[12]|opus-5(-[56])?|sonnet-5-[56])");

    @Override public String replyPath(String model) { return "/messages"; }

    @Override public String modelsPath() { return "/models?limit=1000"; }

    @Override public Map<String, String> headers(String key, String model) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-api-key", key);
        headers.put("anthropic-version", VERSION);
        if (model != null && WITH_FALLBACK.matcher(model).matches()) {
            headers.put("anthropic-beta", "server-side-fallback-2026-07-01");
        }
        return headers;
    }

    @Override public JSONArray conversation(List<ChatMessage> messages) throws JSONException {
        JSONArray out = new JSONArray();
        for (ChatMessage m : AiDialect.sendable(messages)) {
            out.put(new JSONObject().put("role", m.isFromUser() ? "user" : "assistant").put("content", m.getText()));
        }
        return out;
    }

    @Override public JSONObject request(String model, String system, JSONArray conversation, JSONArray tools)
            throws JSONException {
        // No temperature and nothing about thinking: which of them a model takes
        // differs from one to the next, and what it does without them is right.
        JSONObject body = new JSONObject().put("model", model).put("max_tokens", MAX_TOKENS)
                .put("messages", conversation)
                // The agent sends the same beginning over and over.
                .put("cache_control", new JSONObject().put("type", "ephemeral"));
        if (!system.isEmpty()) body.put("system", system);
        if (WITH_FALLBACK.matcher(model).matches()) body.put("fallbacks", "default");
        if (tools != null) {
            JSONArray out = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.getJSONObject(i);
                out.put(new JSONObject().put("name", tool.getString("name"))
                        .put("description", tool.getString("description"))
                        .put("input_schema", tool.getJSONObject("parameters")));
            }
            body.put("tools", out);
        }
        return body;
    }

    @Override public Reply read(JSONObject response) throws JSONException {
        String stop = response.optString("stop_reason");
        JSONArray content = response.optJSONArray("content");
        if (content == null) content = new JSONArray();
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if ("text".equals(block.optString("type"))) {
                if (text.length() > 0) text.append('\n');
                text.append(block.optString("text"));
            } else if ("tool_use".equals(block.optString("type")) && "tool_use".equals(stop)) {
                // With any other reason to stop, the call may have been cut short.
                calls.add(new ToolCall(block.getString("id"), block.getString("name"), block.optJSONObject("input")));
            }
        }
        JSONArray turn = new JSONArray();
        if (content.length() > 0) turn.put(new JSONObject().put("role", "assistant").put("content", content));
        return new Reply(text.toString(), calls, turn, stop, "refusal".equals(stop));
    }

    @Override public void addResults(JSONArray conversation, List<ToolCall> calls, List<String> results)
            throws JSONException {
        // All in one message; apart, they teach the model to ask for one at a time.
        JSONArray content = new JSONArray();
        for (int i = 0; i < calls.size(); i++) {
            content.put(new JSONObject().put("type", "tool_result").put("tool_use_id", calls.get(i).id)
                    .put("content", results.get(i)));
        }
        conversation.put(new JSONObject().put("role", "user").put("content", content));
    }

    @Override public List<Model> models(JSONObject listing) throws JSONException {
        List<Model> out = new ArrayList<>();
        JSONArray data = listing.getJSONArray("data");
        for (int i = 0; i < data.length(); i++) {
            JSONObject model = data.getJSONObject(i);
            String id = model.getString("id");
            out.add(new Model(id, model.optString("display_name", id)));
        }
        return out;
    }
}
