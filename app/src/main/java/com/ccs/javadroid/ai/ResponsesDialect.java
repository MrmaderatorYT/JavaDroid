package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The Responses API, which only OpenAI itself has. Its newer models use tools
 * nowhere else.
 */
final class ResponsesDialect implements AiDialect {

    @Override public String replyPath(String model) { return "/responses"; }

    @Override public String modelsPath() { return "/models"; }

    @Override public Map<String, String> headers(String key, String model) {
        return Collections.singletonMap("Authorization", "Bearer " + key);
    }

    @Override public JSONArray conversation(List<ChatMessage> messages) throws JSONException {
        return OpenAiDialect.messages(messages);
    }

    @Override public JSONObject request(String model, String system, JSONArray conversation, JSONArray tools)
            throws JSONException {
        // Nothing is left behind on the server; what the model was thinking comes
        // back sealed, and goes with the rest the next time.
        JSONObject body = new JSONObject().put("model", model).put("input", conversation).put("store", false);
        if (!system.isEmpty()) body.put("instructions", system);
        if (tools != null) {
            JSONArray out = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.getJSONObject(i);
                out.put(new JSONObject().put("type", "function").put("name", tool.getString("name"))
                        .put("description", tool.getString("description"))
                        .put("parameters", tool.getJSONObject("parameters"))
                        // Strict tools may not have arguments that can be left out.
                        .put("strict", false));
            }
            body.put("tools", out);
        }
        return body;
    }

    @Override public Reply read(JSONObject response) throws JSONException {
        JSONArray output = response.optJSONArray("output");
        if (output == null) output = new JSONArray();
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        boolean refused = false;
        for (int i = 0; i < output.length(); i++) {
            JSONObject item = output.getJSONObject(i);
            if ("function_call".equals(item.optString("type"))) {
                calls.add(new ToolCall(item.getString("call_id"), item.getString("name"),
                        OpenAiDialect.arguments(item.opt("arguments"))));
            }
            JSONArray content = "message".equals(item.optString("type")) ? item.optJSONArray("content") : null;
            for (int j = 0; content != null && j < content.length(); j++) {
                JSONObject part = content.getJSONObject(j);
                boolean refusal = "refusal".equals(part.optString("type"));
                refused |= refusal;
                String said = part.optString(refusal ? "refusal" : "text");
                if (text.length() > 0 && !said.isEmpty()) text.append('\n');
                text.append(said);
            }
        }
        JSONObject incomplete = response.optJSONObject("incomplete_details");
        String stop = incomplete == null ? response.optString("status") : incomplete.optString("reason");
        // Cut short, the last call may be missing its end.
        if (incomplete != null) calls.clear();
        return new Reply(text.toString(), calls, output, stop, refused || "content_filter".equals(stop));
    }

    @Override public void addResults(JSONArray conversation, List<ToolCall> calls, List<String> results)
            throws JSONException {
        for (int i = 0; i < calls.size(); i++) {
            conversation.put(new JSONObject().put("type", "function_call_output").put("call_id", calls.get(i).id)
                    .put("output", results.get(i)));
        }
    }

    @Override public List<Model> models(JSONObject listing) throws JSONException {
        return OpenAiDialect.chatModels(listing);
    }
}
