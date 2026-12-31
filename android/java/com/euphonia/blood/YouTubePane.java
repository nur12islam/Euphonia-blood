package com.euphonia.blood;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** A visible, foreground-only official IFrame player. No JavaScript bridge or stream URLs. */
final class YouTubePane extends WebView {
    interface Listener { void state(int state, int seconds); }
    private boolean closed, busy, foreground;
    private final Listener listener;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (closed || !foreground) return;
            if (!busy) {
                busy = true;
                evaluateJavascript("window.snapshot ? snapshot() : null", result -> {
                    busy = false;
                    if (closed || !foreground || result == null || !result.startsWith("[")) return;
                    try {
                        org.json.JSONArray a = new org.json.JSONArray(result);
                        listener.state(a.getInt(0), a.getInt(1));
                    } catch (org.json.JSONException ignored) {}
                });
            }
            if (!closed) postDelayed(this, 750);
        }
    };

    YouTubePane(Activity activity, String id, int start, Listener listener) {
        super(activity);
        if (!YouTubeMusic.valid(id)) throw new IllegalArgumentException("Invalid YouTube video ID");
        this.listener = listener;
        setBackgroundColor(Color.BLACK);
        getSettings().setJavaScriptEnabled(true);
        getSettings().setDomStorageEnabled(true);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);
        getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        getSettings().setMediaPlaybackRequiresUserGesture(false);
        setWebChromeClient(new WebChromeClient());
        setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame()) return false;
                Uri u = request.getUrl();
                if (request.hasGesture() && "https".equals(u.getScheme())) {
                    try { activity.startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                    catch (android.content.ActivityNotFoundException ignored) {}
                }
                return true;
            }
        });
        String origin = "https://" + activity.getPackageName();
        String html = "<!doctype html><meta name=viewport content='width=device-width, initial-scale=1'>" +
            "<meta name=referrer content=strict-origin-when-cross-origin>" +
            "<style>html,body,#yt{margin:0;width:100%;height:100%;background:black;overflow:hidden}</style>" +
            "<div id=yt></div><script>var player,error=0,visible=true;" +
            "function snapshot(){return [error||((player&&player.getPlayerState)?player.getPlayerState():-1)," +
            "(player&&player.getCurrentTime)?Math.floor(player.getCurrentTime()||0):0]}" +
            "function onYouTubeIframeAPIReady(){player=new YT.Player('yt',{videoId:'" + id +
            "',width:'100%',height:'100%',playerVars:{playsinline:1,controls:1,fs:0,origin:'" + origin +
            "',start:" + Math.max(0, start) + "},events:{onReady:function(e){if(visible&&!document.hidden)e.target.playVideo()}," +
            "onError:function(e){error=-1000-e.data}}})}</script>" +
            "<script src='https://www.youtube.com/iframe_api'></script>";
        loadDataWithBaseURL(origin + "/", html, "text/html", "UTF-8", null);
    }

    void foreground(boolean show) {
        if (closed) return;
        foreground = show;
        removeCallbacks(poll);
        if (show) {
            onResume();
            evaluateJavascript("window.visible=true", null);
            postDelayed(poll, 500);
        } else {
            evaluateJavascript("window.visible=false;if(window.player&&player.pauseVideo)player.pauseVideo()", null);
            onPause();
        }
    }

    void close() {
        if (closed) return;
        foreground(false);
        closed = true;
        if (getParent() instanceof ViewGroup) ((ViewGroup)getParent()).removeView(this);
        stopLoading();
        destroy();
    }
}
