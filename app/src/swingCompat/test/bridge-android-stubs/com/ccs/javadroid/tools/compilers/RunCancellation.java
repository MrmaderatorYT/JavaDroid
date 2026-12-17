package com.ccs.javadroid.tools.compilers;
public class RunCancellation { public static volatile long current=1; public static volatile boolean stopped=false; public static boolean isCurrent(long id){return id==current;} public static boolean isStopRequested(){return stopped;} }
