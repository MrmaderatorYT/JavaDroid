package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionPublisher;

/** Hands an engine's ranked suggestions to the editor's popup, whichever language they are for. */
final class Publishing {

    private Publishing() {}

    static void publish(@NonNull CompletionPublisher publisher, @NonNull JavaCompletionEngine.Result result,
                        @NonNull String language) {
        publisher.checkCancelled();
        List<CompletionItem> items = new ArrayList<>(result.items.size());
        for (Candidate candidate : result.items) {
            items.add(new CandidateItem(candidate, result.prefix, result.focused, language));
        }
        // The engine has already ranked them; the publisher must not re-sort.
        publisher.setComparator(null);
        publisher.addItems(items);
    }
}
