package javax.swing.border;

import java.awt.Component;
import java.awt.Graphics;

public interface Border {
    void paintBorder(Component c, Graphics g, int x, int y, int width, int height);
}
