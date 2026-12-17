package com.ccs.javadroid.swing;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class SwingOutputParserTest {
    @Test public void splitPrefixAndPayloadNeverLeakIntoConsole() {
        StringBuilder console=new StringBuilder(); List<String> records=new ArrayList<>();
        SwingOutputParser parser=new SwingOutputParser(console::append,records::add);
        String stream="Prompt: "+SwingOutputParser.PREFIX+"TITLE:0J/RgNC40LLRltGC\n"+SwingOutputParser.PREFIX+"FRAME:YWJj\nDone\n";
        for(int i=0;i<stream.length();i++)parser.accept(stream.substring(i,i+1));
        parser.finish();
        assertEquals("Prompt: Done\n",console.toString());
        assertEquals(Arrays.asList("TITLE:0J/RgNC40LLRltGC","FRAME:YWJj"),records);
    }
    @Test public void promptAppearsBeforeNewlineAndPartialMarkerIsRetained() {
        StringBuilder console=new StringBuilder(); List<String> records=new ArrayList<>();
        SwingOutputParser parser=new SwingOutputParser(console::append,records::add);
        parser.accept("Input? "); assertEquals("Input? ",console.toString());
        parser.accept("\u001eJAVA"); assertEquals("Input? ",console.toString());
        parser.accept("DROID:SWING_CLOSE\n"); assertEquals(Collections.singletonList("CLOSE"),records);
    }
    @Test public void unfinishedFrameIsNotPrintedOnStop() {
        StringBuilder console=new StringBuilder();
        SwingOutputParser parser=new SwingOutputParser(console::append,r->fail());
        parser.accept("ready\n"+SwingOutputParser.PREFIX+"FRAME:partial");parser.finish();
        assertEquals("ready\n",console.toString());
    }
}
