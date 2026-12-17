package java.awt;

import java.util.ArrayList;
import java.util.List;

public class Container extends Component {
    public final List<Component> components = new ArrayList<>();
    public LayoutManager layout;
    public Component add(Component comp) { addImpl(comp, null); return comp; }
    public void add(Component comp, Object constraints) { addImpl(comp, constraints); }
    private void addImpl(Component comp, Object constraints) {
        if (comp == null) throw new NullPointerException("component");
        if (comp.parent != null) comp.parent.remove(comp);
        components.add(comp); comp.parent=this;
        if (layout != null) layout.addLayoutComponent(constraints instanceof String ? (String) constraints : null, comp);
        repaint();
    }
    public void remove(Component comp) {
        if (components.remove(comp)) {
            if (layout != null) layout.removeLayoutComponent(comp);
            if (comp.parent == this) comp.parent=null;
            repaint();
        }
    }
    public void removeAll() { for (Component c : getComponents()) remove(c); }
    public void setLayout(LayoutManager mgr) { layout=mgr; }
    public LayoutManager getLayout() { return layout; }
    public Component[] getComponents() { return components.toArray(new Component[0]); }
    public int getComponentCount() { return components.size(); }
    public void doLayout() { if (layout != null) layout.layoutContainer(this); }
    public void validate() {
        doLayout();
        for (Component child : getComponents()) if (child instanceof Container) ((Container) child).validate();
    }
    @Override public Dimension getPreferredSize() {
        if (layout == null || components.isEmpty()) return super.getPreferredSize();
        Dimension configured = super.getPreferredSize();
        Dimension computed = layout.preferredLayoutSize(this);
        return new Dimension(Math.max(configured.width,computed.width),Math.max(configured.height,computed.height));
    }
    @Override public void paint(Graphics g) {
        super.paint(g);
        for (Component c : getComponents()) if (c.isVisible()) c.paint(g);
    }
}
