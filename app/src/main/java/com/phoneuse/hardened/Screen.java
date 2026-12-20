package com.phoneuse.hardened;

import android.accessibilityservice.AccessibilityButtonController;
import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Only the Android accessibility shortcut can initiate a read or commit a tap. */
public final class Screen extends AccessibilityService {
    static final class Snapshot {
        final long time = SystemClock.elapsedRealtime();
        final String owner;
        final int window;
        final List<String> labels = new ArrayList<>();
        private int budget = 200;
        private boolean truncated;
        boolean complete() { return !truncated && budget > 0; }

        Snapshot(AccessibilityNodeInfo root) {
            owner = root.getPackageName().toString();
            window = root.getWindowId();
        }

        void collect(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> nodes, int depth) {
            if (--budget < 0 || depth > 16) {
                truncated = true;
                return;
            }
            if (node.isPassword() || node.isEditable()
                    || !owner.contentEquals(String.valueOf(node.getPackageName()))) return;
            CharSequence text = node.getText();
            if (text == null) text = node.getContentDescription();
            if (node.isVisibleToUser() && node.isClickable() && node.isEnabled()
                    && text != null && text.length() <= 80 && text.length() > 0) {
                String label = text.toString();
                if (!label.matches(".*[\\p{Cc}\\p{Cf}].*") && !label.contains("\n")) {
                    labels.add(label);
                    nodes.add(node);
                }
            }
            for (int i = 0; i < node.getChildCount() && budget > 0; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) collect(child, nodes, depth + 1);
            }
        }
    }

    static Screen connected;
    static Snapshot preview;
    private static Snapshot pending;
    private static String selected;

    static void arm(Snapshot screen, String label) {
        pending = screen;
        selected = label;
    }

    private final AccessibilityButtonController.AccessibilityButtonCallback shortcut =
            new AccessibilityButtonController.AccessibilityButtonCallback() {
                @Override public void onClicked(AccessibilityButtonController controller) {
                    inspect();
                }
            };

    @Override protected void onServiceConnected() {
        connected = this;
        getAccessibilityButtonController().registerAccessibilityButtonCallback(shortcut);
    }

    private void inspect() {
        if (Agent.stop()) return;
        Snapshot previous = pending;
        String choice = selected;
        arm(null, null);
        preview = null;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null
                || getPackageName().contentEquals(root.getPackageName())) {
            notifyUser("Open the target app first. Any pending tap was cancelled.");
            return;
        }
        Snapshot current = new Snapshot(root);
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        current.collect(root, nodes, 0);
        if (previous != null) {
            int index = current.labels.indexOf(choice);
            boolean safe = current.time - previous.time < 60000
                    && previous.window == current.window && previous.owner.equals(current.owner)
                    && previous.labels.equals(current.labels) && index >= 0
                    && current.labels.lastIndexOf(choice) == index && current.budget > 0
                    && !previous.truncated && !current.truncated;
            if (!safe || !nodes.get(index).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                notifyUser("Tap cancelled. Review the screen again.");
            return;
        }
        preview = current;
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void notifyUser(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { Agent.stop(); arm(null, null); }
    @Override public void onDestroy() {
        Agent.stop(); connected = null;
        getAccessibilityButtonController().unregisterAccessibilityButtonCallback(shortcut);
        preview = null;
        arm(null, null);
        super.onDestroy();
    }
}
