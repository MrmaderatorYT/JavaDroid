package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** {@code generateContent} of Google's Gemini API. */
final class GeminiDialect implements AiDialect {

    @Override public String replyPath(String model) { return "/models/" + model + ":generateContent"; }

    @Override public String modelsPath() { return "/models?pageSize=1000"; }

    @Override public Map<String, String> headers(String key, String model) {
        return Collections.singletonMap("x-goog-api-key", key);
    }

    @Override public JSONArray conversation(List<ChatMessage> messages) throws JSONException {
        JSONArray out = new JSONArray();
        for (ChatMessage m : AiDialect.sendable(messages)) {
            out.put(new JSONObject().put("role", m.isFromUser() ? "user" : "model").put("parts", text(m.getText())));
        }
        return out;
    }

    private static JSONArray text(String text) throws JSONException {
        return new JSONArray().put(new JSONObject().put("text", text));
    }

    @Override public JSONObject request(String model, String system, JSONArray conversation, JSONArray tools)
            throws JSONException {
        JSONObject body = new JSONObject().put("contents", conversation);
        if (!system.isEmpty()) body.put("systemInstruction", new JSONObject().put("parts", text(system)));
        if (tools != null) {
            body.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", tools)));
        }
        return body;
    }

    @Override public Reply read(JSONObject response) throws JSONException {
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            JSONObject feedback = response.optJSONObject("promptFeedback");
            String blocked = feedback == null ? "" : feedback.optString("blockReason");
            return new Reply("", Collections.emptyList(), new JSONArray(), blocked, !blocked.isEmpty());
        }
        JSONObject candidate = candidates.getJSONObject(0);
        String stop = candidate.optString("finishReason");
        JSONObject content = candidate.optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts == null || parts.length() == 0) {
            return new Reply("", Collections.emptyList(), new JSONArray(), stop, "SAFETY".equals(stop));
        }
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            JSONObject call = part.optJSONObject("functionCall");
            if (call != null) {
                JSONObject arguments = call.optJSONObject("args");
                calls.add(new ToolCall(call.optString("id"), call.getString("name"),
                        arguments == null ? new JSONObject() : arguments));
            } else if (!part.optBoolean("thought") && !part.optString("text").isEmpty()) {
                if (text.length() > 0) text.append('\n');
                text.append(part.optString("text"));
            }
        }
        return new Reply(text.toString(), calls, new JSONArray().put(content), stop, false);
    }

    @Override public void addResults(JSONArray conversation, List<ToolCall> calls, List<String> results)
            throws JSONException {
        JSONArray parts = new JSONArray();
        for (int i = 0; i < calls.size(); i++) {
            ToolCall call = calls.get(i);
            JSONObject answer = new JSONObject().put("name", call.name)
                    .put("response", new JSONObject().put("result", results.get(i)));
            if (!call.id.isEmpty()) answer.put("id", call.id);
            parts.put(new JSONObject().put("functionResponse", answer));
        }
        conversation.put(new JSONObject().put("role", "user").put("parts", parts));
    }

    @Override public List<Model> models(JSONObject listing) throws JSONException {
        List<Model> out = new ArrayList<>();
        JSONArray all = listing.optJSONArray("models");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject model = all.getJSONObject(i);
            String id = model.optString("name").replaceFirst("^models/", "");
            JSONArray methods = model.optJSONArray("supportedGenerationMethods");
            if (!id.startsWith("gemini-") || methods == null
                    || !methods.toString().contains("\"generateContent\"")) continue;
            if (id.matches(".*(image|tts|audio|computer-use|robotics).*")) continue;
            out.add(new Model(id, model.optString("displayName", id)));
        }
        return out;
    }
}
