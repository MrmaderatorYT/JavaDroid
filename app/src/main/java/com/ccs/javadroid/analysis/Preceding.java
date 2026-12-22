package com.ccs.javadroid.analysis;

/** What stands right above a declaration: its documentation and annotations. */
final class Preceding {

    final boolean documented;
    final boolean annotated;
    final boolean overrides;

    private Preceding(boolean documented, boolean annotated, boolean overrides) {
        this.documented = documented;
        this.annotated = annotated;
        this.overrides = overrides;
    }

    static Preceding of(JavaText text, int line) {
        boolean annotated = text.code[line].trim().startsWith("@");
        boolean overrides = text.code[line].contains("@Override");
        int i = line - 1;
        while (i >= 0 && text.code[i].trim().startsWith("@")) {
            annotated = true;
            overrides |= text.code[i].contains("@Override");
            i--;
        }
        return new Preceding(i >= 0 && text.raw[i].trim().endsWith("*/"), annotated, overrides);
    }
}
