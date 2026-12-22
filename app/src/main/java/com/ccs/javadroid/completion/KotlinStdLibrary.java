package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;
import com.ccs.javadroid.completion.KotlinSourceParser.KtFile;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kotlin's own types, as far as completion needs to know them.
 *
 * <p>The standard library cannot be read from a jar the way Java classes are:
 * most of what makes a {@code List} useful — {@code map}, {@code filter},
 * {@code first} — is not in the class at all but in extension functions
 * compiled into facade classes, with the types that matter stored in metadata.
 * So the part of the library people actually type is written out here, as
 * Kotlin declarations, and read by the same parser as the user's code. An
 * extension is simply declared as a member of the type it extends, which is
 * how it looks from the caller's side anyway.</p>
 *
 * <p>The list is curated, not complete: the built-in types, the collections,
 * and the functions that turn up in everyday code.</p>
 */
final class KotlinStdLibrary {

    /** Members every value has: the scope functions, with {@code T} the receiver's own type. */
    static final String SCOPE_CLASS = "__Scope";

    private static final String SOURCE = """
            package kotlin

            open class Any {
                open fun equals(other: Any?): Boolean
                open fun hashCode(): Int
                open fun toString(): String
            }
            class __Scope<T> {
                fun <R> let(block: (T) -> R): R
                fun also(block: (T) -> Unit): T
                fun apply(block: T.() -> Unit): T
                fun <R> run(block: T.() -> R): R
                fun takeIf(predicate: (T) -> Boolean): T?
                fun takeUnless(predicate: (T) -> Boolean): T?
                infix fun <B> to(that: B): Pair<T, B>
            }
            object Unit
            class Nothing
            interface Comparable<in T> {
                operator fun compareTo(other: T): Int
                fun coerceAtLeast(minimumValue: T): T
                fun coerceAtMost(maximumValue: T): T
                fun coerceIn(minimumValue: T, maximumValue: T): T
            }
            interface CharSequence {
                val length: Int
                val indices: IntRange
                val lastIndex: Int
                operator fun get(index: Int): Char
                operator fun iterator(): Iterator<Char>
                fun isEmpty(): Boolean
                fun isNotEmpty(): Boolean
                fun isBlank(): Boolean
                fun isNotBlank(): Boolean
                fun isNullOrEmpty(): Boolean
                fun isNullOrBlank(): Boolean
                fun first(): Char
                fun last(): Char
                fun firstOrNull(): Char?
                fun lastOrNull(): Char?
                fun contains(other: CharSequence, ignoreCase: Boolean = false): Boolean
                fun startsWith(prefix: CharSequence, ignoreCase: Boolean = false): Boolean
                fun endsWith(suffix: CharSequence, ignoreCase: Boolean = false): Boolean
                fun indexOf(string: String, startIndex: Int = 0): Int
                fun lastIndexOf(string: String): Int
                fun split(vararg delimiters: String): List<String>
                fun lines(): List<String>
                fun count(): Int
                fun count(predicate: (Char) -> Boolean): Int
                fun any(predicate: (Char) -> Boolean): Boolean
                fun all(predicate: (Char) -> Boolean): Boolean
                fun none(predicate: (Char) -> Boolean): Boolean
                fun forEach(action: (Char) -> Unit)
                fun forEachIndexed(action: (index: Int, Char) -> Unit)
                fun toList(): List<Char>
                fun subSequence(startIndex: Int, endIndex: Int): CharSequence
            }
            class String : CharSequence, Comparable<String> {
                fun substring(startIndex: Int): String
                fun substring(startIndex: Int, endIndex: Int): String
                fun substringBefore(delimiter: String): String
                fun substringAfter(delimiter: String): String
                fun substringBeforeLast(delimiter: String): String
                fun substringAfterLast(delimiter: String): String
                fun uppercase(): String
                fun lowercase(): String
                fun trim(): String
                fun trimStart(): String
                fun trimEnd(): String
                fun trimIndent(): String
                fun trimMargin(): String
                fun replace(oldValue: String, newValue: String): String
                fun replaceFirst(oldValue: String, newValue: String): String
                fun replaceFirstChar(transform: (Char) -> CharSequence): String
                fun repeat(n: Int): String
                fun reversed(): String
                fun padStart(length: Int, padChar: Char = ' '): String
                fun padEnd(length: Int, padChar: Char = ' '): String
                fun removePrefix(prefix: CharSequence): String
                fun removeSuffix(suffix: CharSequence): String
                fun removeSurrounding(delimiter: CharSequence): String
                fun take(n: Int): String
                fun takeLast(n: Int): String
                fun drop(n: Int): String
                fun dropLast(n: Int): String
                fun filter(predicate: (Char) -> Boolean): String
                fun <R> map(transform: (Char) -> R): List<R>
                fun format(vararg args: Any?): String
                fun toInt(): Int
                fun toIntOrNull(): Int?
                fun toLong(): Long
                fun toLongOrNull(): Long?
                fun toDouble(): Double
                fun toDoubleOrNull(): Double?
                fun toFloat(): Float
                fun toFloatOrNull(): Float?
                fun toBoolean(): Boolean
                fun toCharArray(): CharArray
                fun toByteArray(): ByteArray
                fun toRegex(): Regex
                fun matches(regex: Regex): Boolean
                fun equals(other: String?, ignoreCase: Boolean): Boolean
                fun compareTo(other: String, ignoreCase: Boolean): Int
                fun orEmpty(): String
                fun ifEmpty(defaultValue: () -> String): String
                fun ifBlank(defaultValue: () -> String): String
            }
            abstract class Number {
                fun toInt(): Int
                fun toLong(): Long
                fun toDouble(): Double
                fun toFloat(): Float
                fun toShort(): Short
                fun toByte(): Byte
            }
            class Int : Number, Comparable<Int> {
                val absoluteValue: Int
                infix fun until(to: Int): IntRange
                infix fun downTo(to: Int): IntProgression
                infix fun shl(bitCount: Int): Int
                infix fun shr(bitCount: Int): Int
                infix fun and(other: Int): Int
                infix fun or(other: Int): Int
                infix fun xor(other: Int): Int
                fun inv(): Int
                fun toChar(): Char
                fun toString(radix: Int): String
                companion object {
                    const val MAX_VALUE: Int
                    const val MIN_VALUE: Int
                }
            }
            class Long : Number, Comparable<Long> {
                val absoluteValue: Long
                infix fun until(to: Long): LongRange
                infix fun shl(bitCount: Int): Long
                infix fun shr(bitCount: Int): Long
                infix fun and(other: Long): Long
                infix fun or(other: Long): Long
                fun toString(radix: Int): String
                companion object {
                    const val MAX_VALUE: Long
                    const val MIN_VALUE: Long
                }
            }
            class Double : Number, Comparable<Double> {
                val absoluteValue: Double
                fun isNaN(): Boolean
                fun isInfinite(): Boolean
                fun isFinite(): Boolean
                fun roundToInt(): Int
                fun roundToLong(): Long
                fun pow(x: Double): Double
                companion object {
                    const val MAX_VALUE: Double
                    const val MIN_VALUE: Double
                    const val NaN: Double
                    const val POSITIVE_INFINITY: Double
                    const val NEGATIVE_INFINITY: Double
                }
            }
            class Float : Number, Comparable<Float> {
                val absoluteValue: Float
                fun isNaN(): Boolean
                fun isInfinite(): Boolean
                fun roundToInt(): Int
                fun pow(x: Float): Float
                companion object {
                    const val MAX_VALUE: Float
                    const val MIN_VALUE: Float
                }
            }
            class Short : Number, Comparable<Short>
            class Byte : Number, Comparable<Byte>
            class Boolean : Comparable<Boolean> {
                operator fun not(): Boolean
                infix fun and(other: Boolean): Boolean
                infix fun or(other: Boolean): Boolean
                infix fun xor(other: Boolean): Boolean
            }
            class Char : Comparable<Char> {
                val code: Int
                fun isDigit(): Boolean
                fun isLetter(): Boolean
                fun isLetterOrDigit(): Boolean
                fun isWhitespace(): Boolean
                fun isUpperCase(): Boolean
                fun isLowerCase(): Boolean
                fun uppercaseChar(): Char
                fun lowercaseChar(): Char
                fun uppercase(): String
                fun lowercase(): String
                fun digitToInt(): Int
                fun digitToIntOrNull(): Int?
            }
            interface Iterator<out T> {
                operator fun next(): T
                operator fun hasNext(): Boolean
            }
            interface Iterable<out T> {
                operator fun iterator(): Iterator<T>
                fun forEach(action: (T) -> Unit)
                fun forEachIndexed(action: (index: Int, T) -> Unit)
                fun onEach(action: (T) -> Unit): Iterable<T>
                fun <R> map(transform: (T) -> R): List<R>
                fun <R> mapIndexed(transform: (index: Int, T) -> R): List<R>
                fun <R> mapNotNull(transform: (T) -> R?): List<R>
                fun <R> flatMap(transform: (T) -> Iterable<R>): List<R>
                fun filter(predicate: (T) -> Boolean): List<T>
                fun filterNot(predicate: (T) -> Boolean): List<T>
                fun filterIndexed(predicate: (index: Int, T) -> Boolean): List<T>
                fun filterNotNull(): List<T>
                fun <R> filterIsInstance(): List<R>
                fun first(): T
                fun first(predicate: (T) -> Boolean): T
                fun firstOrNull(): T?
                fun firstOrNull(predicate: (T) -> Boolean): T?
                fun last(): T
                fun last(predicate: (T) -> Boolean): T
                fun lastOrNull(): T?
                fun lastOrNull(predicate: (T) -> Boolean): T?
                fun single(): T
                fun singleOrNull(): T?
                fun find(predicate: (T) -> Boolean): T?
                fun findLast(predicate: (T) -> Boolean): T?
                fun any(): Boolean
                fun any(predicate: (T) -> Boolean): Boolean
                fun all(predicate: (T) -> Boolean): Boolean
                fun none(): Boolean
                fun none(predicate: (T) -> Boolean): Boolean
                fun count(): Int
                fun count(predicate: (T) -> Boolean): Int
                fun contains(element: T): Boolean
                fun indexOf(element: T): Int
                fun indexOfFirst(predicate: (T) -> Boolean): Int
                fun indexOfLast(predicate: (T) -> Boolean): Int
                fun elementAt(index: Int): T
                fun elementAtOrNull(index: Int): T?
                fun take(n: Int): List<T>
                fun takeWhile(predicate: (T) -> Boolean): List<T>
                fun drop(n: Int): List<T>
                fun dropWhile(predicate: (T) -> Boolean): List<T>
                fun sorted(): List<T>
                fun sortedDescending(): List<T>
                fun <R> sortedBy(selector: (T) -> R?): List<T>
                fun <R> sortedByDescending(selector: (T) -> R?): List<T>
                fun sortedWith(comparator: Comparator<T>): List<T>
                fun reversed(): List<T>
                fun shuffled(): List<T>
                fun distinct(): List<T>
                fun <K> distinctBy(selector: (T) -> K): List<T>
                fun <K> groupBy(keySelector: (T) -> K): Map<K, List<T>>
                fun <K> associateBy(keySelector: (T) -> K): Map<K, T>
                fun <V> associateWith(valueSelector: (T) -> V): Map<T, V>
                fun <K, V> associate(transform: (T) -> Pair<K, V>): Map<K, V>
                fun partition(predicate: (T) -> Boolean): Pair<List<T>, List<T>>
                fun <R> zip(other: Iterable<R>): List<Pair<T, R>>
                fun chunked(size: Int): List<List<T>>
                fun windowed(size: Int, step: Int = 1): List<List<T>>
                fun joinToString(separator: CharSequence = ", ", prefix: CharSequence = "", postfix: CharSequence = ""): String
                fun <R> fold(initial: R, operation: (acc: R, T) -> R): R
                fun reduce(operation: (acc: T, T) -> T): T
                fun sumOf(selector: (T) -> Int): Int
                fun sum(): T
                fun average(): Double
                fun max(): T
                fun maxOrNull(): T?
                fun min(): T
                fun minOrNull(): T?
                fun <R> maxBy(selector: (T) -> R): T
                fun <R> maxByOrNull(selector: (T) -> R): T?
                fun <R> minBy(selector: (T) -> R): T
                fun <R> minByOrNull(selector: (T) -> R): T?
                fun <R> maxOf(selector: (T) -> R): R
                fun <R> minOf(selector: (T) -> R): R
                fun toList(): List<T>
                fun toMutableList(): MutableList<T>
                fun toSet(): Set<T>
                fun toMutableSet(): MutableSet<T>
                fun toTypedArray(): Array<T>
                fun asSequence(): Sequence<T>
                fun withIndex(): Iterable<IndexedValue<T>>
                fun plus(element: T): List<T>
                fun minus(element: T): List<T>
            }
            interface Collection<out E> : Iterable<E> {
                val size: Int
                val indices: IntRange
                fun isEmpty(): Boolean
                fun isNotEmpty(): Boolean
                fun isNullOrEmpty(): Boolean
                fun containsAll(elements: Collection<E>): Boolean
                fun random(): E
                fun randomOrNull(): E?
                fun orEmpty(): Collection<E>
            }
            interface List<out E> : Collection<E> {
                val lastIndex: Int
                operator fun get(index: Int): E
                fun getOrNull(index: Int): E?
                fun getOrElse(index: Int, defaultValue: (Int) -> E): E
                fun subList(fromIndex: Int, toIndex: Int): List<E>
                fun lastIndexOf(element: E): Int
                fun takeLast(n: Int): List<E>
                fun dropLast(n: Int): List<E>
                fun asReversed(): List<E>
                fun binarySearch(element: E): Int
                fun orEmpty(): List<E>
            }
            interface MutableCollection<E> : Collection<E> {
                fun add(element: E): Boolean
                fun addAll(elements: Collection<E>): Boolean
                fun remove(element: E): Boolean
                fun removeAll(elements: Collection<E>): Boolean
                fun removeAll(predicate: (E) -> Boolean): Boolean
                fun removeIf(filter: (E) -> Boolean): Boolean
                fun retainAll(elements: Collection<E>): Boolean
                fun clear()
            }
            interface MutableList<E> : List<E>, MutableCollection<E> {
                fun add(index: Int, element: E)
                fun removeAt(index: Int): E
                fun removeFirst(): E
                fun removeLast(): E
                operator fun set(index: Int, element: E): E
                fun sort()
                fun sortDescending()
                fun <R> sortBy(selector: (E) -> R?)
                fun <R> sortByDescending(selector: (E) -> R?)
                fun sortWith(comparator: Comparator<E>)
                fun reverse()
                fun shuffle()
                fun fill(value: E)
            }
            interface Set<out E> : Collection<E> {
                fun union(other: Iterable<E>): Set<E>
                fun intersect(other: Iterable<E>): Set<E>
                fun subtract(other: Iterable<E>): Set<E>
            }
            interface MutableSet<E> : Set<E>, MutableCollection<E>
            interface Map<K, out V> {
                interface Entry<out K, out V> {
                    val key: K
                    val value: V
                    fun toPair(): Pair<K, V>
                }
                val size: Int
                val keys: Set<K>
                val values: Collection<V>
                val entries: Set<Map.Entry<K, V>>
                operator fun get(key: K): V?
                operator fun iterator(): Iterator<Map.Entry<K, V>>
                fun getValue(key: K): V
                fun getOrDefault(key: K, defaultValue: V): V
                fun getOrElse(key: K, defaultValue: () -> V): V
                fun containsKey(key: K): Boolean
                fun containsValue(value: V): Boolean
                fun isEmpty(): Boolean
                fun isNotEmpty(): Boolean
                fun isNullOrEmpty(): Boolean
                fun forEach(action: (Map.Entry<K, V>) -> Unit)
                fun <R> map(transform: (Map.Entry<K, V>) -> R): List<R>
                fun <R> mapValues(transform: (Map.Entry<K, V>) -> R): Map<K, R>
                fun <R> mapKeys(transform: (Map.Entry<K, V>) -> R): Map<R, V>
                fun filter(predicate: (Map.Entry<K, V>) -> Boolean): Map<K, V>
                fun filterKeys(predicate: (K) -> Boolean): Map<K, V>
                fun filterValues(predicate: (V) -> Boolean): Map<K, V>
                fun any(predicate: (Map.Entry<K, V>) -> Boolean): Boolean
                fun all(predicate: (Map.Entry<K, V>) -> Boolean): Boolean
                fun none(predicate: (Map.Entry<K, V>) -> Boolean): Boolean
                fun count(): Int
                fun toList(): List<Pair<K, V>>
                fun toMap(): Map<K, V>
                fun toMutableMap(): MutableMap<K, V>
                fun plus(pair: Pair<K, V>): Map<K, V>
                fun minus(key: K): Map<K, V>
                fun orEmpty(): Map<K, V>
            }
            interface MutableMap<K, V> : Map<K, V> {
                fun put(key: K, value: V): V?
                operator fun set(key: K, value: V)
                fun remove(key: K): V?
                fun putAll(from: Map<K, V>)
                fun putIfAbsent(key: K, value: V): V?
                fun getOrPut(key: K, defaultValue: () -> V): V
                fun clear()
            }
            interface Sequence<out T> {
                operator fun iterator(): Iterator<T>
                fun forEach(action: (T) -> Unit)
                fun onEach(action: (T) -> Unit): Sequence<T>
                fun <R> map(transform: (T) -> R): Sequence<R>
                fun <R> mapNotNull(transform: (T) -> R?): Sequence<R>
                fun <R> flatMap(transform: (T) -> Sequence<R>): Sequence<R>
                fun filter(predicate: (T) -> Boolean): Sequence<T>
                fun filterNot(predicate: (T) -> Boolean): Sequence<T>
                fun filterNotNull(): Sequence<T>
                fun take(n: Int): Sequence<T>
                fun takeWhile(predicate: (T) -> Boolean): Sequence<T>
                fun drop(n: Int): Sequence<T>
                fun distinct(): Sequence<T>
                fun sorted(): Sequence<T>
                fun <R> sortedBy(selector: (T) -> R?): Sequence<T>
                fun <R> zip(other: Sequence<R>): Sequence<Pair<T, R>>
                fun first(): T
                fun firstOrNull(): T?
                fun last(): T
                fun find(predicate: (T) -> Boolean): T?
                fun any(predicate: (T) -> Boolean): Boolean
                fun all(predicate: (T) -> Boolean): Boolean
                fun none(predicate: (T) -> Boolean): Boolean
                fun count(): Int
                fun sumOf(selector: (T) -> Int): Int
                fun <R> fold(initial: R, operation: (acc: R, T) -> R): R
                fun <K> groupBy(keySelector: (T) -> K): Map<K, List<T>>
                fun joinToString(separator: CharSequence = ", "): String
                fun toList(): List<T>
                fun toMutableList(): MutableList<T>
                fun toSet(): Set<T>
            }
            class Array<T>(size: Int, init: (Int) -> T) : Iterable<T> {
                val size: Int
                val indices: IntRange
                val lastIndex: Int
                operator fun get(index: Int): T
                operator fun set(index: Int, value: T)
                fun isEmpty(): Boolean
                fun isNotEmpty(): Boolean
                fun contentToString(): String
                fun copyOf(): Array<T>
                fun sort()
                fun fill(element: T)
            }
            class IntArray(size: Int) : Iterable<Int> {
                val size: Int
                val indices: IntRange
                val lastIndex: Int
                operator fun get(index: Int): Int
                operator fun set(index: Int, value: Int)
                fun isEmpty(): Boolean
                fun isNotEmpty(): Boolean
                fun contentToString(): String
                fun copyOf(): IntArray
                fun sort()
                fun fill(element: Int)
            }
            class LongArray(size: Int) : Iterable<Long> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Long
                operator fun set(index: Int, value: Long)
                fun contentToString(): String
            }
            class DoubleArray(size: Int) : Iterable<Double> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Double
                operator fun set(index: Int, value: Double)
                fun contentToString(): String
            }
            class FloatArray(size: Int) : Iterable<Float> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Float
                operator fun set(index: Int, value: Float)
            }
            class BooleanArray(size: Int) : Iterable<Boolean> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Boolean
                operator fun set(index: Int, value: Boolean)
            }
            class CharArray(size: Int) : Iterable<Char> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Char
                operator fun set(index: Int, value: Char)
                fun concatToString(): String
            }
            class ByteArray(size: Int) : Iterable<Byte> {
                val size: Int
                val indices: IntRange
                operator fun get(index: Int): Byte
                operator fun set(index: Int, value: Byte)
                fun decodeToString(): String
            }
            data class Pair<out A, out B>(val first: A, val second: B) {
                fun toList(): List<A>
            }
            data class Triple<out A, out B, out C>(val first: A, val second: B, val third: C)
            data class IndexedValue<out T>(val index: Int, val value: T)
            open class IntProgression : Iterable<Int> {
                val first: Int
                val last: Int
                val step: Int
                fun isEmpty(): Boolean
                infix fun step(step: Int): IntProgression
                fun reversed(): IntProgression
            }
            class IntRange(start: Int, endInclusive: Int) : IntProgression, ClosedRange<Int> {
                val start: Int
                val endInclusive: Int
                fun contains(value: Int): Boolean
                fun random(): Int
            }
            class LongRange(start: Long, endInclusive: Long) : Iterable<Long>, ClosedRange<Long> {
                val first: Long
                val last: Long
                fun contains(value: Long): Boolean
            }
            class CharRange(start: Char, endInclusive: Char) : Iterable<Char> {
                val first: Char
                val last: Char
                fun contains(value: Char): Boolean
            }
            class Regex(pattern: String) {
                val pattern: String
                fun matches(input: CharSequence): Boolean
                fun containsMatchIn(input: CharSequence): Boolean
                fun find(input: CharSequence): MatchResult?
                fun findAll(input: CharSequence): Sequence<MatchResult>
                fun replace(input: CharSequence, replacement: String): String
                fun split(input: CharSequence): List<String>
            }
            interface MatchResult {
                val value: String
                val range: IntRange
                val groupValues: List<String>
            }
            interface Lazy<out T> {
                val value: T
                fun isInitialized(): Boolean
            }
            class Result<out T> {
                val isSuccess: Boolean
                val isFailure: Boolean
                fun getOrNull(): T?
                fun getOrThrow(): T
                fun exceptionOrNull(): Throwable?
            }
            interface ClosedRange<T : Comparable<T>> {
                val start: T
                val endInclusive: T
                operator fun contains(value: T): Boolean
                fun isEmpty(): Boolean
            }

            typealias ArrayList<E> = java.util.ArrayList<E>
            typealias HashMap<K, V> = java.util.HashMap<K, V>
            typealias HashSet<E> = java.util.HashSet<E>
            typealias LinkedHashMap<K, V> = java.util.LinkedHashMap<K, V>
            typealias LinkedHashSet<E> = java.util.LinkedHashSet<E>
            typealias Comparator<T> = java.util.Comparator<T>
            typealias StringBuilder = java.lang.StringBuilder
            typealias NoSuchElementException = java.util.NoSuchElementException

            fun println(message: Any?)
            fun println()
            fun print(message: Any?)
            fun readLine(): String?
            fun readln(): String
            fun <T> listOf(vararg elements: T): List<T>
            fun <T> listOfNotNull(vararg elements: T?): List<T>
            fun <T> mutableListOf(vararg elements: T): MutableList<T>
            fun <T> arrayListOf(vararg elements: T): java.util.ArrayList<T>
            fun <T> emptyList(): List<T>
            fun <T> setOf(vararg elements: T): Set<T>
            fun <T> mutableSetOf(vararg elements: T): MutableSet<T>
            fun <T> hashSetOf(vararg elements: T): java.util.HashSet<T>
            fun <T> emptySet(): Set<T>
            fun <K, V> mapOf(vararg pairs: Pair<K, V>): Map<K, V>
            fun <K, V> mutableMapOf(vararg pairs: Pair<K, V>): MutableMap<K, V>
            fun <K, V> hashMapOf(vararg pairs: Pair<K, V>): java.util.HashMap<K, V>
            fun <K, V> emptyMap(): Map<K, V>
            fun <T> arrayOf(vararg elements: T): Array<T>
            fun <T> arrayOfNulls(size: Int): Array<T?>
            fun <T> emptyArray(): Array<T>
            fun intArrayOf(vararg elements: Int): IntArray
            fun longArrayOf(vararg elements: Long): LongArray
            fun doubleArrayOf(vararg elements: Double): DoubleArray
            fun booleanArrayOf(vararg elements: Boolean): BooleanArray
            fun charArrayOf(vararg elements: Char): CharArray
            fun <T> sequenceOf(vararg elements: T): Sequence<T>
            fun <T> lazy(initializer: () -> T): Lazy<T>
            fun <T, R> with(receiver: T, block: T.() -> R): R
            fun <R> run(block: () -> R): R
            fun <R> runCatching(block: () -> R): Result<R>
            fun repeat(times: Int, action: (Int) -> Unit)
            fun require(value: Boolean)
            fun require(value: Boolean, lazyMessage: () -> Any)
            fun <T> requireNotNull(value: T?): T
            fun check(value: Boolean)
            fun check(value: Boolean, lazyMessage: () -> Any)
            fun <T> checkNotNull(value: T?): T
            fun error(message: Any): Nothing
            fun TODO(): Nothing
            fun TODO(reason: String): Nothing
            fun assert(value: Boolean)
            fun <T> maxOf(a: T, b: T): T
            fun <T> minOf(a: T, b: T): T
            fun buildString(builderAction: java.lang.StringBuilder.() -> Unit): String
            fun <E> buildList(builderAction: MutableList<E>.() -> Unit): List<E>
            fun <T> synchronized(lock: Any, block: () -> T): T
            fun <T> compareBy(selector: (T) -> Comparable<*>?): Comparator<T>
            """;

    /** Annotations Kotlin code uses without importing anything. */
    static final String[] ANNOTATIONS = {
            "Deprecated", "Suppress", "JvmStatic", "JvmField", "JvmOverloads", "JvmName", "Throws",
            "Volatile", "Synchronized", "Transient", "Strictfp", "OptIn", "PublishedApi", "DslMarker",
            "Target", "Retention", "Repeatable", "MustBeDocumented"};

    /**
     * What else those packages have. Too rare to be suggested, but known to
     * exist: a name found here is not a mistake.
     */
    private static final Set<String> ALSO_THERE = new HashSet<>(Arrays.asList((
            "Char HexFormat MutableList UByteArray UIntArray ULongArray UShortArray buildMap buildSet charset "
            + "compareByDescending compareValues compareValuesBy createTempDir createTempFile emptySequence "
            + "generateSequence iterator lazyOf linkedMapOf linkedSetOf naturalOrder nullsFirst nullsLast "
            + "readlnOrNull reverseOrder sequence setOfNotNull sortedMapOf sortedSetOf ubyteArrayOf uintArrayOf "
            + "ulongArrayOf ushortArrayOf byteArrayOf shortArrayOf floatArrayOf enumValues enumValueOf "
            + "AbstractCollection AbstractIterator AbstractList AbstractMap AbstractMutableCollection "
            + "AbstractMutableList AbstractMutableMap AbstractMutableSet AbstractSet AccessDeniedException "
            + "AnnotationRetention AnnotationTarget Appendable ArithmeticException ArrayDeque ArrayList Annotation "
            + "AssertionError BooleanIterator ByteIterator CharCategory CharDirectionality CharIterator "
            + "CharProgression CharRange CharacterCodingException Charsets ClassCastException "
            + "ClosedFloatingPointRange ClosedRange Comparator ConcurrentModificationException "
            + "ConsistentCopyVisibility DeepRecursiveFunction DeepRecursiveScope Deprecated DeprecationLevel "
            + "DoubleIterator DslMarker Enum Error Exception ExperimentalMultiplatform ExperimentalStdlibApi "
            + "ExperimentalUnsignedTypes ExposedCopyVisibility FileAlreadyExistsException FileSystemException "
            + "FileTreeWalk FileWalkDirection FloatIterator Function Grouping HashMap HashSet "
            + "IllegalArgumentException IllegalStateException IndexOutOfBoundsException IndexedValue IntIterator "
            + "IntProgression IntRange JvmDefault JvmDefaultWithCompatibility JvmDefaultWithoutCompatibility "
            + "JvmField JvmInline JvmMultifileClass JvmName JvmOverloads JvmRecord JvmSerializableLambda JvmStatic "
            + "JvmSuppressWildcards JvmSynthetic JvmWildcard KotlinNullPointerException KotlinVersion Lazy "
            + "LazyThreadSafetyMode LinkedHashMap LinkedHashSet LongIterator LongProgression LongRange MatchGroup "
            + "MatchGroupCollection MatchNamedGroupCollection MatchResult Metadata MustBeDocumented "
            + "NoSuchElementException NoSuchFileException NoWhenBranchMatchedException NotImplementedError "
            + "NullPointerException NumberFormatException OnErrorAction OpenEndRange OptIn OptionalExpectation "
            + "ParameterName PublishedApi PurelyImplements RandomAccess Regex RegexOption Repeatable ReplaceWith "
            + "RequiresOptIn Result Retention RuntimeException Sequence SequenceScope ShortIterator SinceKotlin "
            + "Strictfp StringBuilder SubclassOptInRequired Suppress Synchronized Target Throwable Throws "
            + "Transient Triple TypeCastException Typography UByte UInt UIntProgression UIntRange ULong "
            + "ULongProgression ULongRange UShort UninitializedPropertyAccessException Unit UnsafeVariance "
            + "UnsupportedOperationException Volatile").split(" ")));

    /** Packages every Kotlin file imports without saying so. */
    private static final Set<String> DEFAULT_PACKAGES = new HashSet<>(Arrays.asList(
            "kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io",
            "kotlin.ranges", "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang"));

    private static final Map<String, String> JAVA_TO_KOTLIN = new HashMap<>();
    private static final Map<String, String> DISPLAY_PACKAGES = new HashMap<>();
    private static final Set<String> ALIASED_JAVA = new HashSet<>();
    private static final KtFile FILE;

    static {
        FILE = KotlinSourceParser.parse(SOURCE);
        for (String target : FILE.typeAliases.values()) ALIASED_JAVA.add(Types.erasure(target));

        String[] mapping = {
                "int", "Int", "long", "Long", "short", "Short", "byte", "Byte", "char", "Char",
                "float", "Float", "double", "Double", "boolean", "Boolean", "void", "Unit",
                "java.lang.Object", "Any", "java.lang.String", "String",
                "java.lang.CharSequence", "CharSequence", "java.lang.Integer", "Int",
                "java.lang.Long", "Long", "java.lang.Short", "Short", "java.lang.Byte", "Byte",
                "java.lang.Character", "Char", "java.lang.Float", "Float", "java.lang.Double", "Double",
                "java.lang.Boolean", "Boolean", "java.lang.Number", "Number", "java.lang.Void", "Unit",
                "java.lang.Comparable", "Comparable", "java.lang.Iterable", "Iterable",
                "java.util.Iterator", "Iterator", "java.util.Collection", "MutableCollection",
                "java.util.List", "MutableList", "java.util.Set", "MutableSet",
                "java.util.Map", "MutableMap", "java.util.Map.Entry", "Map.Entry"};
        for (int i = 0; i < mapping.length; i += 2) JAVA_TO_KOTLIN.put(mapping[i], mapping[i + 1]);

        for (String name : new String[] {"Iterator", "Iterable", "Collection", "List",
                "MutableCollection", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
                "IndexedValue", "ArrayList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet"}) {
            DISPLAY_PACKAGES.put(name, "kotlin.collections");
        }
        for (String name : new String[] {"IntRange", "IntProgression", "LongRange", "CharRange"}) {
            DISPLAY_PACKAGES.put(name, "kotlin.ranges");
        }
        for (String name : new String[] {"Regex", "MatchResult", "StringBuilder"}) {
            DISPLAY_PACKAGES.put(name, "kotlin.text");
        }
        DISPLAY_PACKAGES.put("Sequence", "kotlin.sequences");
    }

    private KotlinStdLibrary() {}

    /** The library as a parsed file; its classes all live in package {@code kotlin}. */
    @NonNull
    static KtFile file() {
        return FILE;
    }

    /** A built-in type by its simple name, or null. */
    @Nullable
    static KtClass type(@NonNull String simpleName) {
        return FILE.topLevelClass(simpleName);
    }

    /** The Java type a built-in alias such as {@code ArrayList} stands for, or null. */
    @Nullable
    static String aliasTarget(@NonNull String simpleName) {
        return FILE.typeAliases.get(simpleName);
    }

    /** The package a built-in type is documented under; the table keeps them all in one. */
    @NonNull
    static String displayPackage(@NonNull String simpleName) {
        String pkg = DISPLAY_PACKAGES.get(simpleName);
        return pkg == null ? "kotlin" : pkg;
    }

    /** Whether Kotlin has a function or a class of this name that needs no import. */
    static boolean isKnownName(@NonNull String name) {
        return ALSO_THERE.contains(name) || type(name) != null || aliasTarget(name) != null;
    }

    /** Whether a class from this package can be named without an import. */
    static boolean isDefaultPackage(@NonNull String packageName) {
        return DEFAULT_PACKAGES.contains(packageName);
    }

    /** Whether Kotlin gives this Java class a name of its own, as it does {@code java.util.ArrayList}. */
    static boolean isAliasedJavaClass(@NonNull String qualifiedName) {
        return ALIASED_JAVA.contains(qualifiedName);
    }

    /**
     * A Java type as Kotlin code sees it: {@code int} is {@code Int},
     * {@code java.util.List<java.lang.String>} is {@code MutableList<String>},
     * {@code String[]} is {@code Array<String>}. Anything without a Kotlin
     * counterpart keeps its qualified Java name.
     */
    @NonNull
    static String toKotlin(@Nullable String javaType) {
        if (javaType == null) return "";
        String t = Types.upperBound(javaType.trim());
        if (t.isEmpty()) return "";
        if (t.endsWith("...")) t = t.substring(0, t.length() - 3) + "[]";
        if (t.endsWith("[]")) {
            String component = t.substring(0, t.length() - 2).trim();
            if (Types.isPrimitive(component)) return toKotlin(component) + "Array";
            return "Array<" + toKotlin(component) + ">";
        }
        String base = Types.erasure(t);
        String mapped = JAVA_TO_KOTLIN.get(base);
        List<String> args = Types.typeArguments(t);
        StringBuilder sb = new StringBuilder(mapped != null ? mapped : base);
        if (!args.isEmpty()) {
            sb.append('<');
            for (int i = 0; i < args.size(); i++) {
                if (i > 0) sb.append(", ");
                String arg = args.get(i).trim();
                sb.append(arg.equals("?") ? "*" : toKotlin(arg));
            }
            sb.append('>');
        }
        return sb.toString();
    }
}
