package dev.hardscan.radio;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

final class SpeedTestDialog extends Dialog {
    static final String URL = "https://yandex.ru/internet/";

    private FrameLayout page;
    private WebView web;
    private TextView status;
    private boolean loadFailed;

    SpeedTestDialog(Activity activity) {
        super(activity, android.R.style.Theme_Material_Light_NoActionBar);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(content);

        LinearLayout navigation = new LinearLayout(getContext());
        content.addView(navigation);

        Button back = new Button(getContext());
        back.setText("К измерениям MTK");
        back.setOnClickListener(view -> dismiss());
        navigation.addView(back, new LinearLayout.LayoutParams(0, -2, 1));

        Button openInBrowser = new Button(getContext());
        openInBrowser.setText("В браузере");
        openInBrowser.setOnClickListener(view -> {
            try {
                getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(URL)));
                dismiss();
            } catch (ActivityNotFoundException e) {
                status.setText("На телефоне нет доступного браузера.");
                status.setVisibility(View.VISIBLE);
            }
        });
        navigation.addView(openInBrowser, new LinearLayout.LayoutParams(0, -2, 1));

        status = new TextView(getContext());
        status.setText("Загрузка Яндекс Интернетометра…");
        content.addView(status);

        page = new FrameLayout(getContext());
        content.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        setOnDismissListener(dialog -> releaseWebView());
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

                @Override public void onPageFinished(WebView view, String url) {
                    if (view == web && !loadFailed)
                        status.setVisibility(View.GONE);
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
        loadFailed = true;
        status.setText("Не удалось открыть Яндекс Интернетометр в приложении.");
        status.setVisibility(View.VISIBLE);
    }

    private void releaseWebView() {
        WebView view = web;
        if (view == null) return;
        web = null;
        page.removeView(view);
        view.destroy();
    }
}
