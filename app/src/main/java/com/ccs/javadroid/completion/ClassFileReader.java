package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a compiled class into a {@link TypeInfo} without loading it.
 *
 * <p>The classes a project compiles against are not the classes this process
 * runs on: a Java SE project uses Swing, a Maven dependency is a jar on disk,
 * and neither can be asked about through reflection. Their class files can be
 * read, though, and a class file says everything completion wants to know —
 * including the generic signatures that reflection on an erased runtime type
 * would not give back.</p>
 */
final class ClassFileReader {

    private static final int ACC_RECORD = 0x10000;
    private static final int ACC_DEPRECATED = 0x20000;

    private ClassFileReader() {}

    /** Access flags only: enough to tell a public class from an internal one. */
    static int readAccess(@NonNull InputStream in) throws IOException {
        return new ClassReader(in).getAccess();
    }

    @Nullable
    static TypeInfo read(@NonNull InputStream in) throws IOException {
        ClassReader reader = new ClassReader(in);
        final TypeInfo[] holder = new TypeInfo[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            TypeInfo type;
            String internalName;

            @Override
            public void visit(int version, int access, String name, String signature,
                              String superName, String[] interfaces) {
                internalName = name;
                int slash = name.lastIndexOf('/');
                String pkg = slash < 0 ? "" : name.substring(0, slash).replace('/', '.');
                type = new TypeInfo(kindOf(access), toQualified(name), pkg, access & 0xFFFF);
                type.deprecated = (access & ACC_DEPRECATED) != 0;
                holder[0] = type;
                if (signature != null) {
                    try {
                        Signatures sig = new Signatures(signature);
                        type.typeParameters.addAll(sig.typeParameters());
                        String parent = sig.type();
                        if (!"java.lang.Object".equals(parent) || type.kind != TypeInfo.Kind.INTERFACE) {
                            type.superType = parent;
                        }
                        while (sig.hasMore()) type.interfaces.add(sig.type());
                        return;
                    } catch (RuntimeException malformed) {
                        type.typeParameters.clear();
                        type.interfaces.clear();
                    }
                }
                type.superType = superName == null ? null : toQualified(superName);
                if (interfaces != null) {
                    for (String iface : interfaces) type.interfaces.add(toQualified(iface));
                }
            }

            @Override
            public void visitInnerClass(String name, String outerName, String innerName, int access) {
                if (innerName == null || outerName == null) return;       // anonymous or local
                if (outerName.equals(internalName)) {
                    if ((access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) == 0) {
                        type.nestedTypes.add(innerName);
                    }
                } else if (name.equals(internalName)) {
                    type.outerName = toQualified(outerName);
                }
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if ("Ljava/lang/Deprecated;".equals(descriptor)) type.deprecated = true;
                return null;
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor,
                                           String signature, Object value) {
                if (!visible(access)) return null;
                String fieldType = parseType(signature != null ? signature : descriptor, descriptor);
                TypeInfo.Member.Kind kind = (access & Opcodes.ACC_ENUM) != 0
                        ? TypeInfo.Member.Kind.ENUM_CONSTANT : TypeInfo.Member.Kind.FIELD;
                TypeInfo.Member field = new TypeInfo.Member(kind, name, fieldType, null, null,
                        access & 0xFFFF, false);
                field.deprecated = (access & ACC_DEPRECATED) != 0;
                type.members.add(field);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                if (!visible(access) || (access & Opcodes.ACC_BRIDGE) != 0) return null;
                if (name.equals("<clinit>")) return null;
                boolean ctor = name.equals("<init>");

                List<String> params = new ArrayList<>();
                String returns;
                try {
                    returns = new Signatures(signature != null ? signature : descriptor).method(params);
                } catch (RuntimeException malformed) {
                    params.clear();
                    returns = new Signatures(descriptor).method(params);
                }
                boolean varargs = (access & Opcodes.ACC_VARARGS) != 0;
                final List<String> names = new ArrayList<>();
                final TypeInfo.Member method = new TypeInfo.Member(
                        ctor ? TypeInfo.Member.Kind.CONSTRUCTOR : TypeInfo.Member.Kind.METHOD,
                        ctor ? type.simpleName : name,
                        ctor ? type.qualifiedName : returns,
                        params, names,
                        // ACC_VARARGS and ACC_BRIDGE share bits with field modifiers
                        // that mean something else to java.lang.reflect.Modifier.
                        access & 0xFFFF & ~(Opcodes.ACC_VARARGS | Opcodes.ACC_BRIDGE),
                        varargs);
                method.deprecated = (access & ACC_DEPRECATED) != 0;
                type.members.add(method);
                final int paramCount = params.size();
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitParameter(String paramName, int paramAccess) {
                        if (paramName != null && names.size() < paramCount) names.add(paramName);
                    }

                    @Override
                    public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                        if ("Ljava/lang/Deprecated;".equals(desc)) method.deprecated = true;
                        return null;
                    }

                    @Override
                    public void visitEnd() {
                        // Names for some parameters and not others would misalign.
                        if (names.size() != paramCount) names.clear();
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
        return holder[0];
    }

    /** Private and synthetic members are of no use to code outside the class. */
    private static boolean visible(int access) {
        return (access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) == 0;
    }

    private static TypeInfo.Kind kindOf(int access) {
        if ((access & Opcodes.ACC_ANNOTATION) != 0) return TypeInfo.Kind.ANNOTATION;
        if ((access & Opcodes.ACC_INTERFACE) != 0) return TypeInfo.Kind.INTERFACE;
        if ((access & Opcodes.ACC_ENUM) != 0) return TypeInfo.Kind.ENUM;
        if ((access & ACC_RECORD) != 0) return TypeInfo.Kind.RECORD;
        return TypeInfo.Kind.CLASS;
    }

    static TypeInfo.Kind kindOfAccess(int access) {
        return kindOf(access);
    }

    static boolean isPublicAccess(int access) {
        return Modifier.isPublic(access);
    }

    @NonNull
    static String toQualified(@NonNull String internalName) {
        return internalName.replace('/', '.').replace('$', '.');
    }

    private static String parseType(String signature, String descriptor) {
        try {
            return new Signatures(signature).type();
        } catch (RuntimeException malformed) {
            return new Signatures(descriptor).type();
        }
    }

    /**
     * A reader for JVM descriptors and generic signatures, producing the type
     * the way it would be written in source.
     */
    static final class Signatures {
        private final String s;
        private int pos;

        Signatures(String signature) {
            this.s = signature;
        }

        boolean hasMore() {
            return pos < s.length();
        }

        /** Names of the formal type parameters, when the signature starts with them. */
        List<String> typeParameters() {
            List<String> out = new ArrayList<>();
            if (pos >= s.length() || s.charAt(pos) != '<') return out;
            pos++;
            while (s.charAt(pos) != '>') {
                int colon = s.indexOf(':', pos);
                out.add(s.substring(pos, colon));
                pos = colon;
                // Class bound (possibly empty), then any interface bounds.
                while (s.charAt(pos) == ':') {
                    pos++;
                    char c = s.charAt(pos);
                    if (c == 'L' || c == 'T' || c == '[') type();
                }
            }
            pos++;
            return out;
        }

        /** Reads a method signature; fills {@code params}; returns the return type. */
        String method(List<String> params) {
            typeParameters();
            if (s.charAt(pos) != '(') throw new IllegalStateException("not a method: " + s);
            pos++;
            while (s.charAt(pos) != ')') params.add(type());
            pos++;
            return type();
        }

        String type() {
            char c = s.charAt(pos++);
            switch (c) {
                case 'B': return "byte";
                case 'C': return "char";
                case 'D': return "double";
                case 'F': return "float";
                case 'I': return "int";
                case 'J': return "long";
                case 'S': return "short";
                case 'Z': return "boolean";
                case 'V': return "void";
                case '[': return type() + "[]";
                case 'T': {
                    int end = s.indexOf(';', pos);
                    String name = s.substring(pos, end);
                    pos = end + 1;
                    return name;
                }
                case 'L': {
                    StringBuilder sb = new StringBuilder();
                    while (true) {
                        char ch = s.charAt(pos++);
                        if (ch == ';') break;
                        if (ch == '/' || ch == '$' || ch == '.') { sb.append('.'); continue; }
                        if (ch == '<') {
                            sb.append('<');
                            boolean first = true;
                            while (s.charAt(pos) != '>') {
                                if (!first) sb.append(", ");
                                first = false;
                                char w = s.charAt(pos);
                                if (w == '*') { pos++; sb.append('?'); }
                                else if (w == '+') { pos++; sb.append("? extends ").append(type()); }
                                else if (w == '-') { pos++; sb.append("? super ").append(type()); }
                                else sb.append(type());
                            }
                            pos++;
                            sb.append('>');
                            continue;
                        }
                        sb.append(ch);
                    }
                    return sb.toString();
                }
                default:
                    throw new IllegalStateException("bad signature at " + (pos - 1) + ": " + s);
            }
        }
    }
}
