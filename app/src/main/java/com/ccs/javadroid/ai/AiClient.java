package com.ccs.javadroid.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.ccs.javadroid.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.UnknownServiceException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Asks the chosen service, as it was set up when this was made: one that is
 * changed halfway through a piece of work does not change it for that work.
 */
public final class AiClient {

    /** Called on the main thread, and not at all after {@link #cancel}. */
    public interface Answer<T> {
        void onSuccess(T answer);
        void onError(String error);
    }

    private interface Reader<T> {
        T read(JSONObject response) throws JSONException;
    }

    private static final MediaType JSON = MediaType.get("application/json");
    private static final int RETRIES = 2;
    private static final int LONGEST_WAIT_SECONDS = 20;
    /** An answer comes in one piece, so nothing is heard until all of it is written. */
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .build();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final AiSettings settings;
    private final AiProvider provider;
    private final String address;
    private final String key;
    private final String model;
    private volatile Call call;
    private volatile boolean cancelled;

    public AiClient(Context context) {
        this.context = context.getApplicationContext();
        settings = new AiSettings(context);
        provider = settings.provider();
        address = settings.address(provider);
        key = settings.key(provider);
        model = settings.model(provider);
    }

    AiDialect dialect() { return provider.dialect; }

    public void cancel() {
        cancelled = true;
        Call now = call;
        if (now != null) now.cancel();
    }

    // ── Questions ───────────────────────────────────────────────────────────

    /** @param messages ending with the one to answer */
    public void ask(String system, List<ChatMessage> messages, Answer<String> answer) {
        try {
            reply(system, dialect().conversation(messages), null, new Answer<AiDialect.Reply>() {
                @Override public void onSuccess(AiDialect.Reply reply) {
                    if (reply.refused || reply.text.isEmpty()) answer.onError(explain(reply));
                    else answer.onSuccess(reply.text);
                }
                @Override public void onError(String error) { answer.onError(error); }
            });
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void reply(String system, JSONArray conversation, JSONArray tools, Answer<AiDialect.Reply> answer) {
        if (model.isEmpty()) {
            post(() -> answer.onError(context.getString(R.string.ai_err_no_model)));
            return;
        }
        try {
            RequestBody body = RequestBody.create(
                    dialect().request(model, system, conversation, tools).toString(), JSON);
            send(request(dialect().replyPath(model), model).post(body), dialect()::read, answer, 0);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        } catch (IllegalArgumentException badAddress) {
            post(() -> answer.onError(context.getString(R.string.ai_err_address, address)));
        }
    }

    /** Why there is nothing to show for a reply. */
    String explain(AiDialect.Reply reply) {
        if (reply.refused) {
            return context.getString(R.string.ai_err_refused) + (reply.text.isEmpty() ? "" : "\n\n" + reply.text);
        }
        return context.getString(R.string.ai_err_empty) + (reply.stop.isEmpty() ? "" : "\n(" + reply.stop + ")");
    }

    /**
     * Asks which models there are and remembers them, which also shows whether the
     * key works: it costs nothing and does not depend on any one model.
     */
    void listModels(Answer<List<AiDialect.Model>> answer) {
        try {
            send(request(dialect().modelsPath(), null).get(), dialect()::models,
                    new Answer<List<AiDialect.Model>>() {
                        @Override public void onSuccess(List<AiDialect.Model> models) {
                            settings.setModels(provider, models);
                            answer.onSuccess(models);
                        }
                        @Override public void onError(String error) { answer.onError(error); }
                    }, 0);
        } catch (IllegalArgumentException badAddress) {
            post(() -> answer.onError(context.getString(R.string.ai_err_address, address)));
        }
    }

    // ── Transport ───────────────────────────────────────────────────────────

    private Request.Builder request(String path, String model) {
        Request.Builder request = new Request.Builder().url(address + path);
        for (Map.Entry<String, String> h : dialect().headers(key, model).entrySet()) {
            request.header(h.getKey(), h.getValue());
        }
        return request;
    }

    private <T> void send(Request.Builder request, Reader<T> reader, Answer<T> answer, int attempt) {
        if (cancelled) return;
        Call next = HTTP.newCall(request.build());
        call = next;
        next.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(@NonNull Call failed, @NonNull IOException e) {
                post(() -> answer.onError(unreachable(e)));
            }

            @Override public void onResponse(@NonNull Call done, @NonNull Response response) {
                try (Response r = response) {
                    String body = r.body() == null ? "" : r.body().string();
                    if (r.isSuccessful()) {
                        JSONObject whole = new JSONObject(body);
                        if (whole.isNull("error")) {
                            T read = reader.read(whole);
                            post(() -> answer.onSuccess(read));
                        } else {
                            post(() -> answer.onError(detail(body)));
                        }
                    } else if (passing(r.code()) && attempt < RETRIES && secondsToWait(r, attempt) <= LONGEST_WAIT_SECONDS) {
                        main.postDelayed(() -> send(request, reader, answer, attempt + 1), secondsToWait(r, attempt) * 1000L);
                    } else {
                        post(() -> answer.onError(describe(r.code(), detail(body))));
                    }
                } catch (IOException e) {
                    post(() -> answer.onError(unreachable(e)));
                } catch (JSONException e) {
                    post(() -> answer.onError(context.getString(R.string.ai_err_not_understood, address)));
                }
            }
        });
    }

    private void post(Runnable news) {
        main.post(() -> {
            if (!cancelled) news.run();
        });
    }

    /** Whether the same request may well succeed a little later. */
    private static boolean passing(int status) { return status == 429 || status >= 500; }

    private static int secondsToWait(Response response, int attempt) {
        try {
            return Integer.parseInt(response.header("retry-after", ""));
        } catch (NumberFormatException notSaid) {
            return attempt == 0 ? 1 : 4;
        }
    }

    // ── Failures, in words ──────────────────────────────────────────────────

    private String describe(int status, String detail) {
        String hint = "";
        if (status == 404 || status == 400 && detail.toLowerCase(Locale.ROOT).contains("model")) {
            hint = context.getString(R.string.ai_err_hint_model);
        } else if (status == 401 || status == 403) {
            hint = context.getString(R.string.ai_err_hint_rejected);
        } else if (status == 429) {
            hint = context.getString(R.string.ai_err_hint_rate);
        } else if (status >= 500) {
            hint = context.getString(R.string.ai_err_hint_service);
        }
        return (detail.isEmpty() ? "HTTP " + status : detail) + (hint.isEmpty() ? "" : "\n\n" + hint);
    }

    /** Pulls the readable part out of an error; everyone has their own idea of its shape. */
    static String detail(String body) {
        try {
            String text = body.trim();
            JSONObject whole = text.startsWith("[") ? new JSONArray(text).getJSONObject(0) : new JSONObject(text);
            Object error = whole.opt("error");
            String message = error instanceof JSONObject ? ((JSONObject) error).optString("message")
                    : error instanceof String ? (String) error : whole.optString("message");
            if (!message.isEmpty()) return message;
        } catch (JSONException notJson) {
            // A proxy's page, most likely; its beginning says as much as anything.
        }
        return body.length() > 400 ? body.substring(0, 400) + "…" : body;
    }

    private String unreachable(IOException e) {
        // What Android does with an address that is not encrypted.
        if (e instanceof UnknownServiceException) return context.getString(R.string.ai_err_cleartext, address);
        return context.getString(R.string.ai_err_network, e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage()));
    }
}
