package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ParameterInfoTest {

    /** Parameter info where the source has a {@code |}. */
    private static ParameterInfo at(String source) {
        int caret = source.indexOf('|');
        return ParameterInfo.at(source.replace("|", ""), caret);
    }

    private static ParameterInfo inMethod(String body) {
        return at("import java.util.*;\n"
                + "class A {\n"
                + "    private String userName;\n"
                + "    A() { }\n"
                + "    A(String name, int age) { }\n"
                + "    int add(int left, int right) { return left + right; }\n"
                + "    void log(String format, Object... args) { }\n"
                + "    void f(List<String> names) {\n"
                + "        " + body + "\n"
                + "    }\n"
                + "}\n");
    }

    private static List<String> shown(ParameterInfo info) {
        List<String> out = new ArrayList<>();
        for (ParameterInfo.Signature s : info.signatures) out.add(s.toString());
        return out;
    }

    @Test
    public void everyOverloadOfTheCalledMethodIsListed() {
        ParameterInfo info = inMethod("userName.substring(|);");
        assertNotNull(info);
        assertEquals(2, info.signatures.size());
        assertEquals("fewest parameters first", 1, info.signatures.get(0).parameters.size());
        assertEquals(2, info.signatures.get(1).parameters.size());
        assertEquals(0, info.argumentIndex);
        assertEquals(0, info.best);
    }

    @Test
    public void aCommaMovesToTheNextParameterAndToAnOverloadThatHasOne() {
        ParameterInfo info = inMethod("userName.substring(2, |);");
        assertEquals(1, info.argumentIndex);
        assertEquals("the one-parameter overload no longer fits", 1, info.best);
    }

    @Test
    public void aMethodOfThisClassShowsItsParameterNames() {
        ParameterInfo info = inMethod("int x = add(1, |);");
        assertEquals("[add(int left, int right)]", shown(info).toString());
        assertEquals(1, info.argumentIndex);
    }

    @Test
    public void commasOfNestedCallsAndTypeArgumentsDoNotCount() {
        assertEquals(1, inMethod("add(add(1, 2), |);").argumentIndex);
        assertEquals(1, inMethod("add(new HashMap<String, Integer>().size(), |);").argumentIndex);
        assertEquals(0, inMethod("add(names.get(|), 2);").argumentIndex);
    }

    @Test
    public void theInnermostCallIsTheOneShown() {
        ParameterInfo info = inMethod("add(names.indexOf(|), 2);");
        assertEquals("indexOf", info.signatures.get(0).name);
    }

    @Test
    public void varargsTakeAnyNumberOfArguments() {
        ParameterInfo info = inMethod("log(\"%s %s\", 1, 2, |);");
        assertEquals("[log(String format, Object... args)]", shown(info).toString());
        assertEquals(3, info.argumentIndex);
        assertEquals(1, info.signatures.get(0).parameterAt(3));
    }

    @Test
    public void theCaretMayBeInsideAStringArgument() {
        ParameterInfo info = inMethod("log(\"hello, wor|ld\");");
        assertNotNull(info);
        assertEquals("the comma inside the string is not a separator", 0, info.argumentIndex);
    }

    @Test
    public void constructorsAreShownAfterNew() {
        assertEquals("[A(), A(String name, int age)]", shown(inMethod("A a = new A(|);")).toString());
        ParameterInfo list = inMethod("List<String> l = new ArrayList<>(|);");
        assertNotNull(list);
        assertEquals("ArrayList", list.signatures.get(0).name);
        assertTrue(list.signatures.size() >= 2);
    }

    @Test
    public void thisAndSuperCallsShowConstructors() {
        ParameterInfo info = at("class B {\n    B(int size) { }\n    B() { this(|); }\n}");
        assertEquals("[B(), B(int size)]", shown(info).toString());
        ParameterInfo parent = at("class P { P(String label) { } }\nclass C extends P {\n    C() { super(|); }\n}");
        assertEquals("[P(String label)]", shown(parent).toString());
    }

    @Test
    public void aClassWithoutConstructorsHasTheDefaultOne() {
        assertEquals("[E()]", shown(at("class E { void f() { new E(|); } }")).toString());
    }

    @Test
    public void staticCallsAndStaticImportsAreFollowed() {
        ParameterInfo max = inMethod("int m = Math.max(1, |);");
        assertNotNull(max);
        assertEquals("max", max.signatures.get(0).name);
        ParameterInfo imported = at("import static java.lang.Math.abs;\nclass A { int f() { return abs(|); } }");
        assertNotNull(imported);
        assertEquals("abs", imported.signatures.get(0).name);
    }

    @Test
    public void chainsAreTypedThroughTheirCalls() {
        ParameterInfo info = inMethod("names.get(0).trim().charAt(|);");
        assertEquals("[charAt(int)]", shown(info).toString().replaceAll("int \\w+", "int"));
    }

    @Test
    public void theHintIsAnchoredAtTheOpeningParenthesis() {
        String source = "class A { int add(int a, int b) { return add(1, |); } }";
        ParameterInfo info = at(source);
        assertEquals(source.indexOf("add(1") + 3, info.callOffset);
    }

    @Test
    public void declarationsAndControlStatementsAreNotCalls() {
        assertNull(at("class A { void f(int a, |) { } }"));
        assertNull(inMethod("if (userName.isEmpty() || |) { }"));
        assertNull(inMethod("for (int i = 0; |; ) { }"));
        assertNull(at("@SuppressWarnings(|)\nclass A { }"));
        assertNull(inMethod("int x = (1 + |);"));
    }

    @Test
    public void outsideTheParenthesesThereIsNothing() {
        assertNull(inMethod("add(1, 2);|"));
        assertNull(inMethod("add(1, 2)|;"));
        assertNull(inMethod("int y = 1; |"));
    }

    @Test
    public void aLambdaBodyOrAnAnonymousClassEndsTheCall() {
        assertNull(inMethod("names.forEach(n -> { int z = 1; | });"));
        ParameterInfo expression = inMethod("names.forEach(n -> add(n.length(), |));");
        assertEquals("add", expression.signatures.get(0).name);
    }

    @Test
    public void aGroupingParenthesisInsideAnArgumentStaysWithTheCall() {
        ParameterInfo info = inMethod("add(1, (2 + |));");
        assertNotNull(info);
        assertEquals("add", info.signatures.get(0).name);
        assertEquals(1, info.argumentIndex);
    }

    @Test
    public void anUnknownMethodYieldsNothing() {
        assertNull(inMethod("nowhere(|);"));
        assertNull(inMethod("userName.nothingLikeThis(|);"));
    }
}
