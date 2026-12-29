# Course content

`index.json` lists the courses, their chapters and lessons, and the titles shown in the outline.
A lesson exists in Ukrainian and in English, and both say the same thing block by block.
Keep lesson ids stable: reading progress is stored under them.

| Course | Format | Lesson files |
|---|---|---|
| `java` | `"format": "markdown"` | `lessons/java/<lesson-id>.uk.md`, `lessons/java/<lesson-id>.en.md` |
| `bytecode` | JSON blocks (the original format) | `lessons/bytecode/<lesson-id>.json` |

Check a change before committing it:

```
tools/course/check.sh ieee754        # lessons whose id contains the word
tools/course/check.sh                # the whole course
```

The checker compiles every example, runs it and compares what it prints with what the lesson
claims. It also compares the two languages and looks for Android APIs that do not exist.

## Markdown lessons

A small, strict subset of Markdown, parsed by `LessonMarkdown`. Anything outside it is an error
with a line number, never silently dropped.

- `# Title` on the first line, identical to the title in `index.json`.
- `## Section`, `### Subsection`.
- Paragraphs. Inline: `**bold**`, `*italic*`, `` `code` ``. No links, no images, no HTML.
- `- item` and `1. item`; one nested level, indented by two spaces, with `- `.
- Tables with a `|---|` line. Write a literal bar as `\|`, inside `` `code` `` too.
- Callouts: a line `> [!NOTE]`, `> [!TIP]`, `> [!WARNING]` or `> [!DEEP]` ("under the hood",
  optional depth), then the text on lines that also start with `>`.
- Fences: `java`, `output` and `text` only. `text` is for diagrams, terminal sessions, XML.

### Java examples

| Fence | Meaning |
|---|---|
| ` ```java ` | A fragment for reading. Not compiled, no Run button. |
| ` ```java run ` | Runs in the app process on ART. Fast. |
| ` ```java run jvm ` | Runs on the embedded HotSpot 21 in its own process. |
| ` ```java run throws ` | Meant to die from an exception (add `jvm`). |
| ` ```java compile-fail ` | Meant not to compile; the checker verifies that. |

A runnable block is either a complete program, with exactly one public class and
`public static void main(String[] args)` in it, or bare statements, which get a `main` and the
common `java.util`, `java.time`, `java.util.function`, stream, concurrency and I/O imports around
them. It is always followed by its output:

- ` ```output ` — exactly what the program prints; compared by the checker.
- ` ```output any ` — a sample, for timings and thread order; shown as "for example".

Mark an example `jvm` if it starts threads, uses an executor, exhausts memory or the stack, calls
`System.exit`, or uses an API Android lacks: on ART it would run inside the IDE itself.

Readers have different locales and time zones. Examples with exact output pass `Locale.ROOT` to
`String.format` and never depend on the default zone.

### Quizzes

```
:::quiz
What does `7 / 2` give?
- [ ] 3.5
- [x] 3
! Both operands are `int`, so the fraction is dropped.
:::
```

Several `[x]` options make it a multiple-choice question.

### Exercises

```
:::exercise Sum of digits
Print the sum of the digits of `n`.

@hint `n % 10` is the last digit.
@hint `n / 10` drops it.

```java starter
public class Main { ... }
```
```java solution
public class Main { ... }
```
```output
15
```
:::
```

Starter and solution are complete programs and agree on `jvm`. Any program that prints exactly the
expected output passes, so the statement has to say precisely what to print.
