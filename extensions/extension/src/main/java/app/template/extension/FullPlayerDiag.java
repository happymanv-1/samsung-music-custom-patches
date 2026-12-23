package app.template.extension;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Read-only diagnostics for Samsung Music's Full Player.
 *
 * This class observes the existing player hierarchy and lifecycle only. It does
 * not change View properties, install click/touch listeners, replace window
 * inset listeners, or invoke playback actions.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class FullPlayerDiag {
    private static final String TAG = "FullPlayerDiag";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicLong NEXT_SESSION_ID = new AtomicLong(1L);
    private static final WeakHashMap<Object, Session> SESSIONS = new WeakHashMap<>();
    private static final ThreadLocal<ArrayDeque<CallFrame>> CALL_STACK =
        new ThreadLocal<ArrayDeque<CallFrame>>() {
            @Override
            protected ArrayDeque<CallFrame> initialValue() {
                return new ArrayDeque<>();
            }
        };

    private static final int FULL_PLAYER_CONTENT_ROOT_ID = 0x7f0b01b7;
    private static final int GESTURE_VIEW_ID = 0x7f0b02b3;
    private static final int ALBUM_TRANSITION_VIEW_ID = 0x7f0b007e;
    private static final int MAX_TREE_DEPTH = 6;
    private static final int MAX_TREE_NODES = 300;

    private static final Control[] CONTROLS = {
        new Control("queue", 0x7f0b032a),
        new Control("favorite", 0x7f0b0270),
        new Control("addPlaylist", 0x7f0b006a),
        new Control("shuffle", 0x7f0b055b),
        new Control("previous", 0x7f0b0470),
        new Control("playPause", 0x7f0b045e),
        new Control("next", 0x7f0b0409),
        new Control("repeat", 0x7f0b04b0),
        new Control("seekBar", 0x7f0b04f2)
    };

    private FullPlayerDiag() {
    }

    private static final class Control {
        final String name;
        final int id;

        Control(String name, int id) {
            this.name = name;
            this.id = id;
        }
    }

    private static final class Session {
        final long id;
        final WeakReference<Object> controller;
        volatile WeakReference<ViewGroup> root;
        volatile boolean active = true;
        volatile boolean firstMetadataSeen;
        volatile boolean attachSampled;
        volatile String lastStructuralFingerprint;
        View.OnAttachStateChangeListener attachListener;
        ViewTreeObserver.OnGlobalLayoutListener firstLayoutListener;
        final ArrayList<Runnable> pending = new ArrayList<>();

        Session(long id, Object controller, ViewGroup root) {
            this.id = id;
            this.controller = new WeakReference<>(controller);
            this.root = new WeakReference<>(root);
        }
    }

    private static final class CallFrame {
        final String method;
        final Session session;

        CallFrame(String method, Session session) {
            this.method = method;
            this.session = session;
        }
    }

    /** Hooked at the beginning of fullplayer.k.d(ViewGroup, ...). */
    public static void onCreateEnter(Object controller, ViewGroup root) {
        try {
            if (controller == null || root == null) {
                logLifecycle("d.enter", null, controller, root);
                CALL_STACK.get().push(new CallFrame("d", null));
                return;
            }

            Session previous;
            Session session = new Session(NEXT_SESSION_ID.getAndIncrement(), controller, root);
            synchronized (SESSIONS) {
                previous = SESSIONS.put(controller, session);
            }
            if (previous != null) {
                previous.active = false;
                runOnMain(() -> removeObservers(previous));
            }

            logLifecycle("d.enter", session, controller, root);
            CALL_STACK.get().push(new CallFrame("d", session));
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked immediately before every RETURN_VOID in fullplayer.k.d(). */
    public static void onCreateExit() {
        try {
            Session session = popFrame("d");
            Object controller = session == null ? null : session.controller.get();
            ViewGroup root = rootOf(session);
            logLifecycle("d.exit", session, controller, root);
            if (session == null || root == null) return;

            runOnMain(() -> {
                if (!isCurrent(session)) return;
                installAttachObserver(session, root);
                installFirstLayoutObserver(session, root);
                sample(session, root, "d.exit", true);
                if (root.isAttachedToWindow()) onAttached(session, root, "already-attached");
            });
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked at the beginning of fullplayer.k.m(metadata). */
    public static void onMetadataEnter(Object controller) {
        try {
            Session session = sessionFor(controller);
            logLifecycle("m.enter", session, controller, rootOf(session));
            CALL_STACK.get().push(new CallFrame("m", session));
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked immediately before every RETURN_VOID in fullplayer.k.m(). */
    public static void onMetadataExit() {
        try {
            Session session = popFrame("m");
            Object controller = session == null ? null : session.controller.get();
            ViewGroup root = rootOf(session);
            logLifecycle("m.exit", session, controller, root);
            if (session == null || root == null) return;

            boolean firstMetadata = !session.firstMetadataSeen;
            session.firstMetadataSeen = true;
            if (firstMetadata) {
                runOnMain(() -> sample(session, root, "m.first", true));
            }
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked at the beginning of fullplayer.k.j(ViewGroup). */
    public static void onDetachEnter(Object controller, ViewGroup root) {
        try {
            Session session = sessionFor(controller);
            if (session == null && controller != null && root != null) {
                session = new Session(NEXT_SESSION_ID.getAndIncrement(), controller, root);
                synchronized (SESSIONS) {
                    SESSIONS.put(controller, session);
                }
            } else if (session != null && root != null && rootOf(session) != root) {
                session.root = new WeakReference<>(root);
            }

            logLifecycle("j.enter", session, controller, root);
            CALL_STACK.get().push(new CallFrame("j", session));
            if (session != null && root != null) {
                Session captured = session;
                runOnMain(() -> sample(captured, root, "j.enter", false));
            }
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked immediately before every RETURN_VOID in fullplayer.k.j(). */
    public static void onDetachExit() {
        try {
            Session session = popFrame("j");
            Object controller = session == null ? null : session.controller.get();
            ViewGroup root = rootOf(session);
            logLifecycle("j.exit", session, controller, root);
            if (session != null && root != null) {
                runOnMain(() -> sample(session, root, "j.exit", false));
            }
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked at the beginning of fullplayer.k.release(). */
    public static void onReleaseEnter(Object controller) {
        try {
            Session session = sessionFor(controller);
            logLifecycle("release.enter", session, controller, rootOf(session));
            CALL_STACK.get().push(new CallFrame("release", session));
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    /** Hooked immediately before every RETURN_VOID in fullplayer.k.release(). */
    public static void onReleaseExit() {
        try {
            Session session = popFrame("release");
            Object controller = session == null ? null : session.controller.get();
            ViewGroup root = rootOf(session);
            logLifecycle("release.exit", session, controller, root);
            if (session == null) return;

            session.active = false;
            runOnMain(() -> {
                removeObservers(session);
                Object key = session.controller.get();
                if (key != null) {
                    synchronized (SESSIONS) {
                        if (SESSIONS.get(key) == session) SESSIONS.remove(key);
                    }
                }
            });
        } catch (Throwable ignored) {
            // Diagnostics must never escape into Samsung Music.
        }
    }

    private static Session sessionFor(Object controller) {
        if (controller == null) return null;
        synchronized (SESSIONS) {
            return SESSIONS.get(controller);
        }
    }

    private static ViewGroup rootOf(Session session) {
        return session == null || session.root == null ? null : session.root.get();
    }

    private static boolean isCurrent(Session session) {
        if (session == null || !session.active) return false;
        Object controller = session.controller.get();
        if (controller == null) return false;
        synchronized (SESSIONS) {
            return SESSIONS.get(controller) == session;
        }
    }

    private static void logLifecycle(
        String event, Session session, Object controller, ViewGroup root
    ) {
        try {
            Log.i(TAG,
                "event=" + event
                    + " uptimeMs=" + SystemClock.uptimeMillis()
                    + " sessionId=" + (session == null ? 0L : session.id)
                    + " controller=" + identity(controller)
                    + " root=" + identity(root)
                    + " attached=" + (root != null && root.isAttachedToWindow()));
        } catch (Throwable ignored) {
        }
    }

    /**
     * Shared correlation token used by the existing InlineLyrics motion probe.
     * A zero sessionId means the diagnostic patch is not active for this root.
     */
    public static String correlationToken(ViewGroup root) {
        try {
            Session match = null;
            synchronized (SESSIONS) {
                for (Session candidate : SESSIONS.values()) {
                    ViewGroup sceneRoot = rootOf(candidate);
                    if (candidate != null && candidate.active && sceneRoot != null
                        && (sceneRoot == root || isDescendantOf(root, sceneRoot))) {
                        match = candidate;
                        break;
                    }
                }
            }
            return "uptimeMs=" + SystemClock.uptimeMillis()
                + " sessionId=" + (match == null ? 0L : match.id)
                + " controllerId=" + identity(match == null ? null : match.controller.get())
                + " rootId=" + identity(root);
        } catch (Throwable ignored) {
            return "uptimeMs=" + SystemClock.uptimeMillis()
                + " sessionId=0 controllerId=0 rootId=" + identity(root);
        }
    }

    private static String identity(Object value) {
        return value == null ? "0" : "0x" + Integer.toHexString(System.identityHashCode(value));
    }

    private static Session popFrame(String method) {
        ArrayDeque<CallFrame> stack = CALL_STACK.get();
        if (stack.isEmpty()) return null;

        CallFrame top = stack.peek();
        if (top != null && method.equals(top.method)) {
            stack.pop();
            return top.session;
        }

        // Be resilient to nested callbacks while preserving unrelated frames.
        Iterator<CallFrame> iterator = stack.iterator();
        while (iterator.hasNext()) {
            CallFrame frame = iterator.next();
            if (method.equals(frame.method)) {
                iterator.remove();
                return frame.session;
            }
        }
        return null;
    }

    private static void runOnMain(Runnable action) {
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                action.run();
            } else {
                MAIN.post(() -> {
                    try {
                        action.run();
                    } catch (Throwable ignored) {
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static void installAttachObserver(Session session, ViewGroup root) {
        if (session.attachListener != null) return;

        WeakReference<Session> sessionRef = new WeakReference<>(session);
        session.attachListener = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                try {
                    Session current = sessionRef.get();
                    if (current != null) onAttached(current, (ViewGroup) view, "onAttach");
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                try {
                    Session current = sessionRef.get();
                    if (current == null) return;
                    current.attachSampled = false;
                    logLifecycle("root.onDetach", current, current.controller.get(),
                        current.root.get());
                } catch (Throwable ignored) {
                }
            }
        };
        root.addOnAttachStateChangeListener(session.attachListener);
    }

    private static void installFirstLayoutObserver(Session session, ViewGroup root) {
        if (session.firstLayoutListener != null) return;
        try {
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (!observer.isAlive()) return;

            WeakReference<Session> sessionRef = new WeakReference<>(session);
            session.firstLayoutListener = new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    try {
                        ViewGroup currentRoot = rootOf(sessionRef.get());
                        Session current = sessionRef.get();
                        if (currentRoot != null) {
                            ViewTreeObserver currentObserver = currentRoot.getViewTreeObserver();
                            if (currentObserver.isAlive()) {
                                currentObserver.removeOnGlobalLayoutListener(this);
                            }
                        }
                        if (current != null) current.firstLayoutListener = null;
                        if (current != null && currentRoot != null && isCurrent(current)) {
                            sample(current, currentRoot, "first-global-layout", true);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            };
            observer.addOnGlobalLayoutListener(session.firstLayoutListener);
        } catch (Throwable ignored) {
        }
    }

    private static void onAttached(Session session, ViewGroup root, String reason) {
        if (!isCurrent(session) || rootOf(session) != root || session.attachSampled) return;
        session.attachSampled = true;
        logLifecycle("root.attached." + reason, session, session.controller.get(), root);
        sample(session, root, "attach.0", true);
        scheduleTimedSamples(session, root);
    }

    private static void scheduleTimedSamples(Session session, ViewGroup root) {
        postSample(session, root, 90L);
        postSample(session, root, 220L);
        postSample(session, root, 430L);
    }

    private static void postSample(Session session, ViewGroup root, long delayMs) {
        final Runnable[] holder = new Runnable[1];
        Runnable task = () -> {
            try {
                synchronized (session.pending) {
                    session.pending.remove(holder[0]);
                }
                if (!isCurrent(session) || rootOf(session) != root
                    || !root.isAttachedToWindow()) return;
                sample(session, root, "attach." + delayMs, false);
            } catch (Throwable ignored) {
            }
        };
        holder[0] = task;
        synchronized (session.pending) {
            session.pending.add(task);
        }
        if (delayMs == 0L) {
            task.run();
        } else {
            MAIN.postDelayed(task, delayMs);
        }
    }

    private static void sample(
        Session session, ViewGroup root, String reason, boolean inspectControls
    ) {
        try {
            if (session == null || root == null || !session.active) return;
            if (session.controller.get() != null && !isCurrent(session)) return;

            long now = SystemClock.uptimeMillis();
            Log.i(TAG,
                "sample event=" + reason
                    + " uptimeMs=" + now
                    + " sessionId=" + session.id
                    + " controller=" + identity(session.controller.get())
                    + " root=" + identity(root));

            String fingerprint = buildStructuralFingerprint(root);
            String previous = session.lastStructuralFingerprint;
            if (previous == null || !previous.equals(fingerprint)) {
                session.lastStructuralFingerprint = fingerprint;
                Log.i(TAG,
                    "hierarchy.changed sessionId=" + session.id
                        + " uptimeMs=" + now
                        + " fingerprintHash=" + fingerprint.hashCode()
                        + " nodes=" + countFingerprintNodes(fingerprint));
                dumpTree(session, root);
            } else {
                Log.i(TAG,
                    "hierarchy.unchanged sessionId=" + session.id
                        + " uptimeMs=" + now
                        + " fingerprintHash=" + fingerprint.hashCode());
            }

            logGeometryAndInsets(session, root, reason, now);
            if (inspectControls) logControls(session, root, reason, now);
        } catch (Throwable ignored) {
            // A diagnostic failure must never affect the player.
        }
    }

    private static String buildStructuralFingerprint(View root) {
        StringBuilder out = new StringBuilder(4096);
        int[] count = {0};
        appendFingerprint(root, 0, count, out);
        return out.toString();
    }

    private static void appendFingerprint(
        View view, int depth, int[] count, StringBuilder out
    ) {
        if (view == null || count[0] >= MAX_TREE_NODES) {
            out.append("#limit;");
            return;
        }
        count[0]++;
        out.append(view.getClass().getName())
            .append('#').append(view.getId())
            .append('@').append(view.getVisibility());

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int childCount = group.getChildCount();
            out.append('[').append(childCount).append(']');
            if (depth < MAX_TREE_DEPTH) {
                for (int i = 0; i < childCount && count[0] < MAX_TREE_NODES; i++) {
                    appendFingerprint(group.getChildAt(i), depth + 1, count, out);
                }
                if (count[0] >= MAX_TREE_NODES) out.append("#truncated;");
            } else if (childCount > 0) {
                out.append("#depth;");
            }
        } else {
            out.append("[0]");
        }
        out.append(';');
    }

    private static int countFingerprintNodes(String fingerprint) {
        int count = 0;
        for (int i = 0; i < fingerprint.length(); i++) {
            if (fingerprint.charAt(i) == ';') count++;
        }
        return count;
    }

    private static void dumpTree(Session session, View root) {
        int[] count = {0};
        dumpNode(session, root, 0, count);
    }

    private static void dumpNode(Session session, View view, int depth, int[] count) {
        if (view == null || count[0] >= MAX_TREE_NODES) return;
        count[0]++;

        try {
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            StringBuilder line = new StringBuilder(320);
            line.append("tree sessionId=").append(session.id)
                .append(" depth=").append(depth)
                .append(" node=").append(count[0])
                .append(" class=").append(view.getClass().getName())
                .append(" id=").append(view.getId())
                .append(" idName=").append(resourceEntryName(view))
                .append(" visibility=").append(view.getVisibility())
                .append(" bounds=(").append(view.getLeft()).append(',')
                .append(view.getTop()).append(',')
                .append(view.getRight()).append(',')
                .append(view.getBottom()).append(')')
                .append(" size=").append(view.getWidth()).append('x').append(view.getHeight())
                .append(" screen=(").append(location[0]).append(',').append(location[1]).append(')')
                .append(" xy=(").append(view.getX()).append(',').append(view.getY()).append(')')
                .append(" translation=(").append(view.getTranslationX()).append(',')
                .append(view.getTranslationY()).append(')')
                .append(" alpha=").append(view.getAlpha())
                .append(" clickable=").append(view.isClickable())
                .append(" enabled=").append(view.isEnabled())
                .append(" hasClickListeners=").append(view.hasOnClickListeners());

            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                line.append(" childCount=").append(group.getChildCount())
                    .append(" clipChildren=").append(group.getClipChildren())
                    .append(" clipToPadding=").append(group.getClipToPadding());
            }
            Object parent = view.getParent();
            line.append(" parent=").append(parent == null ? "null" : parent.getClass().getName());
            Log.i(TAG, line.toString());
        } catch (Throwable ignored) {
        }

        if (!(view instanceof ViewGroup) || depth >= MAX_TREE_DEPTH) return;
        ViewGroup group = (ViewGroup) view;
        int childCount = group.getChildCount();
        for (int i = 0; i < childCount && count[0] < MAX_TREE_NODES; i++) {
            dumpNode(session, group.getChildAt(i), depth + 1, count);
        }
        if (count[0] >= MAX_TREE_NODES) {
            Log.i(TAG, "tree.truncated sessionId=" + session.id
                + " maxNodes=" + MAX_TREE_NODES + " maxDepth=" + MAX_TREE_DEPTH);
        }
    }

    private static ViewGroup findPlayerContentRoot(ViewGroup sceneRoot) {
        if (sceneRoot == null) return null;
        View candidate = sceneRoot.getId() == FULL_PLAYER_CONTENT_ROOT_ID
            ? sceneRoot
            : sceneRoot.findViewById(FULL_PLAYER_CONTENT_ROOT_ID);
        return candidate instanceof ViewGroup ? (ViewGroup) candidate : null;
    }

    private static boolean isDescendantOf(View child, View ancestor) {
        View current = child;
        while (current != null) {
            if (current == ancestor) return true;
            if (!(current.getParent() instanceof View)) return false;
            current = (View) current.getParent();
        }
        return false;
    }

    private static String resourceEntryName(View view) {
        try {
            int id = view.getId();
            if (id == View.NO_ID) return "NO_ID";
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return "?";
        }
    }

    private static void logGeometryAndInsets(
        Session session, ViewGroup root, String reason, long uptime
    ) {
        try {
            logViewGeometry(session, "sceneRoot", root, uptime, reason);
            ViewGroup playerRoot = findPlayerContentRoot(root);
            if (playerRoot != null && playerRoot != root) {
                logViewGeometry(session, "controllerRoot", playerRoot, uptime, reason);
            } else if (playerRoot == null) {
                Log.i(TAG, "controllerRoot missing sessionId=" + session.id
                    + " event=" + reason + " uptimeMs=" + uptime);
            }
            Object parentObject = root.getParent();
            if (parentObject instanceof View) {
                View parent = (View) parentObject;
                logViewGeometry(session, "host", parent, uptime, reason);
            } else {
                Log.i(TAG, "host sessionId=" + session.id
                    + " uptimeMs=" + uptime
                    + " parent=" + (parentObject == null ? "null" : parentObject.getClass().getName()));
            }
            logInsets(session, root, reason, uptime);
        } catch (Throwable ignored) {
        }
    }

    private static void logViewGeometry(
        Session session, String label, View view, long uptime, String reason
    ) {
        try {
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            StringBuilder line = new StringBuilder(256);
            line.append("geometry target=").append(label)
                .append(" event=").append(reason)
                .append(" uptimeMs=").append(uptime)
                .append(" sessionId=").append(session.id)
                .append(" class=").append(view.getClass().getName())
                .append(" size=").append(view.getWidth()).append('x').append(view.getHeight())
                .append(" bounds=(").append(view.getLeft()).append(',')
                .append(view.getTop()).append(',')
                .append(view.getRight()).append(',')
                .append(view.getBottom()).append(')')
                .append(" screen=(").append(location[0]).append(',').append(location[1]).append(')')
                .append(" padding=(").append(view.getPaddingLeft()).append(',')
                .append(view.getPaddingTop()).append(',')
                .append(view.getPaddingRight()).append(',')
                .append(view.getPaddingBottom()).append(')')
                .append(" attached=").append(view.isAttachedToWindow());

            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                line.append(" clipChildren=").append(group.getClipChildren())
                    .append(" clipToPadding=").append(group.getClipToPadding())
                    .append(" childCount=").append(group.getChildCount());
            }
            Log.i(TAG, line.toString());
        } catch (Throwable ignored) {
        }
    }

    private static void logInsets(
        Session session, View root, String reason, long uptime
    ) {
        try {
            WindowInsets insets = root.getRootWindowInsets();
            if (insets == null) {
                Log.i(TAG, "insets event=" + reason
                    + " uptimeMs=" + uptime
                    + " sessionId=" + session.id
                    + " rootInsets=null");
                return;
            }

            StringBuilder line = new StringBuilder(384);
            line.append("insets event=").append(reason)
                .append(" uptimeMs=").append(uptime)
                .append(" sessionId=").append(session.id)
                .append(" legacySystem=(")
                .append(insets.getSystemWindowInsetLeft()).append(',')
                .append(insets.getSystemWindowInsetTop()).append(',')
                .append(insets.getSystemWindowInsetRight()).append(',')
                .append(insets.getSystemWindowInsetBottom()).append(')')
                .append(" stable=(")
                .append(insets.getStableInsetLeft()).append(',')
                .append(insets.getStableInsetTop()).append(',')
                .append(insets.getStableInsetRight()).append(',')
                .append(insets.getStableInsetBottom()).append(')')
                .append(" consumed=").append(insets.isConsumed())
                .append(" round=").append(insets.isRound());

            if (android.os.Build.VERSION.SDK_INT >= 30) {
                appendTypedInsets(line, insets, "systemBars");
                appendTypedInsets(line, insets, "navigationBars");
                appendTypedInsets(line, insets, "displayCutout");
                appendTypedInsets(line, insets, "ime");
            } else {
                line.append(" typedInsets=api<30");
            }
            Log.i(TAG, line.toString());
        } catch (Throwable ignored) {
        }
    }

    /**
     * Uses reflection only for API-30 inset accessors so this extension remains
     * compatible with the project's API-26 compile-time signature set.
     */
    private static void appendTypedInsets(StringBuilder out, WindowInsets insets, String typeName) {
        try {
            Class<?> typeClass = Class.forName("android.view.WindowInsets$Type");
            Method typeMethod = typeClass.getMethod(typeName);
            int typeMask = ((Number) typeMethod.invoke(null)).intValue();

            Method getInsets = WindowInsets.class.getMethod("getInsets", int.class);
            Object value = getInsets.invoke(insets, typeMask);
            int left = readInsetField(value, "left");
            int top = readInsetField(value, "top");
            int right = readInsetField(value, "right");
            int bottom = readInsetField(value, "bottom");

            boolean visible = true;
            try {
                Method isVisible = WindowInsets.class.getMethod("isVisible", int.class);
                visible = Boolean.TRUE.equals(isVisible.invoke(insets, typeMask));
            } catch (Throwable ignored) {
            }

            out.append(' ').append(typeName).append("=(")
                .append(left).append(',').append(top).append(',')
                .append(right).append(',').append(bottom).append(')')
                .append(typeName).append("Visible=").append(visible);
        } catch (Throwable ignored) {
            out.append(' ').append(typeName).append("=<unavailable>");
        }
    }

    private static int readInsetField(Object value, String fieldName) throws Exception {
        if (value == null) return -1;
        Field field = value.getClass().getField(fieldName);
        return field.getInt(value);
    }

    private static void logControls(
        Session session, ViewGroup root, String reason, long uptime
    ) {
        try {
            ViewGroup playerRoot = findPlayerContentRoot(root);
            if (playerRoot == null) {
                Log.i(TAG, "controls skipped: controller_root not found"
                    + " sessionId=" + session.id + " event=" + reason
                    + " uptimeMs=" + uptime);
                return;
            }
            Log.i(TAG, "controls scope=controller_root"
                + " rootId=0x" + Integer.toHexString(playerRoot.getId())
                + " size=" + playerRoot.getWidth() + "x" + playerRoot.getHeight()
                + " sessionId=" + session.id + " event=" + reason);
            logAlbumTapTargets(session, playerRoot, reason, uptime);
            for (Control control : CONTROLS) {
                View view = playerRoot.findViewById(control.id);
                if (view == null) {
                    Log.i(TAG, "control name=" + control.name
                        + " id=0x" + Integer.toHexString(control.id)
                        + " present=false event=" + reason
                        + " uptimeMs=" + uptime + " sessionId=" + session.id);
                    continue;
                }

                Log.i(TAG, "control name=" + control.name
                    + " id=0x" + Integer.toHexString(control.id)
                    + " idName=" + resourceEntryName(view)
                    + " present=true"
                    + " class=" + view.getClass().getName()
                    + " visibility=" + view.getVisibility()
                    + " clickable=" + view.isClickable()
                    + " enabled=" + view.isEnabled()
                    + " hasOnClickListeners=" + view.hasOnClickListeners()
                    + " size=" + view.getWidth() + "x" + view.getHeight()
                    + " event=" + reason
                    + " uptimeMs=" + uptime
                    + " sessionId=" + session.id);
            }
        } catch (Throwable ignored) {
        }
    }


    /**
     * Read-only audit of the two native album-art touch surfaces. We deliberately
     * do not install listeners or call performClick(): the user's tap path must
     * remain completely owned by Samsung while this diagnostic patch is active.
     */
    private static void logAlbumTapTargets(
        Session session, ViewGroup playerRoot, String reason, long uptime
    ) {
        logAlbumTapTarget(session, playerRoot, "gesture_view", GESTURE_VIEW_ID, reason, uptime);
        logAlbumTapTarget(
            session, playerRoot, "album_transition_view",
            ALBUM_TRANSITION_VIEW_ID, reason, uptime
        );
    }

    private static void logAlbumTapTarget(
        Session session, ViewGroup playerRoot, String name, int id,
        String reason, long uptime
    ) {
        View target = playerRoot.findViewById(id);
        if (target == null) {
            Log.i(TAG, "albumTapTarget name=" + name
                + " present=false id=0x" + Integer.toHexString(id)
                + " scope=controller_root"
                + " rootId=0x" + Integer.toHexString(playerRoot.getId())
                + " event=" + reason + " uptimeMs=" + uptime
                + " sessionId=" + session.id);
            return;
        }

        int[] screen = new int[2];
        target.getLocationOnScreen(screen);
        Log.i(TAG, "albumTapTarget name=" + name
            + " present=true"
            + " scope=controller_root"
            + " rootId=0x" + Integer.toHexString(playerRoot.getId())
            + " id=0x" + Integer.toHexString(target.getId())
            + " idName=" + resourceEntryName(target)
            + " class=" + target.getClass().getName()
            + " visibility=" + target.getVisibility()
            + " clickable=" + target.isClickable()
            + " hasOnClickListeners=" + target.hasOnClickListeners()
            + " clickListener=" + listenerClass(target, "mOnClickListener")
            + " longClickable=" + target.isLongClickable()
            + " touchListener=" + listenerClass(target, "mOnTouchListener")
            + " size=" + target.getWidth() + "x" + target.getHeight()
            + " screen=(" + screen[0] + "," + screen[1] + ")"
            + " event=" + reason + " uptimeMs=" + uptime
            + " sessionId=" + session.id);

        if (target instanceof ViewGroup) {
            int[] visited = {0};
            logAlbumTapDescendants(
                session, name, (ViewGroup) target, 0, visited, reason, uptime
            );
        }
    }

    private static void logAlbumTapDescendants(
        Session session, String targetName, ViewGroup group, int depth,
        int[] visited, String reason, long uptime
    ) {
        if (depth >= 7 || visited[0] >= 80) return;
        for (int i = 0; i < group.getChildCount() && visited[0] < 80; i++) {
            View child = group.getChildAt(i);
            visited[0]++;
            if (child.isClickable() || child.hasOnClickListeners() || child.isLongClickable()) {
                Log.i(TAG, "albumTapDescendant target=" + targetName
                    + " depth=" + (depth + 1)
                    + " id=0x" + Integer.toHexString(child.getId())
                    + " idName=" + resourceEntryName(child)
                    + " class=" + child.getClass().getName()
                    + " visibility=" + child.getVisibility()
                    + " clickable=" + child.isClickable()
                    + " hasOnClickListeners=" + child.hasOnClickListeners()
                    + " clickListener=" + listenerClass(child, "mOnClickListener")
                    + " longClickable=" + child.isLongClickable()
                    + " touchListener=" + listenerClass(child, "mOnTouchListener")
                    + " size=" + child.getWidth() + "x" + child.getHeight()
                    + " event=" + reason + " uptimeMs=" + uptime
                    + " sessionId=" + session.id);
            }
            if (child instanceof ViewGroup) {
                logAlbumTapDescendants(
                    session, targetName, (ViewGroup) child, depth + 1,
                    visited, reason, uptime
                );
            }
        }
    }

    /** Reflects listener identity without replacing or invoking the listener. */
    private static String listenerClass(View view, String listenerFieldName) {
        try {
            Field listenerInfoField = findFieldInHierarchy(View.class, "mListenerInfo");
            listenerInfoField.setAccessible(true);
            Object listenerInfo = listenerInfoField.get(view);
            if (listenerInfo == null) return "none";

            Field listenerField = findFieldInHierarchy(
                listenerInfo.getClass(), listenerFieldName
            );
            listenerField.setAccessible(true);
            Object listener = listenerField.get(listenerInfo);
            return listener == null ? "none" : listener.getClass().getName();
        } catch (Throwable error) {
            return "unavailable:" + error.getClass().getSimpleName();
        }
    }

    private static Field findFieldInHierarchy(Class<?> type, String fieldName)
        throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + fieldName);
    }

    private static void removeObservers(Session session) {
        try {
            ViewGroup root = rootOf(session);
            if (root != null && session.attachListener != null) {
                root.removeOnAttachStateChangeListener(session.attachListener);
            }
            if (root != null && session.firstLayoutListener != null) {
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnGlobalLayoutListener(session.firstLayoutListener);
                }
            }
            session.attachListener = null;
            session.firstLayoutListener = null;

            synchronized (session.pending) {
                for (Runnable pending : new ArrayList<>(session.pending)) {
                    MAIN.removeCallbacks(pending);
                }
                session.pending.clear();
            }
        } catch (Throwable ignored) {
        }
    }
}
