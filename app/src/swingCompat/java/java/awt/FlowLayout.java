package java.awt;

public class FlowLayout implements LayoutManager {
    public static final int LEFT=0, CENTER=1, RIGHT=2;
    private final int align, hgap, vgap;
    public FlowLayout() { this(CENTER,5,5); }
    public FlowLayout(int align) { this(align,5,5); }
    public FlowLayout(int align, int hgap, int vgap) { this.align=align; this.hgap=Math.max(0,hgap); this.vgap=Math.max(0,vgap); }
    @Override public void addLayoutComponent(String name, Component comp) {}
    @Override public void removeLayoutComponent(Component comp) {}
    @Override public Dimension preferredLayoutSize(Container parent) {
        int w=hgap, h=0; for (Component c: parent.getComponents()) if(c.isVisible()) { Dimension d=c.getPreferredSize(); w+=d.width+hgap; h=Math.max(h,d.height); }
        return new Dimension(w,h+2*vgap);
    }
    @Override public Dimension minimumLayoutSize(Container parent) { return preferredLayoutSize(parent); }
    @Override public void layoutContainer(Container parent) {
        Component[] all=parent.getComponents(); int index=0,y=vgap, available=Math.max(0,parent.getWidth()-2*hgap);
        while (index<all.length) {
            int first=index, width=0,height=0;
            while (index<all.length) {
                Component c=all[index]; if (!c.isVisible()) { index++; continue; }
                Dimension d=c.getPreferredSize(); int next=width==0 ? d.width : width+hgap+d.width;
                if (width>0 && next>available) break;
                width=next; height=Math.max(height,d.height); index++;
            }
            int x=hgap + (align==RIGHT ? Math.max(0,available-width) : align==CENTER ? Math.max(0,(available-width)/2) : 0);
            for (int i=first;i<index;i++) if(all[i].isVisible()) { Dimension d=all[i].getPreferredSize(); all[i].setBounds(x,y+(height-d.height)/2,d.width,d.height); x+=d.width+hgap; }
            y+=height+vgap;
        }
    }
}
