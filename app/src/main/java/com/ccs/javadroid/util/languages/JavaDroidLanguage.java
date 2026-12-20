package com.ccs.javadroid.util.languages;

import android.content.Context;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.JavaCompletion;

import java.io.File;

import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.langs.java.JavaLanguage;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;
import io.github.rosemoe.sora.widget.SymbolPairMatch;

/**
 * Java з підсвіткою Rosemoe; автодоповнення дає {@link JavaCompletion}.
 */
public class JavaDroidLanguage extends JavaLanguage implements com.ccs.javadroid.completion.ParameterHintProvider {

    private final Context appContext;
    private File projectRoot;

    private static final SymbolPairMatch SYMBOL_PAIRS = new SymbolPairMatch() {{
        putPair('{', new SymbolPairMatch.SymbolPair("{", "}"));
        putPair('(', new SymbolPairMatch.SymbolPair("(", ")"));
        putPair('[', new SymbolPairMatch.SymbolPair("[", "]"));
        putPair('<', new SymbolPairMatch.SymbolPair("<", ">"));
        putPair('"', new SymbolPairMatch.SymbolPair("\"", "\""));
        putPair('\'', new SymbolPairMatch.SymbolPair("'", "'"));
    }};

    public JavaDroidLanguage(@NonNull Context context, @Nullable File projectRoot) {
        this.appContext = context.getApplicationContext();
        this.projectRoot = projectRoot;
        JavaCompletion.warmUp(appContext, projectRoot);
    }

    public void setProjectRoot(@Nullable File projectRoot) {
        this.projectRoot = projectRoot;
        JavaCompletion.warmUp(appContext, projectRoot);
    }

    @Override
    public SymbolPairMatch getSymbolPairs() {
        return SYMBOL_PAIRS;
    }

    @Nullable
    @Override
    public com.ccs.javadroid.completion.ParameterInfo parameterInfo(@NonNull CharSequence source, int caret) {
        return JavaCompletion.parameterInfo(appContext, projectRoot, source, caret);
    }

    @Override
    public void requireAutoComplete(@NonNull ContentReference content, @NonNull CharPosition position,
                                    @NonNull CompletionPublisher publisher, @NonNull Bundle extraArguments) {
        try {
            JavaCompletion.complete(appContext, projectRoot, content, position, publisher);
        } catch (io.github.rosemoe.sora.lang.completion.CompletionCancelledException cancelled) {
            // The next keystroke superseded this request. Control flow, not a
            // fault — logging it would print on almost every character typed.
            throw cancelled;
        } catch (Throwable failure) {
            // Completion must never take the editor down with it, but a silent
            // catch here made a provider that throws look exactly like one that
            // had nothing to suggest, which is indistinguishable from the
            // feature being broken.
            if (com.ccs.javadroid.BuildConfig.DEBUG) {
                android.util.Log.w("Completion", "completion failed", failure);
            }
        }
    }

    /** Enter between a bracket pair opens the block. */
    private final io.github.rosemoe.sora.lang.smartEnter.NewlineHandler[] newlineHandlers =
            { new BracePairNewlineHandler(useTab()) };

    @Override
    public io.github.rosemoe.sora.lang.smartEnter.NewlineHandler[] getNewlineHandlers() {
        return newlineHandlers;
    }
}
