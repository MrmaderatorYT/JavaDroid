import javax.swing.*;
import com.ccs.javadroid.swing.SwingBridge;
import java.util.concurrent.atomic.AtomicReference;
public class SwingHarness {
  public static void main(String[] args) throws Exception {
    if(SwingUtilities.isEventDispatchThread()) throw new AssertionError("main must not be EDT");
    AtomicReference<Thread> edt=new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> edt.set(Thread.currentThread()));
    SwingUtilities.invokeAndWait(() -> { if(edt.get()!=Thread.currentThread() || !SwingUtilities.isEventDispatchThread()) throw new AssertionError("EDT not serial"); });
    try {
      SwingUtilities.invokeAndWait(() -> { throw new IllegalStateException("expected"); });
      throw new AssertionError("invokeAndWait lost exception");
    } catch (java.lang.reflect.InvocationTargetException expected) {
      if (!(expected.getCause() instanceof IllegalStateException)) throw expected;
    }
    JFrame frame=new JFrame("test"); frame.setSize(400,280); frame.setLayout(null);
    JTextField input=new JTextField(); input.setBounds(10,10,200,40); frame.add(input);
    JTextArea area=new JTextArea(); area.setBounds(10,60,200,40); frame.add(area);
    JLabel result=new JLabel("initial"); result.setBounds(10,170,300,30); frame.add(result);
    JButton button=new JButton("Go"); button.setBounds(10,110,100,40); frame.add(button);
    button.addActionListener(e -> { if (!SwingUtilities.isEventDispatchThread()) throw new AssertionError("listener off EDT"); result.setText(input.getText()+":"+area.getText()); });
    JPanel group=new JPanel(new java.awt.GridLayout(1,2)); group.setBounds(220,10,160,50);
    JButton left=new JButton("Left"), right=new JButton("Right");
    java.util.concurrent.atomic.AtomicInteger clicks=new java.util.concurrent.atomic.AtomicInteger();
    right.addActionListener(e -> clicks.incrementAndGet()); group.add(left); group.add(right); frame.add(group);
    frame.setVisible(true); SwingUtilities.invokeAndWait(() -> {});
    if(SwingBridge.frame != frame || SwingBridge.renders==0) throw new AssertionError("no frame");
    frame.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(frame,20,20);
    frame.getClass().getMethod("dispatchText",String.class).invoke(frame,"Ada");
    SwingUtilities.invokeAndWait(() -> {});
    if(!input.getText().equals("Ada") || SwingBridge.multi) throw new AssertionError("single input");
    frame.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(frame,20,70);
    SwingBridge.text.clear();
    frame.getClass().getMethod("dispatchText",String.class).invoke(frame,"line1\nline2");
    SwingUtilities.invokeAndWait(() -> {}); SwingUtilities.invokeAndWait(() -> {});
    if(!area.getText().equals("line1\nline2") || !SwingBridge.multi) throw new AssertionError("multiline input");
    if(!SwingBridge.text.contains("line1|11,61,198,38") || !SwingBridge.text.contains("line2|11,61,198,38"))
      throw new AssertionError("multiline clip or missing line: "+SwingBridge.text);
    area.setRows(5); area.setColumns(10); area.setLineWrap(true); area.setWrapStyleWord(true);
    if(area.getRows()!=5 || area.getColumns()!=10 || !area.getLineWrap() || !area.getWrapStyleWord()) throw new AssertionError("area settings");
    if(area.getPreferredSize().width!=120 || area.getPreferredSize().height!=100) throw new AssertionError("area size");
    SwingBridge.text.clear();
    area.setText("one two three four five six seven eight");
    SwingUtilities.invokeAndWait(() -> {}); SwingUtilities.invokeAndWait(() -> {});
    if(SwingBridge.text.size()<2) throw new AssertionError("line wrap did not wrap: "+SwingBridge.text);
    area.setText("line1\nline2");
    SwingUtilities.invokeAndWait(() -> {});
    frame.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(frame,20,120);
    SwingUtilities.invokeAndWait(() -> {});
    if(!result.getText().equals("Ada:line1\nline2")) throw new AssertionError("button action: "+result.getText());
    frame.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(frame,320,20);
    SwingUtilities.invokeAndWait(() -> {});
    if(clicks.get()!=1) throw new AssertionError("nested grid hit test");
    right.setEnabled(false);
    frame.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(frame,320,20);
    SwingUtilities.invokeAndWait(() -> {});
    if(clicks.get()!=1) throw new AssertionError("disabled button clicked");
    SwingBridge.clippedHandled=false;
    java.awt.image.BufferedImage image=new java.awt.image.BufferedImage(40,40,2);
    Object graphics=image.getClass().getMethod("createGraphics").invoke(image);
    graphics.getClass().getMethod("drawStringClipped",String.class,int.class,int.class,int.class,int.class,int.class,int.class)
        .invoke(graphics,"MMMM",8,18,10,4,8,12);
    boolean ink=false;
    for(int y=0;y<40;y++) for(int x=0;x<40;x++) {
      boolean changed=image.getRGB(x,y)!=0xfff0f0f0;
      if(changed && (x<10 || x>=18 || y<4 || y>=16)) throw new AssertionError("text escaped clip");
      ink |= changed;
    }
    if(!ink) throw new AssertionError("no fallback text rendered");
    frame.getClass().getMethod("dispatchClose").invoke(frame);
    SwingUtilities.invokeAndWait(() -> {});
    SwingBridge.session=21;
    SwingUtilities.class.getMethod("configureCompatSession",long.class).invoke(null,21L);
    JFrame old=new JFrame("old"); old.setSize(100,100); old.setLayout(null);
    JButton oldButton=new JButton("old"); oldButton.setBounds(0,0,60,30);
    java.util.concurrent.atomic.AtomicInteger staleClicks=new java.util.concurrent.atomic.AtomicInteger();
    oldButton.addActionListener(e -> staleClicks.incrementAndGet()); old.add(oldButton);
    old.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE); old.setVisible(true);
    SwingUtilities.invokeAndWait(() -> {});
    old.getClass().getMethod("dispatchClose").invoke(old); SwingUtilities.invokeAndWait(() -> {});
    if(SwingBridge.frame!=old || !old.isVisible()) throw new AssertionError("DO_NOTHING closed");
    java.util.concurrent.CountDownLatch started=new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
    SwingUtilities.invokeLater(() -> { started.countDown(); try { release.await(); } catch(InterruptedException ignored) {} });
    started.await();
    old.getClass().getMethod("dispatchTouch",int.class,int.class).invoke(old,10,10);
    SwingBridge.frame=null; SwingBridge.session=22;
    SwingUtilities.class.getMethod("configureCompatSession",long.class).invoke(null,22L);
    JFrame next=new JFrame("next"); next.setSize(100,100); next.setVisible(true);
    release.countDown(); SwingUtilities.invokeAndWait(() -> {});
    if(staleClicks.get()!=0 || SwingBridge.frame!=next) throw new AssertionError("retired event reached new run");
    old.dispose();
    if(SwingBridge.frame!=next) throw new AssertionError("retired close closed new frame");
    next.dispose();
    System.out.println("Swing integration PASS");
  }
}
