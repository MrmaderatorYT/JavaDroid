package com.ccs.javadroid.util;

/** What the editor does in the background or for comfort, and can do without. */
public enum PowerFeature {

    AST_HIGHLIGHTING("ast", true, false),
    LIVE_PROBLEMS("live_problems", true, false),
    AUTO_SAVE("auto_save", true, false),
    FORMAT_ON_SAVE("format_on_save", false, false),
    MINIMAP("minimap", true, false),
    AUTO_SEARCH("auto_search", true, false),
    /** Reindexes the project while typing: the most expensive one. */
    INLAY_HINTS("inlay_hints", false, false),
    GIT_GUTTER("git_gutter", true, false),
    VERBOSE_LOGGING("verbose_logging", false, false);

    final String key;
    private final boolean moderate;
    private final boolean maximum;

    PowerFeature(String key, boolean moderate, boolean maximum) {
        this.key = key;
        this.moderate = moderate;
        this.maximum = maximum;
    }

    /** Whether the feature stays on in that profile until the user says otherwise. */
    public boolean defaultIn(PowerLevel level) {
        switch (level) {
            case MODERATE: return moderate;
            case MAXIMUM:  return maximum;
            default:       return true;
        }
    }
}
