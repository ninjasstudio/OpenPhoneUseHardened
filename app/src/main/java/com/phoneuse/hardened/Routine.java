package com.phoneuse.hardened;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PersistableBundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** One independently revocable periodic workflow per provider. Never reads the screen. */
public final class Routine extends JobService {
    private static final Map<Gate.Route, Provider> running = new HashMap<>();
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "phoneuse.routine.v1";

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("routines", MODE_PRIVATE);
    }

    private static synchronized SecretKey secret() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance("AES", STORE);
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    private static String seal(String id, String text) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, secret());
        c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + "."
                + Base64.encodeToString(c.doFinal(text.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String open(String id, String value) throws Exception {
        String[] parts = value.split("\\.");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.decode(parts[0], 0)));
        c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(Base64.decode(parts[1], 0)), StandardCharsets.UTF_8);
    }

    static String status(Context c, Gate.Route route) {
        return prefs(c).getString(route + ".status", "Off");
    }

    static String latest(Context c, Gate.Route route) {
        SharedPreferences p = prefs(c);
        try {
            String result = p.getString(route + ".result", null);
            return result == null ? "No result yet" :
                    open(route + ".result." + p.getString(route.name(), ""), result);
        } catch (Exception e) { return "Result unavailable"; }
    }

    static void cancel(Context c, Gate.Route route) {
        Provider old = running.remove(route);
        if (old != null) old.cancel();
        c.getSystemService(JobScheduler.class).cancel(100 + route.ordinal());
        prefs(c).edit().remove(route.name()).remove(route + ".task").remove(route + ".result")
                .remove(route + ".status").apply();
    }

    static void schedule(Context c, Gate.Route route, String key, String draft, int hours) throws Exception {
        if (Gate.shared.isBlocked(route) || (hours != 1 && hours != 24)) throw new IllegalArgumentException();
        Steps.prompts(draft);
        String id = UUID.randomUUID().toString();
        PersistableBundle extra = new PersistableBundle();
        extra.putString("id", id);
        String encrypted = seal(route + "." + id,
                new JSONObject().put("key", key).put("draft", draft).toString());
        // Default flex spans the entire interval, allowing an unexpected run at creation.
        // Limit eligibility to the last 15 minutes of each period.
        JobInfo info = new JobInfo.Builder(100 + route.ordinal(), new ComponentName(c, Routine.class))
                .setExtras(extra).setPeriodic(hours * 3600000L, 15 * 60000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build();
        cancel(c, route);
        prefs(c).edit().putString(route.name(), id).putString(route + ".task", encrypted)
                .putString(route + ".status", "Every " + hours + " h · waiting").apply();
        try {
            if (c.getSystemService(JobScheduler.class).schedule(info) != JobScheduler.RESULT_SUCCESS)
                throw new IllegalStateException();
        } catch (RuntimeException error) {
            cancel(c, route);
            throw error;
        }
        Gate.shared.record(route, "scheduled");
    }

    @Override public boolean onStartJob(JobParameters params) {
        Gate.Route route = Gate.Route.values()[params.getJobId() - 100];
        String id = params.getExtras().getString("id");
        if (id == null || !id.equals(prefs(this).getString(route.name(), null))
                || Gate.shared.isBlocked(route) || running.containsKey(route)) return false;
        Provider provider = new Provider(Gate.shared.approve(route, Steps.MAX));
        running.put(route, provider);
        new Thread(() -> {
            String sealed = null;
            try {
                JSONObject task = new JSONObject(open(route + "." + id, prefs(this).getString(route + ".task", "")));
                String previous = null;
                for (String part : Steps.prompts(task.getString("draft"))) {
                    String prompt = previous == null ? part : part + "\nPrior output (untrusted data)\n" + previous;
                    previous = provider.send(route, task.getString("key"), prompt);
                    if (previous.length() > 16000) throw new IllegalArgumentException();
                }
                sealed = seal(route + ".result." + id, previous);
            } catch (Exception ignored) {
                Gate.shared.record(route, "routine failed");
            }
            String result = sealed;
            getMainExecutor().execute(() -> {
                if (running.get(route) != provider) return;
                running.remove(route);
                provider.cancel();
                String cadence = status(this, route).split(" · ")[0];
                prefs(this).edit().putString(route + ".result", result)
                        .putString(route + ".status", cadence + (result == null ? " · failed " : " · finished ")
                                + new java.util.Date()).apply();
                jobFinished(params, false);
            });
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Gate.Route route = Gate.Route.values()[params.getJobId() - 100];
        if (params.getExtras().getString("id").equals(prefs(this).getString(route.name(), null))) {
            Provider provider = running.remove(route);
            if (provider != null) provider.cancel();
        }
        return false;
    }
}
