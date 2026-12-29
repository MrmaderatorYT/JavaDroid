package com.ccs.javadroid.ai;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.Collections;
import java.util.List;

/**
 * DeepSeek wants every earlier answer back together with the thinking behind it,
 * and turns down a request with tools that lacks it. Only the words are kept
 * between messages, so what was said before is told as part of the question.
 */
final class DeepSeekDialect extends OpenAiDialect {

    DeepSeekDialect() { super(0); }

    @Override public JSONArray conversation(List<ChatMessage> messages) throws JSONException {
        List<ChatMessage> said = AiDialect.sendable(messages);
        if (said.size() < 2) return super.conversation(said);
        StringBuilder text = new StringBuilder("Our conversation so far:\n");
        for (ChatMessage m : said.subList(0, said.size() - 1)) {
            text.append(m.isFromUser() ? "\nMe: " : "\nYou: ").append(m.getText()).append('\n');
        }
        text.append("\nNow answer this:\n").append(said.get(said.size() - 1).getText());
        return super.conversation(Collections.singletonList(new ChatMessage(text.toString(), true)));
    }
}
