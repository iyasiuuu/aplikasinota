package id.iyasiuuu.notalunas;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class ReceiptSmoke extends Instrumentation {
    private static final String CUSTOM_DATE = "2025-02-03";
    private static final String DATE_LABEL = "3 Februari 2025";

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            verifyPdf();
            verifyApp();
            result.putString("stream", "NOTA_SMOKE_OK\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            Log.e("NotaSmoke", "Smoke test failed", error);
            result.putString("stream", "NOTA_SMOKE_FAILED " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void verifyPdf() throws Exception {
        String data = "{\"shop\":\"Toko Contoh\",\"address\":\"Jl. Melati\",\"reference\":\"Nota 018\","
                + "\"date\":\"" + DATE_LABEL + "\","
                + "\"payment\":{\"cash\":\"Rp100.000\",\"change\":\"Rp25.000\"},"
                + "\"total\":\"Rp75.000\",\"items\":[{\"name\":\"Beras\",\"detail\":\"1 × Rp75.000\",\"amount\":\"Rp75.000\"}],\"qr\":\"\"}";
        ReceiptPdf.Receipt receipt = new ReceiptPdf.Receipt(data);
        verifyThermal(receipt);
        for (String size : new String[]{"a4", "58", "80"}) {
            File file = File.createTempFile("receipt-", ".pdf", getTargetContext().getCacheDir());
            try {
                try (FileOutputStream output = new FileOutputStream(file)) {
                    ReceiptPdf.forFile(receipt, size).write(output, null, null);
                }
                try (PdfRenderer renderer = new PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))) {
                    require(renderer.getPageCount() == 1, "Wrong PDF page count: " + size);
                    try (PdfRenderer.Page page = renderer.openPage(0)) {
                        int width = "58".equals(size) ? 164 : "80".equals(size) ? 227 : 595;
                        require(Math.abs(page.getWidth() - width) <= 1, "Wrong PDF width: " + size);
                        require("a4".equals(size) ? page.getHeight() > 800 : page.getHeight() < 200,
                                "Wrong PDF height: " + size);
                        Bitmap bitmap = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
                        try {
                            bitmap.eraseColor(Color.WHITE);
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            int ink = 0;
                            for (int y = 0; y < bitmap.getHeight(); y++) {
                                for (int x = 0; x < bitmap.getWidth(); x++) {
                                    if (Color.red(bitmap.getPixel(x, y)) < 120) ink++;
                                }
                            }
                            require(ink > 60, "PDF rendered blank: " + size);
                        } finally {
                            bitmap.recycle();
                        }
                    }
                }
            } finally {
                file.delete();
            }
        }
    }

    private void verifyThermal(ReceiptPdf.Receipt receipt) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ReceiptPdf.forFile(receipt, "58").writeThermal(output);
        byte[] bytes = output.toByteArray();
        require(bytes.length > 16 && bytes[0] == 0x1b && bytes[1] == 0x40
                && bytes[2] == 0x1b && bytes[3] == 0x61 && bytes[4] == 0,
                "Missing ESC/POS reset or left alignment");
        int offset = 5;
        int end = bytes.length - 3;
        boolean hasInk = false;
        while (offset < end) {
            require(end - offset >= 8 && bytes[offset] == 0x1d && bytes[offset + 1] == 0x76
                    && bytes[offset + 2] == 0x30 && bytes[offset + 3] == 0, "Invalid thermal raster header");
            require(bytes[offset + 4] == 48 && bytes[offset + 5] == 0, "Wrong thermal raster width");
            int rows = (bytes[offset + 6] & 0xff) + (bytes[offset + 7] & 0xff) * 256;
            int next = offset + 8 + rows * 48;
            require(rows > 0 && next <= end, "Truncated thermal raster");
            for (int i = offset + 8; i < next; i++) {
                if (bytes[i] != 0) hasInk = true;
            }
            offset = next;
        }
        require(hasInk && bytes[end] == 0x0a && bytes[end + 1] == 0x0a && bytes[end + 2] == 0x0a,
                "Missing thermal ink or paper feed");
    }

    private void verifyApp() throws Exception {
        Intent launch = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity screen = startActivitySync(launch);
        AtomicReference<WebView> view = new AtomicReference<>();
        runOnMainSync(() -> view.set(findWebView(screen.findViewById(android.R.id.content))));
        WebView web = view.get();
        require(web != null, "Missing app WebView");
        long deadline = SystemClock.uptimeMillis() + 20_000;
        while (!"true".equals(eval(web, "typeof window.notaBack === 'function'")) && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(150);
        }
        require("true".equals(eval(web, "typeof window.notaBack === 'function'")), "Offline app did not load");
        require("true".equals(eval(web, "fillDraft({...loadDraft(), date:'" + CUSTOM_DATE + "', customDate:undefined});"
                + "document.getElementById('note-date').value === localDate()")), "An old draft did not get today's date");
        String setCustomDate = "document.getElementById('note-date').value='" + CUSTOM_DATE + "';"
                + "document.getElementById('note-date').dispatchEvent(new Event('input', {bubbles:true}));";
        require("true".equals(eval(web, setCustomDate + "fillDraft(loadDraft());"
                + "document.getElementById('note-date').value === '" + CUSTOM_DATE + "'")),
                "Custom date was lost when reopening the draft");
        require("true".equals(eval(web, "document.getElementById('use-today').click();"
                + "!loadDraft().customDate && document.getElementById('note-date').value === localDate()")),
                "Hari ini did not restore the automatic date");
        require("true".equals(eval(web, "document.getElementById('shop').value='Toko Contoh';"
                + setCustomDate
                + "document.querySelector('.item-name').value='Beras';document.querySelector('.item-price').value='75000';"
                + "document.getElementById('cash').value='100.000';"
                + "document.getElementById('editor').querySelector('button[type=submit]').click();"
                + "!document.getElementById('preview').hidden && !document.getElementById('back').hidden"
                + " && !document.getElementById('save-pdf').hidden"
                + " && !document.getElementById('print-bluetooth').hidden")), "Preview or actions missing");
        require("true".equals(eval(web, "document.getElementById('print-meta').textContent === '" + DATE_LABEL + "'"
                + " && JSON.parse(documentData(currentNote)).date === '" + DATE_LABEL + "'"
                + " && qrPayload(currentNote).includes('Tanggal " + DATE_LABEL + "')")),
                "Custom date missing from the receipt preview, print data, or QR");
        require("true".equals(eval(web, "document.getElementById('print-change').textContent === 'Rp25.000'"
                + " && JSON.parse(documentData(currentNote)).payment.cash === 'Rp100.000'"
                + " && JSON.parse(documentData(currentNote)).payment.change === 'Rp25.000'"
                + " && document.getElementById('qr').getBoundingClientRect().width <= 150")),
                "Receipt payment or compact QR missing");

        require("true".equals(eval(web, "typeof window.NotaAndroid.savePdf === 'function'")),
                "Android save bridge is missing");
        File saved = new File(getTargetContext().getCacheDir(), "saved-smoke.pdf");
        saved.delete();
        IntentFilter documents = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        documents.addCategory(Intent.CATEGORY_OPENABLE);
        documents.addDataType("application/pdf");
        Intent picked = new Intent().setData(Uri.fromFile(saved));
        ActivityMonitor picker = new ActivityMonitor(documents, new ActivityResult(Activity.RESULT_OK, picked), true);
        addMonitor(picker);
        try {
            eval(web, "document.getElementById('save-pdf').click()");
            deadline = SystemClock.uptimeMillis() + 12_000;
            while (picker.getHits() == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            require(picker.getHits() == 1, "Save PDF did not open the Android document picker");
            while (!pdfFinished(saved) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            require(pdfFinished(saved), "Save PDF did not write a complete file");
            try (PdfRenderer renderer = new PdfRenderer(ParcelFileDescriptor.open(saved, ParcelFileDescriptor.MODE_READ_ONLY))) {
                require(renderer.getPageCount() == 1, "Exported PDF could not be opened");
            }
        } finally {
            removeMonitor(picker);
            saved.delete();
        }

        require("true".equals(eval(web, "document.getElementById('back').click();"
                + "!document.getElementById('editor').hidden && document.getElementById('preview').hidden"
                + " && document.getElementById('note-date').value === '" + CUSTOM_DATE + "'")),
                "Back did not return to the editor");
        require("true".equals(eval(web, "document.getElementById('editor').querySelector('button[type=submit]').click();"
                + "document.getElementById('save').click();"
                + "readHistory()[0].date === '" + CUSTOM_DATE + "'"
                + " && readHistory()[0].cash === 100000 && document.getElementById('cash').value === ''"
                + " && document.getElementById('note-date').value === localDate() && !loadDraft().customDate")),
                "Saved receipt or new draft has the wrong date");
        require("true".equals(eval(web, "document.getElementById('history-tab').click();"
                + "document.querySelector('.history-delete').click();"
                + "document.getElementById('delete-note-dialog').open && window.notaBack()"
                + " && !document.getElementById('delete-note-dialog').open && readHistory().length === 1")),
                "Cancel must keep the saved receipt");
        eval(web, "document.querySelector('.history-delete').click();"
                + "document.querySelector('#delete-note-dialog [value=delete]').click();");
        deadline = SystemClock.uptimeMillis() + 5000;
        while (!"true".equals(eval(web, "readHistory().length === 0")) && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(100);
        }
        require("true".equals(eval(web, "readHistory().length === 0"
                + " && !document.getElementById('empty-history').hidden")), "Confirmed deletion did not clear history");
        runOnMainSync(screen::finish);
    }

    private static boolean pdfFinished(File file) throws Exception {
        if (!file.isFile() || file.length() < 30) return false;
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            byte[] end = new byte[16];
            input.seek(input.length() - end.length);
            input.readFully(end);
            return new String(end, StandardCharsets.US_ASCII).contains("%%EOF");
        }
    }

    private String eval(WebView view, String script) throws InterruptedException {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        runOnMainSync(() -> view.evaluateJavascript(script, value -> {
            result.set(value);
            completed.countDown();
        }));
        require(completed.await(5, TimeUnit.SECONDS), "WebView evaluation timed out");
        return result.get();
    }

    private static WebView findWebView(View view) {
        if (view instanceof WebView) return (WebView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView found = findWebView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
