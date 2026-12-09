package app.freeformwindow.sidebar;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicInteger;

/** Own-content-only display: no capture or overlay of the physical status bar. */
final class FloatingWindow {
    private static final float INACTIVE_OPACITY = 1.0f - 0.85f;
    private static final long OPEN_TRANSITION_MS = 360;
    private static final AtomicInteger NEXT_REQUEST = new AtomicInteger();
    interface Host {
        void start(int request, Surface surface, int width, int height, int dpi, String app);
        void resize(int request, int width, int height, int dpi);
        void touch(int request, int action, float x, float y, long down, long time);
        void outside(int request, int revision);
        void openFullscreen(int request);
        void closed(int request);
        void error(String message);
        Rect screen();
    }
    private final Context context;
    private final WindowManager wm;
    private final Host host;
    private FrameLayout root;
    private WindowManager.LayoutParams params;
    private TextureView content;
    private int requestId;
    private boolean displayReady, presented;
    private Surface surface;
    private Rect frame;
    private String target;
    private boolean minimized, suppressed, closing;
    private boolean touchDown;
    private boolean translucent;
    private int opacityRevision;
    private FrameLayout appSurface;
    private WindowDrag dragGesture;
    private long lastMove;
    private int bufferW, bufferH;
    private int title, edge;

    FloatingWindow(Context context, WindowManager wm, Host host) {
        this.context = context; this.wm = wm; this.host = host;
    }
    boolean exists() { return root != null; }
    int id() { return requestId > 0 ? requestId : -1; }
    boolean minimized() { return minimized; }

    void open(String component) {
        if (displayReady && component.equals(target)) {
            restore();
            if (isOffscreen()) bringIntoView();
            return;
        }
        close();
        target = component;
        Rect safe = workspace();
        int height = Math.min(safe.height(), Math.max(dp(220), safe.height() * 70 / 100));
        int width = Math.min(safe.width(), Math.max(dp(190), height * 80 / 100));
        frame = new Rect(safe.centerX() - width / 2, safe.centerY() - height / 2,
                safe.centerX() - width / 2 + width, safe.centerY() - height / 2 + height);
        root = new FrameLayout(context) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (!minimized && !suppressed) {
                    if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                        if (displayReady) host.outside(id(), ++opacityRevision);
                        return true;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        ++opacityRevision;
                        setTranslucent(false);
                    }
                }
                return super.dispatchTouchEvent(event);
            }
        };
        title = dp(40);
        edge = dp(26);
        appSurface = new FrameLayout(context);
        content = new TextureView(context);
        appSurface.addView(content, new FrameLayout.LayoutParams(-1, -1));
        root.addView(appSurface);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(0xf0222b3d);
        float radius = dp(8);
        fill.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        row.setBackground(fill);
        TextView grip = text("⠿", context.getString(R.string.ui_drag_window));
        grip.setOnTouchListener(gesture(0));
        row.addView(grip, new LinearLayout.LayoutParams(0, -1, 1));
        button(row,"−",context.getString(R.string.ui_minimize),this::minimize);
        button(row,"□",context.getString(R.string.ui_open_fullscreen),this::openFullscreen);
        button(row,"×",context.getString(R.string.ui_close_window),this::close);
        FrameLayout.LayoutParams bar = new FrameLayout.LayoutParams(-1, title);
        bar.leftMargin = edge; bar.rightMargin = edge;
        root.addView(row, bar);
        for (int g : WindowGrips.ALL) {
            View hit = new View(context);
            hit.setTag(g);
            hit.setContentDescription(WindowGrips.diagonal(g) ? context.getString(R.string.ui_drag_corner_to_resize) : context.getString(R.string.ui_drag_edge_to_resize));
            hit.setOnTouchListener(gesture(g));
            root.addView(hit);
        }
        params = new WindowManager.LayoutParams(1,1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM |
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL |
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH |
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS |
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        if (Build.VERSION.SDK_INT >= 30) params.setFitInsetsTypes(0);
        params.setTitle("Freeform window private display");
        content.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
                startDisplay(texture);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                releaseDisplay();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
        });
        content.setOnTouchListener(this::forward);
        // 保持 TextureView 掛載，但在確認活動位於獨立顯示前不露出空白小窗。
        showState();
        updateLayout();
        try { wm.addView(root, params); }
        catch (RuntimeException ex) { close(); host.error(context.getString(R.string.ui_could_not_show_the_window)); }
    }

    private void startDisplay(SurfaceTexture texture) {
        if (root == null || closing) return;
        try {
            bufferW = frame.width(); bufferH = frame.height();
            texture.setDefaultBufferSize(bufferW, bufferH);
            surface = new Surface(texture);
            requestId = NEXT_REQUEST.incrementAndGet();
            host.start(requestId, surface, bufferW, bufferH, fitDpi(), target);
        } catch (RuntimeException ex) {
            close();
            host.error(context.getString(R.string.ui_this_system_could_not_create_a_window));
        }
    }

    private boolean forward(View view, MotionEvent event) {
        if (!displayReady || minimized || suppressed) return true;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchDown = true;
            lastMove = 0;
        } else if (!touchDown) {
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) return true;
        if (action == MotionEvent.ACTION_MOVE) {
            if (event.getEventTime() - lastMove < 16) return true;
            lastMove = event.getEventTime();
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touchDown = false;
        float x = event.getX() * bufferW / Math.max(1, view.getWidth());
        float y = event.getY() * bufferH / Math.max(1, view.getHeight());
        host.touch(id(),action,x,y,event.getDownTime(),event.getEventTime());
        return true;
    }

    void close() {
        if (root == null || closing) return;
        closing = true;
        cancelGesture();
        cancelTouch();
        releaseDisplay();
        if (root.isAttachedToWindow()) wm.removeViewImmediate(root);
        root = null; content = null; appSurface = null; params = null; frame = null;
        minimized = false; suppressed = false; translucent = false; closing = false;
    }

    private void releaseDisplay() {
        int old = requestId;
        requestId = 0;
        displayReady = false;
        presented = false;
        if (old > 0) host.closed(old);
        if (surface != null) { surface.release(); surface = null; }
    }

    private void cancelTouch() {
        if (touchDown && id() > 0) {
            long now = SystemClock.uptimeMillis();
            host.touch(id(), MotionEvent.ACTION_CANCEL, 0, 0, now, now);
        }
        touchDown = false;
    }

    void suppress(boolean value) {
        suppressed = value;
        if (value) {
            ++opacityRevision;
            if (!minimized) setTranslucent(true);
            cancelGesture();
            cancelTouch();
        }
        showState();
    }
    void minimize() { if (exists()) { minimized = true; cancelGesture(); cancelTouch(); showState(); } }
    void restore() {
        if (!exists()) return;
        minimized = false;
        ++opacityRevision;
        setTranslucent(false);
        showState();
    }

    void onOutsideInput(int request, int revision, boolean imeEditing) {
        if (request == id() && revision == opacityRevision && displayReady && !minimized && !suppressed) {
            setTranslucent(!imeEditing);
        }
    }

    private void setTranslucent(boolean value) {
        if (appSurface == null || translucent == value) return;
        translucent = value;
        appSurface.setAlpha(value ? INACTIVE_OPACITY : 1.0f);
    }

    private void showState() {
        if (root == null || params == null) return;
        if (minimized || !presented) {
            params.alpha = 0;
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            params.alpha = 1;
            if (suppressed) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        if (root.isAttachedToWindow()) wm.updateViewLayout(root, params);
    }

    private void openFullscreen() {
        if (displayReady && presented) host.openFullscreen(id());
    }

    boolean isOffscreen() {
        return exists() && !workspace().contains(frame);
    }

    void bringIntoView() {
        if (!exists()) return;
        cancelGesture();
        Rect safe = workspace();
        int w = Math.min(frame.width(), safe.width());
        int h = Math.min(frame.height(), safe.height());
        int left = Math.max(safe.left, Math.min(frame.left, safe.right - w));
        int top = Math.max(safe.top, Math.min(frame.top, safe.bottom - h));
        frame = new Rect(left, top, left + w, top + h);
        updateLayout();
        settleDisplay();
    }

    void reflow() { bringIntoView(); }

    void tile(int slot, int count) {
        if (!exists() || count < 2) return;
        Rect safe = workspace();
        int columns = count > 2 || safe.width() > safe.height() ? 2 : 1;
        int rows = (count + columns - 1) / columns;
        int col = slot % columns, row = slot / columns;
        int gap = dp(12);
        cancelGesture();
        frame.set(safe.left + safe.width() * col / columns + gap,
                safe.top + safe.height() * row / rows + title + gap,
                safe.left + safe.width() * (col + 1) / columns - gap,
                safe.top + safe.height() * (row + 1) / rows - gap);
        updateLayout();
        settleDisplay();
    }

    void ready(int request) {
        if (request != requestId || root == null) return;
        displayReady = true;
        settleDisplay();
        // 沿用最近使用的工作時，Android 會先回報工作已移入，再完成跨顯示轉場。
        // 等轉場和側邊欄收合完成再顯示，避免小窗亮起後又被系統淡出。
        root.postDelayed(() -> {
            if (request != requestId || root == null || !displayReady) return;
            presented = true;
            showState();
        }, OPEN_TRANSITION_MS);
    }

    private void settleDisplay() {
        if (!displayReady || content == null || content.getSurfaceTexture() == null) return;
        int w = frame.width(), h = frame.height();
        if (w == bufferW && h == bufferH) return;
        try {
            content.getSurfaceTexture().setDefaultBufferSize(w,h);
            host.resize(requestId, w, h, fitDpi());
            bufferW=w; bufferH=h;
        } catch (RuntimeException ex) { host.error(context.getString(R.string.ui_the_system_rejected_the_new_window_size)); }
    }

    private int fitDpi() {
        Rect safe = workspace();
        return NativeGeometry.transform(array(frame),array(safe),0,0,0,
                safe.centerX(),safe.centerY(),displayDpi(),false)[4];
    }
    private int displayDpi() { return context.getResources().getDisplayMetrics().densityDpi; }
    private int dp(int n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }
    private Rect workspace() {
        Rect r = host.screen();
        r.set(r.left + dp(26),r.top + dp(50),r.right-dp(26),r.bottom-dp(26));
        return r;
    }
    private static int[] array(Rect r) { return new int[]{r.left,r.top,r.right,r.bottom}; }
    private static Rect rectangle(int[] r) { return new Rect(r[0],r[1],r[2],r[3]); }

    private void updateLayout() {
        int w = frame.width(), h = frame.height();
        params.x = frame.left - edge; params.y = frame.top - title;
        params.width = w + edge*2; params.height = h + title + edge;
        place(appSurface,w,h,edge,title);
        for (int i=2;i<root.getChildCount();i++) {
            View view=root.getChildAt(i);
            int grip = (Integer) view.getTag();
            WindowGrips.Area area = WindowGrips.area(grip, w, h, edge, title, dp(10), dp(8));
            place(view, area.width, area.height, area.x, area.y);
        }
        if(root.isAttachedToWindow()) wm.updateViewLayout(root, params);
    }

    private void place(View view, int w,int h,int x,int y) {
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w,h);
        p.leftMargin=x; p.topMargin=y;
        view.setLayoutParams(p);
    }

    private TextView text(String glyph, String description) {
        TextView view=new TextView(context);
        view.setText(glyph);view.setTextColor(Color.WHITE);view.setTextSize(15);
        view.setContentDescription(description);view.setGravity(Gravity.CENTER);
        return view;
    }

    private void button(LinearLayout bar,String symbol,String label,Runnable action) {
        TextView b=text(symbol,label);
        b.setOnClickListener(v->action.run());
        bar.addView(b,new LinearLayout.LayoutParams(dp(34),-1));
    }

    private void cancelGesture() {
        if (dragGesture != null) dragGesture.abort();
    }

    private WindowDrag gesture(int grip) {
        return new WindowDrag(grip, new WindowDrag.Target() {
            @Override public Rect frame() { return frame; }
            @Override public Rect workspace() { return FloatingWindow.this.workspace(); }
            @Override public boolean begin(WindowDrag gesture) {
                if (dragGesture != null || minimized || suppressed) return false;
                dragGesture = gesture;
                return true;
            }
            @Override public void update(int[] bounds, WindowDrag.Phase phase) {
                if (root == null) return;
                frame = rectangle(bounds);
                updateLayout();
                if (phase == WindowDrag.Phase.RELEASE) settleDisplay();
            }
            @Override public void end(WindowDrag gesture) {
                if (dragGesture == gesture) dragGesture = null;
            }
        });
    }
}
