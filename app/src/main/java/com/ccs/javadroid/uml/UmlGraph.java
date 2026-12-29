package com.ccs.javadroid.uml;

import com.ccs.javadroid.completion.SourceOutline;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The classes of a project and how they relate, parsed from source.
 *
 * <p>Declarations come from {@link SourceOutline}, which reads Java, Kotlin,
 * Groovy and Scala with the parsers completion uses. Names are resolved simply:
 * a type mentioned by its last name is the project's type of that name.</p>
 */
public final class UmlGraph {

    /** What the box header shows, and how it is badged. */
    public enum Kind { CLASS, ABSTRACT, INTERFACE, ENUM, RECORD, OBJECT }

    /** How two boxes are joined. */
    public enum Link {
        /** {@code extends} — solid line, hollow arrowhead. */
        EXTENDS,
        /** {@code implements} — dashed line, hollow arrowhead. */
        IMPLEMENTS,
        /** A field whose type is another class here — diamond at the owner. */
        ASSOCIATION
    }

    public static final class Member {
        public final String name;
        public final String type;
        public final boolean method;
        /** {@code (int count)}; empty for a field and for a method drawn without them. */
        public final String parameters;
        /** {@code + - # ~}, or 0 when access means nothing, as in a database table. */
        public final char visibility;
        public final boolean isStatic;
        public final boolean isAbstract;

        Member(String name, String type, boolean method) {
            this(name, type, method, "", (char) 0, false, false);
        }

        Member(String name, String type, boolean method, String parameters, char visibility,
               boolean isStatic, boolean isAbstract) {
            this.name = name;
            this.type = type == null ? "" : type;
            this.method = method;
            this.parameters = parameters == null ? "" : parameters;
            this.visibility = visibility;
            this.isStatic = isStatic;
            this.isAbstract = isAbstract;
        }

        /** What stands on the left of the row. */
        public String label() {
            return name + parameters;
        }
    }

    public static final class Type {
        public final String name;
        public final Kind kind;
        public final File file;
        public String packageName = "";
        public boolean nested;
        public final List<Member> members = new ArrayList<>();
        /** Raw names as written; resolved against the project in {@link #relations}. */
        final List<String> supertypes = new ArrayList<>();
        final Map<String, String> fieldTypes = new LinkedHashMap<>();

        // Filled by the layout pass.
        public float x, y, width, height;
        /** Inheritance depth; roots are 0. */
        public int layer;

        Type(String name, Kind kind, File file) {
            this.name = name;
            this.kind = kind;
            this.file = file;
        }
    }

    public static final class Relation {
        public final Type from;
        public final Type to;
        public final Link link;
        /** Shown near the target end: {@code "1"} or {@code "*"}. Never null. */
        public final String multiplicity;

        Relation(Type from, Type to, Link link, String multiplicity) {
            this.from = from;
            this.to = to;
            this.link = link;
            this.multiplicity = multiplicity;
        }
    }

    /** Holders of several of a thing, in the four languages. */
    private static final Pattern MANY = Pattern.compile(
            "(?:Mutable)?(?:List|Set|Map|Collection|Queue|Deque|Iterable|Iterator|Seq|Vector|Array|Stream|Flow|Sequence)"
                    + "|\\w+(?:List|Set|Map|Queue|Deque|Buffer|Array)");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_$][\\w$]*");

    private final Map<String, Type> types = new LinkedHashMap<>();
    private final List<Relation> relations = new ArrayList<>();

    private UmlGraph() {
    }

    public Collection<Type> types() {
        return types.values();
    }

    public List<Relation> relations() {
        return relations;
    }

    // ── Building one by hand ────────────────────────────────────────────────
    //
    // The parser above is one producer of a graph; a database schema is
    // another. Both draw through the same layout and view, so anything that can
    // describe boxes and the lines between them can reuse the whole stack.

    /** An empty graph, to be filled with {@link #addType} and {@link #addRelation}. */
    public static UmlGraph empty() {
        return new UmlGraph();
    }

    /**
     * Parses a PlantUML script into a visual graph.
     */
    public static UmlGraph fromPlantUml(String plantUml) {
        if (plantUml == null) return empty();
        UmlGraph g = new UmlGraph();

        // 1. Strip block comments /' ... '/ and line comments ' ...
        String cleaned = plantUml.replaceAll("/'[\\s\\S]*?'/", "")
                .replaceAll("(?m)^[ \\t]*'[^\\n]*", "");

        // 2. Match type definitions:
        Pattern typeDefPattern = Pattern.compile(
                "(?m)^[ \\t]*(?:(abstract)[ \\t]+)?(class|interface|enum|record)[ \\t]+([A-Za-z0-9_$]+)"
                        + "(?:[ \\t]*<<([^>\\n]*)>>)?"
                        + "(?:[ \\t]+extends[ \\t]+([A-Za-z0-9_.]+))?"
                        + "(?:[ \\t]+implements[ \\t]+([A-Za-z0-9_, \\t]+))?"
                        + "(?:[ \\t]*(?:\\{([^\\n}]*)\\}|\\{([\\s\\S]*?)\\n[ \\t]*\\}))?");

        Matcher tm = typeDefPattern.matcher(cleaned);
        while (tm.find()) {
            boolean isAbs = tm.group(1) != null;
            String kindStr = tm.group(2).toLowerCase(Locale.ROOT);
            String typeName = tm.group(3);
            Kind kind = isAbs ? Kind.ABSTRACT :
                    "interface".equals(kindStr) ? Kind.INTERFACE :
                    "enum".equals(kindStr) ? Kind.ENUM :
                    "record".equals(kindStr) ? Kind.RECORD :
                    tm.group(4) != null && tm.group(4).contains("object") ? Kind.OBJECT : Kind.CLASS;

            Type t = g.addType(typeName, kind);
            String extendsClause = tm.group(5);
            if (extendsClause != null && !extendsClause.trim().isEmpty()) {
                g.addSupertypes(t, extendsClause.trim());
            }
            String implClause = tm.group(6);
            if (implClause != null && !implClause.trim().isEmpty()) {
                g.addSupertypes(t, implClause.trim());
            }

            String body = tm.group(7) != null ? tm.group(7) : tm.group(8);
            if (body != null) {
                String[] lines = body.split("\\r?\\n");
                for (String line : lines) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("'") || line.equals("{") || line.equals("}")) continue;
                    addPlantUmlMember(t, line);
                }
            }
        }

        // 3. Standalone relations
        Pattern relPattern = Pattern.compile(
                "(?m)^[ \\t]*([A-Za-z0-9_]+)[ \\t]*(?:\"([^\"]*)\")?[ \\t]*"
                        + "(--\\|>|<\\|--|\\.\\.\\|>|<\\|\\.\\.|-->|<--|--|\\*--|--\\*|o--|--o)[ \\t]*"
                        + "(?:\"([^\"]*)\")?[ \\t]*([A-Za-z0-9_]+)(?:[ \\t]*:[ \\t]*([^\\n]*))?");

        Matcher rm = relPattern.matcher(cleaned);
        while (rm.find()) {
            String left = rm.group(1);
            String leftMult = rm.group(2) != null ? rm.group(2) : "";
            String arrow = rm.group(3);
            String rightMult = rm.group(4) != null ? rm.group(4) : "";
            String right = rm.group(5);

            Type leftType = g.types.get(left);
            if (leftType == null) leftType = g.addType(left, Kind.CLASS);
            Type rightType = g.types.get(right);
            if (rightType == null) rightType = g.addType(right, Kind.CLASS);

            if (arrow.equals("--|>")) {
                g.addRelation(leftType, rightType, Link.EXTENDS, rightMult);
            } else if (arrow.equals("<|--")) {
                g.addRelation(rightType, leftType, Link.EXTENDS, leftMult);
            } else if (arrow.equals("..|>")) {
                g.addRelation(leftType, rightType, Link.IMPLEMENTS, rightMult);
            } else if (arrow.equals("<|..")) {
                g.addRelation(rightType, leftType, Link.IMPLEMENTS, leftMult);
            } else if (arrow.equals("-->") || arrow.equals("--") || arrow.equals("*--") || arrow.equals("o--")) {
                g.addRelation(leftType, rightType, Link.ASSOCIATION, rightMult.isEmpty() ? leftMult : rightMult);
            } else if (arrow.equals("<--") || arrow.equals("--*") || arrow.equals("--o")) {
                g.addRelation(rightType, leftType, Link.ASSOCIATION, leftMult.isEmpty() ? rightMult : leftMult);
            }
        }

        g.link();
        return g;
    }

    /** {@code + {static} count(int from): int}, or Java's order, {@code int count}. */
    private static void addPlantUmlMember(Type t, String line) {
        char visibility = "+-#~".indexOf(line.charAt(0)) >= 0 ? line.charAt(0) : 0;
        if (visibility != 0) line = line.substring(1).trim();
        boolean isStatic = line.contains("{static}"), isAbstract = line.contains("{abstract}");
        line = line.replace("{static}", "").replace("{abstract}", "").replace(";", "").trim();
        if (line.isEmpty()) return;
        int open = line.indexOf('('), close = line.lastIndexOf(')');
        boolean method = open > 0 && close > open;
        String name, type = "", parameters = "";
        int colon = line.indexOf(':', method ? close : 0);
        String head = method ? line.substring(0, open).trim() : colon >= 0 ? line.substring(0, colon).trim() : line;
        if (colon >= 0) type = line.substring(colon + 1).trim();
        if (method) parameters = line.substring(open, close + 1);
        int space = colon >= 0 ? -1 : head.lastIndexOf(' ');
        name = head.substring(space + 1);
        if (space > 0) type = head.substring(0, space).trim();
        t.members.add(new Member(name, type, method, parameters, visibility, isStatic, isAbstract));
        if (!method && !type.isEmpty()) t.fieldTypes.put(name, type);
    }

    /** The diagram as PlantUML source, which {@link #fromPlantUml} reads back. */
    public String toPlantUml() {
        StringBuilder sb = new StringBuilder("@startuml\n");
        for (Type t : types.values()) {
            sb.append(t.kind == Kind.ABSTRACT ? "abstract class" : t.kind == Kind.OBJECT ? "class" : kindLabel(t.kind))
                    .append(' ').append(t.name).append(t.kind == Kind.OBJECT ? " <<object>>" : "").append(" {\n");
            for (Member m : t.members) {
                sb.append("  ").append(m.visibility == 0 ? "" : m.visibility + " ")
                        .append(m.isStatic ? "{static} " : "").append(m.isAbstract ? "{abstract} " : "")
                        .append(m.name).append(m.method && m.parameters.isEmpty() ? "()" : m.parameters);
                if (!m.type.isEmpty()) sb.append(": ").append(m.type);
                sb.append('\n');
            }
            sb.append("}\n\n");
        }
        for (Relation r : relations) {
            sb.append(r.from.name).append(r.link == Link.EXTENDS ? " --|> " : r.link == Link.IMPLEMENTS ? " ..|> " : " --> ")
                    .append(r.link != Link.ASSOCIATION || r.multiplicity.isEmpty() ? "" : "\"" + r.multiplicity + "\" ")
                    .append(r.to.name).append('\n');
        }
        return sb.append("@enduml\n").toString();
    }

    /** Takes over what PlantUML has no words for: which file a class is in. */
    public UmlGraph withFilesOf(UmlGraph original) {
        UmlGraph out = new UmlGraph();
        for (Type t : types.values()) {
            Type known = original.types.get(t.name);
            Type copy = new Type(t.name, t.kind, known == null ? null : known.file);
            copy.packageName = known == null ? "" : known.packageName;
            copy.nested = known != null && known.nested;
            copy.members.addAll(t.members);
            out.types.put(t.name, copy);
        }
        for (Relation r : relations) {
            out.relations.add(new Relation(out.types.get(r.from.name), out.types.get(r.to.name), r.link, r.multiplicity));
        }
        return out;
    }

    /** The part of the graph the options ask for; this one is left as it is. */
    public UmlGraph shown(UmlOptions o) {
        Set<String> near = new LinkedHashSet<>();
        if (o.focus != null) {
            near.add(o.focus);
            for (Relation r : relations) {
                if (r.from.name.equals(o.focus)) near.add(r.to.name);
                if (r.to.name.equals(o.focus)) near.add(r.from.name);
            }
        }
        Set<Type> kept = new LinkedHashSet<>();
        for (Type t : types.values()) {
            if (o.focus != null ? near.contains(t.name) : (o.nested || !t.nested)
                    && !o.hiddenPackages.contains(t.packageName) && !o.hiddenTypes.contains(t.name)) kept.add(t);
        }
        UmlGraph out = new UmlGraph();
        Set<Type> joined = new LinkedHashSet<>();
        List<Relation> lines = new ArrayList<>();
        for (Relation r : relations) {
            if (!kept.contains(r.from) || !kept.contains(r.to)) continue;
            if (r.link == Link.ASSOCIATION && !o.associations) continue;
            lines.add(r);
            joined.add(r.from);
            joined.add(r.to);
        }
        for (Type t : kept) {
            if (!o.unrelated && o.focus == null && !joined.contains(t)) continue;
            if (out.types.size() >= o.maxTypes) break;
            Type copy = new Type(t.name, t.kind, t.file);
            copy.packageName = t.packageName;
            copy.nested = t.nested;
            for (Member m : t.members) {
                if (m.method ? !o.methods : !o.fields) continue;
                if (!o.nonPublic && m.visibility != '+' && m.visibility != 0) continue;
                if (!o.accessors && isAccessor(t, m, o)) continue;
                copy.members.add(new Member(m.name, o.memberTypes ? m.type : "", m.method,
                        !m.method ? "" : o.parameters || m.parameters.equals("()") ? m.parameters : "(…)",
                        m.visibility, m.isStatic, m.isAbstract));
            }
            out.types.put(copy.name, copy);
        }
        for (Relation r : lines) {
            Type from = out.types.get(r.from.name), to = out.types.get(r.to.name);
            if (from != null && to != null) out.relations.add(new Relation(from, to, r.link, r.multiplicity));
        }
        return out;
    }

    /** Whether the member only reads or writes a field that is on the diagram already. */
    private static boolean isAccessor(Type t, Member m, UmlOptions o) {
        if (!m.method || !o.fields) return false;
        int cut = m.name.startsWith("get") || m.name.startsWith("set") ? 3 : m.name.startsWith("is") ? 2 : 0;
        if (cut == 0 || m.name.length() == cut) return false;
        String field = m.name.substring(cut);
        for (Member f : t.members) {
            if (f.method || !o.nonPublic && f.visibility != '+') continue;
            if (f.name.equalsIgnoreCase(field) || f.name.equalsIgnoreCase(m.name)) return true;
        }
        return false;
    }

    /** Packages of the graph's classes, sorted. */
    public List<String> packages() {
        Set<String> all = new java.util.TreeSet<>();
        for (Type t : types.values()) all.add(t.packageName);
        return new ArrayList<>(all);
    }

    /**
     * Adds a box, or returns the existing one of that name.
     *
     * <p>Names are the identity here, exactly as they are for parsed types.</p>
     */
    public Type addType(String name, Kind kind) {
        Type existing = types.get(name);
        if (existing != null) return existing;
        Type t = new Type(name, kind, null);
        types.put(name, t);
        return t;
    }

    /** Adds a row inside a box: a field when {@code method} is false. */
    public void addMember(Type owner, String name, String type, boolean method) {
        if (owner != null) owner.members.add(new Member(name, type, method));
    }

    /** Joins two boxes. Both must already belong to this graph. */
    public void addRelation(Type from, Type to, Link link, String multiplicity) {
        if (from == null || to == null || from == to) return;
        relations.add(new Relation(from, to, link, multiplicity == null ? "" : multiplicity));
    }

    /**
     * Parses every source file under {@code root}.
     *
     * @param maxTypes stop after this many; a large repository is unreadable as a
     *                 diagram long before it is slow to draw, so the cap is a
     *                 legibility limit rather than a performance one
     */
    public static UmlGraph scan(File root, int maxTypes) {
        UmlGraph g = new UmlGraph();
        List<File> files = new ArrayList<>();
        collect(root, files);
        for (File f : files) {
            if (g.types.size() >= maxTypes) break;
            try {
                String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                for (SourceOutline.Type t : SourceOutline.read(f.getName(), src)) g.add(t, f);
            } catch (Exception ignored) {
                // An unreadable or malformed file costs its own box, nothing more.
            }
        }
        g.link();
        return g;
    }

    private static void collect(File dir, List<File> out) {
        if (dir == null) return;
        if (dir.isDirectory()) {
            String n = dir.getName();
            if (n.equals("build") || n.equals("target") || n.equals("out")
                    || n.equals("bin") || n.startsWith(".")) return;
            File[] kids = dir.listFiles();
            if (kids != null) for (File k : kids) collect(k, out);
        } else {
            String n = dir.getName();
            if (SourceOutline.reads(n)) out.add(dir);
        }
    }

    // ── Parsing ─────────────────────────────────────────────────────────────

    private void add(SourceOutline.Type outline, File file) {
        if (types.containsKey(outline.name)) return;                  // the first of a name stands for it
        Type t = new Type(outline.name, Kind.valueOf(outline.kind.name()), file);
        t.packageName = outline.packageName;
        t.nested = outline.nested;
        t.supertypes.addAll(outline.supertypes);
        for (int pass = 0; pass < 2; pass++) {                        // fields first, as UML has them
            for (SourceOutline.Member m : outline.members) {
                if ((m.parameters != null) != (pass == 1)) continue;
                t.members.add(new Member(m.name, m.type, m.parameters != null, m.parameters, m.visibility,
                        m.isStatic, m.isAbstract));
                if (m.parameters == null && !m.type.isEmpty()) t.fieldTypes.put(m.name, m.type);
            }
        }
        types.put(t.name, t);
    }

    private void addSupertypes(Type t, String raw) {
        if (raw == null) return;
        for (String part : splitTopLevel(raw)) {
            String s = part.trim().replaceAll("<.*>", "").replaceAll("\\(.*\\)", "");
            int dot = s.lastIndexOf('.');
            if (dot >= 0) s = s.substring(dot + 1);
            if (!s.isEmpty()) t.supertypes.add(s);
        }
    }

    /** Splits on commas that are not inside generic brackets. */
    private static List<String> splitTopLevel(String raw) {
        List<String> out = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '<' || c == '(') depth++;
            else if (c == '>' || c == ')') depth--;
            else if (c == ',' && depth == 0) {
                out.add(raw.substring(start, i));
                start = i + 1;
            }
        }
        out.add(raw.substring(start));
        return out;
    }

    // ── Relations ───────────────────────────────────────────────────────────

    private void link() {
        Set<String> seen = new LinkedHashSet<>();
        for (Relation r : relations) {                                // drawn by hand already
            seen.add(r.from.name + (r.link == Link.ASSOCIATION ? "~" + r.to.name : ">" + r.to.name + r.link));
        }
        for (Type t : types.values()) {
            for (String sup : t.supertypes) {
                Type target = types.get(sup);
                if (target == null || target == t) continue;   // outside the project
                Link kind = target.kind == Kind.INTERFACE ? Link.IMPLEMENTS : Link.EXTENDS;
                if (seen.add(t.name + ">" + target.name + kind)) {
                    relations.add(new Relation(t, target, kind, ""));
                }
            }
        }
        for (Type t : types.values()) {
            for (Map.Entry<String, String> e : t.fieldTypes.entrySet()) {
                String written = e.getValue();
                String mult = written.endsWith("[]") ? "*" : written.endsWith("?") ? "0..1" : "1";
                Matcher name = NAME.matcher(written);
                while (name.find()) {
                    String word = name.group();
                    Type target = types.get(word);
                    if (target == null) {
                        // What follows is inside this one: List<Order>, Option[Order].
                        if (word.equals("Optional") || word.equals("Option")) mult = "0..1";
                        else if (MANY.matcher(word).matches()) mult = "*";
                        continue;
                    }
                    // An inheritance edge already says these two are related.
                    if (target == t || hasInheritance(t, target)) continue;
                    if (seen.add(t.name + "~" + target.name)) {
                        relations.add(new Relation(t, target, Link.ASSOCIATION, mult));
                    }
                }
            }
        }
    }

    private boolean hasInheritance(Type a, Type b) {
        for (Relation r : relations) {
            if (r.link == Link.ASSOCIATION) continue;
            if ((r.from == a && r.to == b) || (r.from == b && r.to == a)) return true;
        }
        return false;
    }

    /** Badge letter for the header: C, I, A, E or R. */
    public static String badge(Kind kind) {
        switch (kind) {
            case INTERFACE: return "I";
            case ABSTRACT:  return "A";
            case ENUM:      return "E";
            case RECORD:    return "R";
            case OBJECT:    return "O";
            default:        return "C";
        }
    }

    public static String kindLabel(Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
