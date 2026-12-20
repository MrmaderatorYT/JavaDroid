package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The classes nearly every program uses.
 *
 * <p>Two jobs. When several classes share a simple name, the one in this
 * list is ranked first — {@code java.util.List} ahead of {@code java.awt.List}.
 * And before any index of the platform has been built, this is what there is
 * to suggest at all.</p>
 */
final class KnownClasses {

    private static final String[] NAMES = {
            "java.lang.Object", "java.lang.String", "java.lang.StringBuilder", "java.lang.StringBuffer",
            "java.lang.Integer", "java.lang.Long", "java.lang.Double", "java.lang.Float",
            "java.lang.Boolean", "java.lang.Character", "java.lang.Byte", "java.lang.Short",
            "java.lang.Number", "java.lang.Math", "java.lang.System", "java.lang.Thread",
            "java.lang.Runnable", "java.lang.Class", "java.lang.Enum", "java.lang.Record",
            "java.lang.Iterable", "java.lang.Comparable", "java.lang.CharSequence",
            "java.lang.AutoCloseable", "java.lang.Cloneable", "java.lang.Void",
            "java.lang.Exception", "java.lang.RuntimeException", "java.lang.Throwable",
            "java.lang.Error", "java.lang.IllegalArgumentException",
            "java.lang.IllegalStateException", "java.lang.NullPointerException",
            "java.lang.UnsupportedOperationException", "java.lang.IndexOutOfBoundsException",
            "java.lang.ArithmeticException", "java.lang.ClassCastException",
            "java.lang.NumberFormatException", "java.lang.InterruptedException",
            "java.lang.Override", "java.lang.Deprecated", "java.lang.SuppressWarnings",
            "java.lang.FunctionalInterface", "java.lang.SafeVarargs",

            "java.util.List", "java.util.ArrayList", "java.util.LinkedList", "java.util.Map",
            "java.util.HashMap", "java.util.LinkedHashMap", "java.util.TreeMap", "java.util.Set",
            "java.util.HashSet", "java.util.LinkedHashSet", "java.util.TreeSet",
            "java.util.Collection", "java.util.Collections", "java.util.Arrays",
            "java.util.Iterator", "java.util.Queue", "java.util.Deque", "java.util.ArrayDeque",
            "java.util.PriorityQueue", "java.util.Stack", "java.util.Vector", "java.util.Optional",
            "java.util.Objects", "java.util.Scanner", "java.util.Random", "java.util.UUID",
            "java.util.Date", "java.util.Calendar", "java.util.Locale", "java.util.Comparator",
            "java.util.StringJoiner", "java.util.NoSuchElementException", "java.util.Map.Entry",

            "java.util.function.Function", "java.util.function.BiFunction",
            "java.util.function.Consumer", "java.util.function.BiConsumer",
            "java.util.function.Supplier", "java.util.function.Predicate",
            "java.util.function.UnaryOperator", "java.util.function.BinaryOperator",
            "java.util.stream.Stream", "java.util.stream.Collectors", "java.util.stream.IntStream",

            "java.util.concurrent.ExecutorService", "java.util.concurrent.Executors",
            "java.util.concurrent.Future", "java.util.concurrent.CompletableFuture",
            "java.util.concurrent.Callable", "java.util.concurrent.TimeUnit",
            "java.util.concurrent.ConcurrentHashMap", "java.util.concurrent.CountDownLatch",
            "java.util.concurrent.atomic.AtomicInteger", "java.util.concurrent.atomic.AtomicLong",
            "java.util.concurrent.atomic.AtomicBoolean", "java.util.concurrent.locks.ReentrantLock",

            "java.io.File", "java.io.IOException", "java.io.InputStream", "java.io.OutputStream",
            "java.io.FileInputStream", "java.io.FileOutputStream", "java.io.BufferedReader",
            "java.io.BufferedWriter", "java.io.FileReader", "java.io.FileWriter",
            "java.io.InputStreamReader", "java.io.OutputStreamWriter", "java.io.PrintStream",
            "java.io.PrintWriter", "java.io.Reader", "java.io.Writer", "java.io.Serializable",
            "java.io.ByteArrayInputStream", "java.io.ByteArrayOutputStream",
            "java.io.FileNotFoundException", "java.io.UncheckedIOException",
            "java.nio.file.Path", "java.nio.file.Paths", "java.nio.file.Files",
            "java.nio.charset.StandardCharsets", "java.nio.charset.Charset",

            "java.time.LocalDate", "java.time.LocalTime", "java.time.LocalDateTime",
            "java.time.Instant", "java.time.Duration", "java.time.Period",
            "java.time.ZonedDateTime", "java.time.ZoneId", "java.time.format.DateTimeFormatter",
            "java.math.BigDecimal", "java.math.BigInteger",
            "java.text.SimpleDateFormat", "java.text.DecimalFormat",
            "java.net.URL", "java.net.URI", "java.net.HttpURLConnection",
    };

    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(NAMES));

    /** What {@code new} most often means for an interface or abstract type. */
    private static final Map<String, String[]> IMPLEMENTATIONS = new HashMap<>();
    static {
        IMPLEMENTATIONS.put("java.util.List", new String[] {"java.util.ArrayList", "java.util.LinkedList"});
        IMPLEMENTATIONS.put("java.util.Collection", new String[] {"java.util.ArrayList", "java.util.HashSet"});
        IMPLEMENTATIONS.put("java.lang.Iterable", new String[] {"java.util.ArrayList"});
        IMPLEMENTATIONS.put("java.util.Map", new String[] {"java.util.HashMap", "java.util.LinkedHashMap",
                "java.util.TreeMap"});
        IMPLEMENTATIONS.put("java.util.Set", new String[] {"java.util.HashSet", "java.util.LinkedHashSet",
                "java.util.TreeSet"});
        IMPLEMENTATIONS.put("java.util.Queue", new String[] {"java.util.ArrayDeque", "java.util.LinkedList",
                "java.util.PriorityQueue"});
        IMPLEMENTATIONS.put("java.util.Deque", new String[] {"java.util.ArrayDeque", "java.util.LinkedList"});
        IMPLEMENTATIONS.put("java.lang.CharSequence", new String[] {"java.lang.StringBuilder"});
        IMPLEMENTATIONS.put("java.util.concurrent.ConcurrentMap",
                new String[] {"java.util.concurrent.ConcurrentHashMap"});
    }

    private KnownClasses() {}

    @NonNull
    static String[] all() {
        return NAMES;
    }

    static boolean isCommon(@NonNull String qualifiedName) {
        return COMMON.contains(qualifiedName);
    }

    @NonNull
    static String[] implementationsOf(@NonNull String qualifiedName) {
        String[] known = IMPLEMENTATIONS.get(qualifiedName);
        return known == null ? new String[0] : known;
    }
}
