package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Chat completions, which OpenAI began and nearly everyone else has copied:
 * routers, hosts of open models, and servers run at home.
 */
class OpenAiDialect implements AiDialect {

    /** Models that are not for conversation; a listing seldom says so. */
    private static final Pattern NOT_FOR_CHAT = Pattern.compile(
            "embed|whisper|tts|transcri|audio|realtime|image|moderation|guard|dall-e|davinci|babbage|sora|ocr"
                    + "|rerank|turbo-instruct|deep-research|computer-use");

    private final int maxTokens;

    /** @param maxTokens to ask for no more than, or 0 to leave it to the service */
    OpenAiDialect(int maxTokens) { this.maxTokens = maxTokens; }

    @Override public String replyPath(String model) { return "/chat/completions"; }

    @Override public String modelsPath() { return "/models"; }

    @Override public Map<String, String> headers(String key, String model) {
        // A server at home usually wants no key at all.
        return key.isEmpty() ? Collections.emptyMap() : Collections.singletonMap("Authorization", "Bearer " + key);
    }

    @Override public JSONArray conversation(List<ChatMessage> messages) throws JSONException {
        return messages(messages);
    }

    static JSONArray messages(List<ChatMessage> messages) throws JSONException {
        JSONArray out = new JSONArray();
        for (ChatMessage m : AiDialect.sendable(messages)) {
            out.put(new JSONObject().put("role", m.isFromUser() ? "user" : "assistant").put("content", m.getText()));
        }
        return out;
    }

    @Override public JSONObject request(String model, String system, JSONArray conversation, JSONArray tools)
            throws JSONException {
        JSONArray messages = new JSONArray();
        if (!system.isEmpty()) messages.put(new JSONObject().put("role", "system").put("content", system));
        for (int i = 0; i < conversation.length(); i++) messages.put(conversation.get(i));
        JSONObject body = new JSONObject().put("model", model).put("messages", messages);
        if (maxTokens > 0) body.put("max_tokens", maxTokens);
        if (tools != null) {
            JSONArray out = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                out.put(new JSONObject().put("type", "function").put("function", tools.getJSONObject(i)));
            }
            body.put("tools", out);
        }
        return body;
    }

    @Override public Reply read(JSONObject response) throws JSONException {
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return Reply.nothing("");
        JSONObject choice = choices.getJSONObject(0);
        String stop = choice.optString("finish_reason");
        // A router reports so that the service behind it has failed.
        JSONObject error = choice.optJSONObject("error");
        if (error != null) return Reply.nothing(error.optString("message", stop));
        JSONObject message = choice.optJSONObject("message");
        if (message == null) return Reply.nothing(stop);
        String text = message.isNull("content") ? "" : message.optString("content");
        String refusal = message.isNull("refusal") ? "" : message.optString("refusal");
        List<ToolCall> calls = new ArrayList<>();
        JSONArray asked = message.optJSONArray("tool_calls");
        for (int i = 0; asked != null && i < asked.length(); i++) {
            JSONObject call = asked.getJSONObject(i);
            JSONObject function = call.getJSONObject("function");
            calls.add(new ToolCall(call.optString("id"), function.getString("name"),
                    arguments(function.opt("arguments"))));
        }
        return new Reply(text.isEmpty() ? refusal : text, calls, new JSONArray().put(message), stop,
                !refusal.isEmpty() || "content_filter".equals(stop));
    }

    /** They come as text holding an object, though some servers send the object itself. */
    static JSONObject arguments(Object sent) {
        if (sent instanceof JSONObject) return (JSONObject) sent;
        String text = sent == null || sent == JSONObject.NULL ? "" : sent.toString().trim();
        if (text.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(text);
        } catch (JSONException cutShort) {
            return null;
        }
    }

    @Override public void addResults(JSONArray conversation, List<ToolCall> calls, List<String> results)
            throws JSONException {
        for (int i = 0; i < calls.size(); i++) {
            conversation.put(new JSONObject().put("role", "tool").put("tool_call_id", calls.get(i).id)
                    .put("content", results.get(i)));
        }
    }

    @Override public List<Model> models(JSONObject listing) throws JSONException { return chatModels(listing); }

    static List<Model> chatModels(JSONObject listing) throws JSONException {
        JSONArray data = listing.optJSONArray("data");
        List<JSONObject> chat = new ArrayList<>();
        for (int i = 0; data != null && i < data.length(); i++) {
            JSONObject model = data.getJSONObject(i);
            if (NOT_FOR_CHAT.matcher(model.getString("id").toLowerCase(Locale.ROOT)).find()) continue;
            JSONArray able = model.optJSONArray("supported_parameters");
            if (able != null && !able.toString().contains("\"tools\"")) continue;
            chat.add(model);
        }
        // The newest first, where the service says when each appeared.
        chat.sort((a, b) -> Long.compare(b.optLong("created"), a.optLong("created")));
        List<Model> out = new ArrayList<>();
        for (JSONObject model : chat) {
            String id = model.getString("id");
            out.add(new Model(id, model.optString("name", id)));
        }
        return out;
    }
}
