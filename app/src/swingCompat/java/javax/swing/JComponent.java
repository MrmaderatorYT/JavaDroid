package javax.swing;

import java.awt.Color;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import javax.swing.border.Border;

public class JComponent extends Container {
    private Border border;
    private boolean opaque = true;

    public void setBorder(Border border) { this.border = border; }
    public Border getBorder() { return border; }

    public void setOpaque(boolean isOpaque) { this.opaque = isOpaque; }
    public boolean isOpaque() { return opaque; }

    @Override
    public void paint(Graphics g) {
        if (opaque && getBackground() != null) {
            Color old = g.getColor();
            g.setColor(getBackground());
            g.fillRect(getAbsoluteX(), getAbsoluteY(), getWidth(), getHeight());
            g.setColor(old);
        }
        paintComponent(g);
        super.paint(g);
    }

    protected void paintComponent(Graphics g) {}
}
