package id.iyasiuuu.notalunas;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintJob;
import android.print.PrintManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ROOT = "https://" + HOST + "/assets/";
    private static final String INDEX = ROOT + "index.html";
    private static final int GREEN = 0xff183c2d;
    private static final int INK = 0xffe6f3e9;

    private FrameLayout root;
    private View splash;
    private WebView appView;
    private WebView printView;
    private PrintJob printJob;
    private long openingStarted;
    private boolean openingEnding;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setBackgroundColor(GREEN);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
                return insets;
            });
        }

        openingStarted = SystemClock.uptimeMillis();
        appView = createWebView(true);
        appView.setBackgroundColor(0xffeef2ee);
        appView.setAlpha(0);
        root.addView(appView, new FrameLayout.LayoutParams(-1, -1));
        appView.addJavascriptInterface(new ReceiptCommands(), "NotaAndroid");
        appView.setWebViewClient(new LocalAssets() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (INDEX.equals(url)) endOpening();
            }
        });

        splash = createOpening();
        root.addView(splash, new FrameLayout.LayoutParams(-1, -1));
        splash.animate().alpha(1).setDuration(220).start();
        root.postDelayed(this::endOpening, 3500);
        appView.loadUrl(INDEX);
    }

    private WebView createWebView(boolean interactive) {
        WebView webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(interactive);
        settings.setDomStorageEnabled(interactive);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setTextZoom(100);
        settings.setUseWideViewPort(true);
        webView.setWebViewClient(new LocalAssets());
        return webView;
    }

    private View createOpening() {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(GREEN);
        panel.setAlpha(.8f);
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setGravity(Gravity.CENTER);
        panel.addView(stack, new FrameLayout.LayoutParams(-1, -1));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.nota_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        GradientDrawable badge = new GradientDrawable();
        badge.setColor(GREEN);
        badge.setCornerRadius(dp(26));
        logo.setBackground(badge);
        logo.setClipToOutline(true);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoSize = new LinearLayout.LayoutParams(dp(112), dp(112));
        logoSize.bottomMargin = dp(12);
        stack.addView(logo, logoSize);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(26);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        stack.addView(title, new LinearLayout.LayoutParams(-1, -2));

        ProgressBar progress = new ProgressBar(this);
        progress.setContentDescription("Memuat aplikasi");
        progress.setIndeterminateTintList(ColorStateList.valueOf(INK));
        LinearLayout.LayoutParams progressSize = new LinearLayout.LayoutParams(dp(23), dp(23));
        progressSize.topMargin = dp(20);
        stack.addView(progress, progressSize);
        return panel;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private void endOpening() {
        if (openingEnding || splash == null || isDestroyed()) return;
        openingEnding = true;
        long delay = Math.max(0, 650 - (SystemClock.uptimeMillis() - openingStarted));
        root.postDelayed(() -> {
            if (isDestroyed()) return;
            appView.animate().alpha(1).setDuration(230).start();
            splash.animate().alpha(0).setDuration(230).withEndAction(() -> {
                root.removeView(splash);
                splash = null;
            }).start();
        }, delay);
    }

    private class LocalAssets extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            return !isAssetHost(url) || !"/assets/index.html".equals(url.getPath());
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (!isAssetHost(url) || !"GET".equals(request.getMethod())) return unavailable();
            String path = url.getPath();
            if (path == null || !path.startsWith("/assets/")) return unavailable();
            String asset = path.substring("/assets/".length());
            String mime = mimeType(asset);
            if (mime == null) return unavailable();
            try {
                return new WebResourceResponse(mime, mime.equals("image/png") ? null : "UTF-8",
                        getAssets().open("site/" + asset));
            } catch (IOException ignored) {
                return unavailable();
            }
        }
    }

    private static boolean isAssetHost(Uri url) {
        return "https".equals(url.getScheme()) && HOST.equals(url.getHost()) && url.getPort() == -1;
    }

    private static String mimeType(String name) {
        switch (name) {
            case "index.html": return "text/html";
            case "style.css": return "text/css";
            case "app.js":
            case "qr.js": return "application/javascript";
            case "app.webmanifest": return "application/manifest+json";
            case "icon-192.png":
            case "icon-512.png": return "image/png";
            default: return null;
        }
    }

    private static WebResourceResponse unavailable() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private final class ReceiptCommands {
        @JavascriptInterface
        public void printReceipt(String markup, String paper) {
            if (markup == null || markup.length() > 2_000_000) return;
            runOnUiThread(() -> openPrintDialog(markup, paper));
        }
    }

    private void openPrintDialog(String markup, String paper) {
        if (isDestroyed() || (printJob != null && !printJob.isCompleted()
                && !printJob.isCancelled() && !printJob.isFailed())) return;
        if (printView != null) printView.destroy();
        PrintManager printer = (PrintManager) getSystemService(PRINT_SERVICE);
        if (printer == null) {
            Toast.makeText(this, "Layanan cetak Android tidak tersedia.", Toast.LENGTH_SHORT).show();
            return;
        }
        String size = "58".equals(paper) || "80".equals(paper) ? paper : "a4";
        printView = createWebView(false);
        printView.setWebViewClient(new LocalAssets() {
            private boolean started;

            @Override
            public void onPageFinished(WebView view, String url) {
                if (started || isDestroyed()) return;
                started = true;
                PrintAttributes.Builder attributes = new PrintAttributes.Builder()
                        .setMediaSize(mediaSize(size))
                        .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS);
                PrintDocumentAdapter adapter = view.createPrintDocumentAdapter("Nota");
                printJob = printer.print("Nota", adapter, attributes.build());
            }
        });
        String html = "<!doctype html><html lang=\"id\" data-paper=\"" + size
                + "\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">"
                + "<link rel=\"stylesheet\" href=\"" + ROOT + "style.css\"></head>"
                + "<body><main class=\"shell\">" + markup + "</main></body></html>";
        printView.loadDataWithBaseURL(ROOT, html, "text/html", "UTF-8", null);
    }

    private static PrintAttributes.MediaSize mediaSize(String size) {
        if ("a4".equals(size)) return PrintAttributes.MediaSize.ISO_A4;
        int width = "58".equals(size) ? 2283 : 3150;
        return new PrintAttributes.MediaSize("NOTA_" + size, "Thermal " + size + " mm", width, 7874);
    }

    @Override
    protected void onDestroy() {
        if (printView != null) printView.destroy();
        if (appView != null) {
            appView.removeJavascriptInterface("NotaAndroid");
            root.removeView(appView);
            appView.destroy();
        }
        super.onDestroy();
    }
}
