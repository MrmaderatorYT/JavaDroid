package java.awt;

public class Component {
    public int x, y, width = 100, height = 30;
    public Color background;
    public Color foreground;
    public Font font;
    public boolean visible = true;
    public Container parent;
    private boolean enabled = true;
    private Dimension preferredSize;

    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getAbsoluteX() { return parent == null ? x : parent.getAbsoluteX() + x; }
    public int getAbsoluteY() { return parent == null ? y : parent.getAbsoluteY() + y; }
    public void setBounds(int x, int y, int width, int height) { this.x=x; this.y=y; this.width=Math.max(0,width); this.height=Math.max(0,height); }
    public void setSize(int width, int height) { this.width=width; this.height=height; }
    public void setSize(Dimension d) { if (d != null) setSize(d.width, d.height); }
    public void setPreferredSize(Dimension d) { preferredSize = d == null ? null : new Dimension(d.width,d.height); }
    public Dimension getPreferredSize() { return preferredSize == null ? new Dimension(width,height) : new Dimension(preferredSize.width,preferredSize.height); }
    public void setBackground(Color c) { background=c; repaint(); }
    public Color getBackground() { return background; }
    public void setForeground(Color c) { foreground=c; repaint(); }
    public Color getForeground() { return foreground; }
    public void setFont(Font f) { font=f; repaint(); }
    public Font getFont() { return font; }
    public void setVisible(boolean b) { visible=b; repaint(); }
    public boolean isVisible() { return visible; }
    public void setEnabled(boolean enabled) { this.enabled=enabled; repaint(); }
    public boolean isEnabled() { return enabled; }
    public void repaint() { if (parent != null) parent.repaint(); }
    public void paint(Graphics g) {}
}
