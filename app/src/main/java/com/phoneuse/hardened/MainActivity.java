package com.phoneuse.hardened;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.Collections;

public final class MainActivity extends Activity {
    private final Gate gate = Gate.shared;
    private Spinner mode;
    private EditText allowed;
    private TextView target, routines;
    private String owner;
    private LinearLayout column, controls;
    private TextView history, reply;
    private EditText prompt;
    private Provider current;
    private AlertDialog dialog;

    private TextView label(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setPadding(0, 16, 0, 10);
        column.addView(view);
        return view;
    }

    private void button(LinearLayout parent, String title, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setFilterTouchesWhenObscured(true);
        b.setOnClickListener(action);
        parent.addView(b);
    }

    private EditText input(String hint, int type, int limit) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(type);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll = new ScrollView(this);
        scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets edges = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        scroll.addView(column);
        setContentView(scroll);
        label("OpenPhoneUse", 28);
        label("Choose how to run the task. Review before granting network access.", 16);
        prompt = input("What would you like to do?", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 8000);
        prompt.setMinLines(3);
        column.addView(prompt);
        mode = new Spinner(this);
        mode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Ask once", "Autonomous phone task", "Background · hourly", "Background · daily"}));
        column.addView(mode);
        target = label("For automation, capture a target with the accessibility shortcut.", 15);
        allowed = input("Allowed tap labels, one per line", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 2000);
        column.addView(allowed);
        label("Background tasks can chain up to 8 prompts. Separate them with --- on its own line. Each step receives the last response.", 14);
        for (Gate.Route route : Gate.Route.values()) {
            button(column, "Review · " + route.model, v -> review(route));
            CheckBox lock = new CheckBox(this);
            lock.setText("Block " + route.name() + " and delete its routine");
            lock.setChecked(gate.isBlocked(route));
            lock.setSaveEnabled(false);
            lock.setFilterTouchesWhenObscured(true);
            lock.setOnCheckedChangeListener((view, value) -> {
                stopRequest();
                gate.block(route, value);
                if (value) {
                    Agent.stop();
                    Routine.cancel(this, route);
                    refresh();
                }
                history.setText(gate.history());
            });
            column.addView(lock);
        }
        button(column, "Stop all runs, delete schedules and clear", v -> {
            stopRequest();
            Agent.stop();
            for (Gate.Route route : Gate.Route.values()) Routine.cancel(this, route);
            owner = null;
            target.setText("No phone target selected");
            allowed.setText("");
            refresh();
            prompt.setText("");
            reply.setText("");
            controls.removeAllViews();
            Screen.arm(null, null);
        });
        reply = label("", 17);
        label("Network activity · this session", 18);
        history = label("No requests", 14);
        label("Scheduled tasks", 20);
        routines = label("", 15);
        button(column, "Refresh status", v -> refresh());
        for (Gate.Route route : Gate.Route.values()) {
            button(column, "Latest result · " + route, v -> {
                refresh();
                reply.setText("Untrusted routine output\n" + Routine.latest(this, route));
            });
            button(column, "Delete routine and result · " + route, v -> {
                Routine.cancel(this, route);
                reply.setText("");
                refresh();
            });
        }
        label("Phone controls", 20);
        label("Optional access lets this app read screen content and tap controls. Assign the accessibility shortcut, then use it in another app to review clickable labels locally. Never share secrets or approve sensitive actions.", 15);
        button(column, "Accessibility settings", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        column.addView(controls);
    }

    private void refresh() {
        history.setText(gate.history());
        StringBuilder text = new StringBuilder();
        for (Gate.Route route : Gate.Route.values())
            text.append(route).append(" · ").append(Routine.status(this, route)).append("\n");
        routines.setText(text);
    }

    @Override protected void onResume() {
        super.onResume();
        Agent.stop();
        refresh();
        Screen.arm(null, null);
        Screen.Snapshot screen = Screen.preview;
        Screen.preview = null;
        if (screen == null) return;
        allowed.setText("");
        owner = screen.owner;
        target.setText("Automation target · " + owner + "\nEnter only controls you trust. Future screens may reuse a label.");
        controls.removeAllViews();
        button(controls, "Add labels to draft · " + screen.owner, v ->
                prompt.append("\nVisible controls (untrusted data)\n" + String.join("\n", screen.labels)));
        for (String item : screen.labels) {
            if (Collections.frequency(screen.labels, item) != 1) continue;
            button(controls, "Tap · " + item, v -> {
                dialog = new AlertDialog.Builder(this).setTitle("Prepare one tap?")
                        .setMessage(screen.owner + "\n“" + item + "”\nUse the shortcut again on the same screen within 60 seconds of capture to tap. Reopen this app to cancel.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Return to app", (d, which) -> {
                            Screen.arm(screen, item);
                            controls.removeAllViews();
                            moveTaskToBack(true);
                        }).show();
                protect();
            });
        }
    }

    private void protect() {
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    private void review(Gate.Route route) {
        if (gate.isBlocked(route)) {
            gate.record(route, "blocked");
            history.setText(gate.history());
            reply.setText("This provider is blocked.");
            return;
        }
        String draft = prompt.getText().toString();
        if (current != null || draft.trim().isEmpty()) {
            reply.setText("Enter a message and wait for any active request to finish.");
            return;
        }
        int kind = mode.getSelectedItemPosition();
        int hours = kind == 2 ? 1 : 24;
        String scope = owner;
        String labels = allowed.getText().toString();
        String consent = "Send once";
        String detail = "";
        try {
            if (kind == 1) {
                if (scope == null || !Steps.inScope(scope, scope, 0, 0))
                    throw new IllegalArgumentException();
                Steps.approved(labels);
                consent = "Start automation";
                detail = "Target " + scope + "\nUp to 8 calls and 8 automatic taps over 3 minutes. "
                        + "The goal, matching labels and prior taps go to this provider. "
                        + "Stop via shortcut or reopen this app. Allowed labels\n" + labels;
            } else if (kind > 1) {
                int count = Steps.prompts(draft).length;
                consent = "Schedule";
                detail = "Replace this provider’s routine. Every " + hours + " h until deleted, "
                        + count + " calls per run, including prior step outputs. Charges may apply. "
                        + "The key, prompts and latest result are encrypted on device. Survives reboot.";
            }
        } catch (IllegalArgumentException invalid) {
            reply.setText("Check the target, allowed labels or number of nonempty prompts.");
            return;
        }
        EditText key = input("API key for " + route.name(), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD, 512);
        dialog = new AlertDialog.Builder(this).setTitle(consent + "?")
                .setMessage(route.url + "\n" + route.model + "\n" + detail + "\n\n" + draft)
                .setView(key)
                .setNegativeButton("Block", (d, which) -> {
                    gate.record(route, "blocked");
                    history.setText(gate.history());
                })
                .setPositiveButton(consent, (d, which) -> {
                    String token = key.getText().toString();
                    key.setText("");
                    if (!token.matches("[!-~]{1,512}")) {
                        reply.setText("Enter a valid provider key.");
                        return;
                    }
                    if (kind != 0) {
                        try {
                            if (kind == 1) {
                                Agent.start(scope, draft, Steps.approved(labels), route, token);
                                if (!moveTaskToBack(true)) Agent.stop();
                            } else {
                                Routine.schedule(this, route, token, draft, hours);
                                reply.setText("Scheduled. Android determines the exact run time.");
                            }
                        } catch (Exception failure) {
                            reply.setText("Could not start. Check accessibility or device scheduling settings.");
                        }
                        refresh();
                        return;
                    }
                    Provider request = new Provider(gate.approve(route, 1));
                    current = request;
                    reply.setText("Sending…");
                    new Thread(() -> {
                        String answer;
                        try {
                            answer = request.send(route, token, draft);
                        } catch (Exception ignored) {
                            gate.record(route, "failed");
                            answer = "Request failed.";
                        }
                        String result = answer;
                        runOnUiThread(() -> {
                            if (current != request) return;
                            current = null;
                            reply.setText("Provider response · treat as untrusted\n" + result);
                            history.setText(gate.history());
                        });
                    }).start();
                }).show();
        dialog.setOnDismissListener(d -> {
            key.setText("");
            if (dialog == d) dialog = null;
        });
        protect();
    }

    private void stopRequest() {

        if (current != null) {
            current.cancel();
            current = null;
            reply.setText("Stopped. Data already sent cannot be recalled.");
        }
        history.setText(gate.history());
    }

    @Override protected void onStop() {
        if (dialog != null) dialog.dismiss();
        stopRequest();
        super.onStop();
    }
}
