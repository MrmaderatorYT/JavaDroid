package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;

import java.util.List;

/**
 * What Groovy adds to the Java library, and the everyday part of Scala's own.
 *
 * <p>Written as Java declarations, because {@link SourceParser} already reads
 * those. Three result names mean something: {@code R} is whatever the function
 * passed in returns, {@code RE} an element of that, and {@code Z} the type of
 * the first argument. A field stands for a member without parentheses.</p>
 */
final class ScriptLibrary {

    private ScriptLibrary() {}

    /** Mixed into every object, iterable, map and so on by {@link ScriptTyper}; never offered as classes. */
    private static final String GROOVY = "package gdk;\n"
            + "import java.util.*; import java.io.*; import groovy.lang.*;\n"
            + "class AnyObject {\n"
            + "  Object with(Closure body); Object tap(Closure body); boolean is(Object other); String dump(); String inspect();\n"
            + "  boolean asBoolean(); Object asType(Class type); MetaClass metaClass; Map properties;\n"
            + "  List<MetaMethod> respondsTo(String name); Object invokeMethod(String name, Object args);\n"
            + "  void println(Object value); void print(Object value); Iterator iterator(); void sleep(long millis);\n"
            + "}\n"
            + "class AnyIterable<T> {\n"
            + "  Iterable<T> each(Closure body); Iterable<T> eachWithIndex(Closure body); List<R> collect(Closure body);\n"
            + "  List<T> findAll(Closure test); T find(Closure test); boolean any(Closure test); boolean every(Closure test);\n"
            + "  int findIndexOf(Closure test); List<R> collectMany(Closure body); Map<R, List<T>> groupBy(Closure key);\n"
            + "  Map<R, Integer> countBy(Closure key); Map collectEntries(Closure body); Z inject(Object start, Closure body);\n"
            + "  T sum(); R sum(Closure body); T max(); T max(Closure key); T min(); T min(Closure key); int count(Closure test);\n"
            + "  String join(String separator); List<T> sort(); List<T> sort(Closure key); List<T> toSorted();\n"
            + "  List<T> unique(); List<T> unique(Closure key); List<T> toUnique(); List<T> reverse(); T first(); T last(); T head();\n"
            + "  List<T> tail(); List<T> init(); List<T> take(int count); List<T> drop(int count); List<T> takeRight(int count);\n"
            + "  List<T> dropRight(int count); List<T> takeWhile(Closure test); List<T> dropWhile(Closure test);\n"
            + "  List<List<T>> collate(int size); List flatten(); List<T> plus(Iterable<T> other); List<T> minus(Iterable<T> other);\n"
            + "  List<T> intersect(Iterable<T> other); boolean disjoint(Iterable<T> other); List<List<T>> split(Closure test);\n"
            + "  List<T> grep(Object filter); List<T> toList(); Set<T> toSet(); List<T> asImmutable(); List<T> withDefault(Closure value);\n"
            + "  List<List> transpose(); List<List<T>> combinations(); Map<T, Integer> indexed(); void swap(int a, int b);\n"
            + "  int size(); List<T> push(T item); T pop(); T getAt(int index); void putAt(int index, T value); void leftShift(T item);\n"
            + "}\n"
            + "class AnyMap<K, V> {\n"
            + "  Map<K, V> each(Closure body); Map<K, V> eachWithIndex(Closure body); List<R> collect(Closure body);\n"
            + "  Map collectEntries(Closure body); Map<K, V> findAll(Closure test); Map.Entry<K, V> find(Closure test);\n"
            + "  boolean any(Closure test); boolean every(Closure test); int count(Closure test); Map<R, Map<K, V>> groupBy(Closure key);\n"
            + "  Z inject(Object start, Closure body); Map<K, V> sort(); Map<K, V> sort(Closure key); Map<K, V> subMap(Collection<K> keys);\n"
            + "  Map<K, V> plus(Map<K, V> other); Map<K, V> minus(Map<K, V> other); Map.Entry<K, V> max(Closure key);\n"
            + "  Map.Entry<K, V> min(Closure key); R sum(Closure body); Map<K, V> withDefault(Closure value); V get(K key, V fallback);\n"
            + "  List<R> collectMany(Closure body); Map<K, V> take(int count); Map<K, V> drop(int count); Map<K, V> asImmutable();\n"
            + "}\n"
            + "class AnyText {\n"
            + "  int toInteger(); long toLong(); double toDouble(); float toFloat(); BigDecimal toBigDecimal(); BigInteger toBigInteger();\n"
            + "  boolean toBoolean(); boolean isInteger(); boolean isNumber(); boolean isLong(); boolean isDouble();\n"
            + "  String capitalize(); String uncapitalize(); String reverse(); String center(int width); String padLeft(int width);\n"
            + "  String padLeft(int width, String with); String padRight(int width); String padRight(int width, String with);\n"
            + "  List<String> readLines(); void eachLine(Closure body); List<String> tokenize(); List<String> tokenize(String separators);\n"
            + "  String[] split(); List<String> toList(); Set<String> toSet(); String each(Closure body); List<R> collect(Closure body);\n"
            + "  String find(String pattern); List<String> findAll(String pattern); String eachMatch(String pattern, Closure body);\n"
            + "  String take(int count); String drop(int count); String takeWhile(Closure test); String stripIndent(); String stripMargin();\n"
            + "  String minus(Object part); String multiply(int times); String next(); String previous(); int count(String part); int size();\n"
            + "  Process execute(); URL toURL(); URI toURI(); String replaceAll(String pattern, Closure body); String normalize();\n"
            + "  String denormalize(); boolean matches(String pattern); String expand(int tab); List<String> getChars();\n"
            + "}\n"
            + "class AnyNumber {\n"
            + "  void times(Closure body); void upto(Number end, Closure body); void downto(Number end, Closure body);\n"
            + "  void step(Number end, Number step, Closure body); Number abs(); Number power(Number exponent); Number plus(Number other);\n"
            + "  Number minus(Number other); Number multiply(Number other); Number div(Number other); Number intdiv(Number other);\n"
            + "  Number mod(Number other); int toInteger(); long toLong(); double toDouble(); BigDecimal toBigDecimal(); Number round();\n"
            + "  Number next(); Number previous();\n"
            + "}\n"
            + "class AnyFile {\n"
            + "  String text; String getText(String encoding); List<String> readLines(); void eachLine(Closure body); byte[] bytes;\n"
            + "  void write(String text); void append(Object text); void eachFile(Closure body); void eachFileRecurse(Closure body);\n"
            + "  void eachFileMatch(Object pattern, Closure body); void eachDir(Closure body); void withWriter(Closure body);\n"
            + "  void withReader(Closure body); void withPrintWriter(Closure body); void withInputStream(Closure body);\n"
            + "  void withOutputStream(Closure body); void splitEachLine(String separator, Closure body); boolean deleteDir();\n"
            + "  BufferedReader newReader(); BufferedWriter newWriter(); PrintWriter newPrintWriter(); InputStream newInputStream();\n"
            + "  OutputStream newOutputStream(); void traverse(Closure body); void leftShift(Object text); long size();\n"
            + "}\n"
            + "class AnyStream {\n"
            + "  String text; List<String> readLines(); void eachLine(Closure body); byte[] bytes; void withCloseable(Closure body);\n"
            + "}\n"
            + "class AnyClosure {\n"
            + "  Object call(Object... args); Closure curry(Object... args); Closure rcurry(Object... args); Closure memoize();\n"
            + "  Object delegate; Object owner; int resolveStrategy; int maximumNumberOfParameters; Class[] parameterTypes; Closure trampoline();\n"
            + "}\n";

    private static final String SEQ =
            "  void foreach(Function1<A, Unit> f); Seq<R> map(Function1<A, B> f); Seq<RE> flatMap(Function1<A, B> f);\n"
            + "  Seq<A> filter(Function1<A, Boolean> p); Seq<A> filterNot(Function1<A, Boolean> p); Seq<R> collect(PartialFunction<A, B> pf);\n"
            + "  Option<A> find(Function1<A, Boolean> p); boolean exists(Function1<A, Boolean> p); boolean forall(Function1<A, Boolean> p);\n"
            + "  int count(Function1<A, Boolean> p); Z foldLeft(B start); Z foldRight(B start); Z fold(B start);\n"
            + "  A reduce(Function2<A, A, A> op); A reduceLeft(Function2<A, A, A> op); Option<A> reduceOption(Function2<A, A, A> op);\n"
            + "  Map<R, Seq<A>> groupBy(Function1<A, K> f); Map<R, Seq<B>> groupMap(Function1<A, K> key);\n"
            + "  Tuple2<Seq<A>, Seq<A>> partition(Function1<A, Boolean> p); Tuple2<Seq<A>, Seq<A>> span(Function1<A, Boolean> p);\n"
            + "  Tuple2<Seq<A>, Seq<A>> splitAt(int n); Seq<A> take(int n); Seq<A> drop(int n); Seq<A> takeRight(int n); Seq<A> dropRight(int n);\n"
            + "  Seq<A> takeWhile(Function1<A, Boolean> p); Seq<A> dropWhile(Function1<A, Boolean> p); Seq<A> slice(int from, int until);\n"
            + "  A head; A last; Seq<A> tail; Seq<A> init; Option<A> headOption; Option<A> lastOption; boolean isEmpty; boolean nonEmpty;\n"
            + "  int size; int length; Seq<A> reverse; Seq<A> distinct; Seq<A> distinctBy(Function1<A, B> f); A sum; A product; A max; A min;\n"
            + "  A maxBy(Function1<A, B> f); A minBy(Function1<A, B> f); Option<A> maxOption; Option<A> minOption;\n"
            + "  Seq<A> sorted; Seq<A> sortBy(Function1<A, B> f); Seq<A> sortWith(Function2<A, A, Boolean> lt);\n"
            + "  Seq<Tuple2<A, B>> zip(Seq<B> that); Seq<Tuple2<A, Int>> zipWithIndex; Seq<A> flatten; Seq<Seq<A>> transpose;\n"
            + "  Iterator<Seq<A>> grouped(int size); Iterator<Seq<A>> sliding(int size); Seq<A> scanLeft(B start);\n"
            + "  boolean contains(A elem); int indexOf(A elem); int indexWhere(Function1<A, Boolean> p); Option<Int> lift(int n); A apply(int n);\n"
            + "  Seq<A> updated(int index, A elem); Seq<A> prepended(A elem); Seq<A> appended(A elem); Seq<A> concat(Seq<A> that);\n"
            + "  Seq<A> prependedAll(Seq<A> that); Seq<A> appendedAll(Seq<A> that); Seq<A> diff(Seq<A> that); Seq<A> intersect(Seq<A> that);\n"
            + "  Seq<A> padTo(int length, A elem); Seq<A> patch(int from, Seq<A> other, int replaced); Range indices;\n"
            + "  String mkString(String separator); String mkString(String start, String separator, String end); String mkString;\n"
            + "  List<A> toList; Vector<A> toVector; Set<A> toSet; Seq<A> toSeq; Map toMap; A[] toArray; Iterator<A> iterator; Seq<A> view;\n"
            + "  boolean startsWith(Seq<A> that); boolean endsWith(Seq<A> that); Seq<A> tapEach(Function1<A, Unit> f); Seq<Seq<A>> permutations;\n"
            + "  Seq<Seq<A>> combinations(int n);\n";

    private static String seq(String name, String extra) {
        String body = SEQ;
        if (!name.equals("Seq")) {
            // A list's map is a list: the shape is kept, except where the text says otherwise.
            body = body.replace("Seq<A> toSeq", "@@").replace("(Seq<", "(##<").replace(", Seq<A> other", ", ##<A> other")
                    .replace("Seq<", name + "<").replace("@@", "Seq<A> toSeq").replace("##<", "Seq<");
        }
        return "class " + name + "<A> {\n" + body + extra + "}\n";
    }

    private static final String SCALA = "package scala;\n"
            + seq("Seq", "") + seq("List", "")
            + seq("Vector", "") + seq("IndexedSeq", "") + seq("LazyList", "  LazyList<A> force;\n") + seq("Iterable", "")
            + seq("Iterator", "  boolean hasNext; A next();\n") + seq("Array", "")
            + seq("Set", "  boolean subsetOf(Set<A> that); Set<A> union(Set<A> that); Set<A> incl(A elem); Set<A> excl(A elem);\n")
            + seq("ListBuffer", "  ListBuffer<A> append(A elem); ListBuffer<A> addOne(A elem); ListBuffer<A> prepend(A elem); A remove(int n);"
                    + " void clear(); List<A> result();\n")
            + seq("ArrayBuffer", "  ArrayBuffer<A> append(A elem); ArrayBuffer<A> addOne(A elem); ArrayBuffer<A> prepend(A elem);"
                    + " A remove(int n); void clear(); void insert(int n, A elem);\n")
            + "class Range extends IndexedSeq<Int> { Range by(int step); int start; int end; int step; Range inclusive; }\n"
            + "class Map<K, V> {\n"
            + "  Option<V> get(K key); V getOrElse(K key, V fallback); V apply(K key); boolean contains(K key); boolean isDefinedAt(K key);\n"
            + "  Map<K, V> updated(K key, V value); Map<K, V> removed(K key); Map<K, V> concat(Map<K, V> that); Iterable<K> keys;\n"
            + "  Set<K> keySet; Iterable<V> values; Iterator<K> keysIterator; Iterator<V> valuesIterator;\n"
            + "  void foreach(Function1<Tuple2<K, V>, Unit> f); Seq<R> map(Function1<Tuple2<K, V>, B> f);\n"
            + "  Seq<RE> flatMap(Function1<Tuple2<K, V>, B> f); Map<K, V> filter(Function1<Tuple2<K, V>, Boolean> p);\n"
            + "  Map<K, V> filterNot(Function1<Tuple2<K, V>, Boolean> p); Option<Tuple2<K, V>> find(Function1<Tuple2<K, V>, Boolean> p);\n"
            + "  boolean exists(Function1<Tuple2<K, V>, Boolean> p); boolean forall(Function1<Tuple2<K, V>, Boolean> p);\n"
            + "  int count(Function1<Tuple2<K, V>, Boolean> p); Z foldLeft(B start); Map<K, V> withDefaultValue(V value);\n"
            + "  Tuple2<K, V> head; Tuple2<K, V> last; Map<K, V> tail; Option<Tuple2<K, V>> headOption; int size; boolean isEmpty; boolean nonEmpty;\n"
            + "  Map<R, Map<K, V>> groupBy(Function1<Tuple2<K, V>, B> f); Tuple2<Map<K, V>, Map<K, V>> partition(Function1<Tuple2<K, V>, Boolean> p);\n"
            + "  Tuple2<K, V> maxBy(Function1<Tuple2<K, V>, B> f); Tuple2<K, V> minBy(Function1<Tuple2<K, V>, B> f);\n"
            + "  List<Tuple2<K, V>> toList; Seq<Tuple2<K, V>> toSeq; Vector<Tuple2<K, V>> toVector; Set<Tuple2<K, V>> toSet;\n"
            + "  Map<K, V> view; Map<K, V> toMap; String mkString(String separator); Iterator<Tuple2<K, V>> iterator; Map<K, V> take(int n); Map<K, V> drop(int n);\n"
            + "}\n"
            + "class Option<A> {\n"
            + "  A get; A getOrElse(A fallback); Option<A> orElse(Option<A> other); boolean isDefined; boolean isEmpty; boolean nonEmpty;\n"
            + "  Option<R> map(Function1<A, B> f); Option<RE> flatMap(Function1<A, Option<B>> f); Option<A> filter(Function1<A, Boolean> p);\n"
            + "  Option<A> filterNot(Function1<A, Boolean> p); void foreach(Function1<A, Unit> f); boolean exists(Function1<A, Boolean> p);\n"
            + "  boolean forall(Function1<A, Boolean> p); boolean contains(A elem); Z fold(B ifEmpty); List<A> toList; A orNull;\n"
            + "  Option<R> collect(PartialFunction<A, B> pf); Option<Tuple2<A, B>> zip(Option<B> that); Either<X, A> toRight(X left); Iterator<A> iterator;\n"
            + "}\n"
            + "class Some<A> extends Option<A> { A value; }\n"
            + "class Either<L, A> {\n"
            + "  Either<L, R> map(Function1<A, B> f); Either<L, RE> flatMap(Function1<A, Either<L, B>> f); A getOrElse(A fallback);\n"
            + "  boolean isLeft; boolean isRight; Option<A> toOption; Either<A, L> swap; Z fold(Function1<L, C> left, Function1<A, C> right);\n"
            + "  void foreach(Function1<A, Unit> f); boolean exists(Function1<A, Boolean> p); Either<L, A> orElse(Either<L, A> other);\n"
            + "}\n"
            + "class Try<A> {\n"
            + "  A get; A getOrElse(A fallback); boolean isSuccess; boolean isFailure; Try<R> map(Function1<A, B> f);\n"
            + "  Try<RE> flatMap(Function1<A, Try<B>> f); Try<A> recover(PartialFunction<Throwable, A> pf); Try<A> recoverWith(PartialFunction<Throwable, Try<A>> pf);\n"
            + "  Option<A> toOption; Either<Throwable, A> toEither; void foreach(Function1<A, Unit> f); Try<A> orElse(Try<A> other);\n"
            + "  Try<A> filter(Function1<A, Boolean> p); Try<Throwable> failed; Z fold(Function1<Throwable, B> failure, Function1<A, B> success);\n"
            + "}\n"
            + "class Future<A> {\n"
            + "  Future<R> map(Function1<A, B> f); Future<RE> flatMap(Function1<A, Future<B>> f); Future<A> filter(Function1<A, Boolean> p);\n"
            + "  void foreach(Function1<A, Unit> f); void onComplete(Function1<Try<A>, Unit> f); Future<A> recover(PartialFunction<Throwable, A> pf);\n"
            + "  Future<A> recoverWith(PartialFunction<Throwable, Future<A>> pf); Future<Tuple2<A, B>> zip(Future<B> that); boolean isCompleted;\n"
            + "  Option<Try<A>> value; Future<A> andThen(PartialFunction<Try<A>, B> pf);\n"
            + "}\n"
            + "class Tuple2<A, B> { A _1; B _2; Tuple2<B, A> swap; }\n"
            + "class Tuple3<A, B, C> { A _1; B _2; C _3; }\n"
            + "class Function1<A, B> { B apply(A value); Function1<A, C> andThen(Function1<B, C> next); Function1<C, B> compose(Function1<C, A> first); }\n"
            + "class Function2<A, B, C> { C apply(A a, B b); Function1<A, Function1<B, C>> curried; Function1<Tuple2<A, B>, C> tupled; }\n"
            + "class Function0<A> { A apply(); }\n"
            + "class PartialFunction<A, B> extends Function1<A, B> { boolean isDefinedAt(A value); Function1<A, Option<B>> lift; }\n"
            + "class Number_ { Int toInt; Long toLong; Double toDouble; Float toFloat; Byte toByte; Short toShort; Char toChar; }\n"
            + "class Int extends Number_ {\n"
            + "  Range to(Int end); Range until(Int end); Int max(Int other); Int min(Int other); Int abs; Int sign; String toBinaryString; String toHexString;\n"
            + "  Boolean isValidInt;\n"
            + "}\n"
            + "class Long extends Number_ { Long max(Long other); Long min(Long other); Long abs; Seq<Long> to(Long end); Seq<Long> until(Long end); }\n"
            + "class Double extends Number_ {\n"
            + "  Long round; Double ceil; Double floor; Double abs; Double max(Double other); Double min(Double other); Boolean isNaN; Boolean isInfinity;\n"
            + "}\n"
            + "class Float extends Number_ { Int round; Float abs; Float max(Float other); Float min(Float other); Boolean isNaN; }\n"
            + "class Short extends Number_ { Short abs; }\n"
            + "class Byte extends Number_ { Byte abs; }\n"
            + "class Char extends Number_ {\n"
            + "  Boolean isDigit; Boolean isLetter; Boolean isLetterOrDigit; Boolean isUpper; Boolean isLower; Boolean isWhitespace; Char toUpper; Char toLower;\n"
            + "  Int asDigit; Seq<Char> to(Char end);\n"
            + "}\n"
            + "class Boolean { }\n"
            + "class BigInt extends Number_ { BigInt pow(int exponent); BigInt mod(BigInt that); BigInt gcd(BigInt that); BigInt abs; boolean isProbablePrime(int certainty); }\n"
            + "class BigDecimal extends Number_ { BigDecimal pow(int exponent); BigDecimal abs; BigDecimal setScale(int scale); int scale; int precision; }\n"
            + "class Unit { }\n"
            + "class Nothing { }\n"
            + "class Any_ { Boolean isInstanceOf; Any asInstanceOf; int hashCode(); boolean equals(Any other); String toString(); }\n"
            + "class Any { }\n"
            + "class AnyRef { }\n"
            + "class Text_ extends Seq_Char {\n"
            + "  Int toInt; Long toLong; Double toDouble; Float toFloat; Boolean toBoolean; Option<Int> toIntOption; Option<Double> toDoubleOption;\n"
            + "  Option<Long> toLongOption; String capitalize; String stripMargin; String stripPrefix(String prefix); String stripSuffix(String suffix);\n"
            + "  Regex r; String[] split(Char separator); String format(Any... args); Iterator<String> linesIterator; String reverse; String take(int n);\n"
            + "  String drop(int n); String takeRight(int n); String dropRight(int n); String filter(Function1<Char, Boolean> p);\n"
            + "  String filterNot(Function1<Char, Boolean> p); String takeWhile(Function1<Char, Boolean> p); String dropWhile(Function1<Char, Boolean> p);\n"
            + "  String padTo(int length, Char with); Seq<R> map(Function1<Char, B> f); String sorted; String distinct; String slice(int from, int until);\n"
            + "}\n"
            + "class Regex {\n"
            + "  Iterator<String> findAllIn(String text); Option<String> findFirstIn(String text); String replaceAllIn(String text, String with);\n"
            + "  String replaceFirstIn(String text, String with); boolean matches(String text); String[] split(String text);\n"
            + "}\n";

    /** {@code Seq<Char>} for the things a string has as a sequence. */
    private static final String CHARS = "class Seq_Char extends Seq<Char> { }\n";

    private static List<TypeInfo> groovy;
    private static List<TypeInfo> scala;

    @NonNull
    static synchronized List<TypeInfo> types(boolean ofScala) {
        if (ofScala) {
            if (scala == null) scala = SourceParser.parse(SCALA + CHARS).types;
            return scala;
        }
        if (groovy == null) groovy = SourceParser.parse(GROOVY).types;
        return groovy;
    }

    /** Whether a class of the tables only stands for members mixed into others. */
    static boolean hidden(@NonNull TypeInfo type) {
        return type.packageName.equals("gdk") || type.simpleName.indexOf('_') >= 0;
    }

    /** Functions callable anywhere: name, parameters, result, and what is written for it when not a plain call. */
    static final String[][] GROOVY_FUNCTIONS = {
            {"println", "(Object value)", "void", "println $0"},
            {"print", "(Object value)", "void", "print $0"},
            {"printf", "(String format, Object... args)", "void", null},
            {"sprintf", "(String format, Object... args)", "String", null},
            {"sleep", "(long millis)", "void", null},
            {"use", "(Class category, Closure body)", "Object", "use($1) {\n    $0\n}"},
            {"evaluate", "(String script)", "Object", null},
    };

    static final String[][] SCALA_FUNCTIONS = {
            {"println", "(x: Any)", "Unit", null},
            {"print", "(x: Any)", "Unit", null},
            {"printf", "(text: String, xs: Any*)", "Unit", null},
            {"require", "(condition: Boolean, message: => Any)", "Unit", null},
            {"assert", "(assertion: Boolean, message: => Any)", "Unit", null},
            {"assume", "(assumption: Boolean)", "Unit", null},
            {"identity", "(x: A)", "A", null},
            {"implicitly", "[T]", "T", "implicitly[$0]"},
            {"summon", "[T]", "T", "summon[$0]"},
            {"locally", "(x: A)", "A", null},
            {"None", "", "Option[Nothing]", "None$0"},
            {"Nil", "", "List[Nothing]", "Nil$0"},
            {"Right", "(value: A)", "Either[Nothing, A]", null},
            {"Left", "(value: L)", "Either[L, Nothing]", null},
            {"classOf", "[T]", "Class[T]", "classOf[$0]"},
    };

    /** Members of the objects behind the collection classes: {@code List.fill(3)(0)}. */
    static final String[][] SCALA_FACTORIES = {
            {"apply", "(elems: A*)", null}, {"empty", "[A]", "empty[$0]"}, {"fill", "(n: Int)(elem: => A)", "fill($1)($0)"},
            {"tabulate", "(n: Int)(f: Int => A)", "tabulate($1)($0)"}, {"range", "(start: Int, end: Int)", "range($1, $2)$0"},
            {"iterate", "(start: A, len: Int)(f: A => A)", "iterate($1, $2)($0)"}, {"from", "(it: IterableOnce[A])", null},
            {"concat", "(xss: Iterable[A]*)", null},
    };

    static final String[] SCALA_COLLECTIONS = {"List", "Seq", "Vector", "IndexedSeq", "Array", "Set", "LazyList", "Iterator",
            "Iterable", "ListBuffer", "ArrayBuffer"};
}
