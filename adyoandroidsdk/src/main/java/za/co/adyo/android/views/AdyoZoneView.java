package za.co.adyo.android.views;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import androidx.annotation.Nullable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.CookieSyncManager;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.android.gms.ads.identifier.AdvertisingIdClient;
import com.google.android.gms.common.GooglePlayServicesNotAvailableException;
import com.google.android.gms.common.GooglePlayServicesRepairableException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Random;
import java.util.UUID;

import za.co.adyo.android.R;
import za.co.adyo.android.helpers.Adyo;
import za.co.adyo.android.helpers.AdyoWebViewClient;
import za.co.adyo.android.helpers.RequestRunnable;
import za.co.adyo.android.listeners.PlacementRequestListener;
import za.co.adyo.android.models.Placement;
import za.co.adyo.android.requests.PlacementRequestParams;

/**
 * AdyoZone
 * A custom view responsible for displaying an Adyo placement
 *
 * @author Marilie, UnitX
 * @version 1.0, 11/10/17
 */


public class AdyoZoneView extends FrameLayout {

    private int width = 0;
    private int height = 0;
    private Context context;
    private Placement currentPlacement = null;
    private boolean isPaused = false;
    private Handler refreshHandler = new Handler();
    private Runnable refreshRunnable;

    /** When [refreshRunnable] runs (SystemClock.uptimeMillis), or 0 when no rotation is scheduled. */
    private long rotationDueAt = 0;

    /** Time the rotation timer had left when the zone was paused, or -1 when nothing was waiting. */
    private long pausedRemainingMs = -1;

    /** Set by [destroy]: the zone loads, rotates and records nothing more until a new placement is requested. */
    private boolean destroyed = false;
    private Handler requestHandler = new Handler();
    private RequestRunnable requestRunnable;
    private boolean doRequest = false;
    private PlacementRequestListener currentListener;
    private PlacementRequestParams currentParams;
    private PlacementRequestParams[] availableParams = new PlacementRequestParams[]{};

    private String id;

    private boolean creativeScalingEnabled = false;
    private static String cachedScalingScript = null;

    /**
     * Opt-in: when enabled, a document-start script is injected into each creative's WebView
     * that scales the creative to fill the slot width. Default off so other SDK consumers are
     * unaffected. Presentation only — does not change requests, impressions or clicks.
     */
    public void setCreativeScalingEnabled(boolean enabled) {
        creativeScalingEnabled = enabled;
    }

    private static String getScalingScript(Context context) {
        if (cachedScalingScript != null) {
            return cachedScalingScript;
        }
        InputStream is = null;
        try {
            is = context.getResources().openRawResource(R.raw.adyo_creative_scaling);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            cachedScalingScript = bos.toString("UTF-8");
        } catch (IOException e) {
            cachedScalingScript = null;
        } finally {
            if (is != null) {
                try { is.close(); } catch (IOException ignored) { }
            }
        }
        return cachedScalingScript;
    }

    private AdyoZoneViewListener listener = new AdyoZoneViewListener() {
        @Override
        public boolean shouldRecordImpression(Placement placement) {
            return true;
        }

        @Override
        public boolean shouldRotate(Placement placement) {
            return true;
        }

        @Override
        public boolean shouldDisplay(Placement placement) {
            return true;
        }
    };



    public AdyoZoneView(Context context) {
        super(context);
        this.context = context;
        id = UUID.randomUUID().toString();
        init();
    }

    public AdyoZoneView(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.context = context;
        id = UUID.randomUUID().toString();
        init();
    }

    public AdyoZoneView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.context = context;
        id = UUID.randomUUID().toString();
        init();
    }

    private Activity getActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity)context;
            }
            context = ((ContextWrapper)context).getBaseContext();
        }
        return null;
    }


    private void init() {

        context = getActivity(context);

        try {
            SharedPreferences sharedpreferences = context.getSharedPreferences("ADYO", Context.MODE_PRIVATE);
            if (sharedpreferences.getString("user_id", "").equals(""))
                new GetGAIDTask(context).execute();
        } catch (Exception ignored) {
        }
    }


    private class GetGAIDTask extends AsyncTask<String, Integer, String> {

        private Context context;

        public GetGAIDTask(Context context) {

            this.context = context;
        }

        @Override
        protected String doInBackground(String... strings) {
            AdvertisingIdClient.Info adInfo;
            adInfo = null;
            try {
                adInfo = AdvertisingIdClient.getAdvertisingIdInfo(context.getApplicationContext());
                if (adInfo.isLimitAdTrackingEnabled()) // check if user has opted out of tracking
                    return "";
                return adInfo.getId();
            } catch (IOException e) {
                e.printStackTrace();
            } catch (GooglePlayServicesNotAvailableException e) {
                e.printStackTrace();
            } catch (GooglePlayServicesRepairableException e) {
                e.printStackTrace();
            }
            return "";
        }

        @Override
        protected void onPostExecute(String s) {

            SharedPreferences sharedpreferences = context.getSharedPreferences("ADYO", Context.MODE_PRIVATE);

            sharedpreferences.edit().putString("user_id", s).apply();
        }
    }


    /**
     * This will make a request to fetch a placement for a random set of parameters and if successful
     * load it into the AdyoZoneView
     *
     * @param params the params used to make the request
     */
    public void requestRandomPlacement(Activity activity, final PlacementRequestParams[] params, @Nullable final PlacementRequestListener placementRequestListener) {

        availableParams = params;

        if (params.length > 0) {
            int index = new Random().nextInt(params.length);

            requestPlacement(activity, params[index], placementRequestListener);
        }


    }

    /**
     * This will make a request to fetch a placement for a random set of parameters and if successful
     * load it into the AdyoZoneView
     *
     * @param params the params used to make the request
     */
    public void requestRandomPlacement(Activity activity, final PlacementRequestParams[] params) {

        requestRandomPlacement(activity, params, null);
    }


    /**
     * This will make a request to fetch a placement and if successful
     * load it into the AdyoZoneView
     *
     * @param params the params used to make the request
     */
    public void requestPlacement(Activity activity, final PlacementRequestParams params) {


        availableParams = new PlacementRequestParams[]{};

        requestPlacement(activity, params, null);
    }


    /**
     * This will make a request to fetch a placement and if successful
     * load it into the AdyoZoneView
     *
     * @param params                   the params used to make the request
     * @param placementRequestListener the listener called when a placement has been requested
     */
    public void requestPlacement(final Activity activity, final PlacementRequestParams params, @Nullable final PlacementRequestListener placementRequestListener) {

        destroyed = false;
        currentParams = params;

        if (currentParams.getCreativeType() == null || currentParams.getCreativeType().length == 0)
            currentParams.setCreativeType(new String[]{"image", "rich-media", "tag"});

        //If the view has not het layed itself out and the params does not
        //specify a width/height, we need to place the call on hold until the layout is done.
        if ((width == 0 && params.getWidth() == null) || (height == 0 && params.getHeight() == null)) {
            doRequest = true;

            requestRunnable = new RequestRunnable(context, params, placementRequestListener) {
                @Override
                public void run() {
                    requestPlacement(activity, this.params, this.listener);
                }
            };


        } else {

            doRequest = false;
            // Intercept params
            // The width and height of the view will be taken into account if no other values are specified
            if (params.getWidth() == null) {
                params.setWidth(width);
            }

            if (params.getHeight() == null) {
                params.setHeight(height);
            }

            currentListener = new PlacementRequestListener() {
                @Override
                public void onRequestComplete(boolean isFound, Placement placement) {

                    if (placementRequestListener != null) {
                        placementRequestListener.onRequestComplete(isFound, placement);
                    }

                    if (isFound && !destroyed) {
                        currentPlacement = placement;
                        //Check if the ad should be loaded into the webview
                        if(listener.shouldDisplay(currentPlacement)) {
                            loadPlacement();
                        }
                        else
                        {
                            //Call afterCreativeLoaded to handle impression and refreshing
                            afterCreativeLoaded();

                        }
                    }
                }

                @Override
                public void onRequestError(String error) {

                    if (placementRequestListener != null) {
                        placementRequestListener.onRequestError(error);
                    }
                }
            };

            Adyo.requestPlacement(activity, currentParams, currentListener);
        }


    }


    /**
     * The zone's WebView: made for its first creative and reused for every creative after that. A new WebView per
     * creative (every rotation) cost several ms on the main thread each time, and the old ones were never destroyed.
     */
    private WebView webView;

    /** Whether the scaling script is already on [webView]; document-start scripts stay for the WebView's life. */
    private boolean scalingScriptAdded = false;

    private WebView obtainWebView() {
        if (webView == null) {
            try {
                webView = new WebView(context);
            }
            catch (Exception e)
            {
                webView = new LollipopFixedWebView(context);
            }
            webView.setFocusable(true);
            webView.setFocusableInTouchMode(true);
            webView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            webView.setBackgroundColor(Color.TRANSPARENT);
            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, android.os.Message resultMsg)
                {
                    WebView newWebView = new WebView(getContext());
                    WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                    transport.setWebView(newWebView);
                    resultMsg.sendToTarget();
                    return true;
                }
            });
        } else {
            webView.stopLoading();
        }
        if (webView.getParent() != this) {
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            removeAllViews();
            addView(webView);
        }
        return webView;
    }

    /**
     * Destroys the zone's WebView and stops its rotation. Call when the zone will not be shown again; it can still
     * load a new placement afterwards, which makes a new WebView.
     */
    public void destroy() {
        destroyed = true;
        refreshHandler.removeCallbacks(refreshRunnable);
        refreshRunnable = null;
        rotationDueAt = 0;
        pausedRemainingMs = -1;
        doRequest = false;
        if (requestRunnable != null) {
            requestHandler.removeCallbacks(requestRunnable);
        }
        releaseWebView();
    }

    /** Removes and destroys the zone's WebView; the next creative gets a new one. */
    private void releaseWebView() {
        removeAllViews();
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
            scalingScriptAdded = false;
        }
    }

    private void loadPlacement() {
        WebView webView = obtainWebView();

        // The client is set before the creative loads, so this creative's load reports to it; it ignores whatever
        // the reused WebView may still report for the creative it showed before (see AdyoZoneViewWebViewClient).
        AdyoZoneViewWebViewClient adyoWebClient = new AdyoZoneViewWebViewClient();
        adyoWebClient.setPlacement(currentPlacement, currentParams, currentListener);
        webView.setWebViewClient(adyoWebClient);
        webView.getSettings().setSupportMultipleWindows(true);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.getSettings().setJavaScriptCanOpenWindowsAutomatically(true);

        if (creativeScalingEnabled
                && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            String scalingScript = getScalingScript(getContext());
            if (scalingScript != null && !scalingScriptAdded) {
                // "*" matches opaque origins too: image creatives load via loadData(..., null),
                // which host-based rules silently miss.
                WebViewCompat.addDocumentStartJavaScript(
                        webView, scalingScript, Collections.singleton("*"));
                scalingScriptAdded = true;
            }
            // Keep the scaled creative from being dragged/zoomed inside its frame (handoff item c).
            webView.getSettings().setBuiltInZoomControls(false);
            webView.getSettings().setSupportZoom(false);
        }

        if (currentPlacement.getCreativeType() == Placement.CREATIVE_TYPE_IMAGE) {

            //The AdyoZone becomes a ImageView to handle Images

            String url = "<!DOCTYPE html>" +
                    "<html>" +
                    "<head>" +
                    "<meta charset=\"UTF-8\">" +
                    "<meta name=\"viewport\" content=\"initial-scale=" + 1.0 + "\"/>" +
                    "<style type=\"text/css\">" +
                    "html{margin:0;padding:0;}" +
                    "body {" +
                    "margin: 0;" +
                    "padding: 0;" +
                    "font-size: 90%;" +
                    "line-height: 1.6;" +
                    "-webkit-touch-callout: none;" +
                    "-webkit-user-select: none;" +
                    "}" +
                    "img {" +
                    "position: absolute;" +
                    "top: 0;" +
                    "bottom: 0;" +
                    "left: 0;" +
                    "right: 0;" +
                    "margin: auto;" +
                    "max-width: 100%;" +
                    "max-height: 100%;" +
                    "}" +
                    "</style>" +
                    "</head>" +
                    "<body id=\"page\">" +
                    "<img src='" + currentPlacement.getCreativeUrl() + "'/>" +
                    "</body></html>";


            // A fresh WebView's defaults; a reused one may still have a rich media or tag creative's settings.
            webView.setInitialScale(0);
            webView.getSettings().setLoadWithOverviewMode(false);
            webView.getSettings().setUseWideViewPort(false);
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
            webView.getSettings().setJavaScriptEnabled(true);
            webView.getSettings().setDomStorageEnabled(true);
            // webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

            webView.loadData(url, "text/html; charset=UTF-8", null);

        } else if (currentPlacement.getCreativeType() == Placement.CREATIVE_TYPE_RICH_MEDIA) {


            String url = "<!DOCTYPE html>" +
                    "<html>" +
                    "<head>" +
                    "<meta name=\"viewport\" content=\"initial-scale=" + 1.0 + "\"/>" +
                    "<meta charset=\"UTF-8\">" +
                    "<style type=\"text/css\">" +
                    "html {margin:0; padding:0; height:100%}" +
                    "body {background: none; margin: 0; padding: 0; height:100%}" +
                    "iframe {width: 100%; height: 100%; background: none; -webkit-touch-callout: none !important; -webkit-user-select: none !important; -webkit-tap-highlight-color: rgba(0,0,0,0) !important}" +
                    "</style>" +
                    "</head>" +
                    "<body id=\"page\">" +
                    "<iframe src='" + currentPlacement.getCreativeUrl() + "' frameBorder=\"0\" ></iframe>" +
                    "</body></html>";

            //The AdyoZone becomes a WebView to handle Rich Media
            webView.setInitialScale(0); // a fresh WebView's default; a reused one may have had another value
            webView.getSettings().setLoadWithOverviewMode(true);
            webView.getSettings().setUseWideViewPort(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
            webView.getSettings().setJavaScriptEnabled(true);
            webView.getSettings().setDomStorageEnabled(true);
            // webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

            webView.setVerticalScrollBarEnabled(false);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                setLayerType(View.LAYER_TYPE_HARDWARE, null);
            } else {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            }

            webView.loadData(url, "text/html; charset=UTF-8", null);


        } else if (currentPlacement.getCreativeType() == Placement.CREATIVE_TYPE_TAG) {

            String url = "<!DOCTYPE html>" +
                    "<html>" +
                    "<head>" +
                    "<meta name=\"viewport\" content=\"width=" + currentPlacement.getWidth() + "\"/>" +
                    "<meta charset=\"UTF-8\">" +
                    "<style type=\"text/css\">" +
                    "html{margin:0; padding:0; height:100%}" +
                    "body{background:none; margin:0; padding:0; height:100%}" +
                    "</style>" +
                    "</head>" +
                    "<body id=\"page\">" +
                    currentPlacement.getCreativeHtml() +
                    "</body></html>";

            webView.setInitialScale(0); // let the WebView fit the (creative-width) viewport to the slot
            webView.getSettings().setLoadWithOverviewMode(true);
            webView.getSettings().setUseWideViewPort(true);
            webView.setVerticalScrollBarEnabled(false);
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
            webView.getSettings().setJavaScriptEnabled(true);
            webView.getSettings().setDomStorageEnabled(true);
            // webView.getSettings().setMediaPlaybackRequiresUserGesture(false);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                setLayerType(View.LAYER_TYPE_HARDWARE, null);
            } else {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            }

            if (currentPlacement.getHtmlDomain() != null)
                webView.loadDataWithBaseURL(currentPlacement.getHtmlDomain(), url, "text/html", "UTF-8", null);
            else
                webView.loadData(url, "text/html; charset=UTF-8", null);
        }


        if (currentPlacement.getClickUrl() != null) {

            setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View view) {
                    Adyo.recordClicks((Activity) context, currentPlacement);
                }
            });
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        // webView.getSettings().setMediaPlaybackRequiresUserGesture(false);
    }

    /**
     * Clears the ad in the view
     */
    public void clearView() {
        // Destroyed rather than kept: a kept WebView still holds the old creative and would show it again before
        // the next one loads. Clearing is rare (a new community, a pull-to-refresh), so a new WebView then is fine.
        releaseWebView();
    }


    /**
     * Clears the ad in the view
     */
    public void reset() {
        refreshHandler.removeCallbacks(refreshRunnable);
        rotationDueAt = 0;
        pausedRemainingMs = -1;
    }


    /**
     * Custom WebViewClient used for Rich Media Creative
     */
    private class AdyoZoneViewWebViewClient extends AdyoWebViewClient {


        AdyoZoneViewWebViewClient() {
            super(context);
        }


        /** Whether this creative's load has started, and whether it has finished (it is only handled once). */
        private boolean started = false;
        private boolean finished = false;

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {

            started = true;
            Log.d("ADYO_ZONE_VIEW_" + params.getZoneId(), "Loading creative");
            view.setVisibility(GONE);

            super.onPageStarted(view, url, favicon);

        }


        @Override
        public void onPageFinished(WebView view, String url) {

            // A reused WebView can report the end of the creative it showed before (stopped for this one), and a
            // load can report finishing twice: either would record an extra impression.
            if (!started || finished) return;
            finished = true;
            // The reused WebView would keep a back/forward entry (the whole creative) for every rotation.
            view.clearHistory();

            CookieSyncManager.getInstance().sync();

            view.setVisibility(VISIBLE);

            afterCreativeLoaded();

        }


    }

    /**
     * Common function between creative types to handle when the creative is loaded
     */
    private void afterCreativeLoaded() {


        //Log third party impression

        if(listener.shouldRecordImpression(currentPlacement))
            Adyo.recordImpression(context, currentPlacement, null);


        //If we have gotten a placement back from the call and it has a refresh_after property greater than 0
        // we will do the call again in x seconds
        if(listener.shouldRotate(currentPlacement))
            refreshPlacement();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        //Save the width and height to be used as parameters for the getPlacement request with non
        //are specified

        width = convertPixelsToDp(MeasureSpec.getSize(widthMeasureSpec), context);
        height = convertPixelsToDp(MeasureSpec.getSize(heightMeasureSpec), context);

//        width = MeasureSpec.getSize(widthMeasureSpec)  ;
//        height = MeasureSpec.getSize(heightMeasureSpec);

        if (doRequest) {
            doRequest = false;
            requestHandler.post(requestRunnable);
        }

    }

    /**
     * This method converts device specific pixels to density independent pixels.
     *
     * @param px A value in px (pixels) unit. Which we need to convert into db
     * @param context Context to get resources and device specific display metrics
     * @return A float value to represent dp equivalent to px value
     */
    public static int convertPixelsToDp(int px, Context context){

        final WindowManager w = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        final Display d = w.getDefaultDisplay();
        final DisplayMetrics m = new DisplayMetrics();
        d.getMetrics(m);

        float density = m.density;

        return (int) (px * density);
    }


    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {

        if (currentPlacement != null && currentPlacement.getClickUrl() != null) {
            return true;
        }

        return super.onInterceptTouchEvent(ev);
    }

    /**
     * Pauses or resumes the zone's rotation. Pausing stops the rotation timer where it is; resuming starts it again
     * with the time it had left, so the creative on show stays and the next one comes when it would have. (Resuming
     * used to start a fresh full interval, and a timer that ran out while paused was lost.)
     */
    public void setPausePlacement(boolean isPaused) {

        if (isPaused == this.isPaused) {
            return;
        }

        // Set first: refresh() below must see the new state (it parks the interval while paused).
        this.isPaused = isPaused;

        long now = SystemClock.uptimeMillis();
        if (isPaused) {
            if (refreshRunnable != null && rotationDueAt > 0) {
                // A rotation is waiting: stop it and keep the time it had left. (rotationDueAt is cleared when the
                // rotation runs, so a request already on its way is left to reschedule itself when it lands.)
                refreshHandler.removeCallbacks(refreshRunnable);
                pausedRemainingMs = Math.max(0, rotationDueAt - now);
            }
            rotationDueAt = 0;
        } else {
            long remaining = pausedRemainingMs;
            pausedRemainingMs = -1;
            if (!destroyed && listener.shouldRotate(currentPlacement)) {
                if (remaining >= 0 && refreshRunnable != null) {
                    refreshHandler.removeCallbacks(refreshRunnable);
                    refreshHandler.postDelayed(refreshRunnable, remaining);
                    rotationDueAt = now + remaining;
                } else {
                    // Nothing saved (no rotation was waiting, or it ran while paused): a full interval from now.
                    refreshPlacement();
                }
            }
        }

        Log.d("ADYO", "Adyo Zone View " + id + " is now paused: " + isPaused);

    }


    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        setPausePlacement(!hasWindowFocus);
        super.onWindowFocusChanged(hasWindowFocus);
    }


    @Override
    protected void onAttachedToWindow() {
        setPausePlacement(false);
        super.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        setPausePlacement(true);
        super.onDetachedFromWindow();
    }


    public void refreshPlacement() {

        if (currentPlacement != null) {

            if (currentPlacement.getRefreshAfter() > 0) {
                refresh();

                Log.d("ADYO", "Placement " + id + " will be refreshed in " + currentPlacement.getRefreshAfter() + "seconds");
            }
        }

    }


    private void refresh() {
        class RefreshRunnable implements Runnable {

            private Context context;
            private PlacementRequestParams currentParams;
            private PlacementRequestListener currentListener;


            private RefreshRunnable(Context context, PlacementRequestParams currentParams, PlacementRequestListener currentListener) {
                this.context = context;
                this.currentParams = currentParams;
                this.currentListener = currentListener;
            }

            public void run() {
                rotationDueAt = 0;
                if (!isPaused) {

                    Log.d("ADYO", "Adyo Zone View " + id + " is not paused. Requesting placement");

                    Adyo.requestPlacement(this.context, this.currentParams, this.currentListener);

                } else {
                    Log.d("ADYO", "Adyo Zone View " + id + " is paused");
                }
            }
        }

        refreshHandler.removeCallbacks(refreshRunnable);
        if (destroyed) {
            return;
        }


        //If we have an array of available params we pick a random one out of the list
        if (availableParams.length > 0) {
            int index = new Random().nextInt(availableParams.length);
            currentParams = availableParams[index];
        }

        //Else just use the currentParams we have
        refreshRunnable = new RefreshRunnable(context, currentParams, currentListener);

        long intervalMs = currentPlacement.getRefreshAfter() * 1000L;
        if (isPaused) {
            // A creative that loaded while paused: its interval starts when the zone is resumed.
            pausedRemainingMs = intervalMs;
            rotationDueAt = 0;
        } else {
            refreshHandler.postDelayed(refreshRunnable, intervalMs);
            rotationDueAt = SystemClock.uptimeMillis() + intervalMs;
        }
    }


    private int getScale(int webViewWidth) {
        DisplayMetrics displayMetrics = new DisplayMetrics();
        ((Activity) getContext()).getWindowManager().getDefaultDisplay().getMetrics(displayMetrics);
        int width = displayMetrics.widthPixels;
        Double val = new Double(webViewWidth) / new Double(width);
        val = val * 100d;
        return val.intValue();
    }


    public void setAdyoZoneViewListener(AdyoZoneViewListener listener) {
        this.listener = listener;
    }

    public interface AdyoZoneViewListener {

        boolean shouldRecordImpression(Placement placement);
        boolean shouldRotate(Placement placement);
        boolean shouldDisplay(Placement placement);

    }
}
