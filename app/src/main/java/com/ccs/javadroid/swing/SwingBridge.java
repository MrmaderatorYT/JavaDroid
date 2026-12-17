package com.ccs.javadroid.swing;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Connects either the ART toolkit or the isolated Java SE guest to its Android window. */
public final class SwingBridge {
    public interface WindowListener {
        void onWindowUpdated(String title, Bitmap frame, int width, int height);
        void onWindowClosed();
        default void onTextInputRequested(String text, boolean multiline) {}
    }
    private static volatile WindowListener listener;
    private static volatile Bitmap currentFrame;
    private static volatile String windowTitle = "Swing";
    private static volatile boolean active;
    private static volatile Context appContext;
    private static volatile Object compatWindow;
    private static volatile long compatSession;
    private static volatile Consumer<String> eventSink;
    private static final Object COMPAT_LOCK = new Object();
    private static final ExecutorService INPUT = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Swing-input"); t.setDaemon(true); return t;
    });
    private SwingBridge() {}
    public static void setAppContext(Context context) { appContext = context.getApplicationContext(); }
    public static void setCompatWindow(Object window) { synchronized(COMPAT_LOCK) { compatWindow=window; } }
    private static boolean validCompatSession(long session) {
        return session!=0 && com.ccs.javadroid.tools.compilers.RunCancellation.isCurrent(session)
                && !com.ccs.javadroid.tools.compilers.RunCancellation.isStopRequested();
    }
    public static void beginCompatSession(long session) {
        if (session==0) throw new IllegalArgumentException("session");
        synchronized(COMPAT_LOCK) { compatSession=validCompatSession(session) ? session : 0; compatWindow=null; COMPAT_LOCK.notifyAll(); }
    }
    public static void endCompatSession(long session) {
        Object window; WindowListener target;
        synchronized(COMPAT_LOCK) {
            if(compatSession!=session) return;
            compatSession=0; window=compatWindow; compatWindow=null;
            if(window!=null) { active=false; currentFrame=null; }
            target=window==null ? null : listener; COMPAT_LOCK.notifyAll();
        }
        if(target!=null) target.onWindowClosed();
        disposeDetached(window);
    }
    public static boolean registerCompatWindow(Object window,long session) {
        synchronized(COMPAT_LOCK) {
            if(!validCompatSession(session) || session!=compatSession || (compatWindow!=null && compatWindow!=window)) return false;
            compatWindow=window; return true;
        }
    }
    public static boolean isCompatOwnerActive(Object window,long session) {
        synchronized(COMPAT_LOCK) { return validCompatSession(session) && session==compatSession && compatWindow==window; }
    }
    public static boolean hasCompatWindow() { return compatWindow != null; }
    public static void awaitCompatClosed() throws InterruptedException {
        synchronized (COMPAT_LOCK) { while (compatWindow != null) COMPAT_LOCK.wait(); }
    }
    public static void forceCloseCompat() {
        Object window; WindowListener target;
        synchronized (COMPAT_LOCK) {
            window=compatWindow; compatSession=0; compatWindow=null;
            if(window==null) { COMPAT_LOCK.notifyAll(); return; }
            active=false; currentFrame=null; target=listener; COMPAT_LOCK.notifyAll();
        }
        if(target!=null) target.onWindowClosed();
        disposeDetached(window);
    }
    private static void disposeDetached(Object window) {
        if(window==null) return;
        // User subclasses may override dispose; never invoke user code on the Android UI thread.
        Thread disposer=new Thread(() -> {
            try {
                Method close;
                try { close=window.getClass().getMethod("forceDispose"); }
                catch(NoSuchMethodException missing) { close=window.getClass().getMethod("dispose"); }
                close.invoke(window);
            } catch(Exception error){ android.util.Log.e("SwingBridge","Could not close ART window",error); }
        },"Swing-close");
        disposer.setDaemon(true); disposer.start();
    }
    public static void closeCompatWindow(Object window,long session) {
        WindowListener target;
        synchronized(COMPAT_LOCK) {
            if(!validCompatSession(session) || session!=compatSession || compatWindow!=window) return;
            compatWindow=null; active=false; currentFrame=null; target=listener; COMPAT_LOCK.notifyAll();
        }
        if(target!=null) target.onWindowClosed();
    }
    public static void postCompatPixels(Object window,long session,String title,int[] pixels,int width,int height) {
        if(pixels==null || width<=0 || height<=0 || (long)width*height>4_000_000 || !isCompatOwnerActive(window,session)) return;
        Bitmap frame=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888);
        synchronized(COMPAT_LOCK) {
            if(!validCompatSession(session) || session!=compatSession || compatWindow!=window) return;
            postFrame(title,frame);
        }
    }
    public static void showCompatKeyboard(Object window,long session,String text,boolean multiline) {
        synchronized(COMPAT_LOCK) {
            if(validCompatSession(session) && session==compatSession && compatWindow==window) showKeyboard(text,multiline);
        }
    }
    public static void setEventSink(Consumer<String> sink) { eventSink = sink; }
    public static void setListener(WindowListener next) {
        listener = next;
        Bitmap frame = currentFrame;
        if (next != null && active && frame != null) next.onWindowUpdated(windowTitle, frame, frame.getWidth(), frame.getHeight());
    }
    public static void clearListener(WindowListener previous) { if (listener == previous) listener = null; }
    public static void postPixels(String title, int[] pixels, int width, int height) {
        if (pixels == null || width <= 0 || height <= 0 || (long) width * height > 4_000_000) return;
        postFrame(title, Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888));
    }
    public static synchronized void postFrame(String title, Bitmap frame) {
        if (frame == null) return;
        if (title != null) windowTitle = title;
        currentFrame = frame;
        boolean wasActive = active; active = true;
        WindowListener target = listener;
        if (target != null) target.onWindowUpdated(windowTitle, frame, frame.getWidth(), frame.getHeight());
        else if (!wasActive && appContext != null) SwingViewerActivity.launch(appContext, windowTitle);
    }
    public static void showKeyboard(String text, boolean multiline) {
        WindowListener target = listener;
        if (target != null) target.onTextInputRequested(text == null ? "" : text, multiline);
    }
    public static void dispatchTouch(int x, int y) { dispatch("dispatchTouch", new Class<?>[]{int.class,int.class}, new Object[]{x,y}, "CLICK:" + x + ":" + y); }
    public static void dispatchText(String text) {
        String value = text == null ? "" : text;
        dispatch("dispatchText", new Class<?>[]{String.class}, new Object[]{value}, "TEXT:" + android.util.Base64.encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP));
    }
    public static void dispatchEnter() { dispatch("dispatchEnter", new Class<?>[0], new Object[0], "ENTER"); }
    public static void dispatchClose() {
        if (compatWindow == null && eventSink == null) { postClose(); return; }
        dispatch("dispatchClose", new Class<?>[0], new Object[0], "CLOSE");
    }
    private static void dispatch(String method, Class<?>[] types, Object[] args, String event) {
        Object window = compatWindow; Consumer<String> sink = eventSink;
        INPUT.execute(() -> {
            try {
                if (sink != null && sink == eventSink) sink.accept(event);
                else if (sink == null && window != null && window == compatWindow)
                    window.getClass().getMethod(method, types).invoke(window, args);
            } catch (Exception e) { android.util.Log.e("SwingBridge", "Could not deliver " + method, e); }
        });
    }
    public static void postClose() {
        WindowListener target;
        synchronized(COMPAT_LOCK) {
            // An old Java SE guest must not close a newer ART window.
            if(compatWindow!=null && compatSession!=0) return;
            active=false; compatWindow=null; currentFrame=null; target=listener; COMPAT_LOCK.notifyAll();
        }
        if(target!=null) target.onWindowClosed();
    }
    public static boolean isActive() { return active; }
    public static String getWindowTitle() { return windowTitle; }
    public static Bitmap getCurrentFrame() { return currentFrame; }
    public static void reset() {
        WindowListener old; Object window;
        synchronized(COMPAT_LOCK) {
            old=listener; listener=null; window=compatWindow;
            active=false; compatSession=0; compatWindow=null; eventSink=null; currentFrame=null; windowTitle="Swing";
            COMPAT_LOCK.notifyAll();
        }
        if (old != null) old.onWindowClosed();
        disposeDetached(window);
    }
    /** Rasterizes real Android fonts into the toolkit's portable pixel buffer. */
    public static boolean drawText(int[] pixels, int width, int height, String text, int x, int baseline, int size, int color) {
        return drawTextClipped(pixels,width,height,text,x,baseline,size,color,0,0,width,height);
    }
    public static boolean drawTextClipped(int[] pixels, int width, int height, String text, int x, int baseline, int size, int color, int clipX, int clipY, int clipWidth, int clipHeight) {
        if (text == null || text.isEmpty() || width <= 0 || height <= 0) return true;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.MONOSPACE); paint.setTextSize(Math.max(8, Math.min(size, 96))); paint.setColor(color);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        int top = (int) Math.floor(metrics.top), h = Math.max(1, (int) Math.ceil(metrics.bottom) - top);
        int w = Math.min(4096, Math.max(1, (int) Math.ceil(paint.measureText(text)) + 2));
        Bitmap glyph = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        new Canvas(glyph).drawText(text, 0, -top, paint);
        int[] ink = new int[w * h]; glyph.getPixels(ink, 0, w, 0, 0, w, h); glyph.recycle();
        for (int row=0;row<h;row++) for (int col=0;col<w;col++) {
            int px=x+col, py=baseline+top+row;
            if (px<0 || py<0 || px>=width || py>=height || px<clipX || py<clipY || px>=clipX+clipWidth || py>=clipY+clipHeight) continue;
            int fg=ink[row*w+col], a=fg>>>24;
            if (a==0) continue;
            int offset=py*width+px, bg=pixels[offset];
            int r=(((fg>>>16)&255)*a+((bg>>>16)&255)*(255-a))/255;
            int g=(((fg>>>8)&255)*a+((bg>>>8)&255)*(255-a))/255;
            int b=((fg&255)*a+(bg&255)*(255-a))/255;
            pixels[offset]=0xff000000|(r<<16)|(g<<8)|b;
        }
        return true;
    }
}
