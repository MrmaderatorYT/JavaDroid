package com.ccs.javadroid.util.languages;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.LanguageCompletions;

import java.io.File;

import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;

/** Scala source ({@code .scala}, {@code .sc}). */
public class ScalaLanguage extends RuleBasedLanguage {

    static final String[] KEYWORDS = {
            "abstract", "case", "catch", "class", "def", "do", "else", "enum", "export",
            "extends", "false", "final", "finally", "for", "forSome", "given", "if",
            "implicit", "import", "lazy", "match", "new", "null", "object", "override",
            "package", "private", "protected", "return", "sealed", "super", "then", "this",
            "throw", "trait", "true", "try", "type", "using", "val", "var", "while", "with",
            "yield", "opaque", "inline", "transparent", "derives", "extension", "end"
    };

    private static final LexicalRules RULES = LexicalRules.builder(KEYWORDS)
            .tripleQuotedStrings()
            .charLiteral(LexicalRules.CharLiteral.QUOTED)
            .annotations()
            // Scala names may end in operators, and `_` matters as a name of its
            // own; both are ordinary symbol characters here.
            .extraSymbolChars("_")
            .words(LexicalRules.Words.NAMED)
            .build();

    public ScalaLanguage() {
        super(RULES, KEYWORDS);
    }

    @Override
    protected boolean complete(@NonNull Context appContext, @Nullable File file, @Nullable File projectRoot,
                               @NonNull ContentReference content, @NonNull CharPosition position,
                               @NonNull CompletionPublisher publisher) {
        LanguageCompletions.script(appContext, file, projectRoot, true,
                content, position, publisher);
        return true;
    }
}
