package com.ccs.javadroid.ai;

/** One line of a conversation as the user sees it. */
public final class ChatMessage {
    private final String text;
    private final boolean fromUser;

    public ChatMessage(String text, boolean fromUser) {
        this.text = text;
        this.fromUser = fromUser;
    }

    public String getText() { return text; }
    public boolean isFromUser() { return fromUser; }
}
