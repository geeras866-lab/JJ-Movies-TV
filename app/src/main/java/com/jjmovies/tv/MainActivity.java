package com.jjmovies.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView webView;
    private static final String SITE_URL = "https://jj-movies.pages.dev/?tv=1";

    public class TvBridge {
        @JavascriptInterface
        public void playVideo(String url) {
            playVideo(url, "JJ Movies");
        }

        @JavascriptInterface
        public void playVideo(String url, String title) {
            if (url == null || url.isEmpty()) return;
            runOnUiThread(() -> {
                Intent intent = new Intent(MainActivity.this, VlcPlayerActivity.class);
                intent.putExtra(VlcPlayerActivity.EXTRA_VIDEO_URL, url);
                intent.putExtra(VlcPlayerActivity.EXTRA_VIDEO_TITLE, title != null ? title : "JJ Movies");
                startActivity(intent);
            });
        }

        @JavascriptInterface
        public void exitApp() {
            runOnUiThread(() -> finish());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setUserAgentString("Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 JJTV");

        TvBridge bridge = new TvBridge();
        webView.addJavascriptInterface(bridge, "AndroidVlc");
        webView.addJavascriptInterface(bridge, "AndroidTV");

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectTvNavigation();
            }
        });

        webView.requestFocus();
        webView.loadUrl(SITE_URL);
    }

    private void injectTvNavigation() {
        String js = "(function(){"
            + "if(window.__jjTvInit) return; window.__jjTvInit = true;"
            + "const style = document.createElement('style');"
            + "style.innerHTML = `"
            + "  *:focus, .tv-focus { outline: 3px solid #ffffff !important; box-shadow: 0 0 0 4px rgba(229,9,20,0.8), 0 10px 24px rgba(0,0,0,0.85) !important; transform: scale(1.04); transition: transform 0.14s ease; z-index: 9999; }"
            + "  body { cursor: none; }"
            + "`;"
            + "document.head.appendChild(style);"
            + "if(window.__JJ_TV_UI_LOADED) return;"
            + "function hookVideos(){"
            + "  document.querySelectorAll('video').forEach(v => {"
            + "    if(v.__vlcHooked) return; v.__vlcHooked = true;"
            + "    v.addEventListener('play', () => {"
            + "      const src = v.currentSrc || v.src;"
            + "      if(src && window.AndroidVlc){ v.pause(); window.AndroidVlc.playVideo(src, document.title || 'JJ Movies'); }"
            + "    });"
            + "  });"
            + "}"
            + "function makeFocusable(){"
            + "  document.querySelectorAll('a, button, input, [onclick], .movie-card, .card').forEach(el => {"
            + "    if(!el.hasAttribute('tabindex')) el.setAttribute('tabindex', '0');"
            + "  });"
            + "  hookVideos();"
            + "}"
            + "makeFocusable();"
            + "new MutationObserver(makeFocusable).observe(document.body, {childList:true, subtree:true});"
            + "})();";
        webView.evaluateJavascript(js, null);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            webView.evaluateJavascript("(function(){ return typeof window.handleTvBack === 'function' ? window.handleTvBack() : 'none'; })()", result -> {
                if ("\"handled\"".equals(result)) {
                    return;
                }
                if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    finish();
                }
            });
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
