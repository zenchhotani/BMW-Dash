package com.zen.bmwdash;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Make and model of the car ahead, from a vision AI using the driver's own key:
 * NVIDIA (a key starting "nvapi-", the recommended free choice), Claude ("sk-ant-") or Google Gemini.
 * Only a crop of the car is sent.
 */
final class CarId {
    static final class Result {
        String make = "", model = "", color = "", body = "", confidence = "low", emergency = "none";
        int px, attempts;
        String label() {
            String name = (make + " " + model).trim();
            if (name.isEmpty() || confidence.equals("low")) name = (color + " " + (body.isEmpty() ? "vehicle" : body)).trim();
            else {
                if (confidence.equals("medium")) name = "Likely " + name;
                if (!color.isEmpty()) name += "  •  " + color;
            }
            return name.isEmpty() ? "Vehicle" : Character.toUpperCase(name.charAt(0)) + name.substring(1);
        }
    }
    interface Done { void done(int id, Result r); }

    private static final String PROMPT = "This is a crop of a vehicle on the road, usually seen from behind. Identify it. "
            + "Do not read or report licence plates and do not describe people. Reply with only this JSON: "
            + "{\"make\":\"\",\"model\":\"\",\"color\":\"\",\"body\":\"sedan|SUV|pickup|van|truck|bus|motorcycle|coupe|hatchback\","
            + "\"confidence\":\"high|medium|low\",\"emergency\":\"none|police|ambulance|fire\"}. "
            + "Use high only when a badge or an unmistakable shape shows the model. Leave make and model empty if unsure. "
            + "Set emergency only when markings or a light bar are clearly visible.";

    private final Prefs prefs;
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Integer, Result> results = new HashMap<>();
    private long nextAsk;
    private boolean busy;
    private int asked;
    /** shown to the driver when the service refuses us */
    volatile String problem = "";

    CarId(Prefs p) {
        prefs = p;
        // the models found working for this key last time go first
        java.util.List<String> saved = p.nvModels(p.aiKey());
        if (!saved.isEmpty()) { nvidiaModel = saved.get(0); nvidiaKnown = saved; }
    }

    synchronized Result get(int id) { return results.get(id); }
    synchronized void reset() { nextAsk = 0; problem = ""; }

    /** Thread safe. A true answer reserves the slot, so follow it with identify(). */
    synchronized boolean wants(int id, int widthPx) {
        long now = SystemClock.elapsedRealtime();
        if (prefs.aiKey().isEmpty() || busy || now < nextAsk || asked >= 300 || widthPx < 90) return false;
        Result r = results.get(id);
        if (r != null && !(r.confidence.equals("low") && r.attempts < 2 && widthPx > r.px * 1.4f)) return false;
        busy = true;
        nextAsk = now + 7000;
        asked++;
        return true;
    }

    void identify(int id, Bitmap crop, int widthPx, Done done) {
        String key = prefs.aiKey();
        pool.execute(() -> {
            Result r = null;
            try {
                float s = Math.min(1f, 512f / Math.max(crop.getWidth(), crop.getHeight()));
                Bitmap small = s < 1 ? Bitmap.createScaledBitmap(crop, Math.round(crop.getWidth() * s), Math.round(crop.getHeight() * s), true) : crop;
                ByteArrayOutputStream jpg = new ByteArrayOutputStream();
                small.compress(Bitmap.CompressFormat.JPEG, key.startsWith("nvapi-") ? 75 : 85, jpg);
                String data = Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);
                r = parse(key.startsWith("nvapi-") ? nvidia(key, data) : key.startsWith("sk-ant-") ? claude(key, data) : gemini(key, data));
                problem = "";
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                Log.w("CarId", m);
                boolean refused = m.contains("HTTP 400") || m.contains("HTTP 401") || m.contains("HTTP 403");
                problem = m.contains("no vision model") ? "This NVIDIA key has no vision model" : refused ? "AI key was rejected" : m.contains("HTTP 429") ? "AI limit reached, pausing" : "Car lookup failed";
                synchronized (this) { nextAsk = SystemClock.elapsedRealtime() + (refused ? 300_000 : 60_000); }
            }
            Result result = r;
            synchronized (this) {
                busy = false;
                if (result != null) {
                    Result old = results.get(id);
                    result.px = widthPx;
                    result.attempts = old == null ? 1 : old.attempts + 1;
                    results.put(id, result);
                }
            }
            if (result != null) main.post(() -> done.done(id, result));
        });
    }

    private static Result parse(String text) throws Exception {
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) throw new IOException("no answer");
        JSONObject o = new JSONObject(text.substring(a, b + 1));
        Result r = new Result();
        r.make = clean(o.optString("make")); r.model = clean(o.optString("model")); r.color = clean(o.optString("color"));
        r.body = clean(o.optString("body")); r.confidence = o.optString("confidence", "low"); r.emergency = o.optString("emergency", "none");
        return r;
    }

    private static String clean(String s) {
        s = s.trim();
        if (s.equalsIgnoreCase("unknown") || s.equalsIgnoreCase("null") || s.contains("|")) return "";
        return s.length() > 28 ? s.substring(0, 28) : s;
    }

    private static String claude(String key, String data) throws Exception {
        JSONObject image = new JSONObject().put("type", "image").put("source",
                new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", data));
        JSONObject body = new JSONObject().put("model", "claude-haiku-5-5").put("max_tokens", 1024)
                .put("messages", new JSONArray().put(new JSONObject().put("role", "user")
                        .put("content", new JSONArray().put(image).put(new JSONObject().put("type", "text").put("text", PROMPT)))));
        JSONArray c = new JSONObject(post("https://api.anthropic.com/v1/messages", body.toString(),
                "x-api-key", key, "anthropic-version", "2023-06-01")).getJSONArray("content");
        for (int i = 0; i < c.length(); i++)
            if ("text".equals(c.getJSONObject(i).optString("type"))) return c.getJSONObject(i).getString("text");
        throw new IOException("no answer");
    }

    /** vision models on NVIDIA's free API, best first; a key that cannot use one is tried on the next */
    private static final String[] NVIDIA_MODELS = {
            "meta/llama-3.2-90b-vision-instruct", "meta/llama-3.2-11b-vision-instruct",
            "nvidia/llama-3.1-nemotron-nano-vl-8b-v1", "microsoft/phi-3.5-vision-instruct", "google/gemma-4-31b-it"};
    /** the model that last worked for this key, so later asks go straight to it */
    private static volatile String nvidiaModel = "";
    /** the models found working for this key, fastest first */
    private static volatile java.util.List<String> nvidiaKnown = new java.util.ArrayList<>();

    private static String nvidia(String key, String data) throws Exception {
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", PROMPT))
                .put(new JSONObject().put("type", "image_url").put("image_url",
                        new JSONObject().put("url", "data:image/jpeg;base64," + data)));
        java.util.List<String> order = new java.util.ArrayList<>();
        if (!nvidiaModel.isEmpty()) order.add(nvidiaModel);
        for (String m : nvidiaKnown) if (!order.contains(m)) order.add(m);
        for (String m : NVIDIA_MODELS) if (!order.contains(m)) order.add(m);
        IOException last = null;
        for (String model : order) {
            try {
                String text = nvidiaAsk(key, model, content);
                nvidiaModel = model;
                return text;
            } catch (IOException e) {
                last = e;
                String m = String.valueOf(e.getMessage());
                // a wrong key stops here; a model this key may not use, or one that is gone, moves on to the next
                if (m.contains("HTTP 401") || m.contains("HTTP 429")) throw e;
                if (model.equals(nvidiaModel)) nvidiaModel = "";
            }
        }
        throw new IOException("no vision model for this key (" + (last == null ? "" : last.getMessage()) + ")");
    }

    /** one question to one NVIDIA model; the answer text, or an IOException such as "HTTP 404" */
    private static String nvidiaAsk(String key, String model, JSONArray content) throws Exception {
        JSONObject body = new JSONObject().put("model", model).put("max_tokens", 200).put("temperature", 0.2)
                .put("stream", false).put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));
        JSONObject msg = new JSONObject(post("https://integrate.api.nvidia.com/v1/chat/completions", body.toString(),
                "Authorization", "Bearer " + key, "Accept", "application/json"))
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        // a few models leave "content" empty and put the words in a reasoning field
        String text = msg.isNull("content") ? "" : msg.optString("content");
        if (text.trim().isEmpty() && !msg.isNull("reasoning_content")) text = msg.optString("reasoning_content");
        return text.replaceAll("(?s)<think>.*?</think>", "");
    }

    interface Progress { void say(String text, boolean good); }

    /** names that mark a model able to look at pictures, best first (the order Zenmazon uses, plus newer vision models) */
    private static final String[] VISION_HINTS = {"gemma-3-27b", "gemma-4", "gemma-3-12b", "-vl", "vision", "kimi-k3", "kimi-k2.6",
            "llama-4", "mistral-large-4", "mistral-large-3", "mistral-medium-3", "mistral-small-3", "qwen3.5", "gemma-3n", "gemma-3-4b",
            "multimodal", "pixtral", "neva", "vila", "omni", "llama-3.2-11b", "llama-3.2-90b", "phi-4"};
    private static final String[] NOT_CHAT = {"embed", "rerank", "clip", "retriever", "guard", "safety", "reward", "detector", "pii",
            "flux", "stable-diffusion", "sdxl", "asr", "tts", "riva", "bge", "parse", "ocr", "segment", "reasoning", "starcoder"};

    /**
     * The "load keys, test, keep the right one" step, as in Zenmazon: lists the models this NVIDIA key can use,
     * tries the vision ones on a small test picture and keeps those that answer cleanly, fastest first.
     */
    void pickNvidiaModel(Progress say) {
        final String key = prefs.aiKey();
        if (!key.startsWith("nvapi-")) { say.say("Paste your NVIDIA key (it starts with nvapi-) first", false); return; }
        new Thread(() -> {
            try {
                say.say("Loading the models your key can use…", true);
                java.util.List<String> all = new java.util.ArrayList<>();
                JSONArray data = new JSONObject(get("https://integrate.api.nvidia.com/v1/models", "Authorization", "Bearer " + key)).getJSONArray("data");
                for (int i = 0; i < data.length(); i++) {
                    String id = data.getJSONObject(i).optString("id");
                    String low = id.toLowerCase(java.util.Locale.US);
                    boolean skip = id.isEmpty();
                    for (String n : NOT_CHAT) if (low.contains(n)) skip = true;
                    if (!skip && !all.contains(id)) all.add(id);
                }
                java.util.List<String> cands = new java.util.ArrayList<>();
                for (String hint : VISION_HINTS)
                    for (String id : all) if (id.toLowerCase(java.util.Locale.US).contains(hint) && !cands.contains(id) && cands.size() < 14) cands.add(id);
                // the models known to take pictures are tried too, if the key lists them
                for (String id : NVIDIA_MODELS) if (all.contains(id) && !cands.contains(id) && cands.size() < 16) cands.add(id);
                if (cands.isEmpty()) { say.say(all.size() + " models found, none that can look at pictures", false); return; }
                say.say("Testing " + cands.size() + " of " + all.size() + " models…", true);

                // a small test picture: any picture will do, the check is that the model answers in clean JSON
                Bitmap bmp = Bitmap.createBitmap(256, 160, Bitmap.Config.ARGB_8888);
                android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
                cv.drawColor(0xFF8899AA);
                android.graphics.Paint pt = new android.graphics.Paint();
                pt.setColor(0xFF222B38); cv.drawRoundRect(40, 60, 216, 120, 16, 16, pt);
                pt.setColor(0xFF4A6A8A); cv.drawRoundRect(70, 30, 186, 70, 14, 14, pt);
                pt.setColor(0xFF000000); cv.drawCircle(80, 120, 18, pt); cv.drawCircle(176, 120, 18, pt);
                ByteArrayOutputStream jpg = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, jpg);
                JSONArray content = new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", PROMPT))
                        .put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject()
                                .put("url", "data:image/jpeg;base64," + Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP))));

                final double[] secs = new double[cands.size()];
                final String[] why = new String[cands.size()];
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(cands.size());
                ExecutorService ex = Executors.newFixedThreadPool(5);
                for (int i = 0; i < cands.size(); i++) {
                    final int at = i;
                    ex.execute(() -> {
                        long t0 = SystemClock.elapsedRealtime();
                        try {
                            parse(nvidiaAsk(key, cands.get(at), content));
                            secs[at] = (SystemClock.elapsedRealtime() - t0) / 1000.0;
                        } catch (Exception e) { secs[at] = -1; why[at] = String.valueOf(e.getMessage()); }
                        done.countDown();
                    });
                }
                done.await(100, java.util.concurrent.TimeUnit.SECONDS);
                ex.shutdownNow();

                java.util.List<Integer> ok = new java.util.ArrayList<>();
                for (int i = 0; i < cands.size(); i++) if (secs[i] > 0) ok.add(i);
                if (ok.isEmpty()) {
                    // is the key itself fine? a plain text question to a few chat models tells apart a bad key from a key with no vision model
                    int textWorks = 0;
                    JSONArray hello = new JSONArray().put(new JSONObject().put("type", "text").put("text", "Reply with the word ready"));
                    for (String id : all) {
                        if (textWorks > 0 || id.toLowerCase(java.util.Locale.US).contains("vision")) continue;
                        try { if (!nvidiaAsk(key, id, hello).trim().isEmpty()) textWorks++; } catch (Exception ignored) { }
                        if (all.indexOf(id) > 5) break;
                    }
                    StringBuilder tried = new StringBuilder();
                    for (int i = 0; i < Math.min(3, cands.size()); i++) tried.append(i > 0 ? ", " : "").append(cands.get(i).substring(cands.get(i).indexOf('/') + 1));
                    String err = why[0] == null ? "no answer" : why[0];
                    say.say(textWorks > 0
                            ? "Your key works, but none of the " + cands.size() + " picture models are enabled for it (" + err + "; tried " + tried + "). Pick another model on build.nvidia.com and try again"
                            : "None of the " + cands.size() + " models answered (" + err + "). Check the key at build.nvidia.com", false);
                    return;
                }
                java.util.Collections.sort(ok, (a, b) -> Double.compare(secs[a], secs[b]));
                java.util.List<String> keep = new java.util.ArrayList<>();
                for (int i : ok) keep.add(cands.get(i));
                prefs.setNvModels(key, keep);
                nvidiaKnown = keep;
                nvidiaModel = keep.get(0);
                say.say("✓ Kept " + keep.get(0).substring(keep.get(0).indexOf('/') + 1) + " (" + String.format(java.util.Locale.US, "%.1f", secs[ok.get(0)])
                        + " s). " + ok.size() + " of " + cands.size() + " models work", true);
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                say.say(m.contains("HTTP 401") || m.contains("HTTP 403") ? "NVIDIA rejected this key" : "Could not load models: " + m, false);
            }
        }).start();
    }

    private static String get(String url, String... headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(20000);
            for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }

    private static String gemini(String key, String data) throws Exception {
        JSONObject image = new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", data));
        JSONObject body = new JSONObject().put("contents", new JSONArray().put(new JSONObject()
                .put("parts", new JSONArray().put(image).put(new JSONObject().put("text", PROMPT)))));
        IOException last = null;
        for (String model : new String[]{"gemini-3.5-flash-lite", "gemini-3.8-flash"}) {
            try {
                JSONArray parts = new JSONObject(post("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent",
                        body.toString(), "x-goog-api-key", key)).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts");
                StringBuilder s = new StringBuilder();
                for (int i = 0; i < parts.length(); i++) s.append(parts.getJSONObject(i).optString("text"));
                return s.toString();
            } catch (IOException e) {
                last = e;
                if (!String.valueOf(e.getMessage()).contains("HTTP 404")) throw e;
            }
        }
        throw last;
    }

    private static String post(String url, String json, String... headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(20000); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            try (OutputStream o = c.getOutputStream()) { o.write(json.getBytes("UTF-8")); }
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }

    void close() { pool.shutdownNow(); }
}
