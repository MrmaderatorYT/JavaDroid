import com.ccs.javadroid.swing.SwingBridge;
import com.ccs.javadroid.tools.compilers.RunCancellation;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
public class BridgeTest {
 public static class Window {
  final CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1), disposed=new CountDownLatch(1), releaseDispose=new CountDownLatch(1);
  final AtomicInteger calls=new AtomicInteger();
  public void dispatchTouch(int x,int y){ calls.incrementAndGet(); entered.countDown(); try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();} }
  public void dispose(){ disposed.countDown(); try{releaseDispose.await();}catch(InterruptedException e){Thread.currentThread().interrupt();} }
 }
 public static void main(String[] args) throws Exception {
  Window old=new Window(); SwingBridge.beginCompatSession(1); if(!SwingBridge.registerCompatWindow(old,1)) throw new AssertionError("register");
  SwingBridge.dispatchTouch(1,2); if(!old.entered.await(1,TimeUnit.SECONDS)) throw new AssertionError("input");
  SwingBridge.dispatchTouch(3,4); long start=System.nanoTime(); SwingBridge.forceCloseCompat();
  if(System.nanoTime()-start>TimeUnit.SECONDS.toNanos(1)) throw new AssertionError("blocked stop");
  if(!old.disposed.await(1,TimeUnit.SECONDS)) throw new AssertionError("dispose not scheduled");
  RunCancellation.current=2; SwingBridge.beginCompatSession(2); Window next=new Window();
  if(!SwingBridge.registerCompatWindow(next,2)) throw new AssertionError("new register");
  SwingBridge.closeCompatWindow(old,1); if(!SwingBridge.isCompatOwnerActive(next,2)) throw new AssertionError("stale close");
  if(SwingBridge.registerCompatWindow(old,1)) throw new AssertionError("stale reopen");
  old.release.countDown(); SwingBridge.dispatchTouch(5,6);
  if(!next.entered.await(1,TimeUnit.SECONDS)) throw new AssertionError("new input not delivered");
  if(old.calls.get()!=1) throw new AssertionError("stale input");
  next.release.countDown(); old.releaseDispose.countDown(); SwingBridge.closeCompatWindow(next,2);
  System.out.println("Bridge lifecycle PASS");
 }
}
