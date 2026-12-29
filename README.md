# JavaDroid

A full-featured Java IDE for Android — edit, compile, run, and debug Java/Kotlin code directly on your device.

**Version 1.16.0** · Android 8.0+ (API 26) · [Google Play](https://play.google.com/store/apps/details?id=com.ccs.javadroid)

## License

This project is licensed under the **GNU General Public License v3.0** — applies to all versions.

## Features

### Code Editor
- Syntax highlighting for **13 languages**: Java, Kotlin, C/C++, JavaScript, XML/HTML/SVG, CSS, JSON, SQL, Gradle, Bash, Markdown, Properties
- **Rosemoe Sora Editor 0.23.6** engine with smooth scrolling and modern UI
- **AST-based semantic highlighting** for Java — a real parser, so a field, a local and a parameter are coloured differently; falls back to lexer highlighting in power-saving mode
- **Bracket pair highlighting** — auto-highlights matching `()`, `{}`, `[]`, `<>`
- **Auto-close pairs** — types `(` → `()`, `{` → `{}`, `<` → `<>`, `"` → `""`, `'` → `''`
- **Auto-indent** — automatic indentation after `{`
- **IDE-style Java completion** — CamelHumps matching (`gUN` → `getUserName`, `NPE` → `NullPointerException`), type-aware members through call chains and generics, relevance ranking, auto-import, constructors after `new`, override/implement from the class body; Enter inserts, Tab replaces the word under the caret
- **Live and postfix templates** — `sout`, `fori`, `iter`, `psvm`, `tryc` expand into full blocks; `expr.var`, `expr.if`, `expr.for`, `expr.nn`, `expr.sout` rewrite the expression they follow
- **Learns your habits** — suggestions you pick often or recently move up the list; static methods are found by their own name (`assertE` → `Assert.assertEquals`, `requireNonN` → `Objects.requireNonNull`) and their class is imported
- **Parameter hints** — while a call's arguments are typed, its overloads show above the line with the current parameter in bold; Ctrl+P shows them on demand
- **Alt+Enter actions** — import a class, create a missing method, field or class, implement the methods an interface or abstract parent asks for, wrap the statement or selection in try/catch; also from the lightbulb
- **Tidy imports** — new imports go into their alphabetical place; optionally, adding one also removes the imports nothing uses (Settings → Editor)
- **C/C++ completion** — locals, members after `.`/`->`/`::` with types followed through `auto` and templates, macros, `#include` paths, labels after `goto`, types only after `static_cast<` and in template arguments, C++20 concepts in `template<…>` and `requires`; picking a library function adds its missing `#include`; C files get C only (no `std::`, no classes)
- **Kotlin completion** — Kotlin and Java members, stdlib extensions, lambda `it`, `${…}` in strings, imports without semicolons, names suggested from the type (`val |: List<User>` → `users`), a new class named after its file, a class in an expression inserted as a constructor call, and ranking by the type the caret expects, generics and variance included; smart casts after `is`/`!is`/`as`, the missing branches of a `when` over an enum or a sealed type, and functions of Kotlin libraries (`launch`, `Flow.map`) read from their metadata
- **Kotlin parameter hints and Alt+Enter** — the parameters of the call being written, named arguments included; import, create function/property/class, implement members, add remaining `when` branches, surround with try/catch
- **C/C++ parameter hints and Alt+Enter** — overloads, constructors, macros and library functions; add the missing `#include`, create a function that is called but not there, write the definition of a declared one, surround with try/catch (C++)
- **Gradle completion** (Groovy and Kotlin DSL) — the blocks and properties of the block the caret is in, plugin ids, dependency coordinates and known values, written in the script's own style; libraries, bundles, plugins and versions from `gradle/libs.versions.toml`
- **Maven and Ant completion** — elements and attributes valid at the caret in `pom.xml` and `build.xml`, known values, and names the file itself declares (properties, targets)
- **Groovy and Scala completion** — members after a dot with types followed through assignments, calls and closures (`it`, `_`, `case (k, v)`), the methods each language adds to Java's classes, project and library classes with imports, keywords and templates
- **Clojure completion** — functions with their argument lists, locals from `let`/`fn`/destructuring, `alias/function`, namespaces in `:require`, keywords, and Java interop (`.method`, `Class/static`, `Class.`)
- **Gradle parameter hints and Alt+Enter** — what the common calls of a script take, with or without parentheses; replace names Gradle has dropped (`compile`, `jcenter()`), join `group:`/`name:`/`version:` into one string, use the version catalog's entry
- **Quick fixes** — from the lightbulb or Alt+Enter on a line with a problem: remove an unused import or field, compare strings with `equals`, simplify a condition, turn a `var` that never changes into `val`
- **9 font families**: Monospace, Sans-serif, Serif, System default, JetBrains Mono, Fira Code, Source Code Pro, DejaVu Sans Mono, Roboto Mono
- **Refactoring in Java** — rename, extract method or variable, inline, and find usages work by meaning across the project: overloads and same-named locals stay apart, and a change that would break the code is refused with the reason. In Kotlin, rename goes by name, with every place shown for approval first
- Find & replace (file scope / project scope)
- Word wrap, line numbers, auto-save, format on save
- Split screen (dual editor panes) with per-pane minimap, breakpoints, bookmarks and inlay hints
- Minimap with error and warning marks (on by default in landscape, off in portrait), breadcrumb bar, git gutter, inlay hints
- Keyboard accessory bar with quick-insert symbols
- Configurable font size (8-32sp), tab width (1-8), line spacing (1.0-3.0x)
- Undo / Redo, local history
- Auto-import (detects and adds missing Java imports)
- Code bookmarks with navigation dialog
- **Power saving** — Auto, off, moderate, maximum and a custom profile that chooses what each level switches off; reacts to battery level, the system saver and device temperature

### Compiler & Runtime

Two execution backends, chosen per project at creation time:

| | ART mode (default) | Java SE 21 mode |
|---|---|---|
| Pipeline | Java → **ECJ** → **D8** → dex | Java → **ECJ** → `.class` → embedded JVM |
| Runs on | Android's ART, in-process | **HotSpot** in a separate `:javase` process |
| Libraries | Android class library | Standard Java SE 21 — `java.sql`, `java.net`, `java.nio`, `java.util.concurrent` |
| Android API | Available directly | Not available (would need a bridge) |
| Trade-off | Fast start, small footprint | Desktop-library compatibility; slower start, more RAM |

- Selectable Java target via the JDK picker; Java SE projects target 21
- `System.exit()` in your code ends the guest process, not the IDE — Java SE mode isolates the program you are running
- Maven project support: `pom.xml`, dependency sync, and the lifecycle from `clean` to `install`; as in Maven itself, `package` and `install` run the tests unless `-DskipTests` is given
- Gradle project layout and script parsing, `libs.*` dependencies from the version catalog included
- Kotlin compilation via a repacked `kotlin-compiler-embeddable` 2.0.21
- JNI / native C and C++ compilation: built-in **TCC** for C, **NDK r29 clang++** for C++
- Console output with coloured error/success messages and exit code display
- **JShell-style REPL** panel

### Run Configurations

Tap the project name in the toolbar, or **Run → Run configurations**. What is chosen there is what ▶ and the debugger start; it is kept per project in `.javadroid/run.json`.

- **Tasks from the project's own script** — tasks registered in `build.gradle(.kts)`, plugin executions and phases from `pom.xml`, targets from `build.xml`, each ready to run
- **Commands as you would type them** — `./gradlew clean run --args="one two"`, `mvn -DskipTests package`, `ant jar`, with the steps they turn into shown while you type
- **Programs** — main class, arguments, environment variables, VM options (Java SE 21), and build commands to run first
- **Debugger** — pause at the start of the program; on Java SE 21 also on uncaught exceptions

JavaDroid does not run Gradle, Maven or Ant themselves: it reads the script and performs the steps it understands (compile, test, run, package, install, clean). What only the real tool could do, such as custom Groovy code in a task, is named in the output and left out.

### Swing Windows

Small Swing applications can open an interactive window in JavaDroid's viewer. The supported subset includes frames, panels, labels, buttons, text fields and text areas, with touch, keyboard input and action listeners. Absolute positioning and basic `BorderLayout`, `FlowLayout` and `GridLayout` layouts are supported.

Choose **Samples** when creating a project, then select one of the **GUI & Desktop** examples: a calculator, a contact form with validation, or a notepad. The notepad saves UTF-8 text to the path shown in its window, initially a file in the project directory when that path is available.

This is a compatibility toolkit for a subset of Swing and AWT, not a complete desktop implementation. Applications using unsupported components, APIs or desktop integration may need changes. In particular, `JOptionPane` messages go to the console and its input prompt is not an interactive dialog.

### On-Device Toolchains

Both payloads are extracted only when first needed, and both are pinned by SHA-256 — the bundled one at build time, the downloaded one before extraction — so a corrupt or substituted payload fails loudly rather than producing a toolchain that miscompiles.

| Toolchain | Delivery | Download | Installed size |
|---|---|---|---|
| Java SE 21 runtime (OpenJDK Mobile) | Bundled in the APK (43 MB of assets) | — | ~140 MB |
| Android NDK r29 (`clang++`, `lld`) | Downloaded on first use | 344 MB | ~1.85 GB |

The NDK download is resumable (the host answers `Range` requests, and a partial transfer survives between attempts), cancellable, and verified before a single file is extracted. Removing the NDK in Settings also discards any abandoned download. `clang-21` and `lld` themselves ship as native libraries, because Android does not let a target-SDK 36 app execute binaries from its writable files directory.

See [`app/src/main/assets/toolchains/README.txt`](app/src/main/assets/toolchains/README.txt) for provenance, upstream URLs and checksums.

### Debugger

| | Java and Kotlin on Android | Java SE 21 |
|---|---|---|
| How | **ASM bytecode instrumentation** | **JDWP**, the protocol desktop IDEs use |
| Variables | Of the method the program stopped in | Of every frame of the stack |
| Uncaught exceptions | — | Pauses where they are thrown |

- **Unconditional breakpoints** — simple toggle on line gutter
- **Conditional breakpoints** — set conditions like `i == 5` (long-press gutter)
- **Step Over** (F6) / **Step Into** (F5) / **Step Out** (F7) / **Resume** (F9)
- **Local variables** panel (tree view with names, types, values)
- **Call stack** panel (clickable frames, jump to source)
- **Watch expressions** — add/edit/delete watches evaluated in real-time
- **Evaluate Expression** dialog — evaluate arbitrary expressions during debug
- Debug line highlighting (red overlay on current execution line)
- Debug console output panel
- Long-press expression in editor during debug → Evaluate or Add Watch
- **Profiler** panel with live metrics

### Bytecode Viewer
- Custom bytecode viewer engine powered by **ASM 9.6**
- **Method tree** panel (left) — lists fields and methods
- **Instructions panel** (right) — shows bytecode instructions per method
- Opcode search — filter instructions by opcode
- Hex dump toggle — raw bytes view of class file
- Line numbers / comments toggles
- Jump target navigation (click label references to scroll)
- **Bytecode editor** — edit instructions, delete/insert opcodes, save back to `.class`
- Deobfuscation via ProGuard mapping files
- **Call graph analysis** — method-level callee/caller visualization

### Static Analysis
- **Live problems detection** — background workspace sweep, cached per file by modification time, parallelised across up to four cores
- ECJ compilation problems — real-time compile error detection on the editor buffer, not the copy on disk
- Java SE 21 projects use symbols from the bundled Java SE runtime for live diagnostics, including standard Java SE APIs; Android APIs are not part of that runtime
- Rule sets covering structure, quality, safety, security and modernisation
- **Problems panel** with per-severity checkbox filters (Error / Security / Warning / Info; Info is style advice and is off until ticked), a **this file / all files** scope switch, and clickable items that move the cursor to the reported line

### Project Management
- **4 project types**: Java (Maven or Gradle), Kotlin, Bytecode (pure `.class`/`.asm`), Playground
- **Project Structure** and **Project Map** screens
- **UML class diagram** for Java, Kotlin, Groovy and Scala — access marks, choice of members, packages and number of classes, focus on one class, theme or paper colours, PlantUML source both ways, export to PNG
- File tree (left drawer) with expand/collapse and bulk collapse
- New Java file (with package-aware placement), new file / new folder
- Import from storage, export project as ZIP
- Copy / paste files between folders, create archive from folder
- Archive support: ZIP, TAR, RAR
- **Search Everywhere** and project-wide global search
- Import an existing repository or Eclipse/Gradle/Maven layout
- Tab-based file management (horizontal tab bar, modified indicator)
- Read-only mode for files
- Multi-window support (Samsung DeX, tablets)

### Git Integration
- **JGit 5.13.5** (pure Java, no native binary)
- Init, clone (any URL), commit, stage/unstage, pull/push
- Branch list, create, delete, checkout
- Log (up to 100 commits), diff viewer, in-editor git gutter
- **GitHub API** — create repository, set remote
- **GitLab API** — create project, set remote
- Personal Access Token support, credentials store with obfuscation

### AI Assistant
- **Choice of service**: Google Gemini, Anthropic Claude, OpenAI, OpenRouter, DeepSeek, Mistral, Groq, or your own OpenAI-compatible server (Ollama, LM Studio, llama.cpp). Each needs its own API key, kept encrypted on the device and sent only to the service it belongs to
- Chat interface with message history
- Markdown rendering in responses (code blocks, bold, headers)
- Quick actions: **Explain**, **Find Bugs**, **Refactor**, **Optimize**, **Document**, **Test**
- Model selection from the list the service itself gives, or by typing a name
- Context-aware: sends current file content with prompts
- **Semantic code search** over the project

### Learning Center

Open **Learn** on the welcome screen. The course *Java Core: from zero to the JVM* reads like a book, in Ukrainian and English:

- **28 chapters, 169 lessons** — syntax, IEEE 754, bitwise operators, OOP, enums, generics, exceptions and `Error`, collections, lambdas and streams, I/O, networking, threads, the memory model, locks and atomics, `CompletableFuture`, JVM internals, reflection
- **Examples run in place** — on ART, or on the embedded HotSpot 21 where the lesson is about the JVM itself; any example opens in the playground, a full editor below the text
- **Quizzes and exercises** — an exercise is solved when the program prints what the task asks for; hints and a solution are there if you get stuck
- **From a lesson to the editor** — *Open as a project* under an example makes an ordinary Maven project from it, set to the engine the example needs; back returns to the lesson
- **Search in the text** — `volatile` or `ArithmeticException` finds every lesson about it, opens it at the right place and highlights the words
- **Bookmarks and text size** — saved lessons are listed at the top of the contents; the size is chosen once for all lessons
- **Errors explained** — *Explain* next to a compiler error or an exception, in the console, the Problems panel and the lessons, says in plain words what it means and what to do, and opens the lesson about it; works offline
- **Progress** — finished lessons, the place you stopped at and unfinished solutions are kept

Lessons are Markdown files in `app/src/main/assets/courses`; the format and the checker that runs every example (`tools/course/check.sh`) are described in the [README there](app/src/main/assets/courses/README.md). The explanations of errors are plain text in `app/src/main/assets/errors`; `ErrorGuideTest` compiles a faulty program for each compiler entry and checks that the real message leads to it.

### Networking Tools
- **HTTP Client** (Postman-like): GET, POST, PUT, DELETE, PATCH, HEAD — via OkHttp 4.12
- Custom headers and request body
- Response display: status code, response time, body size, headers
- Auto-format response: JSON (pretty-printed), XML, plain text
- `.http` file parser (IntelliJ format)
- **SSL certificate viewer**
- **WebView Preview** — live HTML/CSS/JS preview with console forwarding
- Send files over Bluetooth

### Media & File Viewers
- **Image Viewer** — JPG, PNG, GIF, WebP, BMP
- **SVG Viewer** — render SVG files using androidsvg
- **Media Player** — audio/video playback with volume/brightness control
- **Hex editor**
- **Markdown preview**
- **TMX map viewer** and **atlas texture inspector**

### Database Tools
- **Database client** — SQLite, MySQL/MariaDB, PostgreSQL
- **SQLite Database Inspector** — browse tables, run custom SQL queries
- Auto-generate `SELECT * FROM table LIMIT 100`
- Non-SELECT support (INSERT, UPDATE, DELETE, CREATE)
- **Schema diagram** view
- Execution time display

### Other Tools
- **Class Browser** — search all JARs in the Maven cache, browse the Java standard library and dependencies, copy an import, open the class, view its bytecode
- **Library Manager**
- **Hash calculator** — MD5, SHA-1, SHA-256, SHA-512, CRC32
- **Split terminal** — several terminals in one window

### Settings & Theming
- **Multiple preset themes** (Dark, Light, etc.) with mini-preview cards
- **Custom theme** with full colour control, and **code colours** set per role (field, method, class, parameter…) over any theme, with a live preview
- **IDEA-style themes**, dark and light, and **automatic switching**: one theme for the device's day mode, another for its night mode
- **RGB colour picker** with seek bars, hex input, and 32-colour preset palette
- Instant theme apply (recreate without animation)
- Power saving levels and the custom profile editor
- NDK download / removal
- Link to the source repository, and a button to [support the project](https://www.patreon.com/c/cybercraft_studio) (also on the welcome screen)
- Reset to defaults

### Sharing & Export
- Share file via Android share sheet
- Share to Pastebin (upload with API key, URL auto-copied)
- Export project as ZIP archive
- Copy console output

## Localization

**15 languages**: English, Ukrainian, German, French, Italian, Spanish, Polish, Romanian, Azerbaijani, Hindi, Igbo, Yoruba, Hausa, Filipino, Brazilian Portuguese

## Architecture

| Package | Purpose |
|---------|---------|
| `ui/` | All Activity classes, panel managers and UI adapters |
| `javase/` | Embedded Java SE 21 runtime: install, launch, guest bootstrap |
| `tools/compilers/` | ECJ + D8 compilation, NDK management, dex/native runners |
| `tools/bytecode/` | Bytecode analysis, editing, formatting, deobfuscation |
| `tools/refactor/` | Rename, extract, inline and find usages, by meaning rather than by name in Java |
| `debug/` | Debugger controller, bridge, instrumentation, variables, watches, bookmarks; `debug/jdwp/` talks to Java SE 21 |
| `run/` | Run configurations: build commands turned into steps |
| `profiler/` | Instrumentation-based profiling |
| `analysis/` | Static analysis rule sets, live problems, workspace sweep |
| `git/` | JGit wrapper, GitHub/GitLab API, credentials, diff, gutter |
| `ai/` | AI services and their protocols, coding agent, chat formatter, semantic search |
| `maven/` | POM parsing/writing, dependency resolution, lifecycle, test runner |
| `gradle/` | Gradle script and dependency handling |
| `project/` | Project creation, scanning, layout detection, import, runtime selection |
| `learn/` | Course system, lessons, chapters, snippet runner |
| `db/` | Database sessions (SQLite / JDBC), schema graph |
| `archive/` | ZIP / TAR / RAR extraction |
| `uml/` | Class diagram generation |
| `startup/` | App startup initialisers |
| `util/` | Themes, preferences, formatters, language definitions, AST parser, helpers |

## Bottom Panel Tabs

1. **Run** — console output
2. **Problems** — static analysis + compilation problems
3. **Bytecode** — inline bytecode viewer
4. **Debug (Threads & Variables)** — variables tree, call stack, watches
5. **Debug Console** — debug session output
6. **Call Graph** — method call graph visualization
7. **Bookmarks**
8. **Dependencies**
9. **Profiler**
10. **TODO**
11. **Console** — JShell-style REPL

## Setup

- Android **API 26+**; compile and target SDK **36**
- **JDK 17**, **Gradle 8.4**
- 16 KB page alignment for the app's own native libraries (Android 15+)
- NDK and CMake for the bundled TCC compiler and the Java SE launcher

## Build

```bash
./gradlew :app:assembleDebug
```

Release App Bundle:

```bash
./gradlew :app:bundleRelease
```

Unit tests (JVM, no device needed):

```bash
./gradlew :app:testDebugUnitTest
```

APK: `app/build/outputs/apk/debug/` · AAB: `app/build/outputs/bundle/release/`

`preBuild` runs `verifyBundledToolchains`, which checksums every bundled payload and asserts that the NDK download pin in `NdkManager.java` still matches what `README.txt` documents. A payload replaced by accident, or a version bumped without its hash, fails the build instead of failing on a user's device.

## Roadmap

Planned extensions of code completion beyond version 1.16.0:

- **C/C++: compiler-backed completion.** Ask the bundled clang for the suggestions at the caret (`-code-completion-at`) once the NDK is installed, and merge them into the instant list. This brings members of dependent types (`T::`, `t.` on a template parameter), template instantiation and full overload resolution.
- **C/C++: smaller gaps.** Concepts and type traits from more headers; designated initializers (`.field =`); members suggested inside a constructor's initializer list; completion in `CMakeLists.txt`.
- **Kotlin: compiler-assisted types.** Use the bundled Kotlin compiler to type the receiver where the built-in analyzer cannot (complex inference, delegated properties, generic extension chains).
- **Gradle:** suggestions from the project's own tasks and configurations.

## Known Limitations

- **Java SE mode requires 4 KB memory pages.** Every shared library in the OpenJDK Mobile 21 payload is aligned for 4 KB pages, so `dlopen` will reject them on a device booted with 16 KB pages. The app's own native libraries are 16 KB-aligned; the downloaded runtime is not ours to relink.
- **The Java SE runtime is per-architecture.** A binpack is installed for one of `arm`, `arm64`, `x86`, `x86_64` and must match the architecture of the app's Java SE process — not merely one the device supports.
- **Java SE compilation and live diagnostics use a flattened symbol archive.** It supplies the bundled runtime's classes, but does not enforce the full Java module system's exports and readability rules.
- **The NDK is ARM64-only** and needs Android 9+.
- **Stopping ART programs is best effort.** A program that ignores interruption may continue running; Java SE programs run in a separate process.
