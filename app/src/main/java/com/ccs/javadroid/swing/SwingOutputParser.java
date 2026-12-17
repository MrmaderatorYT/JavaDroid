package com.ccs.javadroid.swing;

import java.util.function.Consumer;

/** Separates complete GUI protocol records even when a read splits their prefix or payload. */
public final class SwingOutputParser {
    public static final String PREFIX = "\u001eJAVADROID:SWING_";
    private final StringBuilder pending = new StringBuilder();
    private final Consumer<String> console, record;
    public SwingOutputParser(Consumer<String> console, Consumer<String> record) { this.console=console; this.record=record; }
    public synchronized void accept(String chunk) {
        pending.append(chunk);
        while (pending.length()>0) {
            int marker=pending.indexOf(PREFIX);
            if (marker<0) {
                int keep=Math.min(PREFIX.length()-1,pending.length());
                while (keep>0 && !PREFIX.startsWith(pending.substring(pending.length()-keep))) keep--;
                int count=pending.length()-keep;
                if(count>0) { console.accept(pending.substring(0,count)); pending.delete(0,count); }
                return;
            }
            if(marker>0) { console.accept(pending.substring(0,marker)); pending.delete(0,marker); }
            int newline=pending.indexOf("\n");
            if(newline<0) {
                if(pending.length()>24*1024*1024) pending.setLength(0);
                return;
            }
            String value=pending.substring(PREFIX.length(),newline).replace("\r", "");
            pending.delete(0,newline+1);
            record.accept(value);
        }
    }
    public synchronized void finish() {
        if(pending.length()>0 && !pending.toString().startsWith(PREFIX)) console.accept(pending.toString());
        pending.setLength(0);
    }
}
