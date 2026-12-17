package javax.swing;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.List;

public class JButton extends JComponent {
    private String text;
    private final List<ActionListener> listeners = new ArrayList<>();

    public JButton() { this(""); }
    public JButton(String text) {
        this.text = text;
        setBackground(new Color(225, 225, 225));
        setForeground(Color.black);
        setSize(100, 35);
    }

    public String getText() { return text; }
    public void setText(String text) { this.text = text; repaint(); }

    public void addActionListener(ActionListener l) {
        if (l != null) listeners.add(l);
    }

    public void removeActionListener(ActionListener l) {
        listeners.remove(l);
    }

    public void doClick() {
        if (!isEnabled()) return;
        Runnable dispatch = () -> {
            ActionEvent e = new ActionEvent(this, 1001, text);
            for (ActionListener l : new ArrayList<>(listeners)) l.actionPerformed(e);
        };
        if (SwingUtilities.isEventDispatchThread()) dispatch.run();
        else SwingUtilities.invokeLater(dispatch);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Color old = g.getColor();
        g.setColor(getBackground());
        g.fillRoundRect(getAbsoluteX(), getAbsoluteY(), getWidth(), getHeight(), 6, 6);
        g.setColor(new Color(180, 180, 180));
        g.drawRoundRect(getAbsoluteX(), getAbsoluteY(), getWidth(), getHeight(), 6, 6);

        if (text != null && !text.isEmpty()) {
            g.setColor(getForeground());
            g.drawString(text, getAbsoluteX() + 15, getAbsoluteY() + (getHeight() * 2 / 3));
        }
        g.setColor(old);
    }
}
