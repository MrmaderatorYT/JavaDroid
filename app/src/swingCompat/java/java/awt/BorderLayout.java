package java.awt;

public class BorderLayout implements LayoutManager {
    public static final String NORTH="North", SOUTH="South", EAST="East", WEST="West", CENTER="Center";
    private final int hgap,vgap;
    private Component north,south,east,west,center;
    public BorderLayout() { this(0,0); }
    public BorderLayout(int hgap,int vgap) { this.hgap=Math.max(0,hgap); this.vgap=Math.max(0,vgap); }
    @Override public void addLayoutComponent(String name, Component comp) {
        if (NORTH.equals(name)) north=comp; else if(SOUTH.equals(name)) south=comp;
        else if(EAST.equals(name)) east=comp; else if(WEST.equals(name)) west=comp; else center=comp;
    }
    @Override public void removeLayoutComponent(Component comp) {
        if(comp==north) north=null; if(comp==south) south=null; if(comp==east) east=null; if(comp==west) west=null; if(comp==center) center=null;
    }
    @Override public Dimension preferredLayoutSize(Container parent) {
        Dimension n=size(north),s=size(south),e=size(east),w=size(west),c=size(center);
        int middle=w.width+e.width+c.width+(w.width>0?hgap:0)+(e.width>0?hgap:0);
        int height=Math.max(c.height,Math.max(w.height,e.height))+n.height+s.height+(n.height>0?vgap:0)+(s.height>0?vgap:0);
        return new Dimension(Math.max(middle,Math.max(n.width,s.width)),height);
    }
    private Dimension size(Component c) { return c!=null && c.isVisible() ? c.getPreferredSize() : new Dimension(0,0); }
    @Override public Dimension minimumLayoutSize(Container parent) { return preferredLayoutSize(parent); }
    @Override public void layoutContainer(Container parent) {
        int left=0,top=0,right=parent.getWidth(),bottom=parent.getHeight();
        if(north!=null && north.isVisible()) { int h=Math.min(bottom,size(north).height); north.setBounds(0,top,right,h); top+=h+vgap; }
        if(south!=null && south.isVisible()) { int h=Math.min(Math.max(0,bottom-top),size(south).height); south.setBounds(0,bottom-h,right,h); bottom-=h+vgap; }
        if(west!=null && west.isVisible()) { int w=Math.min(right,size(west).width); west.setBounds(left,top,w,Math.max(0,bottom-top)); left+=w+hgap; }
        if(east!=null && east.isVisible()) { int w=Math.min(Math.max(0,right-left),size(east).width); east.setBounds(right-w,top,w,Math.max(0,bottom-top)); right-=w+hgap; }
        if(center!=null && center.isVisible()) center.setBounds(left,top,Math.max(0,right-left),Math.max(0,bottom-top));
    }
}
