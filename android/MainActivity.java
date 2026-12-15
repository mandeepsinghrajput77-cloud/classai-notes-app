package com.mandeepsir.classai;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.startapp.sdk.ads.banner.Banner;
import com.startapp.sdk.adsbase.Ad;
import com.startapp.sdk.adsbase.StartAppAd;
import com.startapp.sdk.adsbase.StartAppSDK;
import com.startapp.sdk.adsbase.adlisteners.AdEventListener;
import com.startapp.sdk.adsbase.adlisteners.VideoListener;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ClassAI WebView wrapper.
 *  - AndroidVoice JS bridge: native speech-to-text (Google RecognizerIntent) and text-to-speech,
 *    because Android System WebView exposes webkitSpeechRecognition WITHOUT a working backend
 *    (it always fails with "service-not-allowed"/"network") and has unreliable speechSynthesis.
 *  - Runtime CAMERA / RECORD_AUDIO permission is requested when the page actually asks for it,
 *    and only granted to our own site.
 *  - PDF / Drive / external links open in the system browser / PDF viewer.
 */
public class MainActivity extends Activity {
    private static final String APP_URL = "https://mandeepsinghrajput77-cloud.github.io/classai-notes-app/";
    private static final String APP_HOST = "mandeepsinghrajput77-cloud.github.io";
    private static final int FILE_REQ = 100;
    private static final int VOICE_REQ = 200;
    private static final int PERM_REQ = 1001;
    private static final int WEB_PERM_REQ = 1002;

    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingWebPermission;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String pendingSpeakText = null;
    private String pendingSpeakLang = null;
    private StartAppAd startAppAd;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            final String msg = android.util.Log.getStackTraceString(e);
            runOnUiThread(() -> {
                android.widget.TextView tv = new android.widget.TextView(this);
                tv.setText("CRASH LOG:\n" + msg);
                tv.setTextColor(0xFFFF4444);
                tv.setBackgroundColor(0xFF111111);
                tv.setPadding(30, 60, 30, 30);
                tv.setTextIsSelectable(true);
                android.widget.ScrollView sv = new android.widget.ScrollView(this);
                sv.addView(tv);
                setContentView(sv);
            });
        });
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);

        webView.addJavascriptInterface(new VoiceBridge(), "AndroidVoice");
        webView.addJavascriptInterface(new AdBridge(), "AndroidAds");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }
            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(Uri.parse(url));
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                String type = "*/*";
                String[] accept = params.getAcceptTypes();
                if (accept != null && accept.length > 0 && accept[0] != null && accept[0].length() > 0) {
                    String a = accept[0];
                    if (a.startsWith("image")) type = "image/*";
                    else if (a.contains("pdf")) type = "application/pdf";
                }
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(type);
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select File"), FILE_REQ);
                } catch (ActivityNotFoundException e) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Uri origin = request.getOrigin();
                        if (origin == null || !APP_HOST.equals(origin.getHost())) {
                            request.deny();
                            return;
                        }
                        List<String> missing = missingRuntimePermissions(request.getResources());
                        if (missing.isEmpty()) {
                            request.grant(request.getResources());
                        } else {
                            if (pendingWebPermission != null) pendingWebPermission.deny();
                            pendingWebPermission = request;
                            requestPermissions(missing.toArray(new String[0]), WEB_PERM_REQ);
                        }
                    }
                });
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                // window.open(): capture the target URL and open it outside the app (PDFs, Drive links)
                WebView temp = new WebView(MainActivity.this);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        openExternal(req.getUrl());
                        v.destroy();
                        return true;
                    }
                    @SuppressWarnings("deprecation")
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String url) {
                        openExternal(Uri.parse(url));
                        v.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        webView.loadUrl(APP_URL);
        final FrameLayout root = new FrameLayout(this);
        root.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.postDelayed(() -> {
            try {
                StartAppSDK.initParams(MainActivity.this, "211715985").setReturnAdsEnabled(false).init();
                StartAppSDK.setTestAdsEnabled(true);
                startAppAd = new StartAppAd(MainActivity.this);
                startAppAd.loadAd();
                Banner banner = new Banner(MainActivity.this);
                root.addView(banner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            } catch (Throwable e) { android.widget.Toast.makeText(MainActivity.this, "Ad Err: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show(); }
        }, 3000);
        setContentView(root);
        requestStartupPermissions();
    }

    /** Keep the app + OAuth inside the WebView; send PDFs / Drive / other sites to the system. */
    private boolean handleUrl(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme() == null ? "" : uri.getScheme();
        String host = uri.getHost() == null ? "" : uri.getHost();
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        if (!scheme.startsWith("http")) { openExternal(uri); return true; }
        if (path.endsWith(".pdf") || host.contains("drive.google.com") || host.contains("docs.google.com")) {
            openExternal(uri);
            return true;
        }
        if (host.equals(APP_HOST) || host.endsWith("openrouter.ai")) return false;
        openExternal(uri);
        return true;
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ignored) { }
    }

    private List<String> missingRuntimePermissions(String[] resources) {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || resources == null) return missing;
        for (String r : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.RECORD_AUDIO);
            }
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)
                    && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.CAMERA);
            }
        }
        return missing;
    }

    private void requestStartupPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.CAMERA);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.RECORD_AUDIO);
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), PERM_REQ);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == WEB_PERM_REQ && pendingWebPermission != null) {
            boolean allGranted = grantResults.length > 0;
            for (int g : grantResults) if (g != PackageManager.PERMISSION_GRANTED) allGranted = false;
            if (allGranted) pendingWebPermission.grant(pendingWebPermission.getResources());
            else pendingWebPermission.deny();
            pendingWebPermission = null;
        }
    }

    /** Runs a JS callback on the page, e.g. callJs("onNativeVoiceResult", text). */
    private void callJs(final String fn, final String arg) {
        final String js = "window." + fn + " && window." + fn + "(" + (arg == null ? "" : JSONObject.quote(arg)) + ");";
        webView.post(new Runnable() {
            @Override
            public void run() { webView.evaluateJavascript(js, null); }
        });
    }

    // ---------------- Native voice bridge (window.AndroidVoice) ----------------
    private class VoiceBridge {
        @JavascriptInterface
        public boolean isAvailable() { return true; }

        @JavascriptInterface
        public void startListening(final String lang) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    stopTts();
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    String l = (lang == null || lang.length() == 0) ? "hi-IN" : lang;
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, l);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, l);
                    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Apna sawal bolein...");
                    i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                    try {
                        startActivityForResult(i, VOICE_REQ);
                    } catch (ActivityNotFoundException e) {
                        callJs("onNativeVoiceError", "no-recognizer");
                    }
                }
            });
        }

        @JavascriptInterface
        public void stopListening() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try { finishActivity(VOICE_REQ); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void speak(final String text, final String lang) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() { speakNow(text, lang); }
            });
        }

        @JavascriptInterface
        public void stopSpeaking() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() { stopTts(); }
            });
        }
    }

    private void speakNow(String text, String lang) {
        if (text == null || text.trim().length() == 0) { callJs("onNativeTtsDone", null); return; }
        if (tts == null || !ttsReady) {
            pendingSpeakText = text;
            pendingSpeakLang = lang;
            if (tts == null) {
                tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true;
                            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                @Override public void onStart(String id) { }
                                @Override public void onDone(String id) { if ("last".equals(id)) callJs("onNativeTtsDone", null); }
                                @Override public void onError(String id) { callJs("onNativeTtsDone", null); }
                            });
                            if (pendingSpeakText != null) {
                                String t = pendingSpeakText, l = pendingSpeakLang;
                                pendingSpeakText = null;
                                speakNow(t, l);
                            }
                        } else {
                            callJs("onNativeTtsDone", null);
                        }
                    }
                });
            }
            return;
        }
        Locale loc = Locale.forLanguageTag(lang == null || lang.length() == 0 ? "hi-IN" : lang);
        int res = tts.setLanguage(loc);
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.getDefault());
        tts.stop();
        int max = Math.min(3500, TextToSpeech.getMaxSpeechInputLength() - 100);
        String rest = text.trim();
        int n = 0;
        while (rest.length() > 0) {
            int cut = rest.length() <= max ? rest.length() : Math.max(rest.lastIndexOf(' ', max), max / 2);
            String part = rest.substring(0, cut);
            rest = rest.substring(cut).trim();
            String id = rest.length() == 0 ? "last" : ("p" + (n++));
            tts.speak(part, TextToSpeech.QUEUE_ADD, null, id);
        }
    }

    private void stopTts() {
        if (tts != null) tts.stop();
        callJs("onNativeTtsDone", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{ data.getData() };
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
        } else if (requestCode == VOICE_REQ) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                ArrayList<String> list = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (list != null && !list.isEmpty()) callJs("onNativeVoiceResult", list.get(0));
                else callJs("onNativeVoiceError", "no-match");
            } else if (resultCode == Activity.RESULT_CANCELED) {
                callJs("onNativeVoiceError", "cancelled");
            } else {
                callJs("onNativeVoiceError", "no-match");
            }
        }
    }

    @Override
    protected void onPause() { super.onPause(); webView.onPause(); }

    @Override
    protected void onResume() { super.onResume(); webView.onResume(); }

    @Override
    protected void onDestroy() {
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; }
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            webView.evaluateJavascript("window.onNativeBackExit ? window.onNativeBackExit() : false", value -> {
                if (!"true".equals(value)) {
                    super.onBackPressed();
                }
            });
        }
    }

    private class AdBridge {
        @JavascriptInterface
        public void exitAppNow() { runOnUiThread(() -> finish()); }
        @JavascriptInterface
        public void showInterstitial() {
            runOnUiThread(() -> { if (startAppAd != null) { startAppAd.showAd(); startAppAd.loadAd(); } });
        }
        @JavascriptInterface
        public boolean showRewarded() {
            runOnUiThread(() -> {
                StartAppAd rv = new StartAppAd(MainActivity.this);
                rv.setVideoListener(() -> callJs("onStartIoRewardComplete", ""));
                rv.loadAd(StartAppAd.AdMode.REWARDED_VIDEO, new AdEventListener() {
                    @Override public void onReceiveAd(Ad ad) { rv.showAd(); }
                    @Override public void onFailedToReceiveAd(Ad ad) { callJs("onStartIoRewardComplete", ""); }
                });
            });
            return true;
        }
    }
}
