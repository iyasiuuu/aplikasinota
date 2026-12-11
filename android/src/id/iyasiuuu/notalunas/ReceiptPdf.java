package id.iyasiuuu.notalunas;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.os.CancellationSignal;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class ReceiptPdf {
    private static final String PNG = "data:image/png;base64,";
    private static final Layout.Alignment LEFT = Layout.Alignment.ALIGN_NORMAL;
    private static final Layout.Alignment CENTER = Layout.Alignment.ALIGN_CENTER;
    private static final Layout.Alignment RIGHT = Layout.Alignment.ALIGN_OPPOSITE;
    private static final Typeface RECEIPT_FONT = Typeface.create("monospace", Typeface.NORMAL);
    private static final Typeface RECEIPT_BOLD = Typeface.create(RECEIPT_FONT, Typeface.BOLD);

    static final class Receipt {
        final String shop;
        final String address;
        final String reference;
        final String date;
        final String total;
        final String cash;
        final String change;
        final JSONArray items;
        final Bitmap qr;
        final int qrModules;

        Receipt(String json) throws JSONException {
            if (json == null || json.length() > 2_000_000) throw new JSONException("Invalid receipt size");
            JSONObject data = new JSONObject(json);
            shop = data.getString("shop");
            address = data.getString("address");
            reference = data.getString("reference");
            date = data.optString("date");
            total = data.getString("total");
            items = data.getJSONArray("items");
            JSONObject payment = data.optJSONObject("payment");
            cash = payment == null ? "" : payment.optString("cash");
            change = payment == null ? "" : payment.optString("change");
            qrModules = data.optInt("qrModules");

            String image = data.optString("qr");
            if (image.isEmpty()) {
                qr = null;
            } else {
                if (!image.startsWith(PNG)) throw new JSONException("Invalid QR image");
                byte[] bytes = Base64.decode(image.substring(PNG.length()), Base64.DEFAULT);
                qr = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (qr == null) throw new JSONException("Unreadable QR image");
            }
        }
    }

    private interface Drawing {
        void draw(Canvas canvas);
    }

    private static final class Block {
        final int height;
        final Drawing drawing;

        Block(int height, Drawing drawing) {
            this.height = height;
            this.drawing = drawing;
        }
    }

    private static final class Page {
        final List<Block> blocks = new ArrayList<>();
        int used;
    }

    private final int pageWidth;
    private final int pageHeight;
    private final int x;
    private final int top;
    private final int bottom;
    private final int width;
    private final boolean compact;
    private final List<Page> pages = new ArrayList<>();

    private ReceiptPdf(Receipt receipt, String paper, PrintAttributes attributes, boolean compact)
            throws JSONException {
        PrintAttributes.MediaSize media = attributes.getMediaSize();
        PrintAttributes.Margins margins = attributes.getMinMargins();
        if (media == null) media = defaults(paper).getMediaSize();
        if (margins == null) margins = PrintAttributes.Margins.NO_MARGINS;
        pageWidth = points(media.getWidthMils());
        pageHeight = points(media.getHeightMils());
        boolean thermal = !"a4".equals(paper);
        int padding = thermal ? mm(3) : mm(6);
        int left = Math.max(padding, points(margins.getLeftMils()));
        int right = Math.max(padding, points(margins.getRightMils()));
        top = Math.max(padding, points(margins.getTopMils()));
        bottom = Math.max(padding, points(margins.getBottomMils()));
        int room = pageWidth - left - right;
        width = Math.min(room, mm("58".equals(paper) ? 48 : thermal ? 72 : 180));
        if (width < mm(30) || pageHeight - top - bottom < mm(45)) {
            throw new IllegalArgumentException("Paper is too small");
        }
        x = left + (room - width) / 2;
        this.compact = compact;
        layout(receipt);
    }

    static PrintAttributes defaults(String paper) {
        PrintAttributes.MediaSize media = PrintAttributes.MediaSize.ISO_A4;
        if ("58".equals(paper) || "80".equals(paper)) {
            media = new PrintAttributes.MediaSize("NOTA_" + paper, "Thermal " + paper + " mm",
                    "58".equals(paper) ? 2283 : 3150, 7874);
        }
        return new PrintAttributes.Builder().setMediaSize(media)
                .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build();
    }

    static ReceiptPdf forPrint(Receipt receipt, String paper, PrintAttributes attrs) throws JSONException {
        return new ReceiptPdf(receipt, paper, attrs, false);
    }

    static ReceiptPdf forFile(Receipt receipt, String paper) throws JSONException {
        return new ReceiptPdf(receipt, paper, defaults(paper), !"a4".equals(paper));
    }

    int pageCount() {
        return pages.size();
    }

    void write(OutputStream output, PageRange[] ranges, CancellationSignal cancellation) throws IOException {
        PdfDocument document = new PdfDocument();
        try {
            for (int i = 0; i < pages.size(); i++) {
                if (cancellation != null) cancellation.throwIfCanceled();
                if (!requested(i, ranges)) continue;
                Page page = pages.get(i);
                int height = compact ? Math.min(pageHeight, top + page.used + bottom) : pageHeight;
                PdfDocument.Page pdfPage = document.startPage(new PdfDocument.PageInfo.Builder(pageWidth, height, i + 1).create());
                try {
                    Canvas canvas = pdfPage.getCanvas();
                    canvas.translate(x, top);
                    drawBlocks(canvas, page.blocks);
                } finally {
                    document.finishPage(pdfPage);
                }
            }
            if (cancellation != null) cancellation.throwIfCanceled();
            document.writeTo(output);
        } finally {
            document.close();
        }
    }

    void writeThermal(OutputStream output) throws IOException {
        // Render the 58 mm layout directly at print-head resolution, a stripe at a time.
        int rowBytes = 48;
        int pixelWidth = rowBytes * 8;
        int stripeHeight = 48;
        float scale = (pixelWidth - 16f) / width;
        int[] pixels = new int[pixelWidth * stripeHeight];
        byte[] stripe = new byte[8 + rowBytes * stripeHeight];
        stripe[0] = 0x1d;
        stripe[1] = 0x76;
        stripe[2] = 0x30;
        stripe[4] = (byte) rowBytes;
        Bitmap bitmap = Bitmap.createBitmap(pixelWidth, stripeHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        try {
            // Reset and use a fixed left origin for all full-width raster stripes.
            output.write(new byte[]{0x1b, 0x40, 0x1b, 0x61, 0x00});
            for (Page page : pages) {
                int pixelHeight = (int) Math.ceil((page.used + mm(2)) * scale);
                for (int offset = 0; offset < pixelHeight; offset += stripeHeight) {
                    int rows = Math.min(stripeHeight, pixelHeight - offset);
                    bitmap.eraseColor(Color.WHITE);
                    canvas.save();
                    canvas.translate(8, -offset);
                    canvas.scale(scale, scale);
                    drawBlocks(canvas, page.blocks);
                    canvas.restore();
                    bitmap.getPixels(pixels, 0, pixelWidth, 0, 0, pixelWidth, rows);

                    // ESC/POS GS v 0 expects packed pixels, with the leftmost dot in the high bit.
                    int length = 8 + rowBytes * rows;
                    stripe[6] = (byte) rows;
                    Arrays.fill(stripe, 8, length, (byte) 0);
                    for (int i = 0; i < pixelWidth * rows; i++) {
                        if (Color.red(pixels[i]) < 160) stripe[8 + i / 8] |= 0x80 >> (i % 8);
                    }
                    output.write(stripe, 0, length);
                }
            }
            output.write(new byte[]{0x0a, 0x0a, 0x0a});
            output.flush();
        } finally {
            bitmap.recycle();
        }
    }

    private static void drawBlocks(Canvas canvas, List<Block> blocks) {
        for (Block block : blocks) {
            block.drawing.draw(canvas);
            canvas.translate(0, block.height);
        }
    }

    private static boolean requested(int page, PageRange[] ranges) {
        if (ranges == null) return true;
        for (PageRange range : ranges) {
            if (page >= range.getStart() && page <= range.getEnd()) return true;
        }
        return false;
    }

    private void layout(Receipt receipt) throws JSONException {
        pages.add(new Page());
        List<StaticLayout> header = new ArrayList<>();
        header.add(text(receipt.shop.toUpperCase(Locale.ROOT), width, 13, true, CENTER));
        if (!receipt.address.isEmpty()) header.add(text(receipt.address, width, 9, false, CENTER));
        if (!receipt.reference.isEmpty()) header.add(text(receipt.reference, width, 9, false, CENTER));
        if (!receipt.date.isEmpty()) header.add(text(receipt.date, width, 9, false, CENTER));
        header.add(text("NOTA LUNAS", width, 9, true, CENTER));
        Block titles = columns("BARANG", "", "SUBTOTAL", 8, true);
        add(new Block(height(header) + mm(4) + titles.height, canvas -> {
            int y = 0;
            for (StaticLayout line : header) {
                draw(canvas, line, 0, y);
                y += line.getHeight();
            }
            y += mm(2);
            rule(canvas, y);
            canvas.save();
            canvas.translate(0, y + mm(1));
            titles.drawing.draw(canvas);
            canvas.restore();
            rule(canvas, y + titles.height + mm(1));
        }));

        for (int i = 0; i < receipt.items.length(); i++) {
            JSONObject item = receipt.items.getJSONObject(i);
            add(columns(item.getString("name"), item.getString("detail"), item.getString("amount"), 9, false));
        }

        List<Block> summary = new ArrayList<>();
        summary.add(columns("TOTAL", "", receipt.total, 11, true));
        if (!receipt.cash.isEmpty() && !receipt.change.isEmpty()) {
            summary.add(columns("Tunai", "", receipt.cash, 9, false));
            summary.add(columns("Kembalian", "", receipt.change, 9, true));
        }
        int summaryHeight = summary.stream().mapToInt(block -> block.height).sum();
        int remaining = pageHeight - top - bottom - summaryHeight - mm(5);
        int compactQr = Math.max(mm(23), Math.min(mm(36), Math.round(receipt.qrModules * .36f * 72 / 25.4f)));
        int qrSize = receipt.qr == null ? 0 : Math.max(0, Math.min(Math.min(width, compactQr), remaining));
        add(new Block(mm(3) + summaryHeight + (qrSize > 0 ? mm(2) + qrSize : 0), canvas -> {
            rule(canvas, 0);
            canvas.save();
            canvas.translate(0, mm(1));
            drawBlocks(canvas, summary);
            if (qrSize > 0) {
                rule(canvas, 0);
                float left = (width - qrSize) / 2f;
                int qrTop = mm(1);
                Paint qrPaint = new Paint();
                qrPaint.setFilterBitmap(false);
                canvas.drawBitmap(receipt.qr, null,
                        new RectF(left, qrTop, left + qrSize, qrTop + qrSize), qrPaint);
            }
            canvas.restore();
        }));
    }

    private Block columns(String name, String detail, String amount, int size, boolean bold) {
        int gap = mm(2);
        TextPaint amountPaint = paint(size, bold);
        int maxPriceWidth = width * 2 / 3;
        float textWidth = amountPaint.measureText(amount);
        if (textWidth > maxPriceWidth) {
            amountPaint.setTextSize(size * (maxPriceWidth - 1) / textWidth);
        }
        int priceWidth = Math.max(1, (int) Math.ceil(amountPaint.measureText(amount)));
        int nameWidth = width - priceWidth - gap;
        StaticLayout price = text(amount, priceWidth, amountPaint, RIGHT);
        StaticLayout label = text(name, nameWidth, size, bold, LEFT);
        StaticLayout description = detail.isEmpty() ? null : text(detail, width, 8, false, LEFT);
        int firstLine = Math.max(price.getHeight(), label.getHeight());
        int height = firstLine + (description == null ? 0 : description.getHeight());
        return new Block(height + mm(1), canvas -> {
            draw(canvas, label, 0, 0);
            if (description != null) draw(canvas, description, 0, firstLine);
            draw(canvas, price, width - priceWidth, 0);
        });
    }

    private void add(Block block) {
        if (block.height > pageHeight - top - bottom) throw new IllegalArgumentException("Content does not fit");
        Page page = pages.get(pages.size() - 1);
        if (!page.blocks.isEmpty() && page.used + block.height > pageHeight - top - bottom) {
            page = new Page();
            pages.add(page);
        }
        page.blocks.add(block);
        page.used += block.height;
    }

    private void rule(Canvas canvas, int y) {
        Paint line = new Paint();
        line.setStrokeWidth(.5f);
        line.setColor(Color.BLACK);
        canvas.drawLine(0, y, width, y, line);
    }

    private static int height(List<StaticLayout> lines) {
        int height = 0;
        for (StaticLayout line : lines) height += line.getHeight();
        return height;
    }

    private static TextPaint paint(int size, boolean bold) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(size);
        paint.setTypeface(bold ? RECEIPT_BOLD : RECEIPT_FONT);
        return paint;
    }

    private static StaticLayout text(String value, int width, int size, boolean bold, Layout.Alignment alignment) {
        return text(value, width, paint(size, bold), alignment);
    }

    private static StaticLayout text(String value, int width, TextPaint paint, Layout.Alignment alignment) {
        return StaticLayout.Builder.obtain(value, 0, value.length(), paint, width)
                .setAlignment(alignment).setTextDirection(TextDirectionHeuristics.LTR).setIncludePad(false).build();
    }

    private static void draw(Canvas canvas, StaticLayout layout, int x, int y) {
        canvas.save();
        canvas.translate(x, y);
        layout.draw(canvas);
        canvas.restore();
    }

    private static int points(int mils) {
        return Math.round(mils * .072f);
    }

    private static int mm(int millimeters) {
        return Math.round(millimeters * 72 / 25.4f);
    }
}
