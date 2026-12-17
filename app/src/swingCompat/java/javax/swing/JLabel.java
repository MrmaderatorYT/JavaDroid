package javax.swing;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;

public class JLabel extends JComponent {
    private String text;

    public JLabel() { this(""); }
    public JLabel(String text) {
        this.text = text;
        setForeground(Color.black);
        setSize(120, 30);
    }

    public String getText() { return text; }
    public void setText(String text) { this.text = text; repaint(); }

    @Override
    protected void paintComponent(Graphics g) {
        if (text != null && !text.isEmpty()) {
            Color old = g.getColor();
            g.setColor(getForeground() != null ? getForeground() : Color.black);
            g.drawString(text, getAbsoluteX() + 5, getAbsoluteY() + (getHeight() * 2 / 3));
            g.setColor(old);
        }
    }
}
