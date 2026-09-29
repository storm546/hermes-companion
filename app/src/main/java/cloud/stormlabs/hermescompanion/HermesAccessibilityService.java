package cloud.stormlabs.hermescompanion;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Rect;
import android.util.Base64;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class HermesAccessibilityService extends AccessibilityService {
    private static volatile HermesAccessibilityService active;
    private final Handler main = new Handler(Looper.getMainLooper());

    static boolean enabled() { return active != null; }
    static String currentApp() { return call(service -> service.app(), "Screen control is off"); }
    static String describeScreen() { return call(HermesAccessibilityService::describe, "Screen control is off"); }
    static String act(String action, String target, String text, Rect explicitBounds) {
        return call(service -> service.perform(action, target, text, explicitBounds), "Screen control is off");
    }
    /** Up to {@code limit} clickable/editable/scrollable elements on screen, for Jev fast steps;
     *  empty off the main thread's 2s wait or when screen control is off. */
    static List<ScreenNodes.Element> elementSnapshot(int limit) {
        HermesAccessibilityService service = active;
        if (service == null) return Collections.emptyList();
        if (Looper.myLooper() == Looper.getMainLooper()) return service.elements(limit);
        java.util.concurrent.atomic.AtomicReference<List<ScreenNodes.Element>> result = new java.util.concurrent.atomic.AtomicReference<>(Collections.emptyList());
        CountDownLatch done = new CountDownLatch(1);
        service.main.post(() -> { try { if (active == service) result.set(service.elements(limit)); } finally { done.countDown(); } });
        try { if (!done.await(2, TimeUnit.SECONDS)) return Collections.emptyList(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return Collections.emptyList(); }
        return result.get();
    }
    static boolean isPasswordTarget(String target) {
        return "true".equals(call(service -> {
            AccessibilityNodeInfo root = service.screenRoot();
            AccessibilityNodeInfo node = root == null ? null : service.find(root, target);
            return String.valueOf(node != null && node.isPassword());
        }, "false"));
    }
    /** On-screen bounds of {@code target}, for the agent overlay's pre-tap highlight; null if not found. */
    static Rect boundsOf(String target) {
        String packed = call(service -> {
            AccessibilityNodeInfo root = service.screenRoot();
            AccessibilityNodeInfo node = root == null ? null : service.find(root, target);
            if (node == null) return "";
            Rect r = new Rect(); node.getBoundsInScreen(r);
            return r.isEmpty() ? "" : r.left + "," + r.top + "," + r.right + "," + r.bottom;
        }, "");
        if (packed.isEmpty()) return null;
        try {
            String[] p = packed.split(",");
            return new Rect(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        } catch (Exception e) { return null; }
    }

    /** The agent overlay, while a PhoneAgent task is showing one; briefly made non-touchable around a raw gesture. */
    AgentOverlay overlay;
    static void attachAgentOverlay(PhoneAgent agent) {
        HermesAccessibilityService service = active;
        if (service == null) return;
        service.main.post(() -> { if (active == service) agent.setListener(new AgentOverlay(service)); });
    }

    static boolean canScreenshot() { return Build.VERSION.SDK_INT >= 30 && enabled(); }

    /**
     * A screenshot for vision models: max 540px wide JPEG ~70 quality data URL, or null (below
     * API 30, screen control off, or any failure). Hides the agent overlay while the frame is
     * captured so it never appears in the picture.
     */
    static void screenshot(Consumer<String> callback) {
        HermesAccessibilityService service = active;
        if (service == null || Build.VERSION.SDK_INT < 30) { callback.accept(null); return; }
        service.main.post(() -> service.captureScreenshot(callback));
    }

    @android.annotation.TargetApi(30)
    private void captureScreenshot(Consumer<String> callback) {
        if (Build.VERSION.SDK_INT < 30) { callback.accept(null); return; } // matches the API-30 APIs used below
        if (active != this) { callback.accept(null); return; }
        AgentOverlay ov = overlay;
        if (ov != null) ov.hideForCapture();
        // Give the compositor a frame to redraw without the overlay before capturing.
        main.postDelayed(() -> {
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                    @Override public void onSuccess(ScreenshotResult result) {
                        String url = encodeScreenshot(result);
                        if (ov != null) ov.showAfterCapture();
                        callback.accept(url);
                    }
                    @Override public void onFailure(int errorCode) {
                        if (ov != null) ov.showAfterCapture();
                        callback.accept(null);
                    }
                });
            } catch (Throwable t) {
                if (ov != null) ov.showAfterCapture();
                callback.accept(null);
            }
        }, 60);
    }

    @android.annotation.TargetApi(30)
    private static String encodeScreenshot(ScreenshotResult result) {
        Bitmap hardware = null, bmp = null, scaled = null;
        try {
            hardware = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
            if (hardware == null) return null;
            bmp = hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (bmp == null) return null;
            int w = bmp.getWidth(), h = bmp.getHeight();
            int targetW = Math.min(540, w);
            scaled = targetW == w || targetW <= 0 ? bmp : Bitmap.createScaledBitmap(bmp, targetW, Math.round(h * (targetW / (float) w)), true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out);
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        } finally {
            if (scaled != null && scaled != bmp) scaled.recycle();
            if (bmp != null) bmp.recycle();
            if (hardware != null) hardware.recycle();
            try { result.getHardwareBuffer().close(); } catch (Throwable ignored) { }
        }
    }
    static void switchAfterPanel(Context context, String target, boolean on, String title) {
        HermesAccessibilityService service = active;
        if (service == null) return;
        service.main.postDelayed(() -> service.switchInPanel(context.getApplicationContext(), target, on, title, 2), 700);
    }

    private void switchInPanel(Context context, String target, boolean on, String title, int retries) {
        if (active != this) return;
        if (new SettingsStore(context).agentPaused()) return;
        AccessibilityNodeInfo root = screenRoot();
        String pkg = root == null ? "" : string(root.getPackageName());
        if (!pkg.contains("settings")) {
            if (retries > 0) { main.postDelayed(() -> switchInPanel(context, target, on, title, retries - 1), 600); return; }
            ActivityLog.log(context, "action", title + " switch", "Android settings panel is no longer open", false, null, null);
            return;
        }
        AccessibilityNodeInfo label = root == null ? null : find(root, target);
        if (label == null && root != null) label = find(root, "Use " + target);
        AccessibilityNodeInfo control = label == null ? null : checkable(label);
        if (control == null && label != null) control = checkable(label.getParent());
        if (control == null && retries > 0) {
            main.postDelayed(() -> switchInPanel(context, target, on, title, retries - 1), 600);
            return;
        }
        String result = control == null ? "Switch not found; use Android controls" : control.isChecked() == on ? "Already " + (on ? "on" : "off")
                : control.performAction(AccessibilityNodeInfo.ACTION_CLICK) ? "Switched " + (on ? "on" : "off") : "Could not tap switch";
        ActivityLog.log(context, "action", title + " switch", result, result.startsWith("Already") || result.startsWith("Switched"), null, null);
    }

    private AccessibilityNodeInfo checkable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isCheckable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = checkable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private interface Work { String run(HermesAccessibilityService service); }
    private static String call(Work work, String unavailable) {
        HermesAccessibilityService service = active;
        if (service == null) return unavailable;
        if (Looper.myLooper() == Looper.getMainLooper()) return work.run(service);
        String[] result = {unavailable};
        CountDownLatch done = new CountDownLatch(1);
        service.main.post(() -> { try { if (active == service) result[0] = work.run(service); } finally { done.countDown(); } });
        try { if (!done.await(2, TimeUnit.SECONDS)) return "Screen control timed out"; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return "Screen control interrupted"; }
        return result[0];
    }

    @Override protected void onServiceConnected() { active = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* Work starts only on request. */ }
    @Override public void onInterrupt() {}
    @Override public boolean onUnbind(Intent intent) { if (active == this) active = null; return super.onUnbind(intent); }
    @Override public void onDestroy() { if (active == this) active = null; super.onDestroy(); }

    private String app() {
        AccessibilityNodeInfo root = screenRoot();
        return root == null || root.getPackageName() == null ? "Unknown app" : root.getPackageName().toString();
    }

    private String describe() {
        AccessibilityNodeInfo root = screenRoot();
        if (root == null) return "No active screen available";
        List<ScreenNodes.Node> nodes = new ArrayList<>();
        collect(root, nodes);
        return ScreenNodes.format(app(), nodes);
    }

    private void collect(AccessibilityNodeInfo node, List<ScreenNodes.Node> out) {
        if (node == null || out.size() >= 150 || !node.isVisibleToUser()) return;
        out.add(data(node));
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), out);
    }

    private static ScreenNodes.Node data(AccessibilityNodeInfo node) {
        return new ScreenNodes.Node(string(node.getText()), string(node.getContentDescription()), node.getViewIdResourceName(),
                node.isClickable(), node.isEditable(), node.isPassword());
    }

    private List<ScreenNodes.Element> elements(int limit) {
        AccessibilityNodeInfo root = screenRoot();
        List<ScreenNodes.Element> out = new ArrayList<>();
        if (root != null) collectElements(root, out, limit);
        return out;
    }

    private void collectElements(AccessibilityNodeInfo node, List<ScreenNodes.Element> out, int limit) {
        if (node == null || out.size() >= limit || !node.isVisibleToUser()) return;
        if (node.isClickable() || node.isEditable() || node.isScrollable()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            out.add(new ScreenNodes.Element("e" + out.size(), string(node.getText()), string(node.getContentDescription()),
                    node.getViewIdResourceName(), node.getClassName() == null ? "" : node.getClassName().toString(),
                    node.isClickable(), node.isEditable(), node.isScrollable(), r.left, r.top, r.right, r.bottom));
        }
        for (int i = 0; i < node.getChildCount() && out.size() < limit; i++) collectElements(node.getChild(i), out, limit);
    }

    private static String string(CharSequence value) { return value == null ? "" : value.toString(); }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String target) {
        if (node == null || !node.isVisibleToUser()) return null;
        if (ScreenNodes.matches(data(node), target)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = find(node.getChild(i), target);
            if (found != null) return found;
        }
        return null;
    }

    private String perform(String action, String target, String text, Rect explicitBounds) {
        if ("back".equals(action) || "home".equals(action) || "recents".equals(action) || "notifications".equals(action)) {
            int kind = "back".equals(action) ? GLOBAL_ACTION_BACK : "home".equals(action) ? GLOBAL_ACTION_HOME
                    : "recents".equals(action) ? GLOBAL_ACTION_RECENTS : GLOBAL_ACTION_NOTIFICATIONS;
            return performGlobalAction(kind) ? "Done" : "Android refused the action";
        }
        AccessibilityNodeInfo root = screenRoot();
        if (root == null) return "No active screen available";
        if ("scroll".equals(action)) {
            AccessibilityNodeInfo scroll = scrollable(root);
            int direction = "up".equals(target) ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
            return scroll != null && scroll.performAction(direction) ? "Scrolled " + target : "No scrollable area found";
        }
        // A Jev fast step already knows the exact on-screen bounds from its element snapshot:
        // tap there directly rather than re-finding by (possibly ambiguous) text/id/description.
        if ("tap".equals(action) && explicitBounds != null) return tapAt(explicitBounds, target);
        AccessibilityNodeInfo node = find(root, target);
        if (node == null) return "Target not found: " + target;
        if ("type".equals(action)) {
            if (!ScreenNodes.canType(data(node))) return "Target is not editable";
            Bundle args = new Bundle(); args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ? "Typed into " + target : "Could not type into " + target;
        }
        AccessibilityNodeInfo clickable = node;
        while (clickable != null && !clickable.isClickable()) clickable = clickable.getParent();
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "Tapped " + target;
        Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
        return tapAt(bounds, target);
    }

    private String tapAt(Rect bounds, String target) {
        if (bounds.isEmpty()) return "Could not tap " + target;
        Path path = new Path(); path.moveTo(bounds.centerX(), bounds.centerY());
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build();
        // A raw gesture is real screen touch dispatch: let it through the bar window, not into it.
        AgentOverlay ov = overlay;
        if (ov != null) ov.beforeGesture();
        boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { if (ov != null) ov.afterGesture(); }
            @Override public void onCancelled(GestureDescription g) { if (ov != null) ov.afterGesture(); }
        }, main);
        return dispatched ? "Tapped " + target : "Could not tap " + target;
    }

    private AccessibilityNodeInfo scrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = scrollable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo screenRoot() {
        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (activeRoot == null || activeRoot.getPackageName() == null || !getPackageName().contentEquals(activeRoot.getPackageName())) return activeRoot;
        // A voice interaction window can sit above the app the user is asking about.
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && root.getPackageName() != null && !getPackageName().contentEquals(root.getPackageName())) return root;
        }
        return activeRoot;
    }
}
