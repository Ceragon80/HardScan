package dev.hardscan.radio;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.view.View;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

final class SpeedTestPage extends LinearLayout {
    static final String URL = "https://yandex.ru/internet/";

    private FrameLayout page;
    private WebView web;
    private TextView status;
    private boolean loadFailed;
    private final Consumer<SpeedTestEvents.Event> onEvent;

    SpeedTestPage(Activity activity, Runnable returnToRadio, Consumer<SpeedTestEvents.Event> onEvent) {
        super(activity);
        this.onEvent = onEvent;
        setOrientation(LinearLayout.VERTICAL);
        setBackgroundColor(Color.WHITE);
        setClickable(true);

        LinearLayout navigation = new LinearLayout(getContext());
        addView(navigation);

        Button back = new Button(getContext());
        back.setText("К измерениям MTK");
        back.setOnClickListener(view -> returnToRadio.run());
        navigation.addView(back, new LinearLayout.LayoutParams(0, -2, 1));

        Button openInBrowser = new Button(getContext());
        openInBrowser.setText("В браузере");
        openInBrowser.setOnClickListener(view -> {
            try {
                getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(URL)));
                onEvent.accept(SpeedTestEvents.Event.BROWSER_OPENED);
                returnToRadio.run();
            } catch (ActivityNotFoundException e) {
                status.setText("На телефоне нет доступного браузера.");
                status.setVisibility(View.VISIBLE);
            }
        });
        navigation.addView(openInBrowser, new LinearLayout.LayoutParams(0, -2, 1));

        status = new TextView(getContext());
        status.setText("Загрузка Яндекс Интернетометра…");
        addView(status);

        page = new FrameLayout(getContext());
        addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        loadPortal();
    }

    private void loadPortal() {
        try {
            web = new WebView(getContext());
            WebSettings settings = web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    Uri url = request.getUrl();
                    return !"https".equalsIgnoreCase(url.getScheme()) ||
                        (request.isForMainFrame() && !isPortal(url));
                }

                @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    if (view == web && isPortal(Uri.parse(url))) {
                        loadFailed = false;
                        onEvent.accept(SpeedTestEvents.Event.PORTAL_LOADING);
                    }
                }

                @Override public void onPageFinished(WebView view, String url) {
                    if (view == web && !loadFailed && isPortal(Uri.parse(url))) {
                        status.setVisibility(View.GONE);
                        onEvent.accept(SpeedTestEvents.Event.PORTAL_LOADED);
                    }
                }

                @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (view == web && request.isForMainFrame()) showLoadError();
                }

                @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                    if (view == web && request.isForMainFrame()) showLoadError();
                }

                @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    releaseWebView();
                    showLoadError();
                    return true;
                }
            });
            page.addView(web, new FrameLayout.LayoutParams(-1, -1));
            web.loadUrl(URL);
        } catch (RuntimeException e) {
            releaseWebView();
            showLoadError();
        }
    }

    static boolean isPortal(Uri url) {
        String host = url.getHost();
        if (!"https".equalsIgnoreCase(url.getScheme()) ||
            (!"yandex.ru".equalsIgnoreCase(host) && !"www.yandex.ru".equalsIgnoreCase(host))) return false;
        String path = url.getPath();
        return "/internet".equals(path) || (path != null && path.startsWith("/internet/")) ||
            "/showcaptcha".equals(path) || "/checkcaptcha".equals(path);
    }

    private void showLoadError() {
        if (!loadFailed) onEvent.accept(SpeedTestEvents.Event.PORTAL_LOAD_FAILED);
        loadFailed = true;
        status.setText("Не удалось открыть Яндекс Интернетометр в приложении.");
        status.setVisibility(View.VISIBLE);
    }

    void releaseWebView() {
        WebView view = web;
        if (view == null) return;
        web = null;
        page.removeView(view);
        view.destroy();
    }
}
