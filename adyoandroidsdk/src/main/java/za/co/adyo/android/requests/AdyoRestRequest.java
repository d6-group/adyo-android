package za.co.adyo.android.requests;

import android.content.Context;
import android.os.Handler;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.util.Map;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Rest Request
 * Base request class
 *
 * @author Mitch, LivX : livx.tech
 * @version 1.0
 * @updated_by Marilie, UnitX
 */
public abstract class AdyoRestRequest {
    protected static final String METHOD_POST = "POST";
    protected static final String METHOD_GET = "GET";

    /**
     * One client for every request. Each OkHttpClient has its own connection and thread pools, so a new one per
     * request (every placement, rotation and impression) cost time on the main thread and reused no connections.
     */
    private static final OkHttpClient SHARED_CLIENT = new OkHttpClient();

    protected OkHttpClient okHttpClient;
    private Handler handler;

    public AdyoRestRequest() {
        okHttpClient = SHARED_CLIENT;
    }

    public void execute(final Context context, final String type, final AdyoRequestCallback callback) {
        this.handler = new Handler(context.getMainLooper());

        Request request = buildRequest(context);

        Call call = okHttpClient.newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (e != null) {
                    e.printStackTrace();
                }
                onError(context);
                if (callback != null) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onFailed(new AdyoRequestResponse(null, "Something went wrong. The server could not be reached", type));
                        }
                    });
                }
            }

            @Override
            public void onResponse(Call call, final Response response) {

                try {

                    final InputStream inputStream = response.body().byteStream();
                    final String inputString = getStringFromInputStream(inputStream);

                    onComplete(context, inputStream);

                    if (callback != null) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                callback.onComplete(new AdyoRequestResponse(response.code(), inputString, type));
                            }
                        });
                    }
                } catch (IOException e) {
                    e.printStackTrace();

                    if (callback != null) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {

                                callback.onFailed(new AdyoRequestResponse(null, "Something went wrong. The server could not be reached", type));
                            }
                        });
                    }
                }
            }
        });
    }

    private Request buildRequest(Context context) {
        Request.Builder builder = new Request.Builder();

        // Body and headers are built once each: getHeaders used to be called again for every header added.
        byte[] body = getBody(context);
        builder.method(getMethod(context), (body != null) ? RequestBody.create(getMediaType(context), body) : null);
        builder.url(getURL(context));
        Map<String, String> headers = getHeaders(context);
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                builder.addHeader(header.getKey(), header.getValue());
            }
        }

        builder.addHeader("X-Requested-With", "XMLHttpRequest");

        return builder.build();
    }

    protected abstract MediaType getMediaType(Context context);

    protected abstract String getURL(Context context);

    protected abstract Map<String, String> getHeaders(Context context);

    protected abstract byte[] getBody(Context context);

    protected abstract void onComplete(Context context, InputStream response) throws IOException;

    protected abstract void onError(Context context);

    protected abstract String getMethod(Context context);


    private static String getStringFromInputStream(InputStream stream) throws IOException {
        int n = 0;
        char[] buffer = new char[1024 * 4];
        InputStreamReader reader = new InputStreamReader(stream, "UTF8");
        StringWriter writer = new StringWriter();
        while (-1 != (n = reader.read(buffer))) writer.write(buffer, 0, n);
        return writer.toString();
    }


}
