package javax.swing;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.LayoutManager;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;

/** A lightweight frame rendered through the Android Swing bridge. */
public class JFrame extends Container {
    public static final int DO_NOTHING_ON_CLOSE=0, HIDE_ON_CLOSE=1, DISPOSE_ON_CLOSE=2, EXIT_ON_CLOSE=3;
    private static final Object WINDOW_LOCK = new Object();
    private static int visibleWindows;
    private static Thread windowKeeper;
    private final long session = SwingUtilities.compatSession();
    private String title;
    private Container contentPane;
    private int defaultCloseOperation=HIDE_ON_CLOSE;
    private Component focused;
    private boolean repaintQueued;

    public JFrame() { this(""); }
    public JFrame(String title) {
        super.setVisible(false);
        this.title=title; width=480; height=360;
        contentPane=new JPanel(new BorderLayout());
        super.add(contentPane); contentPane.setBounds(0,0,width,height);
        setBackground(new Color(245,245,245));
    }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title=title; repaint(); }
    public void setDefaultCloseOperation(int operation) { defaultCloseOperation=operation; }
    public int getDefaultCloseOperation() { return defaultCloseOperation; }
    public Container getContentPane() { return contentPane; }
    public void setContentPane(Container pane) {
        if (pane==null) throw new IllegalArgumentException("content pane");
        if(contentPane!=null) super.remove(contentPane);
        contentPane=pane; super.add(pane); pane.setBounds(0,0,getWidth(),getHeight()); repaint();
    }
    @Override public Component add(Component comp) { return contentPane.add(comp); }
    @Override public void add(Component comp,Object constraints) { contentPane.add(comp,constraints); }
    @Override public void setLayout(LayoutManager manager) { if(contentPane!=null) contentPane.setLayout(manager); else super.setLayout(manager); }
    @Override public void setSize(int w,int h) { super.setSize(w,h); if(contentPane!=null) contentPane.setBounds(0,0,w,h); repaint(); }
    public void pack() { Dimension d=contentPane.getPreferredSize(); setSize(d.width,d.height); }
    public void setLocationRelativeTo(Component component) { /* Centering is handled by the Android viewer. */ }
    public void dispose() { setVisible(false); }
    /** Stop an abandoned compatibility session without invoking user overrides. */
    public final synchronized void forceDispose() {
        if (!isVisible()) return;
        synchronized (WINDOW_LOCK) { visibleWindows=Math.max(0,visibleWindows-1); WINDOW_LOCK.notifyAll(); }
        super.setVisible(false); focused=null;
        if (session==0) bridge("postClose",new Class<?>[0]);
        else bridge("closeCompatWindow",new Class<?>[]{Object.class,long.class},this,session);
    }
    @Override public synchronized void setVisible(boolean visible) {
        boolean changed = visible != isVisible();
        if (visible) {
            if (session == 0) bridge("setCompatWindow",new Class<?>[]{Object.class},this);
            else if (!Boolean.TRUE.equals(bridgeResult("registerCompatWindow",new Class<?>[]{Object.class,long.class},this,session))) return;
        }
        if (changed) synchronized (WINDOW_LOCK) {
            if (visible) {
                visibleWindows++;
                if (windowKeeper == null) {
                    windowKeeper = new Thread(() -> {
                        synchronized (WINDOW_LOCK) {
                            while (visibleWindows > 0) {
                                try { WINDOW_LOCK.wait(); } catch (InterruptedException ignored) { }
                            }
                            windowKeeper = null;
                        }
                    }, "Swing-window-lifetime");
                    windowKeeper.setDaemon(false);
                    windowKeeper.start();
                }
            } else { visibleWindows = Math.max(0, visibleWindows-1); WINDOW_LOCK.notifyAll(); }
        }
        super.setVisible(visible);
        if (!visible && changed) {
            focused=null;
            if (session==0) bridge("postClose",new Class<?>[0]);
            else bridge("closeCompatWindow",new Class<?>[]{Object.class,long.class},this,session);
        }
    }
    @Override public synchronized void repaint() {
        if (!isVisible() || repaintQueued) return;
        repaintQueued=true;
        SwingUtilities.invokeLater(() -> {
            synchronized (JFrame.this) { repaintQueued=false; }
            if(isVisible() && isCurrentOwner()) renderToBridge();
        });
    }
    private void renderToBridge() {
        try {
            contentPane.setBounds(0,0,getWidth(),getHeight());
            contentPane.validate();
            int w=Math.max(1,Math.min(getWidth(),1920)), h=Math.max(1,Math.min(getHeight(),1920));
            BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
            Graphics g=image.createGraphics(); paint(g);
            if(session==0) bridge("postPixels",new Class<?>[]{String.class,int[].class,int.class,int.class},title,image.getPixels(),w,h);
            else bridge("postCompatPixels",new Class<?>[]{Object.class,long.class,String.class,int[].class,int.class,int.class},this,session,title,image.getPixels(),w,h);
        } catch (Throwable error) { error.printStackTrace(); }
    }
    private boolean isCurrentOwner() {
        return session==0 || Boolean.TRUE.equals(bridgeResult("isCompatOwnerActive",new Class<?>[]{Object.class,long.class},this,session));
    }
    private void keyboard(String text,boolean multiline) {
        if(session==0) bridge("showKeyboard",new Class<?>[]{String.class,boolean.class},text,multiline);
        else bridge("showCompatKeyboard",new Class<?>[]{Object.class,long.class,String.class,boolean.class},this,session,text,multiline);
    }
    private static void bridge(String method,Class<?>[] types,Object... args) { bridgeResult(method,types,args); }
    private static Object bridgeResult(String method,Class<?>[] types,Object... args) {
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> cls;
            try { cls = Class.forName("com.ccs.javadroid.swing.SwingBridge", true, loader); }
            catch (ClassNotFoundException missing) { cls = Class.forName("com.ccs.javadroid.swing.SwingBridge", true, ClassLoader.getSystemClassLoader()); }
            return cls.getMethod(method,types).invoke(null,args);
        }
        catch (ClassNotFoundException | NoSuchMethodException ignored) { /* No viewer is attached. */ }
        catch (ReflectiveOperationException error) { error.printStackTrace(); }
        return null;
    }
    private Component hit(Container parent,int x,int y) {
        Component[] children=parent.getComponents();
        for(int i=children.length-1;i>=0;i--) {
            Component child=children[i];
            if(!child.isVisible() || !child.isEnabled()) continue;
            int cx=child.getAbsoluteX(), cy=child.getAbsoluteY();
            if(x<cx || y<cy || x>=cx+child.getWidth() || y>=cy+child.getHeight()) continue;
            if(child instanceof Container) { Component nested=hit((Container)child,x,y); if(nested!=null) return nested; }
            return child;
        }
        return null;
    }
    /** Viewer calls this using image-space coordinates. */
    public void dispatchTouch(int x,int y) {
        SwingUtilities.invokeLater(() -> {
            if (!isVisible() || !isCurrentOwner()) return;
            Component target=hit(contentPane,x,y);
            if(target instanceof JButton) { focused=null; ((JButton)target).doClick(); }
            else if(target instanceof JTextField && ((JTextField)target).isEditable()) {
                focused=target; keyboard(((JTextField)target).getText(),false);
            } else if(target instanceof JTextArea && ((JTextArea)target).isEditable()) {
                focused=target; keyboard(((JTextArea)target).getText(),true);
            } else focused=null;
        });
    }
    /** Replaces focused text with the viewer's current input buffer. */
    public void dispatchText(String text) {
        SwingUtilities.invokeLater(() -> {
            if (!isVisible() || !isCurrentOwner()) return;
            if(focused instanceof JTextField && ((JTextField)focused).isEditable()) ((JTextField)focused).setText(text);
            else if(focused instanceof JTextArea && ((JTextArea)focused).isEditable()) ((JTextArea)focused).setText(text);
        });
    }
    public void dispatchEnter() {
        SwingUtilities.invokeLater(() -> { if(isVisible() && isCurrentOwner() && focused instanceof JTextField) ((JTextField)focused).postActionEvent(); });
    }
    public void dispatchClose() {
        SwingUtilities.invokeLater(() -> { if(isVisible() && isCurrentOwner() && defaultCloseOperation!=DO_NOTHING_ON_CLOSE) dispose(); });
    }
}
