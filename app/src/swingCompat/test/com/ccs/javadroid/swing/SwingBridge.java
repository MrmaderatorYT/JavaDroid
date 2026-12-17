package com.ccs.javadroid.swing;
public class SwingBridge {
  public static volatile Object frame;
  public static volatile String input;
  public static volatile boolean multi;
  public static volatile int renders;
  public static volatile long session;
  public static boolean registerCompatWindow(Object window,long token) {
    if(token==0 || session!=token || (frame!=null && frame!=window)) return false;
    frame=window; return true;
  }
  public static boolean isCompatOwnerActive(Object window,long token) { return token!=0 && token==session && frame==window; }
  public static void postCompatPixels(Object window,long token,String title,int[] pixels,int width,int height) {
    if(isCompatOwnerActive(window,token)) renders++;
  }
  public static void showCompatKeyboard(Object window,long token,String value,boolean multiline) {
    if(isCompatOwnerActive(window,token)) showKeyboard(value,multiline);
  }
  public static void closeCompatWindow(Object window,long token) { if(isCompatOwnerActive(window,token)) frame=null; }
  public static boolean clippedHandled = true;
  public static final java.util.List<String> text = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
  public static boolean drawTextClipped(int[] pixels,int width,int height,String value,int x,int y,int size,int color,
      int clipX,int clipY,int clipWidth,int clipHeight) {
    text.add(value + "|" + clipX + "," + clipY + "," + clipWidth + "," + clipHeight);
    return clippedHandled;
  }
  public static void setCompatWindow(Object value) { frame=value; }
  public static void showKeyboard(String value,boolean m) { input=value; multi=m; }
  public static void postPixels(String title,int[] data,int width,int height) { renders++; }
  public static void postClose() { frame=null; }
}
