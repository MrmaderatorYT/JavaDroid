package java.awt;

import java.awt.image.BufferedImage;

public final class VirtualGraphics2D extends Graphics {
    private final BufferedImage image;
    private Color currentColor = Color.black;
    private Font currentFont = new Font("Default", Font.PLAIN, 14);

    public VirtualGraphics2D(BufferedImage image) {
        this.image = image;
    }

    @Override
    public void setColor(Color c) {
        if (c != null) this.currentColor = c;
    }

    @Override
    public Color getColor() {
        return currentColor;
    }

    @Override
    public void setFont(Font font) {
        if (font != null) this.currentFont = font;
    }

    @Override
    public Font getFont() {
        return currentFont;
    }

    @Override
    public void drawLine(int x1, int y1, int x2, int y2) {
        int rgb = currentColor.getRGB();
        int dx = Math.abs(x2 - x1);
        int dy = Math.abs(y2 - y1);
        int sx = x1 < x2 ? 1 : -1;
        int sy = y1 < y2 ? 1 : -1;
        int err = dx - dy;

        while (true) {
            image.setRGB(x1, y1, rgb);
            if (x1 == x2 && y1 == y2) break;
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x1 += sx;
            }
            if (e2 < dx) {
                err += dx;
                y1 += sy;
            }
        }
    }

    @Override
    public void fillRect(int x, int y, int width, int height) {
        int rgb = currentColor.getRGB();
        for (int row = y; row < y + height; row++) {
            for (int col = x; col < x + width; col++) {
                image.setRGB(col, row, rgb);
            }
        }
    }

    @Override
    public void drawRect(int x, int y, int width, int height) {
        drawLine(x, y, x + width, y);
        drawLine(x, y + height, x + width, y + height);
        drawLine(x, y, x, y + height);
        drawLine(x + width, y, x + width, y + height);
    }

    @Override
    public void drawOval(int x, int y, int width, int height) {
        drawRect(x, y, width, height);
    }

    @Override
    public void fillOval(int x, int y, int width, int height) {
        fillRect(x, y, width, height);
    }

    @Override
    public void drawRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) {
        drawRect(x, y, width, height);
    }

    @Override
    public void fillRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) {
        fillRect(x, y, width, height);
    }

    @Override
    public void drawString(String str, int x, int y) {
        if (str == null || str.isEmpty()) return;
        if (drawBridgeText(str, x, y) || drawAndroidText(str, x, y)) return;
        int scale=Math.max(1,Math.min(4,currentFont.getSize()/7));
        int curX=x, rgb=currentColor.getRGB();
        for (int i=0;i<str.length() && curX<image.getWidth();i++) {
            drawSimpleChar(str.charAt(i),curX,y-7*scale,rgb,scale);
            curX+=6*scale;
        }
    }

    @Override public void drawStringClipped(String str,int x,int y,int clipX,int clipY,int clipWidth,int clipHeight) {
        if(str==null || str.isEmpty() || clipWidth<=0 || clipHeight<=0) return;
        if (drawBridgeTextClipped(str,x,y,clipX,clipY,clipWidth,clipHeight)) return;
        if (drawAndroidText(str,x,y,clipX,clipY,clipWidth,clipHeight)) return;
        int scale=Math.max(1,Math.min(4,currentFont.getSize()/7));
        int curX=x, rgb=currentColor.getRGB();
        for (int i=0;i<str.length() && curX<(long)clipX+clipWidth;i++) {
            drawSimpleCharClipped(str.charAt(i),curX,y-7*scale,rgb,scale,clipX,clipY,clipWidth,clipHeight);
            curX+=6*scale;
        }
    }
    private boolean drawBridgeTextClipped(String str,int x,int y,int clipX,int clipY,int clipWidth,int clipHeight) {
        try {
            ClassLoader loader=Thread.currentThread().getContextClassLoader();
            Class<?> bridge;
            try { bridge=Class.forName("com.ccs.javadroid.swing.SwingBridge",true,loader); }
            catch (ClassNotFoundException missing) { bridge=Class.forName("com.ccs.javadroid.swing.SwingBridge",true,ClassLoader.getSystemClassLoader()); }
            Object value=bridge.getMethod("drawTextClipped",int[].class,int.class,int.class,String.class,
                    int.class,int.class,int.class,int.class,int.class,int.class,int.class,int.class)
                    .invoke(null,image.getPixels(),image.getWidth(),image.getHeight(),str,x,y,currentFont.getSize(),currentColor.getRGB(),clipX,clipY,clipWidth,clipHeight);
            return Boolean.TRUE.equals(value);
        } catch (ReflectiveOperationException | LinkageError error) { return false; }
    }

    private boolean drawBridgeText(String str,int x,int y) {
        try {
            ClassLoader loader=Thread.currentThread().getContextClassLoader();
            Class<?> bridge;
            try { bridge=Class.forName("com.ccs.javadroid.swing.SwingBridge",true,loader); }
            catch (ClassNotFoundException missing) { bridge=Class.forName("com.ccs.javadroid.swing.SwingBridge",true,ClassLoader.getSystemClassLoader()); }
            Object value=bridge.getMethod("drawText",int[].class,int.class,int.class,String.class,
                    int.class,int.class,int.class,int.class)
                    .invoke(null,image.getPixels(),image.getWidth(),image.getHeight(),str,x,y,currentFont.getSize(),currentColor.getRGB());
            return Boolean.TRUE.equals(value);
        } catch (ReflectiveOperationException | LinkageError error) { return false; }
    }

    private boolean drawAndroidText(String str, int x, int baseline) {
        return drawAndroidText(str,x,baseline,0,0,image.getWidth(),image.getHeight());
    }
    private boolean drawAndroidText(String str, int x, int baseline, int clipX, int clipY, int clipWidth, int clipHeight) {
        try {
            Class<?> bitmapClass=Class.forName("android.graphics.Bitmap");
            Class<?> configClass=Class.forName("android.graphics.Bitmap$Config");
            Class<?> canvasClass=Class.forName("android.graphics.Canvas");
            Class<?> paintClass=Class.forName("android.graphics.Paint");
            int size=Math.max(8,Math.min(96,currentFont.getSize()));
            int width=(int)Math.max(1L,Math.min((long)image.getWidth(),(long)str.length()*size*2+8));
            int height=size*2+8, localBaseline=size+4;
            Object config=configClass.getField("ARGB_8888").get(null);
            Object bitmap=bitmapClass.getMethod("createBitmap",int.class,int.class,configClass)
                    .invoke(null,width,height,config);
            Object canvas=canvasClass.getConstructor(bitmapClass).newInstance(bitmap);
            Object paint=paintClass.getConstructor().newInstance();
            paintClass.getMethod("setAntiAlias",boolean.class).invoke(paint,true);
            paintClass.getMethod("setColor",int.class).invoke(paint,currentColor.getRGB());
            paintClass.getMethod("setTextSize",float.class).invoke(paint,(float)size);
            paintClass.getMethod("setFakeBoldText",boolean.class).invoke(paint,currentFont.isBold());
            canvasClass.getMethod("drawText",String.class,float.class,float.class,paintClass)
                    .invoke(canvas,str,0f,(float)localBaseline,paint);
            int[] pixels=new int[width*height];
            bitmapClass.getMethod("getPixels",int[].class,int.class,int.class,int.class,int.class,int.class,int.class)
                    .invoke(bitmap,pixels,0,width,0,0,width,height);
            int top=baseline-localBaseline;
            for(int row=0;row<height;row++) for(int col=0;col<width;col++) {
                int targetX=x+col,targetY=top+row;
                if(targetX<0 || targetY<0 || targetX>=image.getWidth() || targetY>=image.getHeight()
                        || targetX<clipX || targetY<clipY || targetX>=(long)clipX+clipWidth || targetY>=(long)clipY+clipHeight) continue;
                int pixel=pixels[row*width+col],alpha=(pixel>>>24)&255;
                if(alpha==0) continue;
                if(alpha==255) image.setRGB(targetX,targetY,pixel);
                else {
                    int bg=image.getRGB(targetX,targetY), inv=255-alpha;
                    int r=(((pixel>>16)&255)*alpha+((bg>>16)&255)*inv)/255;
                    int g=(((pixel>>8)&255)*alpha+((bg>>8)&255)*inv)/255;
                    int b=((pixel&255)*alpha+(bg&255)*inv)/255;
                    image.setRGB(targetX,targetY,0xff000000 | (r<<16) | (g<<8) | b);
                }
            }
            bitmapClass.getMethod("recycle").invoke(bitmap);
            return true;
        } catch (ReflectiveOperationException | LinkageError error) { return false; }
    }

    // Compact 5x7 fallback for the guest VM, which has no native font renderer.
    private static final String GLYPHS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+-*/=.:,!?'()@_% ";
    private static final int[][] FONT = {
        {14,17,17,31,17,17,17},{30,17,17,30,17,17,30},{14,17,16,16,16,17,14},
        {30,17,17,17,17,17,30},{31,16,16,30,16,16,31},{31,16,16,30,16,16,16},
        {14,17,16,23,17,17,15},{17,17,17,31,17,17,17},{14,4,4,4,4,4,14},
        {7,2,2,2,18,18,12},{17,18,20,24,20,18,17},{16,16,16,16,16,16,31},
        {17,27,21,21,17,17,17},{17,25,21,19,17,17,17},{14,17,17,17,17,17,14},
        {30,17,17,30,16,16,16},{14,17,17,17,21,18,13},{30,17,17,30,20,18,17},
        {15,16,16,14,1,1,30},{31,4,4,4,4,4,4},{17,17,17,17,17,17,14},
        {17,17,17,17,17,10,4},{17,17,17,21,21,21,10},{17,17,10,4,10,17,17},
        {17,17,10,4,4,4,4},{31,1,2,4,8,16,31},
        {14,17,19,21,25,17,14},{4,12,4,4,4,4,14},{14,17,1,2,4,8,31},
        {30,1,1,14,1,1,30},{2,6,10,18,31,2,2},{31,16,16,30,1,1,30},
        {14,16,16,30,17,17,14},{31,1,2,4,8,8,8},{14,17,17,14,17,17,14},
        {14,17,17,15,1,1,14},{0,4,4,31,4,4,0},{0,0,0,31,0,0,0},
        {0,17,10,31,10,17,0},{1,2,2,4,8,8,16},{0,31,0,31,0,0,0},
        {0,0,0,0,0,12,12},{0,12,12,0,12,12,0},{0,0,0,0,12,12,8},
        {4,4,4,4,4,0,4},{14,17,1,2,4,0,4},{4,4,8,0,0,0,0},
        {2,4,8,8,8,4,2},{8,4,2,2,2,4,8},{14,17,23,21,23,16,14},
        {0,0,0,0,0,0,31},{17,2,4,8,17,0,0},{0,0,0,0,0,0,0}
    };
    private void drawSimpleChar(char c,int startX,int startY,int rgb,int scale) {
        int index=GLYPHS.indexOf(Character.toUpperCase(c));
        if(index<0) index=GLYPHS.indexOf('?');
        int[] glyph=FONT[index];
        for(int row=0;row<7;row++) for(int col=0;col<5;col++) if((glyph[row] & (1 << (4-col)))!=0)
            for(int dy=0;dy<scale;dy++) for(int dx=0;dx<scale;dx++) image.setRGB(startX+col*scale+dx,startY+row*scale+dy,rgb);
    }

    private void drawSimpleCharClipped(char c,int startX,int startY,int rgb,int scale,
            int clipX,int clipY,int clipWidth,int clipHeight) {
        int index=GLYPHS.indexOf(Character.toUpperCase(c));
        if(index<0) index=GLYPHS.indexOf('?');
        int[] glyph=FONT[index];
        for(int row=0;row<7;row++) for(int col=0;col<5;col++) if((glyph[row] & (1 << (4-col)))!=0)
            for(int dy=0;dy<scale;dy++) for(int dx=0;dx<scale;dx++) {
                int px=startX+col*scale+dx, py=startY+row*scale+dy;
                if(px>=clipX && py>=clipY && px<(long)clipX+clipWidth && py<(long)clipY+clipHeight) image.setRGB(px,py,rgb);
            }
    }

    @Override
    public void clearRect(int x, int y, int width, int height) {
        for (int row = y; row < y + height; row++) {
            for (int col = x; col < x + width; col++) {
                image.setRGB(col, row, 0xFFFFFFFF);
            }
        }
    }

    public void dispose() {}
}
