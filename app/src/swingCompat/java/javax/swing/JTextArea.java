package javax.swing;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;

public class JTextArea extends JComponent {
    private String text;
    private boolean editable=true, lineWrap, wrapStyleWord;
    private int rows,columns;
    public JTextArea() { this("",0,0); }
    public JTextArea(String text) { this(text,0,0); }
    public JTextArea(int rows,int columns) { this("",rows,columns); }
    public JTextArea(String text,int rows,int columns) {
        if(rows<0 || columns<0) throw new IllegalArgumentException("rows and columns must be nonnegative");
        this.text=text==null ? "" : text; this.rows=rows; this.columns=columns;
        setBackground(Color.white); setForeground(Color.black);
        setSize(columns>0 ? columns*12 : 200,rows>0 ? rows*20 : 100);
    }
    public String getText() { return text; }
    public void setText(String text) { this.text=text==null ? "" : text; repaint(); }
    public void append(String str) { if(str!=null) setText(text+str); }
    public void setEditable(boolean editable) { this.editable=editable; }
    public boolean isEditable() { return editable; }
    public int getRows() { return rows; }
    public void setRows(int rows) {
        if(rows<0) throw new IllegalArgumentException("rows");
        this.rows=rows; updatePreferredSize();
    }
    public int getColumns() { return columns; }
    public void setColumns(int columns) {
        if(columns<0) throw new IllegalArgumentException("columns");
        this.columns=columns; updatePreferredSize();
    }
    private void updatePreferredSize() {
        setPreferredSize(new Dimension(columns>0 ? columns*12 : 200,rows>0 ? rows*20 : 100));
        repaint();
    }
    public void setLineWrap(boolean wrap) { lineWrap=wrap; repaint(); }
    public boolean getLineWrap() { return lineWrap; }
    public void setWrapStyleWord(boolean word) { wrapStyleWord=word; repaint(); }
    public boolean getWrapStyleWord() { return wrapStyleWord; }
    @Override protected void paintComponent(Graphics g) {
        int left=getAbsoluteX(), top=getAbsoluteY(), width=getWidth(), height=getHeight();
        Color old=g.getColor(); g.setColor(getBackground()); g.fillRect(left,top,width,height);
        g.setColor(new Color(170,170,170)); g.drawRect(left,top,width,height);
        if(width<=12 || height<=2) { g.setColor(old); return; }
        Font oldFont=g.getFont(); if(getFont()!=null) g.setFont(getFont());
        int fontSize=Math.max(1,g.getFont().getSize()), lineHeight=Math.max(18,fontSize+4);
        int clipX=left+1, clipY=top+1, clipWidth=width-2, clipHeight=height-2;
        int charsPerLine=Math.max(1,(width-12)/Math.max(1,(fontSize*6+6)/7));
        int baseline=top+lineHeight-4, offset=0;
        g.setColor(getForeground());
        while(offset<=text.length() && baseline<top+height) {
            int newline=text.indexOf('\n',offset), lineEnd=newline<0 ? text.length() : newline;
            if(offset==lineEnd) { baseline+=lineHeight; offset=lineEnd+1; continue; }
            while(offset<lineEnd && baseline<top+height) {
                int end=lineEnd;
                if(lineWrap && end-offset>charsPerLine) {
                    end=offset+charsPerLine;
                    if(end<lineEnd && Character.isHighSurrogate(text.charAt(end-1)) && Character.isLowSurrogate(text.charAt(end))) end--;
                    if(end<=offset) end=offset+Character.charCount(text.codePointAt(offset));
                    if(wrapStyleWord) {
                        int space=end;
                        while(space>offset && !Character.isWhitespace(text.charAt(space-1))) space--;
                        if(space>offset) end=space;
                    }
                } else if(!lineWrap) {
                    // Avoid sending megabytes of invisible text through the bridge.
                    end=Math.min(lineEnd,offset+Math.max(64,width*2));
                    if(end<lineEnd && end>offset && Character.isHighSurrogate(text.charAt(end-1)) && Character.isLowSurrogate(text.charAt(end))) end--;
                }
                g.drawStringClipped(text.substring(offset,end),left+6,baseline,clipX,clipY,clipWidth,clipHeight);
                baseline+=lineHeight;
                offset=lineWrap ? end : lineEnd;
            }
            offset=lineEnd+1;
        }
        g.setFont(oldFont); g.setColor(old);
    }
}
