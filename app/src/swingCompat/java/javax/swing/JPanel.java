package javax.swing;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.LayoutManager;

public class JPanel extends JComponent {
    public JPanel() {
        this(new java.awt.FlowLayout());
    }

    public JPanel(LayoutManager layout) {
        setLayout(layout);
        setBackground(new Color(240, 240, 240));
    }
}
