package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;
import com.ccs.javadroid.completion.KotlinSourceParser.Param;

import org.jetbrains.kotlin.metadata.ProtoBuf;
import org.jetbrains.kotlin.metadata.deserialization.Flags;
import org.jetbrains.kotlin.metadata.deserialization.NameResolver;
import org.jetbrains.kotlin.metadata.deserialization.ProtoTypeTableUtilKt;
import org.jetbrains.kotlin.metadata.deserialization.TypeTable;
import org.jetbrains.kotlin.metadata.jvm.JvmProtoBuf;
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmMemberSignature;
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmNameResolver;
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmMetadataVersion;
import org.jetbrains.kotlin.metadata.jvm.deserialization.JvmProtoBufUtil;
import org.jetbrains.kotlin.metadata.jvm.deserialization.ModuleMapping;
import org.jetbrains.kotlin.metadata.jvm.deserialization.PackageParts;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a library written in Kotlin declares, as Kotlin sees it.
 *
 * <p>A jar's class files show a Kotlin library the way Java does: {@code
 * launch} is a static method {@code BuildersKt.launch$default} with a {@code
 * Continuation} somewhere among its parameters. The declarations themselves —
 * that it extends {@code CoroutineScope}, which parameters may be left out,
 * that the last one is a lambda with a receiver — are kept in the metadata the
 * compiler attaches to every class. This class reads that and hands back the
 * same model {@link KotlinSourceParser} makes from source, so nothing
 * downstream has to know where a declaration came from.</p>
 *
 * <p>Functions and properties are read once for the whole jar, when it is
 * indexed; a class is read when somebody asks about it. Types are written with
 * their full names, Kotlin's own with the simple ones of
 * {@link KotlinStdLibrary}.</p>
 */
final class KotlinLibraryIndex {

    /** Icon packs have a file per icon; past this many a jar is not worth reading to the end. */
    private static final int MAX_PARTS = 2000;

    private final JarIndex jar;
    /** One per package with declarations; never changed after the constructor. */
    private final Map<String, KtFile> files = new TreeMap<>();
    /** Functions and properties without a receiver. */
    private final Map<String, List<KtCallable>> byName = new HashMap<>();
    /** Extensions by the erased type they extend, or by the bound of a generic one. */
    private final Map<String, List<KtCallable>> byReceiver = new HashMap<>();
    /** Classes that only hold a file's functions, {@code BuildersKt}: Kotlin code cannot name them. */
    private final Set<String> facades = new HashSet<>();
    private final Map<String, Object> classes = new HashMap<>();
    private static final Object ABSENT = new Object();

    private KotlinLibraryIndex(JarIndex jar) {
        this.jar = jar;
    }

    /** Reads the jar's declarations; null when it was not compiled from Kotlin. */
    @Nullable
    static KotlinLibraryIndex read(@NonNull JarIndex jar) {
        List<String> modules = jar.kotlinModules();
        if (modules.isEmpty()) return null;
        KotlinLibraryIndex out = new KotlinLibraryIndex(jar);
        int budget = MAX_PARTS;
        for (String module : modules) {
            byte[] bytes = jar.bytes(module);
            if (bytes == null) continue;
            ModuleMapping mapping;
            try {
                mapping = ModuleMapping.Companion.loadModuleMapping(bytes, module, true, true,
                        JvmMetadataVersion.INSTANCE, version -> kotlin.Unit.INSTANCE);
            } catch (RuntimeException unreadable) {
                continue;
            }
            for (Map.Entry<String, PackageParts> e : mapping.getPackageFqName2Parts().entrySet()) {
                String pkg = e.getKey();
                // The standard library is written out in KotlinStdLibrary.
                if (isStandard(pkg) || JarIndex.isInternalPackage(pkg)) continue;
                PackageParts parts = e.getValue();
                Map<String, Header> facadeHeaders = new HashMap<>();
                for (String part : parts.getParts()) {
                    if (budget-- <= 0) return out;
                    String facadeName = parts.getMultifileFacadeName(part);
                    Header facade = null;
                    if (facadeName != null) {
                        facade = facadeHeaders.get(facadeName);
                        if (facade == null) facadeHeaders.put(facadeName, facade = out.header(facadeName));
                        out.facades.add(facadeName.replace('/', '.'));
                    }
                    out.facades.add(part.replace('/', '.'));
                    out.readPart(pkg, part, facade);
                }
            }
        }
        return out;
    }

    static boolean isStandard(@NonNull String pkg) {
        return pkg.equals("kotlin") || pkg.startsWith("kotlin.");
    }

    @NonNull
    Iterable<KtFile> files() {
        return files.values();
    }

    /** The declarations of one package, or null when it only has classes. */
    @Nullable
    KtFile file(@NonNull String packageName) {
        return files.get(packageName);
    }

    /** Functions and properties called {@code name} that are not extensions. */
    @NonNull
    List<KtCallable> named(@NonNull String name) {
        List<KtCallable> found = byName.get(name);
        return found == null ? Collections.<KtCallable>emptyList() : found;
    }

    /** Extensions declared for exactly the class {@code qualifiedName}. */
    @NonNull
    List<KtCallable> extensionsOf(@NonNull String qualifiedName) {
        List<KtCallable> found = byReceiver.get(qualifiedName);
        return found == null ? Collections.<KtCallable>emptyList() : found;
    }

    boolean isFacade(@NonNull String qualifiedName) {
        return facades.contains(qualifiedName);
    }

    /** The class as Kotlin declares it; null when the jar has none, or it is a Java one. */
    @Nullable
    synchronized KtClass find(@NonNull String qualifiedName) {
        Object hit = classes.get(qualifiedName);
        if (hit != null) return hit == ABSENT ? null : (KtClass) hit;
        KtClass found = null;
        JarIndex.Entry entry = jar.entry(qualifiedName);
        if (entry != null && !isStandard(entry.packageName) && !facades.contains(qualifiedName)) {
            if (entry.nested) {
                KtClass outer = find(Types.packageOf(qualifiedName));
                found = outer == null ? null : outer.nestedClass(entry.simpleName);
            } else {
                try {
                    found = readClass(entry.entryName.substring(0, entry.entryName.length() - 6),
                            entry.packageName, null, Collections.<Integer, String>emptyMap());
                } catch (RuntimeException unreadable) {
                    // Metadata of a later version; the class file still has its Java view.
                }
            }
        }
        classes.put(qualifiedName, found == null ? ABSENT : found);
        return found;
    }

    // ── Class files ─────────────────────────────────────────────────────────

    /** The parts of a class file that matter here: its metadata and which methods are deprecated. */
    private static final class Header extends ClassVisitor {
        private static final int WARNING = 1;
        /** Calling it does not compile. */
        private static final int GONE = 2;

        int kind;
        String[] d1;
        String[] d2;
        int deprecated;
        /** Method name and descriptor to one of the levels above. */
        final Map<String, Integer> methods = new HashMap<>();

        Header() {
            super(Opcodes.ASM9);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (descriptor.equals("Lkotlin/Deprecated;")) return new Level(level -> deprecated = level);
            if (!descriptor.equals("Lkotlin/Metadata;")) return null;
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    if (name.equals("k") && value instanceof Integer) kind = (Integer) value;
                }

                @Override
                public AnnotationVisitor visitArray(String name) {
                    if (!name.equals("d1") && !name.equals("d2")) return null;
                    List<String> values = new ArrayList<>();
                    return new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public void visit(String ignored, Object value) {
                            values.add(String.valueOf(value));
                        }

                        @Override
                        public void visitEnd() {
                            String[] array = values.toArray(new String[0]);
                            if (name.equals("d1")) d1 = array;
                            else d2 = array;
                        }
                    };
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                         String[] exceptions) {
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                    if (!annotation.equals("Lkotlin/Deprecated;")) return null;
                    return new Level(level -> methods.put(name + descriptor, level));
                }
            };
        }
    }

    private interface LevelSink {
        void accept(int level);
    }

    /** Reads {@code @Deprecated(level = …)}; a warning when no level is given. */
    private static final class Level extends AnnotationVisitor {
        private final LevelSink sink;
        private int level = Header.WARNING;

        Level(LevelSink sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            if (name.equals("level") && !value.equals("WARNING")) level = Header.GONE;
        }

        @Override
        public void visitEnd() {
            sink.accept(level);
        }
    }

    @Nullable
    private Header header(String internalName) {
        byte[] bytes = jar.bytes(internalName + ".class");
        if (bytes == null) return null;
        try {
            Header header = new Header();
            new ClassReader(bytes).accept(header,
                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return header;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    // ── Functions and properties ────────────────────────────────────────────

    private void readPart(String pkg, String part, @Nullable Header facade) {
        Header header = header(part);
        if (header == null || header.d1 == null || header.d2 == null || header.kind != 2 && header.kind != 5) return;
        try {
            kotlin.Pair<JvmNameResolver, ProtoBuf.Package> data =
                    JvmProtoBufUtil.readPackageDataFrom(header.d1, header.d2);
            ProtoBuf.Package proto = data.getSecond();
            KtFile file = files.get(pkg);
            if (file == null) {
                file = new KtFile();
                file.packageName = pkg;
                files.put(pkg, file);
            }
            Reader reader = new Reader(data.getFirst(), new TypeTable(proto.getTypeTable()), file,
                    facade == null ? header : facade, facade == null ? null : header);
            int from = file.callables.size();
            for (ProtoBuf.Function f : proto.getFunctionList()) {
                KtCallable c = reader.function(f, null, Collections.<Integer, String>emptyMap());
                if (c != null) file.callables.add(c);
            }
            for (ProtoBuf.Property p : proto.getPropertyList()) {
                KtCallable c = reader.property(p, null, Collections.<Integer, String>emptyMap());
                if (c != null) file.callables.add(c);
            }
            for (ProtoBuf.TypeAlias a : proto.getTypeAliasList()) {
                if (Flags.VISIBILITY.get(a.getFlags()) != ProtoBuf.Visibility.PUBLIC) continue;
                file.typeAliases.put(reader.names.getString(a.getName()),
                        reader.type(ProtoTypeTableUtilKt.expandedType(a, reader.table),
                                reader.parameters(a.getTypeParameterList(), Collections.<Integer, String>emptyMap(), null)));
            }
            for (int i = from; i < file.callables.size(); i++) index(file.callables.get(i));
        } catch (RuntimeException unreadable) {
            // Metadata this reader does not know; the rest of the jar is still good.
        }
    }

    private void index(KtCallable c) {
        String key = c.name;
        Map<String, List<KtCallable>> map = byName;
        if (c.receiver != null) {
            if (KotlinTypes.isFunctionType(c.receiver)) return;
            map = byReceiver;
            key = Types.erasure(KotlinTypes.stripNullable(c.receiver));
            if (c.typeParameters.contains(key)) {
                key = c.receiverBound == null || KotlinTypes.isFunctionType(c.receiverBound) ? "Any"
                        : Types.erasure(KotlinTypes.stripNullable(c.receiverBound));
            }
        }
        List<KtCallable> list = map.get(key);
        if (list == null) map.put(key, list = new ArrayList<>());
        list.add(c);
    }

    // ── Classes ─────────────────────────────────────────────────────────────

    @Nullable
    private KtClass readClass(String internalName, String pkg, @Nullable KtClass outer,
                              Map<Integer, String> outerParameters) {
        Header header = header(internalName);
        if (header == null || header.d1 == null || header.d2 == null || header.kind != 1) return null;
        kotlin.Pair<JvmNameResolver, ProtoBuf.Class> data =
                JvmProtoBufUtil.readClassDataFrom(header.d1, header.d2);
        ProtoBuf.Class proto = data.getSecond();
        ProtoBuf.Visibility visibility = Flags.VISIBILITY.get(proto.getFlags());
        if (visibility != ProtoBuf.Visibility.PUBLIC && visibility != ProtoBuf.Visibility.PROTECTED) return null;

        KtFile file = files.get(pkg);
        if (file == null) {
            file = new KtFile();                    // not kept: files is read by other threads
            file.packageName = pkg;
        }
        ProtoBuf.Class.Kind declared = Flags.CLASS_KIND.get(proto.getFlags());
        KtClass.Kind kind;
        switch (declared) {
            case INTERFACE: kind = KtClass.Kind.INTERFACE; break;
            case ENUM_CLASS: kind = KtClass.Kind.ENUM; break;
            case ANNOTATION_CLASS: kind = KtClass.Kind.ANNOTATION; break;
            case OBJECT: case COMPANION_OBJECT: kind = KtClass.Kind.OBJECT; break;
            default: kind = KtClass.Kind.CLASS; break;
        }
        Reader reader = new Reader(data.getFirst(), new TypeTable(proto.getTypeTable()), file, header, null);
        String fullName = reader.className(proto.getFqName());
        KtClass c = new KtClass(kind, Types.simpleName(fullName), file, outer);
        ProtoBuf.Modality modality = Flags.MODALITY.get(proto.getFlags());
        c.sealed = modality == ProtoBuf.Modality.SEALED;
        c.isAbstract = modality == ProtoBuf.Modality.ABSTRACT;
        c.open = modality != ProtoBuf.Modality.FINAL;
        c.data = Flags.IS_DATA.get(proto.getFlags()) && kind == KtClass.Kind.CLASS;
        c.inner = Flags.IS_INNER.get(proto.getFlags());
        c.companion = declared == ProtoBuf.Class.Kind.COMPANION_OBJECT;
        c.deprecated = header.deprecated != 0;

        Map<Integer, String> scope = reader.parameters(proto.getTypeParameterList(), outerParameters, c.typeParameters);
        for (ProtoBuf.TypeParameter p : proto.getTypeParameterList()) {
            ProtoBuf.TypeParameter.Variance v = p.hasVariance() ? p.getVariance() : ProtoBuf.TypeParameter.Variance.INV;
            c.typeParameterVariance.add(v == ProtoBuf.TypeParameter.Variance.OUT ? "out"
                    : v == ProtoBuf.TypeParameter.Variance.IN ? "in" : "");
        }
        for (ProtoBuf.Type t : ProtoTypeTableUtilKt.supertypes(proto, reader.table)) {
            String type = reader.type(t, scope);
            if (!type.equals("Any")) c.superTypes.add(type);
        }
        for (ProtoBuf.EnumEntry e : proto.getEnumEntryList()) {
            KtCallable entry = new KtCallable(KtCallable.Kind.ENUM_ENTRY, reader.names.getString(e.getName()), file, c);
            entry.type = c.qualifiedName;
            c.members.add(entry);
        }
        for (ProtoBuf.Constructor k : proto.getConstructorList()) {
            boolean secondary = Flags.IS_SECONDARY.get(k.getFlags());
            ProtoBuf.Visibility access = Flags.VISIBILITY.get(k.getFlags());
            List<Param> params = reader.params(k.getValueParameterList(), scope);
            if (!secondary) {
                c.hasPrimaryConstructor = true;
                c.primaryConstructorHidden = access != ProtoBuf.Visibility.PUBLIC;
                c.primaryParams = params;
            } else if (access == ProtoBuf.Visibility.PUBLIC) {
                KtCallable ctor = new KtCallable(KtCallable.Kind.CONSTRUCTOR, c.name, file, c);
                ctor.params = params;
                c.members.add(ctor);
            }
        }
        for (ProtoBuf.Property p : proto.getPropertyList()) {
            KtCallable m = reader.property(p, c, scope);
            if (m != null) c.members.add(m);
        }
        for (ProtoBuf.Function f : proto.getFunctionList()) {
            KtCallable m = reader.function(f, c, scope);
            if (m != null) c.members.add(m);
        }
        for (int name : proto.getSealedSubclassFqNameList()) c.sealedSubclasses.add(reader.className(name));

        Map<Integer, String> visible = c.inner ? scope : Collections.<Integer, String>emptyMap();
        for (int name : proto.getNestedClassNameList()) {
            KtClass nested = readClass(internalName + "$" + reader.names.getString(name), pkg, c, visible);
            if (nested == null) continue;
            c.nested.add(nested);
            if (nested.companion) c.companionObject = nested;
        }
        return c;
    }

    // ── Metadata to declarations ────────────────────────────────────────────

    /** Reads the messages of one class file, which share their strings and types. */
    private static final class Reader {
        final NameResolver names;
        final TypeTable table;
        private final KtFile file;
        private final Header header;
        /** For a part of a multi-file class: the part itself, the facade being {@link #header}. */
        @Nullable private final Header part;

        Reader(NameResolver names, TypeTable table, KtFile file, Header header, @Nullable Header part) {
            this.names = names;
            this.table = table;
            this.file = file;
            this.header = header;
            this.part = part;
        }

        String className(int id) {
            return names.getQualifiedClassName(id).replace('/', '.');
        }

        private int deprecation(@Nullable String signature) {
            if (signature == null) return 0;
            Integer level = header.methods.get(signature);
            if (level == null && part != null) level = part.methods.get(signature);
            return level == null ? 0 : level;
        }

        /** Whether code outside the library sees a declaration with these flags. */
        private static boolean skipped(int flags) {
            ProtoBuf.Visibility v = Flags.VISIBILITY.get(flags);
            if (v != ProtoBuf.Visibility.PUBLIC && v != ProtoBuf.Visibility.PROTECTED) return true;
            ProtoBuf.MemberKind kind = Flags.MEMBER_KIND.get(flags);
            // component1() and copy() are added for every data class; the inherited come with the supertype.
            return kind == ProtoBuf.MemberKind.SYNTHESIZED || kind == ProtoBuf.MemberKind.FAKE_OVERRIDE;
        }

        private void modifiers(KtCallable c, int flags, int level) {
            ProtoBuf.Modality modality = Flags.MODALITY.get(flags);
            c.isAbstract = modality == ProtoBuf.Modality.ABSTRACT;
            c.open = modality != ProtoBuf.Modality.FINAL;
            c.isProtected = Flags.VISIBILITY.get(flags) == ProtoBuf.Visibility.PROTECTED;
            c.deprecated = level != 0;
            // How the source of an interface shows that a member need not be implemented.
            if (c.owner != null && !c.isAbstract) c.expressionBody = true;
        }

        @Nullable
        KtCallable function(ProtoBuf.Function f, @Nullable KtClass owner, Map<Integer, String> outer) {
            if (skipped(f.getFlags())) return null;
            JvmMemberSignature.Method signature =
                    JvmProtoBufUtil.INSTANCE.getJvmMethodSignature(f, names, table);
            int level = deprecation(signature == null ? null : signature.getName() + signature.getDesc());
            if (level == Header.GONE) return null;
            KtCallable c = new KtCallable(KtCallable.Kind.FUNCTION, names.getString(f.getName()), file, owner);
            Map<Integer, String> scope = parameters(f.getTypeParameterList(), outer, c.typeParameters);
            c.type = type(ProtoTypeTableUtilKt.returnType(f, table), scope);
            receiver(c, ProtoTypeTableUtilKt.receiverType(f, table), f.getTypeParameterList(), scope);
            c.params = params(f.getValueParameterList(), scope);
            c.infix = Flags.IS_INFIX.get(f.getFlags());
            modifiers(c, f.getFlags(), level);
            return c;
        }

        @Nullable
        KtCallable property(ProtoBuf.Property p, @Nullable KtClass owner, Map<Integer, String> outer) {
            if (skipped(p.getFlags())) return null;
            int level = 0;
            if (p.hasExtension(JvmProtoBuf.propertySignature)) {
                JvmProtoBuf.JvmPropertySignature s = p.getExtension(JvmProtoBuf.propertySignature);
                // Annotations of a property hang on a method made for the purpose.
                if (s.hasSyntheticMethod()) {
                    level = deprecation(names.getString(s.getSyntheticMethod().getName())
                            + names.getString(s.getSyntheticMethod().getDesc()));
                }
            }
            if (level == Header.GONE) return null;
            KtCallable c = new KtCallable(KtCallable.Kind.PROPERTY, names.getString(p.getName()), file, owner);
            Map<Integer, String> scope = parameters(p.getTypeParameterList(), outer, c.typeParameters);
            c.type = type(ProtoTypeTableUtilKt.returnType(p, table), scope);
            receiver(c, ProtoTypeTableUtilKt.receiverType(p, table), p.getTypeParameterList(), scope);
            c.mutable = Flags.IS_VAR.get(p.getFlags());
            c.isConst = Flags.IS_CONST.get(p.getFlags());
            modifiers(c, p.getFlags(), level);
            return c;
        }

        private void receiver(KtCallable c, @Nullable ProtoBuf.Type type,
                              List<ProtoBuf.TypeParameter> parameters, Map<Integer, String> scope) {
            if (type == null) return;
            c.receiver = type(type, scope);
            String name = Types.erasure(KotlinTypes.stripNullable(c.receiver));
            for (ProtoBuf.TypeParameter p : parameters) {
                if (!names.getString(p.getName()).equals(name)) continue;
                List<ProtoBuf.Type> bounds = ProtoTypeTableUtilKt.upperBounds(p, table);
                if (!bounds.isEmpty()) c.receiverBound = type(bounds.get(0), scope);
            }
        }

        List<Param> params(List<ProtoBuf.ValueParameter> list, Map<Integer, String> scope) {
            List<Param> out = new ArrayList<>(list.size());
            for (ProtoBuf.ValueParameter p : list) {
                Param param = new Param();
                param.name = names.getString(p.getName());
                ProtoBuf.Type element = ProtoTypeTableUtilKt.varargElementType(p, table);
                param.vararg = element != null;
                param.type = type(element != null ? element : ProtoTypeTableUtilKt.type(p, table), scope);
                param.hasDefault = Flags.DECLARES_DEFAULT_VALUE.get(p.getFlags());
                out.add(param);
            }
            return out;
        }

        /** The type parameters in scope by the number types refer to them with. */
        Map<Integer, String> parameters(List<ProtoBuf.TypeParameter> own, Map<Integer, String> outer,
                                        @Nullable List<String> out) {
            if (own.isEmpty()) return outer;
            Map<Integer, String> scope = new HashMap<>(outer);
            for (ProtoBuf.TypeParameter p : own) {
                String name = names.getString(p.getName());
                scope.put(p.getId(), name);
                if (out != null) out.add(name);
            }
            return scope;
        }

        /** The type as source would write it. */
        String type(ProtoBuf.Type t, Map<Integer, String> scope) {
            String nullable = t.getNullable() ? "?" : "";
            if (t.hasTypeParameter()) {
                String name = scope.get(t.getTypeParameter());
                return (name == null ? "Any" : name) + nullable;
            }
            if (t.hasTypeParameterName()) return names.getString(t.getTypeParameterName()) + nullable;
            if (!t.hasClassName() || names.isLocalClassName(t.getClassName())) return "Any" + nullable;
            String name = className(t.getClassName());
            List<String> args = new ArrayList<>();
            for (ProtoBuf.Type.Argument a : t.getArgumentList()) {
                ProtoBuf.Type.Argument.Projection projection = a.getProjection();
                ProtoBuf.Type type = ProtoTypeTableUtilKt.type(a, table);
                if (projection == ProtoBuf.Type.Argument.Projection.STAR || type == null) args.add("*");
                else if (projection == ProtoBuf.Type.Argument.Projection.IN) args.add("in " + type(type, scope));
                else if (projection == ProtoBuf.Type.Argument.Projection.OUT) args.add("out " + type(type, scope));
                else args.add(type(type, scope));
            }
            if (name.matches("kotlin\\.Function\\d+") && !args.isEmpty()) {
                String function = function(t, args);
                return nullable.isEmpty() ? function : "(" + function + ")?";
            }
            StringBuilder sb = new StringBuilder(simplified(name));
            for (int i = 0; i < args.size(); i++) sb.append(i == 0 ? "<" : ", ").append(args.get(i));
            if (!args.isEmpty()) sb.append('>');
            return sb.append(nullable).toString();
        }

        private String function(ProtoBuf.Type t, List<String> args) {
            boolean suspend = Flags.SUSPEND_TYPE.get(t.getFlags());
            String result = args.remove(args.size() - 1);
            if (suspend && !args.isEmpty()) {
                // suspend () -> T is kept as (Continuation<T>) -> Any?.
                List<String> continued = Types.typeArguments(args.remove(args.size() - 1));
                if (!continued.isEmpty()) result = continued.get(0);
            }
            boolean extension = false;
            for (ProtoBuf.Annotation a : t.getExtension(JvmProtoBuf.typeAnnotation)) {
                if (names.getQualifiedClassName(a.getId()).equals("kotlin/ExtensionFunctionType")) extension = true;
            }
            StringBuilder sb = new StringBuilder(suspend ? "suspend " : "");
            if (extension && !args.isEmpty()) {
                String receiver = args.remove(0);
                sb.append(KotlinTypes.isFunctionType(receiver) ? "(" + receiver + ")" : receiver).append('.');
            }
            sb.append('(');
            for (int i = 0; i < args.size(); i++) sb.append(i == 0 ? "" : ", ").append(args.get(i));
            return sb.append(") -> ").append(result).toString();
        }

        /** Kotlin's own types go by their simple names, the way {@link KotlinStdLibrary} has them. */
        private static String simplified(String name) {
            if (!name.startsWith("kotlin.")) return name;
            String simple = Types.simpleName(name);
            if (!KotlinStdLibrary.isDefaultPackage(Types.packageOf(name))) return name;
            return KotlinStdLibrary.type(simple) != null || KotlinStdLibrary.aliasTarget(simple) != null
                    ? simple : name;
        }
    }
}
