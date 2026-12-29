package com.ccs.javadroid.debug;

/** Which primitive parameters a value may be passed to, and as what. */
public final class Arguments {

    private static final String ORDER = "byte short int long float double";

    private Arguments() {}

    /** How far the value has to be widened, or -1 when it does not fit. */
    public static int cost(Object value, String primitive) {
        if (value instanceof Boolean) return primitive.equals("boolean") ? 0 : -1;
        String own;
        if (value instanceof Character) {
            if (primitive.equals("char")) return 0;
            own = "int";
        } else if (value instanceof Integer) {
            own = "int";
        } else if (ValueTree.isBox(value)) {
            own = value.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
        } else {
            return -1;
        }
        int from = ORDER.indexOf(own), to = ORDER.indexOf(primitive);
        return to < 0 || to < from ? -1 : (to - from) / 4 + (value instanceof Character ? 1 : 0);
    }

    /** The value as the box the parameter expects. */
    public static Object widen(Object value, String primitive) {
        if (value instanceof Character && !primitive.equals("char")
                && ORDER.contains(primitive)) value = (int) (Character) value;
        if (!(value instanceof Number)) return value;
        Number n = (Number) value;
        switch (primitive) {
            case "int": return n.intValue();
            case "long": return n.longValue();
            case "float": return n.floatValue();
            case "double": return n.doubleValue();
            default: return value;
        }
    }
}
