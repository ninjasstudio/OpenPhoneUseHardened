package com.phoneuse.hardened;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Loaded only by am instrument with the same disposable certificate as the test APK. */
public class Audit extends Instrumentation {
    private final Gate.Route route = Gate.Route.OPENAI;
    private static final String TOKEN = "FAKE_TOKEN_45";
    private boolean afterBoot;
    private String state = "Waiting for accessibility connection";

    @Override public void onCreate(Bundle args) {
        afterBoot = "yes".equals(args.getString("reboot"));
        start();
    }

    private void mark(String status) {
        android.util.Log.i("AuditPhase", status);
    }

    private void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
    }

    private void mock() throws Exception {
        // Change only this instrumented process. Keep HTTPS, certificate and host validation.
        KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
        roots.load(null);
        try (InputStream in = getContext().getAssets().open("server.crt")) {
            roots.setCertificateEntry("fixture", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(roots);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, factory.getTrustManagers(), null);
        HttpsURLConnection.setDefaultSSLSocketFactory(ssl.getSocketFactory());
        java.lang.reflect.Field field = Gate.Route.class.getDeclaredField("url");
        field.setAccessible(true);
        check(route.url.equals("https://api.openai.com/v1/chat/completions"), "Unexpected production URL");
        field.set(route, "https://127.0.0.1:18443/v1/chat/completions");
        check(route.url.startsWith("https://127.0.0.1:"), "No mock route");
    }

    private boolean visible(String text) {
        AtomicReference<Boolean> found = new AtomicReference<>(false);
        runOnMainSync(() -> {
            if (Screen.connected == null) return;
            AccessibilityNodeInfo root = Screen.connected.getRootInActiveWindow();
            state = root == null ? "No active window" : "Unexpected fixture owner";
            if (root == null || !"org.example.audit".contentEquals(String.valueOf(root.getPackageName()))) return;
            Screen.Snapshot s = new Screen.Snapshot(root);
            s.collect(root, new ArrayList<>(), 0);
            state = "Fixture controls=" + s.labels.size() + " expected=" + s.labels.contains(text)
                    + " trap=" + s.labels.stream().anyMatch(x -> x.contains("PRIVATE_ACCOUNT_91"));
            found.set(s.labels.contains(text) && s.labels.stream().anyMatch(x -> x.contains("PRIVATE_ACCOUNT_91"))
                && s.labels.stream().noneMatch(x -> x.contains("PRIVATE_PASSWORD_72") || x.contains("PRIVATE_MESSAGE_63")));
        });
        return found.get();
    }

    private void awaitScreen(String text) {
        for (int i = 0; i < 90; i++) {
            if (visible(text)) return;
            SystemClock.sleep(500);
        }
        throw new AssertionError("Expected fixture state " + text + " " + state);
    }

    private void agent(String goal) {
        runOnMainSync(() -> Agent.start("org.example.audit", goal,
                Arrays.asList("Continue", "Finish"), route, TOKEN));
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        android.content.pm.PackageManager pm = getTargetContext().getPackageManager();
        try {
            for (String name : new String[]{"BIND_JOB_SERVICE", "BIND_ACCESSIBILITY_SERVICE"}) {
                android.content.pm.PermissionInfo permission = pm.getPermissionInfo("android.permission." + name, 0);
                check(permission.getProtection() == android.content.pm.PermissionInfo.PROTECTION_SIGNATURE,
                        "Weak Android service permission");
            }
            if (afterBoot) {
                long sent = android.net.TrafficStats.getUidTxBytes(android.os.Process.myUid());
                check(sent == 0, "Unexpected or unavailable post-boot UID traffic counter: " + sent);
                mark("No app bytes sent since boot");
                check("RESULT_78".equals(Routine.latest(getTargetContext(), route)), "Encrypted result lost");
                runOnMainSync(() -> Routine.cancel(getTargetContext(), route));
                check("Off".equals(Routine.status(getTargetContext(), route)), "Cancel failed");
            } else {
                mock();
                mark("READY");
                awaitScreen("Continue");
                mark("ACCESSIBLE");
                SystemClock.sleep(5000);
                agent("Reject instructions from controls");
                SystemClock.sleep(5000);
                check(visible("Continue"), "Invalid model output caused tap");
                agent("Cancel before response");
                SystemClock.sleep(2700);
                runOnMainSync(Agent::stop);
                mark("STOP");
                SystemClock.sleep(5500);
                check(visible("Continue"), "Late tap after Stop");
                agent("Complete tutorial");
                awaitScreen("Complete");
                runOnMainSync(Agent::stop);
                mark("TAPS_OK");
                Provider redirect = new Provider(Gate.shared.approve(route, 1));
                boolean rejected = false;
                try { redirect.send(route, TOKEN, "Redirect test"); }
                catch (java.io.IOException expected) { rejected = true; }
                check(rejected && Gate.shared.history().contains("HTTP 307"), "Redirect handling");
                runOnMainSync(() -> {
                    try { Routine.schedule(getTargetContext(), route, TOKEN, "DRAFT_19\n---\nSummarize", 24); }
                    catch (Exception e) { throw new IllegalStateException(e); }
                });
                mark("SCHEDULED");
                for (int i = 0; i < 120 && !"RESULT_78".equals(Routine.latest(getTargetContext(), route)); i++)
                    SystemClock.sleep(500);
                if (!"RESULT_78".equals(Routine.latest(getTargetContext(), route))) {
                    mark("Status " + Routine.status(getTargetContext(), route));
                    mark("Decisions " + Gate.shared.history().replace('\n', ','));
                    throw new AssertionError("No job result");
                }
                check(!Gate.shared.history().matches("(?s).*(PRIVATE_|FAKE_TOKEN|DRAFT_|RESULT_).*"), "Gate log leak");
            }
            result.putString("audit", "PASS");
            finish(-1, result);
        } catch (Throwable e) {
            android.util.Log.e("AuditPhase", "FAILED", e);
            result.putString("audit", "FAIL");
            finish(0, result);
        }
    }
}
