package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Completion of Clojure. The caret is where the bar is. */
public class ClojureCompletionEngineTest {

    private static ClojureLibrary library;

    private static JavaCompletionEngine.Result at(String text, String... others) {
        try {
            if (library == null) {
                File asset = new File("src/main/assets/completion/clojure.txt");
                if (!asset.isFile()) asset = new File("app/src/main/assets/completion/clojure.txt");
                try (Reader in = new InputStreamReader(new FileInputStream(asset), StandardCharsets.UTF_8)) {
                    library = ClojureLibrary.read(in);
                }
            }
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        List<ClojureFile> files = new ArrayList<>();
        for (String other : others) files.add(ClojureFile.parse(other));
        return ClojureCompletionEngine.complete(text.replace("|", ""), text.indexOf('|'), library, files, null,
                Collections.<JarIndex>emptyList(), false, ClojureCompletionEngineTest.class.getClassLoader());
    }

    private static List<String> names(JavaCompletionEngine.Result r) {
        List<String> out = new ArrayList<>();
        for (Candidate c : r.items) out.add(c.qualifier + c.name);
        return out;
    }

    private static Candidate named(JavaCompletionEngine.Result r, String name) {
        for (Candidate c : r.items) if ((c.qualifier + c.name).equals(name)) return c;
        throw new AssertionError(name + " not in " + names(r));
    }

    @Test
    public void coreFunctionsWithTheirArguments() {
        JavaCompletionEngine.Result r = at("(ma|)");
        assertEquals("map", r.items.get(0).name);
        assertEquals("map ", r.items.get(0).insertText);
        assertTrue(r.items.get(0).tail, r.items.get(0).tail.contains("[f coll]"));
        assertEquals("as an argument it is only a name", "map", named(at("(comp ma|)"), "map").insertText);
    }

    @Test
    public void namesAreWiderThanInJava() {
        assertTrue(names(at("(filter emp|)")).contains("empty?"));
        assertEquals("swap!", at("(swap!|").items.get(0).name);
        assertEquals("sort-b", at("(sort-b|").prefix);
    }

    @Test
    public void formsComeWithTheirShape() {
        assertEquals("let [$1]\n  $0", named(at("(le|)"), "let").snippet);
        assertEquals("not in front of what is already there", null, named(at("(le| [a 1])"), "let").snippet);
    }

    @Test
    public void localsOfTheFormsAround() {
        String text = "(defn total [price {:keys [tax rate] :as options} & others]\n  (let [amount 1 [a bb] price]\n    (+ |)))";
        JavaCompletionEngine.Result none = at(text);
        assertTrue("an empty argument does not open the list", none.items.isEmpty());
        for (String local : new String[] {"price", "tax", "rate", "options", "others", "amount", "bb"}) {
            assertTrue(local, names(at(text.replace("|", local.substring(0, 2) + "|"))).contains(local));
        }
        assertFalse(names(at("(let [amount 1])\n(am|)")).contains("amount"));
    }

    @Test
    public void ownDefinitions() {
        Candidate c = named(at("(defn area [r] (* r r))\n(ar|)"), "area");
        assertEquals(" [r]", c.tail);
        assertTrue(names(at("(defrecord Point [x y])\n(->Po|)")).contains("->Point"));
    }

    @Test
    public void aliases() {
        String ns = "(ns app (:require [clojure.string :as str] [app.util :as u]))\n";
        assertTrue(names(at(ns + "(str/up|)")).contains("upper-case"));
        assertEquals("up", at(ns + "(str/up|)").prefix);
        assertTrue(names(at(ns + "(u/he|)", "(ns app.util)\n(defn helper [x] x)\n(defn- hero [])")).contains("helper"));
        assertFalse(names(at(ns + "(u/he|)", "(ns app.util)\n(defn- hero [])")).contains("hero"));
        assertTrue("found without its alias", names(at(ns + "(upper|)")).contains("str/upper-case"));
    }

    @Test
    public void requiringNamespaces() {
        assertEquals("clojure.string :as ${1:str}$0", named(at("(ns a (:require [clojure.s|]))"), "clojure.string").snippet);
        assertTrue(names(at("(ns a (:require [app.u|]))", "(ns app.util)")).contains("app.util"));
        assertTrue(names(at("(ns a (:require [clojure.string :refer [jo|]]))")).contains("join"));
    }

    @Test
    public void javaInterop() {
        assertTrue(names(at("(.toUp| \"abc\")")).contains("toUpperCase"));
        assertTrue(names(at("(let [f (java.io.File. \"a\")] (.getN| f))")).contains("getName"));
        assertTrue(names(at("(Math/ma|)")).contains("max"));
        assertTrue(names(at("(StringBu|)")).contains("StringBuilder."));
        assertTrue(names(at("(ns a (:import [java.util Array|]))")).contains("ArrayList"));
    }

    @Test
    public void keywordsOfTheFile() {
        assertTrue(names(at("{:first-name \"a\"}\n(get m :fi|)")).contains(":first-name"));
        assertFalse(names(at("(get m :fi|)")).contains(":fi"));
    }

    @Test
    public void nothingInTextOrWhereANameIsMadeUp() {
        assertTrue(at("\"ma|\"").items.isEmpty());
        assertTrue(at("; ma|").items.isEmpty());
        assertTrue(at("(defn ma|)").items.isEmpty());
        assertTrue(at("(let [ma|])").items.isEmpty());
        assertTrue(names(at("(let [x (ma|)])")).contains("map"));
    }

    @Test
    public void everyPrefixOfAFileIsSurvivable() {
        String s = "(ns a.b (:require [c :as d :refer [e]]) (:import (java.util Map) java.io.File))\n"
                + "#_(x) (defmulti m :k) (defmethod m :a [{:keys [z] :or {z 1}}] @z '(1 \\a \\newline #\"re\" #'v))\n"
                + "(defprotocol P (f [this x])) (defn ^String g ([] 1) ([x & y] `(~x ~@y)))]\n";
        for (int i = 0; i <= s.length(); i++) {
            assertNotNull(at(s.substring(0, i) + "|" + s.substring(i)));
            assertNotNull(at(s.substring(0, i) + "|"));
        }
    }
}
