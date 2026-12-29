package com.ccs.javadroid.ui;

import com.ccs.javadroid.uml.UmlGraph;
import com.ccs.javadroid.uml.UmlLayout;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.io.File;

/**
 * Draws a class diagram: boxes with a badged header and a typed member list,
 * inheritance upward, associations sideways.
 *
 * <p>Everything is drawn in diagram coordinates and mapped to the screen by a
 * single pan/scale transform, so hit-testing only has to invert that transform
 * rather than track two coordinate systems.</p>
 */
public class UmlDiagramView extends View {

    /** Tapping a box opens its file. */
    public interface OnTypeTapped {
        void onTypeTapped(File file, String typeName);
    }

    /** Holding a box asks what to do with it. */
    public interface OnTypeHeld {
        void onTypeHeld(UmlGraph.Type type);
    }

    /** The colours of one drawing. */
    private static final class Palette {
        int page, box, border, header, main, dim, inherit, realize, assoc;

        static Palette paper(int page) {
            Palette p = new Palette();
            p.page = page;
            p.box = BOX_FILL;
            p.border = BOX_BORDER;
            p.header = HEADER_FILL;
            p.main = TEXT_MAIN;
            p.dim = TEXT_TYPE;
            p.inherit = INHERIT_LINE;
            p.realize = REALIZE_LINE;
            p.assoc = ASSOC_LINE;
            return p;
        }

        static Palette of(AppTheme t) {
            Palette p = new Palette();
            p.page = t.bg;
            p.box = Colors.blend(t.bg, t.text, 0.05f);
            p.border = Colors.blend(t.bg, t.text, 0.3f);
            p.header = Colors.blend(t.bg, t.accent, 0.22f);
            p.main = t.text;
            p.dim = t.textDim;
            p.inherit = t.accent;
            p.realize = t.successText;
            p.assoc = Colors.blend(t.bg, t.text, 0.55f);
            return p;
        }
    }

    // yFiles-like palette, kept literal rather than themed: a class diagram is
    // read as a document and stays legible when exported or screenshotted.
    private static final int BOX_FILL      = 0xFFFFFFFF;
    private static final int BOX_BORDER    = 0xFF9AA3AC;
    private static final int HEADER_FILL   = 0xFFE8F0DC;
    private static final int TEXT_MAIN     = 0xFF1A1A1A;
    private static final int TEXT_TYPE     = 0xFF5A6570;
    private static final int INHERIT_LINE  = 0xFF2A3F8F;
    private static final int REALIZE_LINE  = 0xFF2E7D32;
    private static final int ASSOC_LINE    = 0xFF37474F;
    private static final int BADGE_CLASS   = 0xFF4A86C8;
    private static final int BADGE_IFACE   = 0xFF43A047;
    private static final int BADGE_ABSTRACT= 0xFF8E5BB5;
    private static final int ICON_METHOD   = 0xFFD9534F;
    private static final int ICON_FIELD    = 0xFF8E5BB5;
    private static final int BADGE_ENUM    = 0xFFB08800;
    private static final int BADGE_OBJECT  = 0xFFD2691E;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tiny = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private UmlGraph graph;
    private UmlLayout layout;
    private AppTheme theme;
    private OnTypeTapped tapListener;
    private OnTypeHeld holdListener;
    private boolean themed;
    private boolean compact;
    private Palette palette = Palette.paper(0xFFFAFAFA);

    private float scale = 1f, panX = 0f, panY = 0f;
    private boolean framed;

    private final GestureDetector gestures;
    private final ScaleGestureDetector scaleGestures;

    public UmlDiagramView(Context context) {
        super(context);
        stroke.setStyle(Paint.Style.STROKE);
        fill.setStyle(Paint.Style.FILL);
        // Diagram units, like the boxes: the canvas is scaled as a whole, and
        // text that grew with the screen's density would outgrow its row.
        text.setTextSize(13f);
        bold.setTextSize(14f);
        bold.setFakeBoldText(true);
        tiny.setTextSize(10f);
        text.setSubpixelText(true);
        bold.setSubpixelText(true);
        tiny.setColor(TEXT_TYPE);

        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                panX -= dx; panY -= dy; invalidate();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                UmlGraph.Type hit = typeAt(e.getX(), e.getY());
                if (hit != null && tapListener != null) tapListener.onTypeTapped(hit.file, hit.name);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                UmlGraph.Type hit = typeAt(e.getX(), e.getY());
                if (hit != null && holdListener != null) holdListener.onTypeHeld(hit);
            }

            @Override public boolean onDoubleTap(MotionEvent e) { fit(); return true; }
        });
        scaleGestures = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        float factor = d.getScaleFactor();
                        float next = Math.max(0.12f, Math.min(maxScale(), scale * factor));
                        // Zoom about the pinch centre, not the origin.
                        float fx = d.getFocusX(), fy = d.getFocusY();
                        panX = fx - (fx - panX) * (next / scale);
                        panY = fy - (fy - panY) * (next / scale);
                        scale = next;
                        invalidate();
                        return true;
                    }
                });
    }

    private float density() {
        return getResources().getDisplayMetrics().density;
    }

    private float maxScale() {
        return 4f * density();
    }

    public void setTheme(AppTheme t) {
        this.theme = t;
        repaint();
    }

    /**
     * @param themed  the theme's colours for the boxes too, rather than white paper
     * @param compact boxes closer together; takes effect with the next graph
     */
    public void setStyle(boolean themed, boolean compact) {
        this.themed = themed;
        this.compact = compact;
        repaint();
    }

    private void repaint() {
        palette = themed && theme != null ? Palette.of(theme) : Palette.paper(theme != null ? theme.bg : 0xFFFAFAFA);
        invalidate();
    }

    public void setOnTypeHeld(OnTypeHeld l) {
        this.holdListener = l;
    }

    /** The whole diagram as a picture, no side longer than {@code limit} pixels; null when there is none. */
    public Bitmap picture(int limit) {
        if (graph == null || layout == null || layout.width <= 0f || layout.height <= 0f) return null;
        float margin = 24f, w = layout.width + margin * 2, h = layout.height + margin * 2;
        float k = Math.min(2f, limit / Math.max(w, h));
        Bitmap out = Bitmap.createBitmap(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(themed ? palette.page : Color.WHITE);
        canvas.scale(k, k);
        canvas.translate(margin, margin);
        drawAll(canvas);
        return out;
    }

    public void setOnTypeTapped(OnTypeTapped l) {
        this.tapListener = l;
    }

    public void setGraph(UmlGraph g) {
        this.graph = g;
        this.layout = UmlLayout.of(g, (s, isBold) ->
                (isBold ? bold : text).measureText(s == null ? "" : s), compact);
        framed = false;
        invalidate();
    }

    public UmlLayout layout() {
        return layout;
    }

    /** Scales the whole diagram into view with a margin. */
    public void fit() {
        if (layout == null || getWidth() == 0) return;
        float margin = 24f * density();
        float sx = (getWidth() - margin * 2) / Math.max(1f, layout.width);
        float sy = (getHeight() - margin * 2) / Math.max(1f, layout.height);
        // Floor at 0.12 rather than 0.2: a wide single-row diagram is still more
        // useful shrunk than cropped, and pinch can bring any part back up.
        scale = Math.max(0.12f, Math.min(1.4f * density(), Math.min(sx, sy)));
        panX = (getWidth() - layout.width * scale) / 2f;
        panY = margin;
        framed = true;
        invalidate();
    }

    public void zoomIn() {
        zoomBy(1.25f);
    }

    public void zoomOut() {
        zoomBy(0.8f);
    }

    public void zoomBy(float factor) {
        if (getWidth() == 0 || getHeight() == 0) return;
        float next = Math.max(0.12f, Math.min(maxScale(), scale * factor));
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        panX = cx - (cx - panX) * (next / scale);
        panY = cy - (cy - panY) * (next / scale);
        scale = next;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        // The first fit runs before the view has a size, so it has to be redone
        // once the real bounds arrive — otherwise the diagram keeps whatever
        // scale it guessed against a zero-width canvas.
        framed = false;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleGestures.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    private UmlGraph.Type typeAt(float screenX, float screenY) {
        if (graph == null) return null;
        float x = (screenX - panX) / scale;
        float y = (screenY - panY) / scale;
        for (UmlGraph.Type t : graph.types()) {
            if (x >= t.x && x <= t.x + t.width && y >= t.y && y <= t.y + t.height) return t;
        }
        return null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(palette.page);
        if (graph == null || layout == null) return;
        if (!framed) fit();

        canvas.save();
        canvas.translate(panX, panY);
        canvas.scale(scale, scale);

        drawAll(canvas);
        canvas.restore();
    }

    private void drawAll(Canvas canvas) {
        for (UmlLayout.Route r : layout.routes) drawEdge(canvas, r);
        for (UmlGraph.Type t : graph.types()) drawBox(canvas, t);
    }

    // ── Edges ───────────────────────────────────────────────────────────────

    private void drawEdge(Canvas canvas, UmlLayout.Route route) {
        UmlGraph.Link link = route.relation.link;
        int colour = link == UmlGraph.Link.IMPLEMENTS ? palette.realize
                : link == UmlGraph.Link.EXTENDS ? palette.inherit : palette.assoc;
        stroke.setColor(colour);
        stroke.setStrokeWidth(1.6f);
        stroke.setPathEffect(link == UmlGraph.Link.IMPLEMENTS
                ? new DashPathEffect(new float[]{9f, 6f}, 0f) : null);

        path.reset();
        float[] first = route.points.get(0);
        path.moveTo(first[0], first[1]);
        for (int i = 1; i < route.points.size(); i++) {
            float[] p = route.points.get(i);
            path.lineTo(p[0], p[1]);
        }
        canvas.drawPath(path, stroke);
        stroke.setPathEffect(null);

        float[] end = route.points.get(route.points.size() - 1);
        float[] prev = route.points.get(route.points.size() - 2);
        if (link == UmlGraph.Link.ASSOCIATION) {
            float[] start = route.points.get(0);
            float[] afterStart = route.points.get(1);
            drawDiamond(canvas, start, afterStart, colour);
            drawMultiplicity(canvas, end, prev, route.relation.multiplicity);
        } else {
            drawTriangle(canvas, end, prev, colour);
        }
    }

    /** Hollow triangle at the parent end — the UML generalisation arrowhead. */
    private void drawTriangle(Canvas canvas, float[] tip, float[] from, int colour) {
        double a = Math.atan2(tip[1] - from[1], tip[0] - from[0]);
        float size = 11f;
        path.reset();
        path.moveTo(tip[0], tip[1]);
        path.lineTo(tip[0] - size * (float) Math.cos(a - 0.4), tip[1] - size * (float) Math.sin(a - 0.4));
        path.lineTo(tip[0] - size * (float) Math.cos(a + 0.4), tip[1] - size * (float) Math.sin(a + 0.4));
        path.close();
        fill.setColor(palette.page);
        canvas.drawPath(path, fill);
        stroke.setColor(colour);
        stroke.setStrokeWidth(1.6f);
        canvas.drawPath(path, stroke);
    }

    /** Filled diamond at the owning end — aggregation. */
    private void drawDiamond(Canvas canvas, float[] at, float[] towards, int colour) {
        double a = Math.atan2(towards[1] - at[1], towards[0] - at[0]);
        float len = 12f, half = 5.5f;
        float mx = at[0] + len * (float) Math.cos(a), my = at[1] + len * (float) Math.sin(a);
        float px = (float) Math.cos(a + Math.PI / 2) * half, py = (float) Math.sin(a + Math.PI / 2) * half;
        path.reset();
        path.moveTo(at[0], at[1]);
        path.lineTo(at[0] + (mx - at[0]) / 2 + px, at[1] + (my - at[1]) / 2 + py);
        path.lineTo(mx, my);
        path.lineTo(at[0] + (mx - at[0]) / 2 - px, at[1] + (my - at[1]) / 2 - py);
        path.close();
        fill.setColor(colour);
        canvas.drawPath(path, fill);
    }

    private void drawMultiplicity(Canvas canvas, float[] end, float[] from, String label) {
        if (label == null || label.isEmpty()) return;
        double a = Math.atan2(end[1] - from[1], end[0] - from[0]);
        float back = 16f, off = 10f;
        float x = end[0] - back * (float) Math.cos(a) - off * (float) Math.sin(a);
        float y = end[1] - back * (float) Math.sin(a) + off * (float) Math.cos(a);
        tiny.setColor(palette.dim);
        canvas.drawText(label, x, y, tiny);
    }

    // ── Boxes ───────────────────────────────────────────────────────────────

    private void drawBox(Canvas canvas, UmlGraph.Type t) {
        RectF box = new RectF(t.x, t.y, t.x + t.width, t.y + t.height);

        fill.setColor(palette.box);
        canvas.drawRect(box, fill);

        RectF header = new RectF(t.x, t.y, t.x + t.width, t.y + UmlLayout.HEADER_H);
        fill.setColor(palette.header);
        canvas.drawRect(header, fill);

        stroke.setColor(palette.border);
        stroke.setStrokeWidth(1.2f);
        canvas.drawRect(box, stroke);
        canvas.drawLine(t.x, t.y + UmlLayout.HEADER_H, t.x + t.width, t.y + UmlLayout.HEADER_H, stroke);

        // Header: round badge then the type name.
        int badgeColour = t.kind == UmlGraph.Kind.INTERFACE ? BADGE_IFACE
                : t.kind == UmlGraph.Kind.ABSTRACT ? BADGE_ABSTRACT
                : t.kind == UmlGraph.Kind.ENUM ? BADGE_ENUM
                : t.kind == UmlGraph.Kind.OBJECT ? BADGE_OBJECT : BADGE_CLASS;
        float cx = t.x + 16f, cy = t.y + UmlLayout.HEADER_H / 2f;
        fill.setColor(badgeColour);
        canvas.drawCircle(cx, cy, 8f, fill);
        tiny.setColor(0xFFFFFFFF);
        String badge = UmlGraph.badge(t.kind);
        canvas.drawText(badge, cx - tiny.measureText(badge) / 2f, cy + 3.5f, tiny);

        bold.setColor(palette.main);
        canvas.drawText(t.name, t.x + 30f, cy + 5f, bold);

        // Members: icon, name, then the type flush right.
        float y = t.y + UmlLayout.HEADER_H + UmlLayout.PAD_V + UmlLayout.ROW_H * 0.68f;
        for (UmlGraph.Member m : t.members) {
            // The mark in the circle is UML's own for access: + - # ~.
            fill.setColor(m.method ? ICON_METHOD : ICON_FIELD);
            canvas.drawCircle(t.x + 14f, y - 4f, 6f, fill);
            tiny.setColor(0xFFFFFFFF);
            String icon = m.visibility != 0 ? String.valueOf(m.visibility) : m.method ? "m" : "p";
            canvas.drawText(icon, t.x + 14f - tiny.measureText(icon) / 2f, y - 0.8f, tiny);

            text.setColor(palette.main);
            text.setUnderlineText(m.isStatic);
            text.setTextSkewX(m.isAbstract ? -0.2f : 0f);
            canvas.drawText(m.label(), t.x + 26f, y, text);
            text.setUnderlineText(false);
            text.setTextSkewX(0f);

            text.setColor(palette.dim);
            float tw = text.measureText(m.type);
            canvas.drawText(m.type, t.x + t.width - 10f - tw, y, text);

            y += UmlLayout.ROW_H;
        }
    }

    /** Kept so a themed background can still tint the empty canvas. */
    int surface() {
        return theme != null ? Colors.blend(theme.bg, Color.WHITE, 0.5f) : Color.WHITE;
    }
}
