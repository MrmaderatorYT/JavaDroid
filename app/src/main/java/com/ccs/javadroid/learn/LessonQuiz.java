package com.ccs.javadroid.learn;

import java.util.Collections;
import java.util.List;

/** Запитання для самоперевірки. Кілька правильних варіантів — множинний вибір. */
public final class LessonQuiz {

    public static final class Option {
        public final String text;
        public final boolean correct;

        Option(String text, boolean correct) {
            this.text = text;
            this.correct = correct;
        }
    }

    public final String question;
    public final List<Option> options;
    public final String explanation;

    LessonQuiz(String question, List<Option> options, String explanation) {
        this.question = question;
        this.options = Collections.unmodifiableList(options);
        this.explanation = explanation;
    }

    public boolean isMultipleChoice() {
        int correct = 0;
        for (Option option : options) if (option.correct) correct++;
        return correct > 1;
    }
}
