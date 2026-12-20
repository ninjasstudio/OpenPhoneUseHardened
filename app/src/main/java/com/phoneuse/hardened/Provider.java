package com.phoneuse.hardened;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

final class Provider {
    private final Gate gate = Gate.shared;
    private final Gate.Approval approval;
    private HttpsURLConnection active;
    private boolean cancelled;

    Provider(Gate.Approval approval) { this.approval = approval; }

    synchronized void cancel() {
        cancelled = true;
        approval.revoke();
        if (active != null) active.disconnect();
    }

    String send(Gate.Route route, String key, String prompt) throws Exception {
        HttpsURLConnection http;
        synchronized (this) {
            if (cancelled || !gate.consume(approval, route)) throw new IOException();
            http = (HttpsURLConnection) new URL(route.url).openConnection(Proxy.NO_PROXY);
            active = http;
        }
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(30000);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json");
            http.setRequestProperty("Authorization", "Bearer " + key);
            JSONArray messages = new JSONArray().put(new JSONObject()
                    .put("role", "user").put("content", prompt));
            byte[] body = new JSONObject().put("model", route.model).put("messages", messages)
                    .toString().getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = http.getOutputStream()) { out.write(body); }
            int code = http.getResponseCode();
            gate.record(route, "HTTP " + code);
            if (code != 200) throw new IOException();
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] bytes = new byte[4096];
                int n;
                while ((n = in.read(bytes)) != -1) {
                    if (buf.size() + n > 262144) throw new IOException();
                    buf.write(bytes, 0, n);
                }
                return new JSONObject(buf.toString("UTF-8")).getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").getString("content");
            }
        } finally {
            http.disconnect();
        }
    }
}
