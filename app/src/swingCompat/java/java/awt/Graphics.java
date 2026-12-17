package java.awt;

public abstract class Graphics {
    protected Graphics() {}

    public abstract void setColor(Color c);
    public abstract Color getColor();
    public abstract void setFont(Font font);
    public abstract Font getFont();

    public abstract void drawLine(int x1, int y1, int x2, int y2);
    public abstract void fillRect(int x, int y, int width, int height);
    public abstract void drawRect(int x, int y, int width, int height);
    public abstract void drawOval(int x, int y, int width, int height);
    public abstract void fillOval(int x, int y, int width, int height);
    public abstract void drawRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight);
    public abstract void fillRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight);
    public abstract void drawString(String str, int x, int y);
    /** Text clipped in window coordinates; used by the compatibility text controls. */
    public void drawStringClipped(String str, int x, int y, int clipX, int clipY, int clipWidth, int clipHeight) {
        drawString(str, x, y);
    }
    public abstract void clearRect(int x, int y, int width, int height);
}
