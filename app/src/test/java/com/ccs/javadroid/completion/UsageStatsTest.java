package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class UsageStatsTest {

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static Candidate method(String name, String tail) {
        Candidate c = new Candidate(Candidate.Kind.METHOD, name);
        c.tail = tail;
        return c;
    }

    @Test
    public void whatWasNeverPickedGetsNoBoost() {
        assertEquals(0, new UsageStats(null).boost("java", method("trim", "()")));
    }

    @Test
    public void everyPickAddsUntilTheCeiling() {
        UsageStats stats = new UsageStats(null);
        Candidate trim = method("trim", "()");
        stats.record("java", trim);
        int once = stats.boost("java", trim);
        stats.record("java", trim);
        int twice = stats.boost("java", trim);
        assertTrue(once > 0 && twice > once);
        for (int i = 0; i < 100; i++) stats.record("java", trim);
        assertEquals(UsageStats.MAX_BOOST, stats.boost("java", trim));
    }

    @Test
    public void overloadsAndLanguagesAreCountedApart() {
        UsageStats stats = new UsageStats(null);
        stats.record("java", method("substring", "(int beginIndex)"));
        assertEquals(0, stats.boost("java", method("substring", "(int beginIndex, int endIndex)")));
        assertEquals(0, stats.boost("kotlin", method("substring", "(int beginIndex)")));
    }

    @Test
    public void aRecentPickCountsForMoreThanAnOldOne() {
        UsageStats stats = new UsageStats(null);
        Candidate old = method("trim", "()");
        Candidate recent = method("strip", "()");
        stats.record("java", old);
        for (int i = 0; i < 40; i++) stats.record("java", method("m" + i, "()"));
        stats.record("java", recent);
        assertTrue(stats.boost("java", recent) > stats.boost("java", old));
    }

    @Test
    public void localNamesAreNotRemembered() {
        UsageStats stats = new UsageStats(null);
        Candidate local = new Candidate(Candidate.Kind.LOCAL, "index");
        stats.record("java", local);
        assertEquals(0, stats.boost("java", local));
    }

    @Test
    public void theCountsSurviveARestart() throws Exception {
        File file = new File(folder.getRoot(), "usage.tsv");
        UsageStats stats = new UsageStats(file);
        Candidate trim = method("trim", "()");
        stats.record("java", trim);
        stats.record("java", trim);
        stats.flush();
        assertEquals(stats.boost("java", trim), new UsageStats(file).boost("java", trim));
    }

    @Test
    public void aDamagedFileIsIgnored() throws Exception {
        File file = new File(folder.getRoot(), "usage.tsv");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("java|M:trim()\tnot a number\t3\n".getBytes(StandardCharsets.UTF_8));
        }
        UsageStats stats = new UsageStats(file);
        assertEquals(0, stats.boost("java", method("trim", "()")));
        stats.record("java", method("trim", "()"));
        stats.flush();
        assertTrue(new UsageStats(file).boost("java", method("trim", "()")) > 0);
    }
}
