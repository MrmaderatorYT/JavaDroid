package com.ccs.javadroid.debug;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes compiled code ask, at every line, whether it should stop there.
 *
 * <p>ART offers no debugger interface to an app, so the program carries the
 * hooks itself. Each line costs two array reads and a branch while nothing is
 * wanted of it; only a line that does stop collects its variables.</p>
 */
final class DebugInstrumenter {

    /** Remembers a line and hands back the number that stands for it. */
    interface Sites {
        int add(String key, int line, String className, String method, String[] names, String[] types);
    }

    private static final String BRIDGE = "com/ccs/javadroid/debug/DebugBridge";

    private DebugInstrumenter() {}

    /** The source a class was compiled from, or null when it does not say. */
    static String sourceOf(byte[] original) {
        String[] key = new String[1];
        new ClassReader(original).accept(new ClassVisitor(Opcodes.ASM9) {
            private String name;

            @Override public void visit(int version, int access, String name, String signature, String parent,
                                        String[] interfaces) {
                this.name = name;
            }

            @Override public void visitSource(String source, String debug) {
                if (source != null) key[0] = SourceKey.ofClass(name, source);
            }
        }, ClassReader.SKIP_CODE);
        return key[0];
    }

    /**
     * @param sources files worth stopping in; code Kotlin inlined from a library
     *                comes from none of them
     * @return the class with hooks, or null when it has no lines to hook
     */
    static byte[] instrument(byte[] original, Set<String> sources, ClassHierarchy hierarchy, Sites sites) {
        ClassNode node = new ClassNode();
        new ClassReader(original).accept(node, ClassReader.SKIP_FRAMES);
        if (node.sourceFile == null) return null;
        SourceMap map = new SourceMap(SourceKey.ofClass(node.name, node.sourceFile), node.sourceDebug);

        boolean changed = false;
        for (MethodNode method : node.methods) {
            if (method.instructions == null || method.instructions.size() == 0) continue;
            // Glue the compiler wrote; a lambda's body is the exception.
            boolean glue = (method.access & (Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC)) != 0;
            if (glue && !method.name.contains("lambda$")) continue;
            changed |= instrument(node, method, map, sources, sites);
        }
        if (!changed) return null;
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override protected String getCommonSuperClass(String a, String b) {
                return hierarchy.common(a, b);
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static boolean instrument(ClassNode owner, MethodNode method, SourceMap map, Set<String> sources,
                                      Sites sites) {
        Map<AbstractInsnNode, Integer> order = new HashMap<>();
        List<LineNumberNode> lines = new ArrayList<>();
        int n = 0;
        for (AbstractInsnNode i = method.instructions.getFirst(); i != null; i = i.getNext()) {
            order.put(i, n++);
            if (i instanceof LineNumberNode && sources.contains(map.at(((LineNumberNode) i).line).key)) {
                lines.add((LineNumberNode) i);
            }
        }
        if (lines.isEmpty()) return false;

        // Until super() has returned, "this" may not be touched.
        int constructed = "<init>".equals(method.name) ? superCall(method, order) : -1;
        int frame = method.maxLocals++;

        for (LineNumberNode line : lines) {
            SourceMap.Position at = map.at(line.line);
            int here = order.get(line.start);
            List<LocalVariableNode> visible = new ArrayList<>();
            if (method.localVariables != null) {
                for (LocalVariableNode v : method.localVariables) {
                    if (!shown(v.name) || v.name.equals("this") && here <= constructed) continue;
                    if (order.get(v.start) <= here && here < order.get(v.end)) visible.add(v);
                }
            }
            visible.sort((a, b) -> Integer.compare(a.index, b.index));
            String[] names = new String[visible.size()], types = new String[visible.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = visible.get(i).name;
                types[i] = simpleName(Type.getType(visible.get(i).desc));
            }
            int site = sites.add(at.key, at.line, owner.name.replace('/', '.'), method.name, names, types);
            method.instructions.insert(line, hook(site, frame, visible));
        }

        InsnList entry = new InsnList();
        entry.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, "enter", "()I", false));
        entry.add(new VarInsnNode(Opcodes.ISTORE, frame));
        method.instructions.insert(entry);
        // The hook leaves at most the call's arguments and one box on top of
        // whatever the line had there; a line can start with a value waiting.
        method.maxStack += 8;
        return true;
    }

    /** The compilers' own bookkeeping, which means nothing to whoever wrote the code. */
    private static boolean shown(String name) {
        return !name.startsWith("$i$") && !name.endsWith("$iv") && !name.startsWith("$$")
                && !name.contains("$iv$");
    }

    private static int superCall(MethodNode method, Map<AbstractInsnNode, Integer> order) {
        int pending = 0;
        for (AbstractInsnNode i = method.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i.getOpcode() == Opcodes.NEW) pending++;
            if (i.getOpcode() == Opcodes.INVOKESPECIAL && ((MethodInsnNode) i).name.equals("<init>")
                    && pending-- == 0) return order.get(i);
        }
        return Integer.MAX_VALUE;
    }

    private static InsnList hook(int site, int frame, List<LocalVariableNode> visible) {
        InsnList code = new InsnList();
        LabelNode skip = new LabelNode();
        code.add(new VarInsnNode(Opcodes.ILOAD, frame));
        code.add(new LdcInsnNode(site));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, "at", "(II)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        code.add(new VarInsnNode(Opcodes.ILOAD, frame));
        code.add(new LdcInsnNode(site));
        code.add(new LdcInsnNode(visible.size()));
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < visible.size(); i++) {
            Type type = Type.getType(visible.get(i).desc);
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new LdcInsnNode(i));
            code.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), visible.get(i).index));
            box(code, type);
            code.add(new InsnNode(Opcodes.AASTORE));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, "hit", "(II[Ljava/lang/Object;)V", false));
        code.add(skip);
        return code;
    }

    private static void box(InsnList code, Type type) {
        String box;
        switch (type.getSort()) {
            case Type.BOOLEAN: box = "java/lang/Boolean"; break;
            case Type.CHAR: box = "java/lang/Character"; break;
            case Type.BYTE: box = "java/lang/Byte"; break;
            case Type.SHORT: box = "java/lang/Short"; break;
            case Type.INT: box = "java/lang/Integer"; break;
            case Type.LONG: box = "java/lang/Long"; break;
            case Type.FLOAT: box = "java/lang/Float"; break;
            case Type.DOUBLE: box = "java/lang/Double"; break;
            default: return;
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, box, "valueOf",
                "(" + type.getDescriptor() + ")L" + box + ";", false));
    }

    static String simpleName(Type type) {
        String name = type.getClassName();
        return name.substring(name.lastIndexOf('.') + 1);
    }
}
