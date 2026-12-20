package com.ccs.javadroid.completion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The standard libraries of C and C++, as far as completion needs them.
 *
 * <p>The real headers cannot be the source. libc++ is templates all the way
 * down, far beyond what a tolerant parser reads, and on a phone there may be
 * no headers installed at all. So the part of the library that programs are
 * actually written with is declared here, in the language itself: each section
 * below is the gist of one header, read once by {@link CppSourceParser} like
 * any other source. Element types flow through because the declarations say
 * so — {@code vector<T>::front()} returns {@code T&} — not because anything
 * about {@code vector} is built into the engine.</p>
 *
 * <p>Every symbol remembers the header its section stands for, which is what
 * lets accepting {@code vector} in a file without it add the include.</p>
 */
final class CppStdLibrary {

    /** The symbols of one language's library. */
    static final class Library {
        final List<CppSymbol> symbols = new ArrayList<>();
        final Map<String, List<CppSymbol>> byName = new HashMap<>();

        @NonNull
        List<CppSymbol> find(@NonNull String qualifiedName) {
            List<CppSymbol> list = byName.get(qualifiedName);
            return list == null ? Collections.<CppSymbol>emptyList() : list;
        }

        void add(CppUnit unit, @Nullable String header) {
            for (CppSymbol s : unit.symbols) {
                // The namespace std belongs to no one header.
                if (s.kind != CppSymbol.Kind.NAMESPACE || !s.name.equals("std")) s.header = header;
                symbols.add(s);
            }
            for (Map.Entry<String, List<CppSymbol>> e : unit.byName.entrySet()) {
                List<CppSymbol> list = byName.get(e.getKey());
                if (list == null) byName.put(e.getKey(), new ArrayList<>(e.getValue()));
                else list.addAll(e.getValue());
            }
        }
    }

    private static volatile Library cLibrary;
    private static volatile Library cppLibrary;

    private CppStdLibrary() {}

    /** The C library; its names are global in C++ as well. */
    @NonNull
    static Library c() {
        Library lib = cLibrary;
        if (lib == null) {
            synchronized (CppStdLibrary.class) {
                lib = cLibrary;
                if (lib == null) {
                    lib = build(C_SECTIONS);
                    cLibrary = lib;
                }
            }
        }
        return lib;
    }

    /** Namespace {@code std}. */
    @NonNull
    static Library cpp() {
        Library lib = cppLibrary;
        if (lib == null) {
            synchronized (CppStdLibrary.class) {
                lib = cppLibrary;
                if (lib == null) {
                    lib = build(cppSections());
                    cppLibrary = lib;
                }
            }
        }
        return lib;
    }

    private static Library build(String[][] sections) {
        Library lib = new Library();
        for (String[] section : sections) {
            lib.add(CppSourceParser.parse(section[1]), section[0].isEmpty() ? null : section[0]);
        }
        return lib;
    }

    // ── Headers ─────────────────────────────────────────────────────────────

    static final String[] C_HEADERS = {
            "assert.h", "complex.h", "ctype.h", "errno.h", "fenv.h", "float.h", "inttypes.h",
            "iso646.h", "limits.h", "locale.h", "math.h", "setjmp.h", "signal.h", "stdalign.h",
            "stdarg.h", "stdatomic.h", "stdbool.h", "stddef.h", "stdint.h", "stdio.h", "stdlib.h",
            "stdnoreturn.h", "string.h", "tgmath.h", "threads.h", "time.h", "uchar.h", "wchar.h",
            "wctype.h"};

    static final String[] CPP_HEADERS = {
            "algorithm", "any", "array", "atomic", "bitset", "chrono", "complex", "concepts",
            "condition_variable", "deque", "exception", "filesystem", "forward_list", "fstream",
            "functional", "future", "initializer_list", "iomanip", "ios", "iosfwd", "iostream",
            "istream", "iterator", "limits", "list", "locale", "map", "memory", "mutex", "new",
            "numeric", "optional", "ostream", "queue", "random", "ranges", "ratio", "regex", "set",
            "sstream", "stack", "stdexcept", "streambuf", "string", "string_view", "thread",
            "tuple", "type_traits", "typeindex", "typeinfo", "unordered_map", "unordered_set",
            "utility", "valarray", "variant", "vector",
            "cassert", "cctype", "cerrno", "cfloat", "cinttypes", "climits", "clocale", "cmath",
            "csetjmp", "csignal", "cstdarg", "cstddef", "cstdint", "cstdio", "cstdlib", "cstring",
            "ctime", "cwchar", "cwctype"};

    /** C headers that C++ has under a {@code c} name. */
    private static final Set<String> C_IN_CPP = new HashSet<>(Arrays.asList(
            "assert", "ctype", "errno", "fenv", "float", "inttypes", "limits", "locale", "math",
            "setjmp", "signal", "stdarg", "stddef", "stdint", "stdio", "stdlib", "string", "time",
            "uchar", "wchar", "wctype"));

    private static final Set<String> STANDARD = new HashSet<>();
    /** What including one header is certain to bring along. */
    private static final Map<String, String[]> IMPLIES = new HashMap<>();
    /** Names so basic that every standard header declares them. */
    private static final Set<String> EVERYWHERE = new HashSet<>(Arrays.asList(
            "size_t", "NULL", "ptrdiff_t", "nullptr_t"));

    static {
        for (String h : C_HEADERS) STANDARD.add("<" + h + ">");
        for (String h : CPP_HEADERS) STANDARD.add("<" + h + ">");
        String[] streams = {"<ios>", "<istream>", "<ostream>", "<streambuf>"};
        IMPLIES.put("<iostream>", streams);
        IMPLIES.put("<fstream>", streams);
        IMPLIES.put("<sstream>", new String[] {"<ios>", "<istream>", "<ostream>", "<streambuf>", "<string>"});
        IMPLIES.put("<istream>", new String[] {"<ios>", "<ostream>"});
        IMPLIES.put("<ostream>", new String[] {"<ios>"});
        IMPLIES.put("<iomanip>", new String[] {"<ios>"});
        IMPLIES.put("<string>", new String[] {"<string_view>", "<initializer_list>"});
        String[] pair = {"<utility>", "<initializer_list>"};
        for (String h : new String[] {"<map>", "<unordered_map>", "<set>", "<unordered_set>",
                "<algorithm>", "<tuple>", "<memory>", "<functional>", "<vector>", "<array>",
                "<deque>", "<list>", "<forward_list>", "<optional>"}) {
            IMPLIES.put(h, pair);
        }
        IMPLIES.put("<queue>", new String[] {"<vector>", "<deque>", "<utility>", "<initializer_list>"});
        IMPLIES.put("<stack>", new String[] {"<deque>", "<utility>", "<initializer_list>"});
        IMPLIES.put("<stdexcept>", new String[] {"<exception>"});
        IMPLIES.put("<iterator>", new String[] {"<concepts>"});
        IMPLIES.put("<ranges>", new String[] {"<iterator>", "<concepts>", "<initializer_list>"});
        IMPLIES.put("<thread>", new String[] {"<chrono>"});
        IMPLIES.put("<inttypes.h>", new String[] {"<stdint.h>"});
        IMPLIES.put("<cinttypes>", new String[] {"<cstdint>"});
    }

    /** The name a C header goes by in C++: {@code <cstdio>} for {@code <stdio.h>}. */
    @NonNull
    static String forLanguage(@NonNull String header, boolean cpp) {
        if (!cpp || !header.endsWith(".h>") || !header.startsWith("<")) return header;
        String base = header.substring(1, header.length() - 3);
        return C_IN_CPP.contains(base) ? "<c" + base + ">" : header;
    }

    /** The other spelling of a header that has two, or null. */
    @Nullable
    static String twin(@NonNull String header) {
        if (!header.startsWith("<") || header.length() < 4) return null;
        String inner = header.substring(1, header.length() - 1);
        if (inner.endsWith(".h")) {
            String base = inner.substring(0, inner.length() - 2);
            return C_IN_CPP.contains(base) ? "<c" + base + ">" : null;
        }
        if (inner.startsWith("c") && C_IN_CPP.contains(inner.substring(1))) {
            return "<" + inner.substring(1) + ".h>";
        }
        return null;
    }

    /**
     * Whether a file with these includes can already use what {@code header}
     * declares.
     *
     * @param included the headers the file includes, as written
     * @param symbol   the name that is wanted, when one in particular is
     */
    static boolean available(@NonNull Set<String> included, @NonNull String header,
                             @Nullable String symbol) {
        if (included.contains(header)) return true;
        String twin = twin(header);
        if (twin != null && included.contains(twin)) return true;
        if (included.contains("<bits/stdc++.h>") && STANDARD.contains(header)) return true;
        boolean everywhere = symbol != null && EVERYWHERE.contains(symbol);
        for (String have : included) {
            if (everywhere && STANDARD.contains(have)) return true;
            String[] implied = IMPLIES.get(have);
            if (implied == null) continue;
            for (String h : implied) {
                if (h.equals(header) || h.equals(twin)) return true;
            }
        }
        return false;
    }

    // ── C ───────────────────────────────────────────────────────────────────

    private static final String[][] C_SECTIONS = {
            {"<stddef.h>", """
                typedef unsigned long size_t;
                typedef long ptrdiff_t;
                #define NULL ((void*)0)
                #define offsetof(type, member) __builtin_offsetof(type, member)
                """},
            {"<stdio.h>", """
                typedef struct __sFILE FILE;
                typedef long fpos_t;
                extern FILE* stdin;
                extern FILE* stdout;
                extern FILE* stderr;
                #define EOF (-1)
                #define BUFSIZ 1024
                #define FILENAME_MAX 4096
                #define SEEK_SET 0
                #define SEEK_CUR 1
                #define SEEK_END 2
                int printf(const char* format, ...);
                int fprintf(FILE* stream, const char* format, ...);
                int sprintf(char* buffer, const char* format, ...);
                int snprintf(char* buffer, size_t size, const char* format, ...);
                int scanf(const char* format, ...);
                int fscanf(FILE* stream, const char* format, ...);
                int sscanf(const char* text, const char* format, ...);
                int vprintf(const char* format, va_list args);
                int vfprintf(FILE* stream, const char* format, va_list args);
                int vsprintf(char* buffer, const char* format, va_list args);
                int vsnprintf(char* buffer, size_t size, const char* format, va_list args);
                int puts(const char* text);
                int fputs(const char* text, FILE* stream);
                int putchar(int ch);
                int putc(int ch, FILE* stream);
                int fputc(int ch, FILE* stream);
                int getchar(void);
                int getc(FILE* stream);
                int fgetc(FILE* stream);
                char* fgets(char* buffer, int size, FILE* stream);
                int ungetc(int ch, FILE* stream);
                FILE* fopen(const char* path, const char* mode);
                FILE* freopen(const char* path, const char* mode, FILE* stream);
                int fclose(FILE* stream);
                int fflush(FILE* stream);
                size_t fread(void* buffer, size_t size, size_t count, FILE* stream);
                size_t fwrite(const void* buffer, size_t size, size_t count, FILE* stream);
                int fseek(FILE* stream, long offset, int whence);
                long ftell(FILE* stream);
                void rewind(FILE* stream);
                int fgetpos(FILE* stream, fpos_t* pos);
                int fsetpos(FILE* stream, const fpos_t* pos);
                int feof(FILE* stream);
                int ferror(FILE* stream);
                void clearerr(FILE* stream);
                void perror(const char* message);
                int remove(const char* path);
                int rename(const char* oldPath, const char* newPath);
                FILE* tmpfile(void);
                void setbuf(FILE* stream, char* buffer);
                int setvbuf(FILE* stream, char* buffer, int mode, size_t size);
                """},
            {"<stdlib.h>", """
                #define EXIT_SUCCESS 0
                #define EXIT_FAILURE 1
                #define RAND_MAX 2147483647
                typedef struct { int quot; int rem; } div_t;
                typedef struct { long quot; long rem; } ldiv_t;
                void* malloc(size_t size);
                void* calloc(size_t count, size_t size);
                void* realloc(void* ptr, size_t size);
                void free(void* ptr);
                void exit(int status);
                void abort(void);
                int atexit(void (*function)(void));
                char* getenv(const char* name);
                int system(const char* command);
                int atoi(const char* text);
                long atol(const char* text);
                long long atoll(const char* text);
                double atof(const char* text);
                long strtol(const char* text, char** end, int base);
                long long strtoll(const char* text, char** end, int base);
                unsigned long strtoul(const char* text, char** end, int base);
                unsigned long long strtoull(const char* text, char** end, int base);
                double strtod(const char* text, char** end);
                float strtof(const char* text, char** end);
                int rand(void);
                void srand(unsigned int seed);
                void qsort(void* base, size_t count, size_t size, int (*compare)(const void*, const void*));
                void* bsearch(const void* key, const void* base, size_t count, size_t size, int (*compare)(const void*, const void*));
                int abs(int value);
                long labs(long value);
                long long llabs(long long value);
                div_t div(int numerator, int denominator);
                ldiv_t ldiv(long numerator, long denominator);
                """},
            {"<string.h>", """
                size_t strlen(const char* text);
                char* strcpy(char* dest, const char* src);
                char* strncpy(char* dest, const char* src, size_t count);
                char* strcat(char* dest, const char* src);
                char* strncat(char* dest, const char* src, size_t count);
                int strcmp(const char* a, const char* b);
                int strncmp(const char* a, const char* b, size_t count);
                char* strchr(const char* text, int ch);
                char* strrchr(const char* text, int ch);
                char* strstr(const char* text, const char* needle);
                char* strtok(char* text, const char* delimiters);
                size_t strspn(const char* text, const char* accept);
                size_t strcspn(const char* text, const char* reject);
                char* strpbrk(const char* text, const char* accept);
                char* strdup(const char* text);
                char* strerror(int errorNumber);
                void* memcpy(void* dest, const void* src, size_t count);
                void* memmove(void* dest, const void* src, size_t count);
                void* memset(void* dest, int value, size_t count);
                int memcmp(const void* a, const void* b, size_t count);
                void* memchr(const void* ptr, int value, size_t count);
                """},
            {"<math.h>", """
                #define M_PI 3.14159265358979323846
                #define M_E 2.7182818284590452354
                #define M_PI_2 1.57079632679489661923
                #define M_SQRT2 1.41421356237309504880
                #define INFINITY __builtin_inff()
                #define NAN __builtin_nanf("")
                #define HUGE_VAL __builtin_huge_val()
                double sin(double x);
                double cos(double x);
                double tan(double x);
                double asin(double x);
                double acos(double x);
                double atan(double x);
                double atan2(double y, double x);
                double sinh(double x);
                double cosh(double x);
                double tanh(double x);
                double exp(double x);
                double exp2(double x);
                double log(double x);
                double log2(double x);
                double log10(double x);
                double pow(double base, double exponent);
                double sqrt(double x);
                double cbrt(double x);
                double hypot(double x, double y);
                double ceil(double x);
                double floor(double x);
                double round(double x);
                double trunc(double x);
                long lround(double x);
                double fabs(double x);
                double fmod(double x, double y);
                double fmin(double a, double b);
                double fmax(double a, double b);
                double modf(double x, double* integerPart);
                float sqrtf(float x);
                float powf(float base, float exponent);
                float sinf(float x);
                float cosf(float x);
                float fabsf(float x);
                float floorf(float x);
                float ceilf(float x);
                float roundf(float x);
                #define isnan(x) __builtin_isnan(x)
                #define isinf(x) __builtin_isinf(x)
                #define isfinite(x) __builtin_isfinite(x)
                """},
            {"<ctype.h>", """
                int isalpha(int ch);
                int isdigit(int ch);
                int isalnum(int ch);
                int isspace(int ch);
                int isupper(int ch);
                int islower(int ch);
                int ispunct(int ch);
                int isprint(int ch);
                int iscntrl(int ch);
                int isxdigit(int ch);
                int isgraph(int ch);
                int isblank(int ch);
                int toupper(int ch);
                int tolower(int ch);
                """},
            {"<time.h>", """
                typedef long time_t;
                typedef long clock_t;
                #define CLOCKS_PER_SEC 1000000
                struct tm {
                    int tm_sec;
                    int tm_min;
                    int tm_hour;
                    int tm_mday;
                    int tm_mon;
                    int tm_year;
                    int tm_wday;
                    int tm_yday;
                    int tm_isdst;
                };
                struct timespec {
                    time_t tv_sec;
                    long tv_nsec;
                };
                time_t time(time_t* timer);
                clock_t clock(void);
                double difftime(time_t end, time_t start);
                time_t mktime(struct tm* time);
                struct tm* localtime(const time_t* timer);
                struct tm* gmtime(const time_t* timer);
                char* asctime(const struct tm* time);
                char* ctime(const time_t* timer);
                size_t strftime(char* buffer, size_t size, const char* format, const struct tm* time);
                """},
            {"<stdint.h>", """
                typedef signed char int8_t;
                typedef short int16_t;
                typedef int int32_t;
                typedef long long int64_t;
                typedef unsigned char uint8_t;
                typedef unsigned short uint16_t;
                typedef unsigned int uint32_t;
                typedef unsigned long long uint64_t;
                typedef long intptr_t;
                typedef unsigned long uintptr_t;
                typedef long long intmax_t;
                typedef unsigned long long uintmax_t;
                #define INT8_MIN (-128)
                #define INT8_MAX 127
                #define UINT8_MAX 255
                #define INT16_MIN (-32768)
                #define INT16_MAX 32767
                #define UINT16_MAX 65535
                #define INT32_MIN (-2147483647-1)
                #define INT32_MAX 2147483647
                #define UINT32_MAX 4294967295U
                #define INT64_MIN (-9223372036854775807LL-1)
                #define INT64_MAX 9223372036854775807LL
                #define UINT64_MAX 18446744073709551615ULL
                #define SIZE_MAX 18446744073709551615UL
                """},
            {"<limits.h>", """
                #define CHAR_BIT 8
                #define CHAR_MIN (-128)
                #define CHAR_MAX 127
                #define UCHAR_MAX 255
                #define SHRT_MIN (-32768)
                #define SHRT_MAX 32767
                #define USHRT_MAX 65535
                #define INT_MIN (-2147483647-1)
                #define INT_MAX 2147483647
                #define UINT_MAX 4294967295U
                #define LONG_MIN (-9223372036854775807L-1)
                #define LONG_MAX 9223372036854775807L
                #define ULONG_MAX 18446744073709551615UL
                #define LLONG_MIN (-9223372036854775807LL-1)
                #define LLONG_MAX 9223372036854775807LL
                #define ULLONG_MAX 18446744073709551615ULL
                """},
            {"<float.h>", """
                #define FLT_MAX 3.40282347e+38F
                #define FLT_MIN 1.17549435e-38F
                #define FLT_EPSILON 1.19209290e-7F
                #define FLT_DIG 6
                #define DBL_MAX 1.7976931348623157e+308
                #define DBL_MIN 2.2250738585072014e-308
                #define DBL_EPSILON 2.2204460492503131e-16
                #define DBL_DIG 15
                """},
            {"<assert.h>", """
                #define assert(expression) ((void)0)
                """},
            {"<errno.h>", """
                #define errno (*__errno())
                #define EPERM 1
                #define ENOENT 2
                #define EINTR 4
                #define EIO 5
                #define EBADF 9
                #define EAGAIN 11
                #define ENOMEM 12
                #define EACCES 13
                #define EEXIST 17
                #define EINVAL 22
                #define EDOM 33
                #define ERANGE 34
                """},
            {"<stdarg.h>", """
                typedef __builtin_va_list va_list;
                #define va_start(args, last) __builtin_va_start(args, last)
                #define va_arg(args, type) __builtin_va_arg(args, type)
                #define va_end(args) __builtin_va_end(args)
                #define va_copy(dest, src) __builtin_va_copy(dest, src)
                """},
            {"<signal.h>", """
                typedef int sig_atomic_t;
                #define SIGINT 2
                #define SIGILL 4
                #define SIGABRT 6
                #define SIGFPE 8
                #define SIGSEGV 11
                #define SIGTERM 15
                #define SIG_DFL ((void (*)(int))0)
                #define SIG_IGN ((void (*)(int))1)
                typedef void (*sighandler_t)(int);
                sighandler_t signal(int signalNumber, sighandler_t handler);
                int raise(int signalNumber);
                """},
            {"<setjmp.h>", """
                typedef long jmp_buf[32];
                #define setjmp(env) __builtin_setjmp(env)
                void longjmp(jmp_buf env, int value);
                """},
            {"<locale.h>", """
                #define LC_ALL 6
                #define LC_NUMERIC 4
                char* setlocale(int category, const char* locale);
                """},
            {"<unistd.h>", """
                typedef long ssize_t;
                typedef int pid_t;
                unsigned int sleep(unsigned int seconds);
                int usleep(unsigned int microseconds);
                ssize_t read(int fd, void* buffer, size_t count);
                ssize_t write(int fd, const void* buffer, size_t count);
                int close(int fd);
                pid_t getpid(void);
                pid_t fork(void);
                int pipe(int fds[2]);
                int dup(int fd);
                int dup2(int oldFd, int newFd);
                int access(const char* path, int mode);
                int unlink(const char* path);
                int chdir(const char* path);
                char* getcwd(char* buffer, size_t size);
                int isatty(int fd);
                """},
    };

    /** What C has as macros and C++ as keywords. */
    static final String[][] C_ONLY_SECTIONS = {
            {"<stdbool.h>", """
                #define bool _Bool
                #define true 1
                #define false 0
                """},
    };

    private static volatile Library cOnlyLibrary;

    /** The part of the C library that C++ has in the language itself. */
    @NonNull
    static Library cOnly() {
        Library lib = cOnlyLibrary;
        if (lib == null) {
            synchronized (CppStdLibrary.class) {
                lib = cOnlyLibrary;
                if (lib == null) {
                    lib = build(C_ONLY_SECTIONS);
                    cOnlyLibrary = lib;
                }
            }
        }
        return lib;
    }

    // ── C++ ─────────────────────────────────────────────────────────────────

    private static String std(String body) {
        return "namespace std {\n" + body + "\n}\n";
    }

    /** The nested types and the begin/end family that every container has. */
    private static String iterable(String element) {
        return "    typedef " + element + " value_type;\n"
                + "    typedef size_t size_type;\n"
                + "    typedef __iterator<" + element + " > iterator;\n"
                + "    typedef __iterator<" + element + " > const_iterator;\n"
                + "    typedef __iterator<" + element + " > reverse_iterator;\n"
                + "    iterator begin();\n"
                + "    iterator end();\n"
                + "    const_iterator cbegin() const;\n"
                + "    const_iterator cend() const;\n"
                + "    reverse_iterator rbegin();\n"
                + "    reverse_iterator rend();\n";
    }

    private static String sized() {
        return "    bool empty() const;\n"
                + "    size_t size() const;\n"
                + "    size_t max_size() const;\n"
                + "    void clear();\n";
    }

    private static String sequence(String name, boolean front, boolean random) {
        return "template<class T> class " + name + " {\npublic:\n"
                + "    " + name + "();\n"
                + "    explicit " + name + "(size_t count);\n"
                + "    " + name + "(size_t count, const T& value);\n"
                + iterable("T") + sized()
                + "    T& front();\n"
                + "    T& back();\n"
                + "    void push_back(const T& value);\n"
                + "    template<class... Args> T& emplace_back(Args&&... args);\n"
                + "    void pop_back();\n"
                + (front ? "    void push_front(const T& value);\n"
                        + "    template<class... Args> T& emplace_front(Args&&... args);\n"
                        + "    void pop_front();\n" : "")
                + (random ? "    T& at(size_t index);\n"
                        + "    T& operator[](size_t index);\n" : "")
                + "    iterator insert(const_iterator position, const T& value);\n"
                + "    template<class... Args> iterator emplace(const_iterator position, Args&&... args);\n"
                + "    iterator erase(const_iterator position);\n"
                + "    iterator erase(const_iterator first, const_iterator last);\n"
                + "    void resize(size_t count);\n"
                + "    void assign(size_t count, const T& value);\n"
                + "    void swap(" + name + "& other);\n";
    }

    private static String associative(String name, boolean map, boolean ordered) {
        String element = map ? "pair<const K, V>" : "K";
        String params = map ? "template<class K, class V>" : "template<class K>";
        return params + " class " + name + " {\npublic:\n"
                + "    " + name + "();\n"
                + "    typedef K key_type;\n"
                + (map ? "    typedef V mapped_type;\n" : "")
                + iterable(element) + sized()
                + (map && !name.contains("multi")
                        ? "    V& operator[](const K& key);\n"
                        + "    V& at(const K& key);\n"
                        + "    template<class M> pair<iterator, bool> insert_or_assign(const K& key, M&& value);\n"
                        + "    template<class... Args> pair<iterator, bool> try_emplace(const K& key, Args&&... args);\n"
                        : "")
                + "    pair<iterator, bool> insert(const value_type& value);\n"
                + "    template<class... Args> pair<iterator, bool> emplace(Args&&... args);\n"
                + "    size_t erase(const K& key);\n"
                + "    iterator erase(const_iterator position);\n"
                + "    iterator find(const K& key);\n"
                + "    size_t count(const K& key) const;\n"
                + "    bool contains(const K& key) const;\n"
                + (ordered ? "    iterator lower_bound(const K& key);\n"
                        + "    iterator upper_bound(const K& key);\n"
                        : "    size_t bucket_count() const;\n"
                        + "    void reserve(size_t count);\n"
                        + "    float load_factor() const;\n")
                + "    pair<iterator, iterator> equal_range(const K& key);\n"
                + "    void swap(" + name + "& other);\n"
                + "};\n";
    }

    private static String[][] cppSections() {
        return new String[][] {
                {"", std("""
                    template<class T> struct __iterator {
                        T& operator*();
                        T* operator->();
                        __iterator& operator++();
                        __iterator& operator--();
                        T& operator[](size_t index);
                    };
                    """)},
                {"<cstddef>", std("""
                    typedef unsigned long size_t;
                    typedef long ptrdiff_t;
                    typedef decltype(nullptr) nullptr_t;
                    """)},
                {"<initializer_list>", std("""
                    template<class T> class initializer_list {
                    public:
                        size_t size() const;
                        const T* begin() const;
                        const T* end() const;
                    };
                    """)},
                {"<utility>", std("""
                    template<class A, class B> struct pair {
                        A first;
                        B second;
                        pair();
                        pair(const A& first, const B& second);
                        void swap(pair& other);
                    };
                    template<class A, class B> pair<A, B> make_pair(A first, B second);
                    template<class T> T&& move(T& value);
                    template<class T> T&& forward(T& value);
                    template<class T> void swap(T& a, T& b);
                    template<class T, class U> T exchange(T& object, U&& newValue);
                    """)},
                {"<tuple>", std("""
                    template<class... Types> class tuple {
                    public:
                        tuple();
                        void swap(tuple& other);
                    };
                    template<class... Types> tuple<Types...> make_tuple(Types&&... values);
                    template<class... Types> tuple<Types&...> tie(Types&... values);
                    """)},
                {"<string>", std("""
                    class string {
                    public:
                        static const size_t npos;
                        typedef char value_type;
                        typedef size_t size_type;
                        typedef __iterator<char> iterator;
                        typedef __iterator<char> const_iterator;
                        string();
                        string(const char* text);
                        string(size_t count, char ch);
                        size_t size() const;
                        size_t length() const;
                        bool empty() const;
                        void clear();
                        const char* c_str() const;
                        const char* data() const;
                        char& at(size_t index);
                        char& operator[](size_t index);
                        char& front();
                        char& back();
                        iterator begin();
                        iterator end();
                        iterator rbegin();
                        iterator rend();
                        string& append(const string& text);
                        string& operator+=(const string& text);
                        void push_back(char ch);
                        void pop_back();
                        string& insert(size_t position, const string& text);
                        string& erase(size_t position, size_t count);
                        string& replace(size_t position, size_t count, const string& text);
                        string substr(size_t position, size_t count) const;
                        size_t find(const string& text, size_t position) const;
                        size_t rfind(const string& text, size_t position) const;
                        size_t find_first_of(const string& chars, size_t position) const;
                        size_t find_last_of(const string& chars, size_t position) const;
                        size_t find_first_not_of(const string& chars, size_t position) const;
                        size_t find_last_not_of(const string& chars, size_t position) const;
                        int compare(const string& other) const;
                        bool starts_with(const string& prefix) const;
                        bool ends_with(const string& suffix) const;
                        void resize(size_t count);
                        void reserve(size_t capacity);
                        size_t capacity() const;
                        void shrink_to_fit();
                        void swap(string& other);
                    };
                    typedef string wstring;
                    string to_string(int value);
                    string to_string(long long value);
                    string to_string(double value);
                    int stoi(const string& text);
                    long stol(const string& text);
                    long long stoll(const string& text);
                    unsigned long stoul(const string& text);
                    unsigned long long stoull(const string& text);
                    float stof(const string& text);
                    double stod(const string& text);
                    istream& getline(istream& input, string& line);
                    istream& getline(istream& input, string& line, char delimiter);
                    """)},
                {"<string_view>", std("""
                    class string_view {
                    public:
                        static const size_t npos;
                        string_view();
                        string_view(const char* text);
                        size_t size() const;
                        size_t length() const;
                        bool empty() const;
                        const char* data() const;
                        const char& at(size_t index) const;
                        const char& operator[](size_t index) const;
                        const char& front() const;
                        const char& back() const;
                        const char* begin() const;
                        const char* end() const;
                        string_view substr(size_t position, size_t count) const;
                        size_t find(string_view text, size_t position) const;
                        size_t rfind(string_view text, size_t position) const;
                        int compare(string_view other) const;
                        bool starts_with(string_view prefix) const;
                        bool ends_with(string_view suffix) const;
                        void remove_prefix(size_t count);
                        void remove_suffix(size_t count);
                    };
                    """)},
                {"<vector>", std(sequence("vector", false, true)
                        + "    T* data();\n"
                        + "    void reserve(size_t capacity);\n"
                        + "    size_t capacity() const;\n"
                        + "    void shrink_to_fit();\n"
                        + "};\n")},
                {"<deque>", std(sequence("deque", true, true)
                        + "    void shrink_to_fit();\n"
                        + "};\n")},
                {"<list>", std(sequence("list", true, false)
                        + "    void sort();\n"
                        + "    void reverse();\n"
                        + "    void unique();\n"
                        + "    void remove(const T& value);\n"
                        + "    void merge(list& other);\n"
                        + "    void splice(const_iterator position, list& other);\n"
                        + "};\n")},
                {"<forward_list>", std("""
                    template<class T> class forward_list {
                    public:
                        forward_list();
                    """ + iterable("T") + """
                        bool empty() const;
                        void clear();
                        T& front();
                        void push_front(const T& value);
                        void pop_front();
                        iterator insert_after(const_iterator position, const T& value);
                        iterator erase_after(const_iterator position);
                        void sort();
                        void reverse();
                        void remove(const T& value);
                    };
                    """)},
                {"<array>", std("""
                    template<class T, size_t N> struct array {
                    """ + iterable("T") + """
                        bool empty() const;
                        size_t size() const;
                        size_t max_size() const;
                        T& at(size_t index);
                        T& operator[](size_t index);
                        T& front();
                        T& back();
                        T* data();
                        void fill(const T& value);
                        void swap(array& other);
                    };
                    """)},
                {"<map>", std(associative("map", true, true) + associative("multimap", true, true))},
                {"<unordered_map>", std(associative("unordered_map", true, false)
                        + associative("unordered_multimap", true, false))},
                {"<set>", std(associative("set", false, true) + associative("multiset", false, true))},
                {"<unordered_set>", std(associative("unordered_set", false, false)
                        + associative("unordered_multiset", false, false))},
                {"<stack>", std("""
                    template<class T> class stack {
                    public:
                        stack();
                        bool empty() const;
                        size_t size() const;
                        T& top();
                        void push(const T& value);
                        template<class... Args> void emplace(Args&&... args);
                        void pop();
                        void swap(stack& other);
                    };
                    """)},
                {"<queue>", std("""
                    template<class T> class queue {
                    public:
                        queue();
                        bool empty() const;
                        size_t size() const;
                        T& front();
                        T& back();
                        void push(const T& value);
                        template<class... Args> void emplace(Args&&... args);
                        void pop();
                        void swap(queue& other);
                    };
                    template<class T> class priority_queue {
                    public:
                        priority_queue();
                        bool empty() const;
                        size_t size() const;
                        const T& top() const;
                        void push(const T& value);
                        template<class... Args> void emplace(Args&&... args);
                        void pop();
                        void swap(priority_queue& other);
                    };
                    """)},
                {"<optional>", std("""
                    struct nullopt_t {};
                    extern const nullopt_t nullopt;
                    template<class T> class optional {
                    public:
                        optional();
                        optional(const T& value);
                        bool has_value() const;
                        explicit operator bool() const;
                        T& value();
                        template<class U> T value_or(U&& fallback) const;
                        T& operator*();
                        T* operator->();
                        void reset();
                        template<class... Args> T& emplace(Args&&... args);
                        void swap(optional& other);
                    };
                    template<class T> optional<T> make_optional(T value);
                    """)},
                {"<memory>", std("""
                    template<class T> class unique_ptr {
                    public:
                        unique_ptr();
                        explicit unique_ptr(T* pointer);
                        T* get() const;
                        T* release();
                        void reset(T* pointer);
                        void swap(unique_ptr& other);
                        explicit operator bool() const;
                        T& operator*() const;
                        T* operator->() const;
                    };
                    template<class T> class shared_ptr {
                    public:
                        shared_ptr();
                        explicit shared_ptr(T* pointer);
                        T* get() const;
                        void reset();
                        void swap(shared_ptr& other);
                        long use_count() const;
                        explicit operator bool() const;
                        T& operator*() const;
                        T* operator->() const;
                    };
                    template<class T> class weak_ptr {
                    public:
                        weak_ptr();
                        shared_ptr<T> lock() const;
                        bool expired() const;
                        long use_count() const;
                        void reset();
                        void swap(weak_ptr& other);
                    };
                    template<class T, class... Args> unique_ptr<T> make_unique(Args&&... args);
                    template<class T, class... Args> shared_ptr<T> make_shared(Args&&... args);
                    """)},
                {"<ios>", std("""
                    typedef long streamsize;
                    typedef long streampos;
                    class ios_base {
                    public:
                        typedef int openmode;
                        typedef int fmtflags;
                        static const openmode in;
                        static const openmode out;
                        static const openmode app;
                        static const openmode ate;
                        static const openmode trunc;
                        static const openmode binary;
                        streamsize precision(streamsize digits);
                        streamsize width(streamsize wide);
                        fmtflags flags() const;
                        fmtflags setf(fmtflags flags);
                        void unsetf(fmtflags flags);
                        static bool sync_with_stdio(bool sync);
                    };
                    class ios : public ios_base {
                    public:
                        bool good() const;
                        bool eof() const;
                        bool fail() const;
                        bool bad() const;
                        void clear();
                        explicit operator bool() const;
                        char fill(char ch);
                        ostream* tie(ostream* stream);
                    };
                    ios_base& fixed(ios_base& stream);
                    ios_base& scientific(ios_base& stream);
                    ios_base& hex(ios_base& stream);
                    ios_base& dec(ios_base& stream);
                    ios_base& oct(ios_base& stream);
                    ios_base& boolalpha(ios_base& stream);
                    ios_base& left(ios_base& stream);
                    ios_base& right(ios_base& stream);
                    """)},
                {"<ostream>", std("""
                    class ostream : public ios {
                    public:
                        ostream& operator<<(int value);
                        ostream& put(char ch);
                        ostream& write(const char* text, streamsize count);
                        ostream& flush();
                        streampos tellp();
                        ostream& seekp(streampos position);
                    };
                    ostream& endl(ostream& stream);
                    ostream& flush(ostream& stream);
                    """)},
                {"<istream>", std("""
                    class istream : public ios {
                    public:
                        istream& operator>>(int& value);
                        int get();
                        istream& get(char& ch);
                        istream& getline(char* buffer, streamsize count);
                        istream& ignore(streamsize count, int delimiter);
                        int peek();
                        istream& read(char* buffer, streamsize count);
                        streamsize gcount() const;
                        istream& putback(char ch);
                        istream& unget();
                        streampos tellg();
                        istream& seekg(streampos position);
                    };
                    class iostream : public istream, public ostream {
                    public:
                    };
                    istream& ws(istream& stream);
                    """)},
                {"<iostream>", std("""
                    extern istream cin;
                    extern ostream cout;
                    extern ostream cerr;
                    extern ostream clog;
                    """)},
                {"<fstream>", std("""
                    class ifstream : public istream {
                    public:
                        ifstream();
                        explicit ifstream(const string& path);
                        void open(const string& path);
                        bool is_open() const;
                        void close();
                    };
                    class ofstream : public ostream {
                    public:
                        ofstream();
                        explicit ofstream(const string& path);
                        void open(const string& path);
                        bool is_open() const;
                        void close();
                    };
                    class fstream : public iostream {
                    public:
                        fstream();
                        explicit fstream(const string& path);
                        void open(const string& path);
                        bool is_open() const;
                        void close();
                    };
                    """)},
                {"<sstream>", std("""
                    class stringstream : public iostream {
                    public:
                        stringstream();
                        explicit stringstream(const string& text);
                        string str() const;
                        void str(const string& text);
                    };
                    class istringstream : public istream {
                    public:
                        istringstream();
                        explicit istringstream(const string& text);
                        string str() const;
                        void str(const string& text);
                    };
                    class ostringstream : public ostream {
                    public:
                        ostringstream();
                        string str() const;
                        void str(const string& text);
                    };
                    """)},
                {"<iomanip>", std("""
                    struct __manipulator {};
                    __manipulator setw(int width);
                    __manipulator setprecision(int digits);
                    __manipulator setfill(char ch);
                    __manipulator setbase(int base);
                    """)},
                {"<algorithm>", std("""
                    template<class T> const T& min(const T& a, const T& b);
                    template<class T> const T& max(const T& a, const T& b);
                    template<class T> const T& clamp(const T& value, const T& low, const T& high);
                    template<class Iterator> void sort(Iterator first, Iterator last);
                    template<class Iterator, class Compare> void sort(Iterator first, Iterator last, Compare compare);
                    template<class Iterator> void stable_sort(Iterator first, Iterator last);
                    template<class Iterator> void reverse(Iterator first, Iterator last);
                    template<class Iterator, class T> Iterator find(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class Predicate> Iterator find_if(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class T> long count(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class Predicate> long count_if(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator> Iterator min_element(Iterator first, Iterator last);
                    template<class Iterator> Iterator max_element(Iterator first, Iterator last);
                    template<class Iterator, class T> bool binary_search(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class T> Iterator lower_bound(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class T> Iterator upper_bound(Iterator first, Iterator last, const T& value);
                    template<class Iterator> Iterator unique(Iterator first, Iterator last);
                    template<class Iterator, class T> void fill(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class Output> Output copy(Iterator first, Iterator last, Output destination);
                    template<class Iterator, class Output, class Function> Output transform(Iterator first, Iterator last, Output destination, Function function);
                    template<class Iterator, class Function> Function for_each(Iterator first, Iterator last, Function function);
                    template<class Iterator, class Predicate> bool any_of(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class Predicate> bool all_of(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class Predicate> bool none_of(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class T> Iterator remove(Iterator first, Iterator last, const T& value);
                    template<class Iterator, class Predicate> Iterator remove_if(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class T> void replace(Iterator first, Iterator last, const T& oldValue, const T& newValue);
                    template<class Iterator> Iterator rotate(Iterator first, Iterator middle, Iterator last);
                    template<class Iterator> bool next_permutation(Iterator first, Iterator last);
                    template<class Iterator> bool prev_permutation(Iterator first, Iterator last);
                    template<class Iterator> void nth_element(Iterator first, Iterator nth, Iterator last);
                    template<class Iterator, class Predicate> Iterator partition(Iterator first, Iterator last, Predicate predicate);
                    template<class Iterator, class Other> bool equal(Iterator first, Iterator last, Other otherFirst);
                    """)},
                {"<numeric>", std("""
                    template<class Iterator, class T> T accumulate(Iterator first, Iterator last, T initial);
                    template<class Iterator, class T> void iota(Iterator first, Iterator last, T value);
                    template<class Iterator, class Output> Output partial_sum(Iterator first, Iterator last, Output destination);
                    template<class T> T gcd(T a, T b);
                    template<class T> T lcm(T a, T b);
                    """)},
                {"<concepts>", std("""
                    template<class T, class U> concept same_as = __is_same(T, U);
                    template<class Derived, class Base> concept derived_from = __is_base_of(Base, Derived);
                    template<class From, class To> concept convertible_to = __is_convertible(From, To);
                    template<class T, class U> concept common_reference_with = true;
                    template<class T, class U> concept common_with = true;
                    template<class T> concept integral = __is_integral(T);
                    template<class T> concept signed_integral = __is_signed(T);
                    template<class T> concept unsigned_integral = __is_unsigned(T);
                    template<class T> concept floating_point = __is_floating_point(T);
                    template<class L, class R> concept assignable_from = true;
                    template<class T> concept swappable = true;
                    template<class T, class U> concept swappable_with = true;
                    template<class T> concept destructible = true;
                    template<class T, class... Args> concept constructible_from = true;
                    template<class T> concept default_initializable = true;
                    template<class T> concept move_constructible = true;
                    template<class T> concept copy_constructible = true;
                    template<class T> concept equality_comparable = true;
                    template<class T, class U> concept equality_comparable_with = true;
                    template<class T> concept totally_ordered = true;
                    template<class T, class U> concept totally_ordered_with = true;
                    template<class T> concept movable = true;
                    template<class T> concept copyable = true;
                    template<class T> concept semiregular = true;
                    template<class T> concept regular = true;
                    template<class F, class... Args> concept invocable = true;
                    template<class F, class... Args> concept regular_invocable = true;
                    template<class F, class... Args> concept predicate = true;
                    template<class R, class T, class U> concept relation = true;
                    template<class R, class T, class U> concept equivalence_relation = true;
                    template<class R, class T, class U> concept strict_weak_order = true;
                    """)},
                {"<iterator>", std("""
                    template<class I> concept indirectly_readable = true;
                    template<class Out, class T> concept indirectly_writable = true;
                    template<class I> concept weakly_incrementable = true;
                    template<class I> concept incrementable = true;
                    template<class I> concept input_or_output_iterator = true;
                    template<class S, class I> concept sentinel_for = true;
                    template<class S, class I> concept sized_sentinel_for = true;
                    template<class I> concept input_iterator = true;
                    template<class I, class T> concept output_iterator = true;
                    template<class I> concept forward_iterator = true;
                    template<class I> concept bidirectional_iterator = true;
                    template<class I> concept random_access_iterator = true;
                    template<class I> concept contiguous_iterator = true;
                    template<class I> concept permutable = true;
                    template<class I> concept sortable = true;
                    template<class I1, class I2, class Out> concept mergeable = true;
                    """)},
                {"<ranges>", std("""
                    namespace ranges {
                        template<class R> concept range = true;
                        template<class R> concept borrowed_range = true;
                        template<class R> concept sized_range = true;
                        template<class R> concept view = true;
                        template<class R, class T> concept output_range = true;
                        template<class R> concept input_range = true;
                        template<class R> concept forward_range = true;
                        template<class R> concept bidirectional_range = true;
                        template<class R> concept random_access_range = true;
                        template<class R> concept contiguous_range = true;
                        template<class R> concept common_range = true;
                        template<class R> concept viewable_range = true;
                    }
                    """)},
                {"<iterator>", std("""
                    template<class Container> auto begin(Container& container);
                    template<class Container> auto end(Container& container);
                    template<class Iterator> Iterator next(Iterator iterator);
                    template<class Iterator> Iterator prev(Iterator iterator);
                    template<class Iterator> long distance(Iterator first, Iterator last);
                    template<class Iterator> void advance(Iterator& iterator, long count);
                    template<class Container> auto back_inserter(Container& container);
                    """)},
                {"<functional>", std("""
                    template<class Signature> class function {
                    public:
                        function();
                        explicit operator bool() const;
                        void swap(function& other);
                    };
                    template<class T> struct hash {
                        size_t operator()(const T& value) const;
                    };
                    template<class T> struct less {
                        bool operator()(const T& a, const T& b) const;
                    };
                    template<class T> struct greater {
                        bool operator()(const T& a, const T& b) const;
                    };
                    template<class Function, class... Args> auto bind(Function&& function, Args&&... args);
                    template<class T> auto ref(T& value);
                    """)},
                {"<exception>", std("""
                    class exception {
                    public:
                        exception();
                        virtual const char* what() const;
                    };
                    void terminate();
                    """)},
                {"<stdexcept>", std("""
                    class logic_error : public exception {
                    public:
                        explicit logic_error(const string& message);
                    };
                    class runtime_error : public exception {
                    public:
                        explicit runtime_error(const string& message);
                    };
                    class invalid_argument : public logic_error {
                    public:
                        explicit invalid_argument(const string& message);
                    };
                    class out_of_range : public logic_error {
                    public:
                        explicit out_of_range(const string& message);
                    };
                    class domain_error : public logic_error {
                    public:
                        explicit domain_error(const string& message);
                    };
                    class length_error : public logic_error {
                    public:
                        explicit length_error(const string& message);
                    };
                    class overflow_error : public runtime_error {
                    public:
                        explicit overflow_error(const string& message);
                    };
                    """)},
                {"<new>", std("""
                    class bad_alloc : public exception {
                    public:
                        bad_alloc();
                    };
                    """)},
                {"<limits>", std("""
                    template<class T> class numeric_limits {
                    public:
                        static T min();
                        static T max();
                        static T lowest();
                        static T epsilon();
                        static T infinity();
                        static const bool is_signed;
                        static const bool is_integer;
                        static const int digits;
                    };
                    """)},
                {"<chrono>", std("""
                    namespace chrono {
                    class duration {
                    public:
                        long long count() const;
                    };
                    typedef duration nanoseconds;
                    typedef duration microseconds;
                    typedef duration milliseconds;
                    typedef duration seconds;
                    typedef duration minutes;
                    typedef duration hours;
                    class time_point {
                    public:
                        duration time_since_epoch() const;
                    };
                    class steady_clock {
                    public:
                        static time_point now();
                    };
                    class system_clock {
                    public:
                        static time_point now();
                        static long to_time_t(const time_point& time);
                    };
                    class high_resolution_clock {
                    public:
                        static time_point now();
                    };
                    template<class To> To duration_cast(const duration& d);
                    }
                    """)},
                {"<thread>", std("""
                    class thread {
                    public:
                        thread();
                        template<class Function, class... Args> explicit thread(Function&& function, Args&&... args);
                        void join();
                        void detach();
                        bool joinable() const;
                        static unsigned int hardware_concurrency();
                    };
                    namespace this_thread {
                    void sleep_for(const chrono::duration& time);
                    void sleep_until(const chrono::time_point& time);
                    void yield();
                    }
                    """)},
                {"<mutex>", std("""
                    class mutex {
                    public:
                        mutex();
                        void lock();
                        bool try_lock();
                        void unlock();
                    };
                    class recursive_mutex {
                    public:
                        recursive_mutex();
                        void lock();
                        bool try_lock();
                        void unlock();
                    };
                    template<class Mutex> class lock_guard {
                    public:
                        explicit lock_guard(Mutex& mutex);
                    };
                    template<class Mutex> class unique_lock {
                    public:
                        explicit unique_lock(Mutex& mutex);
                        void lock();
                        bool try_lock();
                        void unlock();
                        bool owns_lock() const;
                    };
                    """)},
                {"<condition_variable>", std("""
                    class condition_variable {
                    public:
                        condition_variable();
                        void notify_one();
                        void notify_all();
                        template<class Lock> void wait(Lock& lock);
                    };
                    """)},
                {"<atomic>", std("""
                    template<class T> class atomic {
                    public:
                        atomic();
                        atomic(T value);
                        T load() const;
                        void store(T value);
                        T exchange(T value);
                        bool compare_exchange_strong(T& expected, T desired);
                        bool compare_exchange_weak(T& expected, T desired);
                        T fetch_add(T value);
                        T fetch_sub(T value);
                    };
                    """)},
                {"<random>", std("""
                    class random_device {
                    public:
                        random_device();
                        unsigned int operator()();
                    };
                    class mt19937 {
                    public:
                        mt19937();
                        explicit mt19937(unsigned int seed);
                        void seed(unsigned int value);
                        unsigned int operator()();
                    };
                    typedef mt19937 default_random_engine;
                    template<class T> class uniform_int_distribution {
                    public:
                        uniform_int_distribution(T low, T high);
                        template<class Generator> T operator()(Generator& generator);
                        T min() const;
                        T max() const;
                    };
                    template<class T> class uniform_real_distribution {
                    public:
                        uniform_real_distribution(T low, T high);
                        template<class Generator> T operator()(Generator& generator);
                        T min() const;
                        T max() const;
                    };
                    """)},
                {"<bitset>", std("""
                    template<size_t N> class bitset {
                    public:
                        bitset();
                        bool test(size_t position) const;
                        bool all() const;
                        bool any() const;
                        bool none() const;
                        size_t count() const;
                        size_t size() const;
                        bitset& set(size_t position);
                        bitset& reset(size_t position);
                        bitset& flip(size_t position);
                        bool operator[](size_t position) const;
                        string to_string() const;
                        unsigned long to_ulong() const;
                    };
                    """)},
        };
    }
}
