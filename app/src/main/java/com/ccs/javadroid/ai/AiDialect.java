package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * How one family of services wants to be spoken to.
 *
 * <p>The conversation is kept in the service's own terms. What a model says
 * comes with things only it understands, signatures over its reasoning among
 * them, and it has to get its own words back exactly as it said them.</p>
 */
interface AiDialect {

    /** Something the model wants done before it goes on. */
    final class ToolCall {
        final String id;
        final String name;
        /** Null when what the model wrote is not an object. */
        final JSONObject arguments;

        ToolCall(String id, String name, JSONObject arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments;
        }
    }

    final class Reply {
        /** The model's words, never null. */
        final String text;
        final List<ToolCall> calls;
        /** All of it, to be added to the conversation exactly as it is. */
        final JSONArray turn;
        /** The service's own word for why it stopped. */
        final String stop;
        /** The model would not answer. */
        final boolean refused;

        Reply(String text, List<ToolCall> calls, JSONArray turn, String stop, boolean refused) {
            this.text = text;
            this.calls = calls;
            this.turn = turn;
            this.stop = stop;
            this.refused = refused;
        }

        static Reply nothing(String stop) {
            return new Reply("", Collections.emptyList(), new JSONArray(), stop, false);
        }
    }

    final class Model {
        final String id;
        final String name;

        Model(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** What to add to the address of the service for a reply. */
    String replyPath(String model);

    /** What to add to it for the list of models. */
    String modelsPath();

    /** @param model null when only the models are asked for */
    Map<String, String> headers(String key, String model);

    JSONArray conversation(List<ChatMessage> messages) throws JSONException;

    /** @param tools {@code name}, {@code description} and {@code parameters} of each, or null */
    JSONObject request(String model, String system, JSONArray conversation, JSONArray tools) throws JSONException;

    Reply read(JSONObject response) throws JSONException;

    /** Adds what came of the calls in the last reply, in the same order. */
    void addResults(JSONArray conversation, List<ToolCall> calls, List<String> results) throws JSONException;

    List<Model> models(JSONObject listing) throws JSONException;

    /**
     * What can be sent of a conversation: services refuse one with an empty
     * message in it, or one that the model begins.
     */
    static List<ChatMessage> sendable(List<ChatMessage> messages) {
        List<ChatMessage> out = new ArrayList<>();
        for (ChatMessage m : messages) {
            if (m.getText() == null || m.getText().trim().isEmpty()) continue;
            if (out.isEmpty() && !m.isFromUser()) continue;
            out.add(m);
        }
        return out;
    }
}
