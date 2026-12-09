package app.freeformwindow.sidebar;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.TaskInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.view.Surface;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class WindowLauncher extends ILauncher.Stub {
    static final String PRIVATE_DISPLAY_NAME = "Freeform window private display";
    // DisplayManager 的系統旗標：移除虛擬顯示時，不把它的工作移到主螢幕。
    private static final int DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int TRUSTED_DISPLAY = 1 << 10;
    private static final int FLOATING_LAUNCH_FLAGS =
            Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK;
    private final Context context;
    private final int callerUid;
    static final int MAX_WINDOWS = 4;
    private final Map<Integer, Session> sessions = new HashMap<>();
    private static final class Session {
        final Surface output;
        VirtualDisplay display;
        int displayId;
        Tasks tasks;
        MainWindowHandoff handoff;
        int taskId;
        boolean watcherErrorLogged;

        Session(Surface output) { this.output = output; }

        void release() {
            try { if (display != null) display.release(); }
            catch (RuntimeException ex) { Log.w("FreeformWindow", "Could not release private display", ex); }
            finally { if (output != null) output.release(); }
        }
    }
    private Object inputService;
    private Method inject, setDisplay;

    public WindowLauncher() {
        this(null);
    }

    public WindowLauncher(Context context) {
        this.context = context;
        callerUid = context == null ? -1 : context.getApplicationInfo().uid;
    }

    @Override public synchronized String openVirtual(int request, Surface surface, int width, int height,
                                                        int dpi, String name, int appDisplayId) {
        if (context == null) {
            if (surface != null) surface.release();
            return "res:ui_could_not_access_shizuku_update_and_restart_shizuku";
        }
        if (Binder.getCallingUid() != callerUid) {
            if (surface != null) surface.release();
            return "res:ui_unauthorized_window_request";
        }
        ComponentName component = name == null ? null : ComponentName.unflattenFromString(name);
        if (Build.VERSION.SDK_INT == 33 && Process.myUid() == 0) {
            if (surface != null) surface.release();
            return "res:ui_android13_use_wireless_shizuku";
        }
        if (!validComponent(component) || request <= 0 ||
                appDisplayId != -1 || surface == null || !surface.isValid() ||
                !validSize(width, height, dpi)) {
            if (surface != null) surface.release();
            return "res:ui_invalid_app_or_window_size";
        }

        final long identity = Binder.clearCallingIdentity();
        java.lang.Process command = null;
        Session session = new Session(surface);
        boolean opened = false;
        try {
            if (sessions.containsKey(request) || sessions.size() >= MAX_WINDOWS) return "res:ui_window_limit_reached";
            Tasks tasks = new Tasks();
            TaskInfo before = tasks.focusedPhysical();
            // The same UID must create and start activities on the private display.
            // A wireless-debugging (shell) Shizuku process cannot query an app-owned private display.
            Context ownerContext = Process.myUid() == 2000
                    ? context.createPackageContext("com.android.shell", 0) : context;
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component).setFlags(FLOATING_LAUNCH_FLAGS);
            int existing = tasks.reusableTask(component.getPackageName());
            DisplayManager manager = ownerContext.getSystemService(DisplayManager.class);
            int displayFlags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | DESTROY_CONTENT_ON_REMOVAL;
            // 未受信任的顯示可能把系統權限對話框與整個工作一起移回主畫面。
            if (Build.VERSION.SDK_INT >= 31 && ownerContext.checkPermission(
                    "android.permission.ADD_TRUSTED_DISPLAY", Process.myPid(), Process.myUid())
                    == PackageManager.PERMISSION_GRANTED) {
                displayFlags |= TRUSTED_DISPLAY;
                if (Build.VERSION.SDK_INT >= 37 && "google".equalsIgnoreCase(Build.MANUFACTURER)) {
                    displayFlags |= 1 << 14; // VIRTUAL_DISPLAY_FLAG_OWN_FOCUS
                }
            }
            session.display = manager.createVirtualDisplay(PRIVATE_DISPLAY_NAME, width, height, dpi,
                    session.output, displayFlags);
            if (session.display == null) return "res:ui_could_not_create_a_private_display";
            int displayId = session.display.getDisplay().getDisplayId();
            if (displayId <= 0) return "res:ui_no_independent_display_was_created";
            session.displayId = displayId;
            if (Build.VERSION.SDK_INT >= 29 && !ownerContext.getSystemService(ActivityManager.class)
                    .isActivityStartAllowedOnDisplay(ownerContext, displayId, intent)) {
                return "res:ui_the_system_does_not_allow_this_app_on_an_independent_display";
            }

            if (existing >= 0) {
                // 按工作 ID 還原最近使用的工作，保留原本的頁面，不再送出 Launcher Intent。
                if (!tasks.startRecent(existing, displayId)) return "res:ui_could_not_move_the_existing_app_into_a_window";
            } else {
                command = new ProcessBuilder("/system/bin/am", "start", "-W", "--user", "current",
                        "--display", Integer.toString(displayId),
                        "-f", "0x" + Integer.toHexString(FLOATING_LAUNCH_FLAGS),
                        "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                        "-n", component.flattenToString()).redirectErrorStream(true).start();
                if (!command.waitFor(7, TimeUnit.SECONDS)) return "res:ui_opening_the_window_timed_out";
                if (command.exitValue() != 0) return "res:ui_this_app_or_system_does_not_allow_windowed_launch";
            }
            for (int i = 0; i < 8; i++) {
                for (TaskInfo task : tasks.onDisplay(displayId)) {
                    if (tasks.displayId.getInt(task) == displayId &&
                            (existing < 0 || task.taskId == existing) &&
                            tasks.belongsTo(task, component.getPackageName())) {
                        session.tasks = tasks;
                        session.taskId = task.taskId;
                        session.handoff = new MainWindowHandoff(component.getPackageName(), session.taskId,
                                before == null ? null : before.topActivity.getPackageName(),
                                before == null ? -1 : before.taskId);
                        sessions.put(request, session);
                        opened = true;
                        return "";
                    }
                }
                Thread.sleep(120);
            }
            return existing >= 0 ? "res:ui_the_system_did_not_move_the_existing_app_into_the_window"
                    : "res:ui_this_app_could_not_open_on_an_independent_display";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "res:ui_opening_the_window_was_interrupted";
        } catch (Exception ex) {
            Log.w("FreeformWindow", "Could not create or launch on a private display", ex);
            return "res:ui_could_not_open_the_window_check_that_shizuku_is_running";
        } finally {
            if (command != null) command.destroyForcibly();
            if (!opened) session.release();
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public synchronized boolean openFullscreen(int request) {
        Session session = authorizedSession(request);
        if (session == null) return false;
        long identity = Binder.clearCallingIdentity();
        try {
            // 沿用小窗的同一個工作，不重新發送 App 的啟動 Intent。
            ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(0);
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(options, 1);
            if (!session.tasks.startRecent(session.taskId, options)) return false;
            java.lang.reflect.Method windowingMode = TaskInfo.class.getMethod("getWindowingMode");
            for (int i = 0; i < 5; i++) {
                for (TaskInfo task : session.tasks.physicalTasks()) {
                    if (task.taskId == session.taskId && session.tasks.displayId.getInt(task) == 0
                            && (Integer) windowingMode.invoke(task) == 1) return true;
                }
                if (i < 4) Thread.sleep(60);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            Log.w("FreeformWindow", "Could not move window to fullscreen", ex);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
        return false;
    }

    @Override public synchronized boolean shouldCloseForPhysicalLaunch(int request) {
        Session session = authorizedSession(request);
        if (session == null) return false;
        long identity = Binder.clearCallingIdentity();
        try {
            TaskInfo focused = null;
            boolean moved = false;
            for (TaskInfo task : session.tasks.physicalTasks()) {
                if (task.taskId == session.taskId) moved = true;
                if (focused == null && session.tasks.localFocus(task)) focused = task;
            }
            return session.handoff.onPhysicalTasks(moved,
                    focused == null ? null : focused.topActivity.getPackageName(),
                    focused == null ? -1 : focused.taskId);
        } catch (Exception ex) {
            if (!session.watcherErrorLogged) {
                session.watcherErrorLogged = true;
                Log.w("FreeformWindow", "Could not observe the physical foreground task", ex);
            }
            return false;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public synchronized void resizeVirtual(int request, int width, int height, int dpi) {
        Session session = authorizedSession(request);
        if (session == null || session.display == null || !validSize(width, height, dpi)) return;
        long identity = Binder.clearCallingIdentity();
        try { session.display.resize(width, height, dpi); }
        catch (RuntimeException ex) { Log.w("FreeformWindow", "Could not resize private display", ex); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public synchronized void forgetVirtual(int request) {
        Session session = authorizedSession(request);
        if (session == null) return;
        long identity = Binder.clearCallingIdentity();
        try { sessions.remove(request); session.release(); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    private Session authorizedSession(int request) {
        return Binder.getCallingUid() == callerUid ? sessions.get(request) : null;
    }

    @Override public int imeEditingRequest() {
        if (Binder.getCallingUid() != callerUid) return -1;
        java.lang.Process command = null;
        try {
            command = new ProcessBuilder("/system/bin/dumpsys", "-t", "1", "input_method",
                    "--dump-priority", "CRITICAL")
                    .redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(command.getInputStream()))) {
                int target = ImeTarget.editingDisplay(reader);
                if (target <= 0) return -1;
                synchronized (this) {
                    for (Map.Entry<Integer, Session> entry : sessions.entrySet()) {
                        if (entry.getValue().displayId == target) return entry.getKey();
                    }
                }
                return -1;
            }
        } catch (java.io.IOException ex) {
            return -1;
        } finally {
            if (command != null) command.destroy();
        }
    }

    @Override public synchronized void touchVirtual(int request, int action, float x, float y, long down, long time) {
        Session session = authorizedSession(request);
        if (session == null || !Float.isFinite(x) || !Float.isFinite(y) ||
                (action != 0 && action != 1 && action != 2 && action != 3)) return;
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, time, action, x, y, 0);
        long identity = Binder.clearCallingIdentity();
        try {
            if (inputService == null) {
                Class<?> manager;
                try { manager = Class.forName("android.hardware.input.InputManagerGlobal"); }
                catch (ClassNotFoundException ex) { manager = Class.forName("android.hardware.input.InputManager"); }
                Method method = manager.getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
                Method displaySetter = android.view.MotionEvent.class.getMethod("setDisplayId", int.class);
                inputService = manager.getMethod("getInstance").invoke(null);
                inject = method;
                setDisplay = displaySetter;
            }
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            setDisplay.invoke(event, session.displayId);
            inject.invoke(inputService, event, 0);
        } catch (Exception ex) {
            Log.w("FreeformWindow", "Virtual touch could not be sent", ex);
        } finally {
            event.recycle();
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static boolean validSize(int width, int height, int dpi) {
        return width > 0 && width <= 8192 && height > 0 && height <= 8192 && dpi > 0 && dpi <= 1600;
    }

    private static boolean validComponent(ComponentName component) {
        return component != null && !component.getPackageName().equals("app.freeformwindow.sidebar")
                && component.getPackageName().matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
                && component.getClassName().matches("[A-Za-z0-9_.$]+");
    }

    private static final class Tasks {
        final Class<?> serviceType = Class.forName("android.app.IActivityTaskManager");
        final Object service = Class.forName("android.app.ActivityTaskManager")
                .getMethod("getService").invoke(null);
        final Method getTasks = serviceType.getMethod("getTasks", int.class, boolean.class,
                boolean.class, int.class);
        private final java.lang.reflect.Field focused = TaskInfo.class.getField("isFocused");
        private final java.lang.reflect.Field visible = TaskInfo.class.getField("isVisible");
        private final java.lang.reflect.Field displayId = TaskInfo.class.getField("displayId");

        Tasks() throws Exception {}

        boolean belongsTo(TaskInfo task, String pkg) {
            ComponentName root = task.baseActivity;
            if (root == null && task.baseIntent != null) root = task.baseIntent.getComponent();
            return root != null && pkg.equals(root.getPackageName());
        }

        int reusableTask(String pkg) throws Exception {
            int currentUser = (Integer) Class.forName("android.app.ActivityManager")
                    .getMethod("getCurrentUser").invoke(null);
            java.lang.reflect.Field userId = TaskInfo.class.getField("userId");
            Object recent = serviceType.getMethod("getRecentTasks", int.class, int.class, int.class)
                    .invoke(service, 100, 0, currentUser);
            Iterable<?> list = (Iterable<?>) recent.getClass().getMethod("getList").invoke(recent);
            for (Object item : list) {
                TaskInfo task = (TaskInfo) item;
                if (userId.getInt(task) == currentUser && task.taskId >= 0 && belongsTo(task, pkg)) {
                    int id = displayId.getInt(task);
                    if (id <= 0) return task.taskId;
                }
            }
            // 也避免為從最近使用清單隱藏、但仍在主畫面執行的 App 開另一份。
            for (TaskInfo task : physicalTasks()) {
                if (userId.getInt(task) == currentUser && displayId.getInt(task) == 0
                        && belongsTo(task, pkg)) return task.taskId;
            }
            return -1;
        }

        boolean startRecent(int taskId, int display) throws Exception {
            return startRecent(taskId, ActivityOptions.makeBasic().setLaunchDisplayId(display));
        }

        boolean startRecent(int taskId, ActivityOptions options) throws Exception {
            int result = (Integer) serviceType.getMethod("startActivityFromRecents", int.class, Bundle.class)
                    .invoke(service, taskId, options.toBundle());
            return result >= 0;
        }

        Iterable<TaskInfo> physicalTasks() throws Exception {
            return onDisplay(0);
        }

        @SuppressWarnings("unchecked")
        Iterable<TaskInfo> onDisplay(int id) throws Exception {
            return (Iterable<TaskInfo>) getTasks.invoke(service, 32, false, false, id);
        }

        boolean localFocus(TaskInfo task) throws IllegalAccessException {
            return displayId.getInt(task) == 0 && focused.getBoolean(task)
                    && visible.getBoolean(task) && task.topActivity != null;
        }

        TaskInfo focusedPhysical() throws Exception {
            for (TaskInfo task : physicalTasks()) if (localFocus(task)) return task;
            return null;
        }
    }

    @Override public synchronized void destroy() {
        for (Session session : sessions.values()) session.release();
        sessions.clear();
        System.exit(0);
    }
}
