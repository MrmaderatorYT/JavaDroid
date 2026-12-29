package com.ccs.javadroid.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A program to start and what to start it with. */
public final class Program {
    /** Null to let the project decide. */
    public String mainClass;
    public final List<String> arguments = new ArrayList<>();
    public final List<String> vmOptions = new ArrayList<>();
    public final Map<String, String> environment = new LinkedHashMap<>();

    public Program copy() {
        Program copy = new Program();
        copy.mainClass = mainClass;
        copy.arguments.addAll(arguments);
        copy.vmOptions.addAll(vmOptions);
        copy.environment.putAll(environment);
        return copy;
    }
}
