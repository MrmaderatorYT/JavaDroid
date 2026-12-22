package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ccs.javadroid.completion.KotlinSourceParser.KtCallable;
import com.ccs.javadroid.completion.KotlinSourceParser.KtClass;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Declarations of a library written in Kotlin, with kotlinx.coroutines for the library. */
public class KotlinLibraryTest {

    private static final JarIndex JAR = JarIndex.of(jarOf(kotlinx.coroutines.CoroutineScope.class), false);
    private static final KotlinLibraryIndex LIBRARY = JAR.kotlin();

    private static File jarOf(Class<?> c) {
        try {
            return new File(c.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (java.net.URISyntaxException e) {
            throw new AssertionError(e);
        }
    }

    private static JavaCompletionEngine.Result at(String marked) {
        int caret = marked.indexOf('|');
        assertTrue(caret >= 0);
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return KotlinCompletionEngine.complete(text, caret, null, null,
                Collections.singletonList(JAR), false, null);
    }

    private static List<String> names(JavaCompletionEngine.Result result) {
        List<String> out = new ArrayList<>();
        for (Candidate c : result.items) out.add(c.name);
        return out;
    }

    private static Candidate need(JavaCompletionEngine.Result result, String name) {
        for (Candidate c : result.items) if (c.name.equals(name)) return c;
        throw new AssertionError(name + " is missing from " + names(result));
    }

    private static String describe(KtCallable c) {
        StringBuilder sb = new StringBuilder();
        if (c.receiver != null) sb.append(c.receiver).append('.');
        sb.append(c.name).append('(');
        for (int i = 0; i < c.params.size(); i++) {
            if (i > 0) sb.append(", ");
            if (c.params.get(i).vararg) sb.append("vararg ");
            sb.append(c.params.get(i).name).append(": ").append(c.params.get(i).type);
            if (c.params.get(i).hasDefault) sb.append(" = …");
        }
        return sb.append("): ").append(c.type).toString();
    }

    // ── Reading ─────────────────────────────────────────────────────────────

    @Test
    public void aFunctionIsReadAsItWasDeclared() {
        List<String> launch = new ArrayList<>();
        for (KtCallable c : LIBRARY.extensionsOf("kotlinx.coroutines.CoroutineScope")) {
            if (c.name.equals("launch")) launch.add(describe(c));
        }
        assertEquals("[kotlinx.coroutines.CoroutineScope.launch(context: kotlin.coroutines.CoroutineContext = …, "
                + "start: kotlinx.coroutines.CoroutineStart = …, "
                + "block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): kotlinx.coroutines.Job]",
                launch.toString());
        assertEquals("flow(block: suspend kotlinx.coroutines.flow.FlowCollector<T>.() -> Unit): kotlinx.coroutines.flow.Flow<T>",
                describe(LIBRARY.named("flow").get(0)));
    }

    @Test
    public void aClassIsReadAsItWasDeclared() {
        KtClass job = LIBRARY.find("kotlinx.coroutines.Job");
        assertEquals(KtClass.Kind.INTERFACE, job.kind);
        assertEquals("kotlinx.coroutines.CoroutineStart", LIBRARY.find("kotlinx.coroutines.CoroutineStart").qualifiedName);
        KtClass flow = LIBRARY.find("kotlinx.coroutines.flow.Flow");
        assertEquals("[T]", flow.typeParameters.toString());
        assertEquals("[out]", flow.typeParameterVariance.toString());
        KtClass state = LIBRARY.find("kotlinx.coroutines.flow.MutableStateFlow");
        assertTrue(state.superTypes.toString(), state.superTypes.contains("kotlinx.coroutines.flow.StateFlow<T>"));
        assertEquals(KtClass.Kind.OBJECT, LIBRARY.find("kotlinx.coroutines.Dispatchers").kind);
        assertNull("holds functions only", LIBRARY.find("kotlinx.coroutines.BuildersKt"));
        assertNull(LIBRARY.find("kotlinx.coroutines.NoSuchThing"));
    }

    @Test
    public void aLibraryInJavaHasNoIndex() {
        assertNull(JarIndex.of(jarOf(Test.class), false).kotlin());
    }

    // ── In code ─────────────────────────────────────────────────────────────

    @Test
    public void aBuilderIsOfferedWithItsImport() {
        Candidate c = need(at("fun main() {\n    runBl|\n}\n"), "runBlocking");
        assertEquals("kotlinx.coroutines.runBlocking", c.importName);
        assertNotNull("a lambda goes in", c.snippet);
        assertTrue(c.snippet, c.snippet.contains("{"));
        c = need(at("import kotlinx.coroutines.*\n\nfun main() {\n    runBl|\n}\n"), "runBlocking");
        assertNull(c.importName);
    }

    @Test
    public void launchIsThereInsideAScope() {
        JavaCompletionEngine.Result r = at("import kotlinx.coroutines.*\n\nfun main() = runBlocking {\n    laun|\n}\n");
        assertEquals("launch", r.items.get(0).name);
        assertFalse(names(at("import kotlinx.coroutines.*\n\nfun main() {\n    laun|\n}\n")).contains("launch"));
        need(at("import kotlinx.coroutines.*\n\nfun f(scope: CoroutineScope) {\n    scope.la|\n}\n"), "launch");
        need(at("import kotlinx.coroutines.*\n\nfun main() {\n    GlobalScope.la|\n}\n"), "launch");
    }

    @Test
    public void theResultOfACallIsKnown() {
        String head = "import kotlinx.coroutines.*\nimport kotlinx.coroutines.flow.*\n\nfun main() = runBlocking {\n";
        need(at(head + "    val job = launch { }\n    job.canc|\n}\n"), "cancel");
        need(at(head + "    val d = async { \"text\" }\n    d.await().subs|\n}\n"), "substring");
        need(at(head + "    val state = MutableStateFlow(1)\n    state.val|\n}\n"), "value");
        need(at(head + "    withContext(Dispatchers.|) { }\n}\n"), "IO");
    }

    @Test
    public void flowsGoThroughTheirOperators() {
        String head = "import kotlinx.coroutines.flow.*\n\nsuspend fun main() {\n";
        JavaCompletionEngine.Result r = at(head + "    flowOf(\"a\", \"b\").|\n}\n");
        need(r, "map");
        need(r, "collect");
        need(r, "filter");
        need(at(head + "    flowOf(\"a\", \"b\").map { it.leng| }\n}\n"), "length");
        need(at(head + "    flowOf(\"a\", \"b\").map { it.length }.filter { it.toLo| }\n}\n"), "toLong");
        need(at(head + "    listOf(1).asFl|\n}\n"), "asFlow");
        need(at(head + "    flow<Int> { em| }\n}\n"), "emit");
    }

    @Test
    public void whatNoLongerCompilesIsNotOffered() {
        List<String> names = names(at("import kotlinx.coroutines.flow.*\n\nfun f(x: Flow<Int>) {\n    x.|\n}\n"));
        assertTrue(names.contains("onEach"));
        // Kept in the library only to point at their replacements.
        for (String gone : new String[] {"subscribe", "flatMap", "concatMap", "observeOn"}) {
            assertFalse(gone, names.contains(gone));
        }
    }

    @Test
    public void theClassesThatHoldFunctionsAreNotOffered() {
        assertFalse(names(at("fun main() {\n    Builders|\n}\n")).contains("BuildersKt"));
        need(at("val x: Coroutin|\n"), "CoroutineScope");
        need(at("val x: CancellationEx|\n"), "CancellationException");
    }

    @Test
    public void importsKnowTheFunctions() {
        assertEquals("kotlinx.coroutines", need(at("import kotlinx.coroutines.laun|\n"), "launch").typeText);
        need(at("import kotlinx.coroutines.flow.fl|\n"), "flowOf");
    }
}
