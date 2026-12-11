package id.iyasiuuu.notalunas;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintJob;
import android.print.PrintManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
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
import android.window.OnBackInvokedDispatcher;

import org.json.JSONException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ROOT = "https://" + HOST + "/assets/";
    private static final String INDEX = ROOT + "index.html";
    private static final int GREEN = 0xff183c2d;
    private static final int INK = 0xffe6f3e9;
    private static final int CREATE_PDF = 401;
    private static final ExecutorService DOCUMENT_IO = Executors.newSingleThreadExecutor();

    private FrameLayout root;
    private View splash;
    private WebView appView;
    private BluetoothReceiptPrinter bluetoothPrinter;
    private PrintJob printJob;
    private File pendingPdf;
    private boolean preparingPdf;
    private long openingStarted;
    private boolean openingEnding;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setBackgroundColor(GREEN);
        setContentView(root);
        bluetoothPrinter = new BluetoothReceiptPrinter(this);

        if (state != null && state.getString("pendingPdf") != null) {
            pendingPdf = new File(getCacheDir(), state.getString("pendingPdf"));
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
        }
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
        appView = createWebView();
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
        root.postDelayed(this::endOpening, 3500);
        appView.loadUrl(INDEX);
    }

    private WebView createWebView() {
        WebView webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setTextZoom(100);
        settings.setUseWideViewPort(true);
        webView.setWebViewClient(new LocalAssets());
        return webView;
    }

    private View createOpening() {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff21523b, GREEN, 0xff0e271c}));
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
        logo.setElevation(dp(8));
        LinearLayout.LayoutParams logoSize = new LinearLayout.LayoutParams(dp(104), dp(104));
        logoSize.bottomMargin = dp(18);
        stack.addView(logo, logoSize);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(26);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        stack.addView(title, new LinearLayout.LayoutParams(-1, -2));

        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setContentDescription("Memuat aplikasi");
        progress.setIndeterminateTintList(ColorStateList.valueOf(INK));
        LinearLayout.LayoutParams progressSize = new LinearLayout.LayoutParams(dp(104), dp(8));
        progressSize.topMargin = dp(23);
        stack.addView(progress, progressSize);

        stack.setAlpha(0);
        stack.setTranslationY(dp(16));
        logo.setScaleX(.86f);
        logo.setScaleY(.86f);
        stack.animate().alpha(1).translationY(0).setDuration(450)
                .setInterpolator(new DecelerateInterpolator()).start();
        logo.animate().scaleX(1).scaleY(1).setDuration(550)
                .setInterpolator(new DecelerateInterpolator()).start();
        return panel;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private void endOpening() {
        if (openingEnding || splash == null || isDestroyed()) return;
        openingEnding = true;
        long delay = Math.max(0, 850 - (SystemClock.uptimeMillis() - openingStarted));
        root.postDelayed(() -> {
            if (isDestroyed()) return;
            appView.animate().alpha(1).setDuration(280).start();
            splash.animate().alpha(0).scaleX(1.025f).scaleY(1.025f).setDuration(300).withEndAction(() -> {
                root.removeView(splash);
                splash = null;
            }).start();
        }, delay);
    }

    @Override
    public void onBackPressed() {
        navigateBack();
    }

    private void navigateBack() {
        appView.evaluateJavascript("typeof window.notaBack === 'function' && window.notaBack()", result -> {
            if (!"true".equals(result) && !isDestroyed()) finish();
        });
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
        public void printReceipt(String json, String paper) {
            handleReceipt(json, paper, false);
        }

        @JavascriptInterface
        public void savePdf(String json, String paper) {
            handleReceipt(json, paper, true);
        }

        @JavascriptInterface
        public void printBluetooth(String json) {
            runOnUiThread(() -> bluetoothPrinter.open(json));
        }
    }

    private void handleReceipt(String json, String paper, boolean save) {
        String size = "58".equals(paper) || "80".equals(paper) ? paper : "a4";
        try {
            ReceiptPdf.Receipt receipt = new ReceiptPdf.Receipt(json);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (save) preparePdf(receipt, size);
                else openPrintDialog(receipt, size);
            });
        } catch (JSONException | IllegalArgumentException e) {
            showMessage("Data nota tidak bisa dibaca. Buka ulang pratinjau lalu coba lagi.");
        }
    }

    private void openPrintDialog(ReceiptPdf.Receipt receipt, String paper) {
        if (isDestroyed() || (printJob != null && !printJob.isCompleted()
                && !printJob.isCancelled() && !printJob.isFailed())) return;
        PrintManager printer = (PrintManager) getSystemService(PRINT_SERVICE);
        if (printer == null) {
            Toast.makeText(this, "Layanan cetak Android tidak tersedia.", Toast.LENGTH_SHORT).show();
            return;
        }
        printJob = printer.print("Nota", new PrintDocumentAdapter() {
            private ReceiptPdf document;
            @Override
            public void onLayout(PrintAttributes oldAttrs, PrintAttributes newAttrs,
                    CancellationSignal signal, LayoutResultCallback callback, Bundle extras) {
                if (signal.isCanceled()) {
                    callback.onLayoutCancelled();
                    return;
                }
                try {
                    document = ReceiptPdf.forPrint(receipt, paper, newAttrs);
                    PrintDocumentInfo info = new PrintDocumentInfo.Builder("Nota.pdf")
                            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                            .setPageCount(document.pageCount()).build();
                    callback.onLayoutFinished(info, !newAttrs.equals(oldAttrs));
                } catch (JSONException | IllegalArgumentException e) {
                    callback.onLayoutFailed("Ukuran kertas tidak cocok untuk nota.");
                }
            }

            @Override
            public void onWrite(PageRange[] ranges, ParcelFileDescriptor destination,
                    CancellationSignal signal, WriteResultCallback callback) {
                ReceiptPdf content = document;
                ArrayList<PageRange> selected = new ArrayList<>();
                for (PageRange range : ranges) {
                    int last = Math.min(range.getEnd(), content.pageCount() - 1);
                    if (last >= range.getStart()) selected.add(new PageRange(range.getStart(), last));
                }
                PageRange[] result = selected.toArray(new PageRange[0]);
                DOCUMENT_IO.execute(() -> {
                    try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                        if (result.length == 0) throw new IOException("No requested pages");
                        content.write(output, result, signal);
                    } catch (OperationCanceledException e) {
                        callback.onWriteCancelled();
                        return;
                    } catch (IOException | IllegalStateException e) {
                        callback.onWriteFailed("PDF untuk cetak tidak bisa dibuat.");
                        return;
                    }
                    if (signal.isCanceled()) callback.onWriteCancelled();
                    else callback.onWriteFinished(result);
                });
            }
        }, ReceiptPdf.defaults(paper));
    }

    private void preparePdf(ReceiptPdf.Receipt receipt, String paper) {
        if (preparingPdf || pendingPdf != null) return;
        preparingPdf = true;
        DOCUMENT_IO.execute(() -> {
            File pdf = null;
            try {
                pdf = File.createTempFile("nota-", ".pdf", getCacheDir());
                try (OutputStream output = new FileOutputStream(pdf)) {
                    ReceiptPdf.forFile(receipt, paper).write(output, null, null);
                }
                File completed = pdf;
                runOnUiThread(() -> selectPdfDestination(completed));
            } catch (IOException | JSONException | IllegalArgumentException e) {
                if (pdf != null) pdf.delete();
                runOnUiThread(() -> {
                    preparingPdf = false;
                    showMessage("PDF belum bisa dibuat. Coba lagi.");
                });
            }
        });
    }

    private void selectPdfDestination(File pdf) {
        preparingPdf = false;
        if (isFinishing() || isDestroyed()) {
            pdf.delete();
            return;
        }
        pendingPdf = pdf;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf")
                .putExtra(Intent.EXTRA_TITLE, "Nota.pdf");
        try {
            startActivityForResult(picker, CREATE_PDF);
        } catch (ActivityNotFoundException e) {
            pendingPdf = null;
            pdf.delete();
            showMessage("Pemilih folder Android tidak tersedia.");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (pendingPdf != null) state.putString("pendingPdf", pendingPdf.getName());
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        bluetoothPrinter.onActivityResult(request, result);
        if (request != CREATE_PDF || pendingPdf == null) return;
        File pdf = pendingPdf;
        pendingPdf = null;
        Uri destination = result == RESULT_OK && data != null ? data.getData() : null;
        if (destination == null) {
            pdf.delete();
            return;
        }
        DOCUMENT_IO.execute(() -> {
            try (FileInputStream input = new FileInputStream(pdf);
                 OutputStream output = getContentResolver().openOutputStream(destination)) {
                if (output == null) throw new IOException("No output stream");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                showMessage("PDF tersimpan.");
            } catch (IOException | SecurityException e) {
                showMessage("PDF belum tersimpan. Pilih folder lain dan coba lagi.");
            } finally {
                pdf.delete();
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        bluetoothPrinter.onPermissionsResult(request);
    }

    private void showMessage(String message) {
        runOnUiThread(() -> {
            if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onDestroy() {
        bluetoothPrinter.close();
        if (appView != null) {
            appView.removeJavascriptInterface("NotaAndroid");
            root.removeView(appView);
            appView.destroy();
        }
        super.onDestroy();
    }
}
