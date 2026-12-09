package app.freeformwindow.sidebar;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import rikka.shizuku.Shizuku;

public final class SidebarService extends Service {
    private static final String STOP = "app.freeformwindow.sidebar.STOP";
    private static final int AUTO_HIDE_MS = 4500;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WindowManager wm;
    private final Map<String, FloatingWindow> windows = new LinkedHashMap<>();
    private final Set<Integer> openingFullscreen = new LinkedHashSet<>();
    private final Set<Integer> watched = new LinkedHashSet<>();
    private final Map<Integer, Integer> outsideChecks = new HashMap<>();
    private final Runnable checkOutside = this::checkOutside;
    private LinearLayout panel;
    private TextView tab, restore, bringBack;
    private AppPicker apps;
    private WindowManager.LayoutParams position;
    private boolean expanded, bound, busy, closed;
    private int anchorY;
    private final Runnable checkPhysical = this::checkPhysical;
    private Request pending;
    private ILauncher launcher;
    private Shizuku.UserServiceArgs args;

    private static final class Request {
        final int id, width, height, dpi;
        final Surface surface;
        final String component;
        Request(int id, Surface surface, int width, int height, int dpi, String component) {
            this.id = id;
            this.surface = surface;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.component = component;
        }
    }

    private final Runnable autoHide = () -> setExpanded(false);
    private final Runnable timeout = () -> {
        Request request = pending;
        pending = null;
        disconnect();
        if (request != null) closeWindow(request.id);
        note(getString(R.string.ui_could_not_connect_to_shizuku_check_that_it_is_running));
    };
    private final Shizuku.OnBinderDeadListener serviceDead = () -> {
        main.removeCallbacks(timeout);
        pending = null;
        launcher = null;
        bound = false;
        closeWindows();
    };
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (closed || !bound) return;
            main.removeCallbacks(timeout);
            launcher = ILauncher.Stub.asInterface(binder);
            if (pending != null) {
                Request request = pending;
                pending = null;
                if (findWindow(request.id) != null) dispatch(request);
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (!closed) serviceDead.onBinderDead();
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = getSystemService(WindowManager.class);
        args = new Shizuku.UserServiceArgs(new ComponentName(this, WindowLauncher.class))
                .processNameSuffix("window").daemon(false).version(26);
        Shizuku.addBinderDeadListener(serviceDead);
    }

    private FloatingWindow createWindow() {
        return new FloatingWindow(this, wm, new FloatingWindow.Host() {
            @Override public void start(int id, Surface surface, int width, int height, int dpi, String app) {
                startWindow(new Request(id, surface, width, height, dpi, app));
            }
            @Override public void resize(int id, int width, int height, int dpi) {
                if (launcher == null) return;
                try { launcher.resizeVirtual(id, width, height, dpi); }
                catch (RemoteException ignored) {}
            }
            @Override public void touch(int id, int action, float x, float y, long down, long time) {
                if (launcher == null) return;
                try { launcher.touchVirtual(id, action, x, y, down, time); }
                catch (RemoteException ignored) {}
            }
            @Override public void outside(int id, int revision) {
                outsideChecks.put(id, revision);
                main.removeCallbacks(checkOutside);
                // 同一個點擊可能同時落在多個小窗外，只查一次鍵盤輸入對象。
                main.postDelayed(checkOutside, 90);
            }
            @Override public void openFullscreen(int id) {
                ILauncher remote = launcher;
                if (remote == null || !openingFullscreen.add(id)) return;
                worker.execute(() -> {
                    boolean moved;
                    try { moved = remote.openFullscreen(id); }
                    catch (RemoteException ex) { moved = false; }
                    final boolean success = moved;
                    main.post(() -> {
                        openingFullscreen.remove(id);
                        FloatingWindow window = findWindow(id);
                        if (closed || window == null) return;
                        if (success) {
                            window.close();
                            refreshPhysicalInputFocus();
                        }
                        else note(getString(R.string.ui_could_not_open_fullscreen));
                    });
                });
            }
            @Override public void closed(int id) {
                watched.remove(id);
                outsideChecks.remove(id);
                if (watched.isEmpty()) main.removeCallbacks(checkPhysical);
                if (pending != null && pending.id == id) {
                    pending = null;
                    main.removeCallbacks(timeout);
                    if (launcher == null) disconnect();
                }
                if (launcher == null) return;
                try { launcher.forgetVirtual(id); } catch (RemoteException ignored) {}
            }
            @Override public void error(String text) { note(text); }
            @Override public Rect screen() { return screenBounds(); }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction()) || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("sidebar", getString(R.string.ui_floating_windows), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, SidebarService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        startForeground(4, new Notification.Builder(this, "sidebar")
                .setSmallIcon(R.drawable.ic_window).setContentTitle(getString(R.string.ui_sidebar_enabled))
                .setContentText(getString(R.string.ui_tap_the_tab_on_the_right_to_choose_an_app)).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, getString(R.string.ui_hide), stop).build()).setOngoing(true).build());
        if (panel == null) createPanel();
        return START_NOT_STICKY;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private Rect screenBounds() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            Rect bounds = new Rect(metrics.getBounds());
            Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bounds.set(bounds.left + insets.left, bounds.top + insets.top,
                    bounds.right - insets.right, bounds.bottom - insets.bottom);
            return bounds;
        }
        return new Rect(0, 0, getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
    }

    // 跨顯示器移動時，App 的視窗 token 可能維持不變。讓實體螢幕先經過一次
    // 正常的焦點失去／取得流程，避免輸入法繼續使用已移除的虛擬顯示器。
    private View inputFocusBridge;

    private void refreshPhysicalInputFocus() {
        removeInputFocusBridge();
        View bridge = new View(this) {
            @Override public void onWindowFocusChanged(boolean focused) {
                super.onWindowFocusChanged(focused);
                if (focused) {
                    postOnAnimation(() -> { if (inputFocusBridge == this) removeInputFocusBridge(); });
                }
            }
        };
        bridge.setFocusableInTouchMode(true);
        bridge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        params.setTitle("Freeform window input focus");
        inputFocusBridge = bridge;
        try {
            wm.addView(bridge, params);
            bridge.requestFocus();
            bridge.postDelayed(() -> {
                if (inputFocusBridge == bridge) removeInputFocusBridge();
            }, 350);
        } catch (RuntimeException ex) {
            if (inputFocusBridge == bridge) removeInputFocusBridge();
        }
    }

    private void removeInputFocusBridge() {
        View bridge = inputFocusBridge;
        inputFocusBridge = null;
        if (bridge != null && bridge.isAttachedToWindow()) wm.removeViewImmediate(bridge);
    }

    private void createPanel() {
        panel = new LinearLayout(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && expanded) {
                    setExpanded(false);
                    return true;
                }
                if (expanded) {
                    main.removeCallbacks(autoHide);
                    if (event.getActionMasked() == MotionEvent.ACTION_UP ||
                            event.getActionMasked() == MotionEvent.ACTION_CANCEL) scheduleHide();
                }
                return super.dispatchTouchEvent(event);
            }

            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (expanded && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) setExpanded(false);
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff222b3d);
        bg.setCornerRadii(new float[]{dp(14),dp(14),0,0,0,0,dp(14),dp(14)});
        panel.setBackground(bg);

        tab = label("‹", 21);
        tab.setGravity(Gravity.CENTER);
        panel.addView(tab, new LinearLayout.LayoutParams(-1, dp(48)));
        restore = label(getString(R.string.ui_restore_minimized_window), 15);
        restore.setGravity(Gravity.CENTER_VERTICAL);
        restore.setPadding(dp(20), 0, dp(12), 0);
        restore.setVisibility(View.GONE);
        restore.setOnClickListener(v -> { FloatingWindow w = hiddenWindow(true); if (w != null) { setExpanded(false); w.restore(); } });
        panel.addView(restore, new LinearLayout.LayoutParams(-1, dp(44)));

        bringBack = label(getString(R.string.ui_bring_window_on_screen), 15);
        bringBack.setGravity(Gravity.CENTER_VERTICAL);
        bringBack.setPadding(dp(20), 0, dp(12), 0);
        bringBack.setVisibility(View.GONE);
        bringBack.setOnClickListener(v -> { FloatingWindow w = hiddenWindow(false); if (w != null) { setExpanded(false); w.bringIntoView(); w.restore(); } });
        panel.addView(bringBack, new LinearLayout.LayoutParams(-1, dp(44)));

        apps = new AppPicker(this, getSharedPreferences(MainActivity.PREF, MODE_PRIVATE), component -> {
            setExpanded(false);
            if (!MainActivity.authorized()) {
                note(getString(R.string.ui_start_shizuku_and_authorize_freeform_window));
            } else if (MainActivity.requiresWirelessDebugging()) {
                note(getString(R.string.ui_android13_use_wireless_shizuku));
            } else if (busy || pending != null) {
                note(getString(R.string.ui_opening_app));
            } else {
                openWindow(component);
            }
        });
        apps.onSearchRequested(() -> {
            position.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            updatePosition();
        });
        apps.onSearchFocusChanged(this::scheduleHide);
        apps.setVisibility(View.GONE);
        panel.addView(apps, new LinearLayout.LayoutParams(-1, -2));
        position = new WindowManager.LayoutParams(dp(26), -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        position.gravity = Gravity.RIGHT | Gravity.TOP;
        position.setTitle("Freeform window sidebar");
        anchorY = getSharedPreferences(MainActivity.PREF, MODE_PRIVATE).getInt("edgeY", dp(220));

        tab.setOnClickListener(v -> setExpanded(!expanded));
        tab.setOnTouchListener(new View.OnTouchListener() {
            private float start;
            private int initial;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        start = e.getRawY();
                        initial = anchorY;
                        moved = false;
                        main.removeCallbacks(autoHide);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int delta = Math.round(e.getRawY()-start);
                        if (!moved && Math.abs(delta) < ViewConfiguration.get(SidebarService.this).getScaledTouchSlop()) return true;
                        if (expanded) return true;
                        moved = true;
                        anchorY = Math.max(0, Math.min(initial + delta, screenBounds().height() - dp(48)));
                        updatePosition();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) {
                            getSharedPreferences(MainActivity.PREF, MODE_PRIVATE).edit().putInt("edgeY", anchorY).apply();
                        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
                        scheduleHide();
                        return true;
                    default:
                        return true;
                }
            }
        });
        setExpanded(false);
        try { wm.addView(panel, position); }
        catch (RuntimeException ex) { panel = null; note(getString(R.string.ui_could_not_show_the_sidebar)); stopSelf(); }
    }

    private TextView label(String text, int size) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(0xffedf2ff);
        return v;
    }

    private void scheduleHide() {
        main.removeCallbacks(autoHide);
        if (expanded && !apps.isSearching()) main.postDelayed(autoHide, AUTO_HIDE_MS);
    }

    private void setExpanded(boolean value) {
        if (panel == null) return;
        expanded = value;
        if (value) {
            apps.setVisibility(View.VISIBLE);
            apps.prepare();
        } else {
            if (panel.isAttachedToWindow()) apps.dismissKeyboard();
            apps.setVisibility(View.GONE);
        }
        restore.setVisibility(value && hiddenWindow(true) != null ? View.VISIBLE : View.GONE);
        bringBack.setVisibility(value && hiddenWindow(false) != null ? View.VISIBLE : View.GONE);
        for (FloatingWindow window : windows.values()) window.suppress(value);
        tab.setText(value ? getString(R.string.ui_open_app) : "‹");
        tab.setTextSize(value ? 16 : 21);
        tab.setContentDescription(value ? getString(R.string.ui_collapse_app_list) : getString(R.string.ui_open_app_list));
        position.width = dp(value ? 236 : 26);
        position.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | (value ? WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH : 0);
        position.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE |
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        updatePosition();
        if (value) apps.requestFocus();
        scheduleHide();
    }

    private void updatePosition() {
        if (Build.VERSION.SDK_INT >= 30) {
            position.layoutInDisplayCutoutMode = expanded
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            position.setFitInsetsTypes(expanded ? WindowInsets.Type.systemBars() | WindowInsets.Type.ime() : 0);
            if (!expanded) {
                WindowMetrics metrics = wm.getCurrentWindowMetrics();
                Rect display = metrics.getBounds();
                WindowInsets insets = metrics.getWindowInsets();
                Insets vertical = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int min = vertical.top;
                int height = dp(48);
                int max = Math.max(min, display.height() - vertical.bottom - height);
                int desired = Math.max(min, Math.min(anchorY + min, max));
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    Rect right = cutout.getBoundingRectRight();
                    if (!right.isEmpty() && right.right > display.width() - dp(26)) {
                        int above = right.top - dp(8) - height;
                        int below = right.bottom + dp(8);
                        if (desired > above && desired < below) {
                            boolean canGoAbove = above >= min;
                            boolean canGoBelow = below <= max;
                            if (canGoAbove && (!canGoBelow || desired - above <= below - desired)) {
                                desired = above;
                            } else if (canGoBelow) {
                                desired = below;
                            } else {
                                position.layoutInDisplayCutoutMode =
                                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
                                position.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                                desired -= min;
                            }
                        }
                    }
                }
                position.y = desired;
                if (panel.isAttachedToWindow()) wm.updateViewLayout(panel, position);
                return;
            }
        }
        position.y = expanded ? dp(24) : Math.max(0, Math.min(anchorY, screenBounds().height() - dp(48)));
        if (panel.isAttachedToWindow()) wm.updateViewLayout(panel, position);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        for (FloatingWindow window : windows.values()) window.reflow();
        if (panel != null) updatePosition();
    }

    private void startWindow(Request request) {
        if (!MainActivity.authorized()) {
            closeWindow(request.id);
            note(getString(R.string.ui_start_shizuku_and_authorize_freeform_window));
            return;
        }
        if (launcher != null && launcher.asBinder().isBinderAlive()) {
            dispatch(request);
            return;
        }
        pending = request;
        try {
            if (!bound) {
                bound = true;
                Shizuku.bindUserService(args, connection);
            }
            main.postDelayed(timeout, 6000);
        } catch (RuntimeException ex) {
            main.removeCallbacks(timeout);
            timeout.run();
        }
    }

    private void dispatch(Request request) {
        if (MainActivity.requiresWirelessDebugging()) {
            closeWindow(request.id);
            note(getString(R.string.ui_android13_use_wireless_shizuku));
            return;
        }
        busy = true;
        ILauncher remote = launcher;
        worker.execute(() -> {
            String result;
            try {
                result = remote.openVirtual(request.id, request.surface, request.width,
                        request.height, request.dpi, request.component, -1);
            }
            catch (RemoteException ex) { result = getString(R.string.ui_shizuku_disconnected_try_again); }
            final String feedback = result;
            main.post(() -> {
                busy = false;
                FloatingWindow window = findWindow(request.id);
                if (closed || window == null) {
                    if (feedback.isEmpty()) {
                        try { remote.forgetVirtual(request.id); } catch (RemoteException ignored) {}
                    }
                    return;
                }
                if (feedback.isEmpty()) {
                    keepSidebarAboveWindows();
                    window.ready(request.id);
                    if (Build.VERSION.SDK_INT >= 37 && "google".equalsIgnoreCase(Build.MANUFACTURER)) {
                        refreshPhysicalInputFocus();
                    }
                    apps.remember(request.component);
                    if (watched.add(request.id) && watched.size() == 1) {
                        main.removeCallbacks(checkPhysical);
                        main.post(checkPhysical);
                    }
                } else { window.close(); note(launchFeedback(feedback)); }
            });
        });
    }

    private String launchFeedback(String feedback) {
        if (!feedback.startsWith("res:")) return feedback;
        int id = getResources().getIdentifier(feedback.substring(4), "string", getPackageName());
        return id == 0 ? getString(R.string.ui_opening_the_window_was_interrupted) : getString(id);
    }

    private void keepSidebarAboveWindows() {
        if (panel == null || !panel.isAttachedToWindow()) return;
        // 同屬應用程式浮層，新加入的小窗可能蓋住原本的側邊標籤。
        try {
            wm.removeViewImmediate(panel);
            wm.addView(panel, position);
            if (expanded) apps.requestFocus();
        } catch (RuntimeException ex) {
            if (!panel.isAttachedToWindow()) {
                panel = null;
                note(getString(R.string.ui_could_not_restore_the_sidebar_enable_it_again));
                stopSelf();
            }
        }
    }

    private void checkOutside() {
        if (closed || outsideChecks.isEmpty()) return;
        ILauncher remote = launcher;
        Map<Integer, Integer> revisions = new HashMap<>(outsideChecks);
        outsideChecks.clear();
        worker.execute(() -> {
            int editing = -1;
            try { if (remote != null) editing = remote.imeEditingRequest(); }
            catch (RemoteException ignored) {}
            final int imeEditing = editing;
            main.post(() -> {
                if (closed || launcher != remote) return;
                for (Map.Entry<Integer, Integer> entry : revisions.entrySet()) {
                    FloatingWindow window = findWindow(entry.getKey());
                    if (window != null) {
                        window.onOutsideInput(entry.getKey(), entry.getValue(), imeEditing == entry.getKey());
                    }
                }
            });
        });
    }

    private void checkPhysical() {
        ILauncher remote = launcher;
        if (closed || watched.isEmpty() || remote == null) return;
        ArrayList<Integer> requests = new ArrayList<>(watched);
        worker.execute(() -> {
            ArrayList<Integer> handedOff = new ArrayList<>();
            for (int request : requests) {
                try { if (remote.shouldCloseForPhysicalLaunch(request)) handedOff.add(request); }
                catch (RemoteException ignored) { break; }
            }
            main.post(() -> {
                if (closed || launcher != remote) return;
                for (int request : handedOff) closeWindow(request);
                main.removeCallbacks(checkPhysical);
                if (!watched.isEmpty()) main.postDelayed(checkPhysical, 300);
            });
        });
    }

    private FloatingWindow findWindow(int request) {
        if (request <= 0) return null;
        for (FloatingWindow window : windows.values()) if (window.id() == request) return window;
        return null;
    }

    private void closeWindow(int request) {
        FloatingWindow window = findWindow(request);
        if (window != null) window.close();
    }

    private void closeWindows() {
        for (FloatingWindow window : windows.values()) window.close();
        windows.clear();
    }

    private FloatingWindow hiddenWindow(boolean minimized) {
        for (FloatingWindow window : windows.values()) {
            if (window.exists() && (minimized ? window.minimized() : !window.minimized() && window.isOffscreen())) {
                return window;
            }
        }
        return null;
    }

    private void openWindow(String component) {
        windows.values().removeIf(window -> !window.exists());
        FloatingWindow current = windows.get(component);
        if (current != null) {
            current.open(component);
            return;
        }
        if (windows.size() >= WindowLauncher.MAX_WINDOWS) {
            note(getString(R.string.ui_close_a_window_first_up_to_four_can_be_open));
            return;
        }
        FloatingWindow window = createWindow();
        windows.put(component, window);
        window.open(component);
        if (!window.exists()) return;
        ArrayList<FloatingWindow> visible = new ArrayList<>();
        for (FloatingWindow item : windows.values()) if (item.exists() && !item.minimized()) visible.add(item);
        for (int slot = 0; slot < visible.size(); slot++) visible.get(slot).tile(slot, visible.size());
    }

    private void disconnect() {
        launcher = null;
        if (!bound) return;
        bound = false;
        try { Shizuku.unbindUserService(args, connection, true); }
        catch (RuntimeException ignored) {}
    }

    private void note(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override public void onDestroy() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        removeInputFocusBridge();
        Shizuku.removeBinderDeadListener(serviceDead);
        closeWindows();
        disconnect();
        worker.shutdownNow();
        if (panel != null) {
            if (expanded) apps.dismissKeyboard();
            wm.removeViewImmediate(panel);
            panel = null;
        }
        super.onDestroy();
    }
}
