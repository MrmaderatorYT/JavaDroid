package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

/**
 * One door to the three ways a file brings a name in: a Java import, a Kotlin
 * import, a C include. Which one applies is a property of the suggestion; the
 * code that inserts it should not have to know.
 */
final class Imports {

    private Imports() {}

    @NonNull
    static ImportInserter.Plan plan(@NonNull Candidate.ImportStyle style,
                                    @NonNull CharSequence source, @NonNull String name) {
        switch (style) {
            case KOTLIN:
                return KotlinImportInserter.plan(source, name);
            case C_INCLUDE:
                return CppIncludeInserter.plan(source, name);
            case JAVA:
            default:
                return ImportInserter.plan(source, name);
        }
    }

    @NonNull
    static ImportInserter.Edit edit(@NonNull Candidate.ImportStyle style,
                                    @NonNull CharSequence source, @NonNull String name) {
        switch (style) {
            case KOTLIN:
                return KotlinImportInserter.edit(source, name);
            case C_INCLUDE:
                return CppIncludeInserter.edit(source, name);
            case JAVA:
            default:
                return ImportInserter.edit(source, name);
        }
    }
}
