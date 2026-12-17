package java.awt;

public class GridLayout implements LayoutManager {
    private final int rows, cols, hgap, vgap;
    public GridLayout() { this(1,0,0,0); }
    public GridLayout(int rows,int cols) { this(rows,cols,0,0); }
    public GridLayout(int rows,int cols,int hgap,int vgap) {
        if (rows<0 || cols<0 || (rows==0 && cols==0)) throw new IllegalArgumentException("rows and columns");
        this.rows=rows; this.cols=cols; this.hgap=Math.max(0,hgap); this.vgap=Math.max(0,vgap);
    }
    @Override public void addLayoutComponent(String name, Component comp) {}
    @Override public void removeLayoutComponent(Component comp) {}
    @Override public Dimension preferredLayoutSize(Container parent) {
        int n=parent.getComponentCount(); if(n==0) return new Dimension(0,0);
        int r=rows>0 ? rows : (n+cols-1)/cols, c=rows>0 ? (n+rows-1)/rows : cols, w=0,h=0;
        for(Component child:parent.getComponents()) { Dimension d=child.getPreferredSize(); w=Math.max(w,d.width); h=Math.max(h,d.height); }
        return new Dimension(c*w+(c-1)*hgap,r*h+(r-1)*vgap);
    }
    @Override public Dimension minimumLayoutSize(Container parent) { return preferredLayoutSize(parent); }
    @Override public void layoutContainer(Container parent) {
        Component[] all=parent.getComponents(); int n=all.length; if(n==0) return;
        int r=rows>0 ? rows : (n+cols-1)/cols, c=rows>0 ? (n+rows-1)/rows : cols;
        int w=Math.max(0,(parent.getWidth()-(c-1)*hgap)/c), h=Math.max(0,(parent.getHeight()-(r-1)*vgap)/r);
        for(int i=0;i<n;i++) all[i].setBounds((i%c)*(w+hgap),(i/c)*(h+vgap),w,h);
    }
}
