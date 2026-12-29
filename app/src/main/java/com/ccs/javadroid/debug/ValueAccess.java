package com.ccs.javadroid.debug;

import java.util.List;

/**
 * How values of the paused program are reached.
 *
 * <p>On ART they are objects in this very process and reflection does it; on
 * Java SE they live in another one and are numbers in a protocol. Expressions
 * and the variables tree are written against this and know neither.</p>
 *
 * <p>A value is one of Java's own boxes, a {@code String}, null, or a handle
 * only the implementation understands.</p>
 */
public interface ValueAccess {

    /** The answer for a name that does not exist, where null is a value. */
    Object NONE = new Object() {
        @Override public String toString() { return "NONE"; }
    };

    final class Member {
        public final String name;
        public final String type;
        public final Object value;

        public Member(String name, String type, Object value) {
            this.name = name;
            this.type = type;
            this.value = value;
        }
    }

    boolean isKotlin();

    Object local(String name) throws Exception;
    /** {@code this} in the current frame, or null in static code. */
    Object self() throws Exception;
    /** The class the current frame is in, as a type handle. */
    Object currentType() throws Exception;

    /** A type by its simple or full name, or null. */
    Object type(String name) throws Exception;

    Object field(Object target, String name) throws Exception;
    Object staticField(Object type, String name) throws Exception;
    Object call(Object target, String method, List<Object> args) throws Exception;
    Object callStatic(Object type, String method, List<Object> args) throws Exception;

    /** -1 when the value is not an array. */
    int length(Object value) throws Exception;
    List<Object> elements(Object array, int from, int count) throws Exception;

    boolean isInstance(Object value, Object type) throws Exception;
    boolean isInstance(Object value, String className) throws Exception;
    boolean same(Object a, Object b);

    /** Boxes and strings as Java's own objects, anything else unchanged. */
    Object plain(Object value) throws Exception;
    /** What {@code toString()} says, or null when the class does not define it. */
    String text(Object value) throws Exception;
    String typeName(Object value) throws Exception;
    List<Member> fields(Object value) throws Exception;
}
