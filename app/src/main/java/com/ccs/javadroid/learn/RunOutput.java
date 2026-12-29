package com.ccs.javadroid.learn;

/**
 * Вивід одного запуску, поки програма ще друкує.
 *
 * <p>Нескінченний цикл із println надрукував би мегабайти, а TextView від
 * такого завмирає, тож лишається тільки кінець.</p>
 */
final class RunOutput {

    static final int LIMIT = 20_000;

    private final StringBuilder text = new StringBuilder();
    private boolean trimmed;

    void append(String chunk) {
        text.append(chunk);
        if (text.length() > LIMIT * 2) cut();
    }

    void set(String value) {
        text.setLength(0);
        trimmed = false;
        text.append(value);
        if (text.length() > LIMIT) cut();
    }

    private void cut() {
        text.delete(0, text.length() - LIMIT);
        trimmed = true;
    }

    boolean isTrimmed() {
        return trimmed;
    }

    boolean isEmpty() {
        return text.length() == 0;
    }

    @Override
    public String toString() {
        return text.toString();
    }
}
