package com.ccs.javadroid.uml;

import java.util.LinkedHashSet;
import java.util.Set;

/** What a class diagram shows and how. Kept between visits by the screen that owns it. */
public final class UmlOptions {

    public boolean fields = true;
    public boolean methods = true;
    /** Everything but public members, too. */
    public boolean nonPublic = true;
    /** {@code getName}, {@code setName} and {@code isReady} next to a field of that name. */
    public boolean accessors = false;
    public boolean parameters = false;
    public boolean memberTypes = true;
    /** Lines for fields that hold other classes of the diagram. */
    public boolean associations = true;
    /** Classes declared inside others. */
    public boolean nested = true;
    /** Classes nothing is joined to. */
    public boolean unrelated = true;
    public boolean compact = false;
    /** The colours of the editor's theme instead of a white page. */
    public boolean themed = true;
    public int maxTypes = 60;

    /** Packages left out; empty for none. */
    public final Set<String> hiddenPackages = new LinkedHashSet<>();
    /** Single classes left out. */
    public final Set<String> hiddenTypes = new LinkedHashSet<>();
    /** When set, only this class and the ones joined to it. */
    public String focus;
}
