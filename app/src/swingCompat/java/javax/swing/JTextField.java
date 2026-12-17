package javax.swing;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.List;

public class JTextField extends JComponent {
    private String text;
    private boolean editable=true;
    private final List<ActionListener> listeners=new ArrayList<>();
    public JTextField() { this("",0); }
    public JTextField(String text) { this(text,0); }
    public JTextField(int columns) { this("",columns); }
    public JTextField(String text,int columns) {
        this.text=text == null ? "" : text; setBackground(Color.white); setForeground(Color.black);
        setSize(columns>0 ? columns*12 : 120,32);
    }
    public String getText() { return text; }
    public void setText(String text) { this.text=text == null ? "" : text; repaint(); }
    public void setEditable(boolean editable) { this.editable=editable; }
    public boolean isEditable() { return editable; }
    public void addActionListener(ActionListener l) { if (l!=null) listeners.add(l); }
    public void removeActionListener(ActionListener l) { listeners.remove(l); }
    public void postActionEvent() {
        ActionEvent event=new ActionEvent(this,1001,text);
        for (ActionListener l : new ArrayList<>(listeners)) l.actionPerformed(event);
    }
    @Override protected void paintComponent(Graphics g) {
        Color old=g.getColor(); g.setColor(getBackground()); g.fillRect(getAbsoluteX(),getAbsoluteY(),getWidth(),getHeight());
        g.setColor(new Color(170,170,170)); g.drawRect(getAbsoluteX(),getAbsoluteY(),getWidth(),getHeight());
        if (!text.isEmpty()) { g.setColor(getForeground()); g.drawString(text,getAbsoluteX()+6,getAbsoluteY()+getHeight()*2/3); }
        g.setColor(old);
    }
}
