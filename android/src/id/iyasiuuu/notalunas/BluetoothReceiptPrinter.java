package id.iyasiuuu.notalunas;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class BluetoothReceiptPrinter {
    private static final int CONNECT_PERMISSION = 402;
    private static final int SCAN_PERMISSION = 403;
    private static final int ENABLE_BLUETOOTH = 404;
    private static final UUID SERIAL_PORT = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");

    private final Activity activity;
    private final BluetoothAdapter bluetooth;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<BluetoothDevice> devices = new ArrayList<>();
    private String receiptJson;
    private AlertDialog picker;
    private ArrayAdapter<String> labels;
    private TextView status;
    private ListView deviceList;
    private boolean receivingDiscovery;
    private boolean scanning;
    private AlertDialog printProgress;
    private PrintTask job;
    private boolean closed;

    BluetoothReceiptPrinter(Activity activity) {
        this.activity = activity;
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        bluetooth = manager == null ? null : manager.getAdapter();
    }

    void open(String json) {
        if (closed || activity.isFinishing() || receiptJson != null || job != null) return;
        if (bluetooth == null) {
            show("Bluetooth tidak tersedia di HP ini.");
            return;
        }
        receiptJson = json;
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            activity.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, CONNECT_PERMISSION);
        } else {
            enableOrChoose();
        }
    }

    private void enableOrChoose() {
        try {
            if (bluetooth.isEnabled()) choosePrinter();
            else activity.startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BLUETOOTH);
        } catch (ActivityNotFoundException | SecurityException e) {
            abandon("Nyalakan Bluetooth dari pengaturan HP, lalu coba lagi.");
        }
    }

    void onPermissionsResult(int request) {
        if (closed || receiptJson == null) return;
        if (request == CONNECT_PERMISSION) {
            if (granted(Manifest.permission.BLUETOOTH_CONNECT)) enableOrChoose();
            else abandon("Izinkan Perangkat sekitar untuk mencetak lewat Bluetooth.");
        } else if (request == SCAN_PERMISSION && picker != null) {
            if (granted(discoveryPermission())) startSearch();
            else status.setText("Izinkan pencarian Bluetooth atau pilih printer yang sudah dipasangkan.");
        }
    }

    void onActivityResult(int request, int result) {
        if (request != ENABLE_BLUETOOTH || closed || receiptJson == null) return;
        if (result == Activity.RESULT_OK) choosePrinter();
        else abandon("Nyalakan Bluetooth untuk memilih printer.");
    }

    private void choosePrinter() {
        try {
            devices.clear();
            for (BluetoothDevice device : bluetooth.getBondedDevices()) {
                if (device.getType() != BluetoothDevice.DEVICE_TYPE_LE) devices.add(device);
            }
            devices.sort(Comparator.comparing(this::name, String.CASE_INSENSITIVE_ORDER));
        } catch (SecurityException e) {
            abandon("Izin Bluetooth diperlukan. Coba lagi setelah memberi izin.");
            return;
        }

        status = new TextView(activity);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        status.setPadding(padding, padding / 2, padding, padding / 2);
        deviceList = new ListView(activity);
        labels = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        deviceList.setAdapter(labels);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(status);
        content.addView(deviceList);
        refreshList();
        status.setText(devices.isEmpty() ? "Belum ada printer yang dipasangkan. Ketuk Cari printer."
                : "Pilih printer untuk mengirim nota 58 mm, atau cari printer lain.");

        picker = new AlertDialog.Builder(activity)
                .setTitle("Pilih printer Bluetooth")
                .setView(content)
                .setNegativeButton("Tutup", null)
                .setNeutralButton("Cari printer", null)
                .create();
        picker.setOnShowListener(dialog -> picker.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(view -> search()));
        picker.setOnDismissListener(dialog -> {
            stopSearch();
            picker = null;
            receiptJson = null;
        });
        deviceList.setOnItemClickListener((parent, view, position, id) -> {
            String json = receiptJson;
            BluetoothDevice device = devices.get(position);
            stopSearch();
            picker.dismiss();
            send(device, json);
        });
        picker.show();
    }

    private String name(BluetoothDevice device) {
        String name = device.getName();
        return name == null || name.trim().isEmpty() ? device.getAddress() : name;
    }

    private void refreshList() {
        labels.clear();
        for (BluetoothDevice device : devices) {
            String label = name(device);
            if (!label.equals(device.getAddress())) label += "\n" + device.getAddress();
            labels.add(label);
        }
        deviceList.setVisibility(devices.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private String discoveryPermission() {
        return Build.VERSION.SDK_INT >= 31 ? Manifest.permission.BLUETOOTH_SCAN
                : Manifest.permission.ACCESS_FINE_LOCATION;
    }

    private void search() {
        if (scanning) return;
        String permission = discoveryPermission();
        if (!granted(permission)) {
            activity.requestPermissions(new String[]{permission}, SCAN_PERMISSION);
        } else {
            startSearch();
        }
    }

    private final BroadcastReceiver discovery = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent event) {
            if (picker == null || !scanning) return;
            if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(event.getAction())) {
                scanning = false;
                stopSearch();
                status.setText(devices.isEmpty()
                        ? "Printer belum ditemukan. Pastikan printer menyala dan dekat dengan HP."
                        : "Pilih printer untuk mencetak nota.");
                return;
            }
            BluetoothDevice device = Build.VERSION.SDK_INT >= 33
                    ? event.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                    : event.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            try {
                if (device != null && device.getType() != BluetoothDevice.DEVICE_TYPE_LE
                        && !devices.contains(device)) {
                    devices.add(device);
                    refreshList();
                }
            } catch (SecurityException e) {
                stopSearch();
                status.setText("Izinkan Perangkat sekitar untuk mencari printer.");
            }
        }
    };

    private void startSearch() {
        if (scanning) return;
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(discovery, filter, Context.RECEIVER_EXPORTED);
            else activity.registerReceiver(discovery, filter);
            receivingDiscovery = true;
            scanning = bluetooth.startDiscovery();
        } catch (SecurityException ignored) {
            scanning = false;
        }
        if (scanning) {
            status.setText("Mencari perangkat Bluetooth di sekitar…");
            picker.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        } else {
            stopSearch();
            status.setText(Build.VERSION.SDK_INT >= 31
                    ? "Pencarian gagal dimulai. Cek Bluetooth dan izin Perangkat sekitar."
                    : "Pencarian gagal dimulai. Cek Bluetooth dan nyalakan Lokasi di pengaturan HP.");
        }
    }

    private void stopSearch() {
        if (receivingDiscovery) {
            activity.unregisterReceiver(discovery);
            receivingDiscovery = false;
        }
        if (scanning) {
            try {
                bluetooth.cancelDiscovery();
            } catch (SecurityException ignored) {
                // The permission can be revoked while a scan is running.
            }
            scanning = false;
        }
        if (picker != null && picker.getButton(AlertDialog.BUTTON_NEUTRAL) != null) {
            picker.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
        }
    }

    private void send(BluetoothDevice device, String json) {
        PrintTask task = new PrintTask();
        job = task;
        printProgress = new AlertDialog.Builder(activity)
                .setTitle("Cetak Bluetooth")
                .setMessage("Menghubungkan ke printer…")
                .setCancelable(false)
                .setNegativeButton("Batal", (dialog, which) -> {
                    task.cancel();
                    finish(task, task.sending ? "Dibatalkan. Cek apakah nota tercetak sebagian." : "Cetak dibatalkan.");
                })
                .show();
        worker.execute(() -> {
            String result;
            try {
                ReceiptPdf receipt = ReceiptPdf.forFile(new ReceiptPdf.Receipt(json), "58");
                try (BluetoothSocket socket = connect(device, task)) {
                    OutputStream output = socket.getOutputStream();
                    task.sending = true;
                    activity.runOnUiThread(() -> {
                        if (job == task) printProgress.setMessage("Mengirim nota ke printer…");
                    });
                    receipt.writeThermal(output);
                }
                result = "Nota dikirim ke printer.";
            } catch (JSONException | IllegalArgumentException e) {
                result = "Data nota tidak bisa dicetak. Buka ulang pratinjau lalu coba lagi.";
            } catch (IOException | SecurityException e) {
                result = task.sending ? "Pengiriman terputus. Cek hasil cetak sebelum mencoba lagi."
                        : "Gagal terhubung. Pastikan printer menyala dan tutup aplikasi cetak lain.";
            }
            String message = result;
            activity.runOnUiThread(() -> finish(task, message));
        });
    }

    private BluetoothSocket connect(BluetoothDevice device, PrintTask task) throws IOException {
        try {
            return connect(device.createRfcommSocketToServiceRecord(SERIAL_PORT), task);
        } catch (IOException e) {
            if (task.isCancelled()) throw e;
            return connect(device.createInsecureRfcommSocketToServiceRecord(SERIAL_PORT), task);
        }
    }

    private BluetoothSocket connect(BluetoothSocket socket, PrintTask task) throws IOException {
        try {
            task.attach(socket);
            socket.connect();
            return socket;
        } catch (IOException | SecurityException e) {
            closeSocket(socket);
            throw e;
        }
    }

    private void finish(PrintTask task, String message) {
        if (job != task) return;
        job = null;
        printProgress.dismiss();
        printProgress = null;
        show(message);
    }

    private void abandon(String message) {
        receiptJson = null;
        show(message);
    }

    private void show(String message) {
        if (!closed && !activity.isFinishing()) Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    void close() {
        closed = true;
        stopSearch();
        if (picker != null) picker.dismiss();
        if (job != null) {
            job.cancel();
            finish(job, "");
        }
        worker.shutdownNow();
    }

    private static void closeSocket(BluetoothSocket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Closing is best effort after cancellation or failure.
        }
    }

    private static final class PrintTask {
        private BluetoothSocket socket;
        private boolean cancelled;
        private volatile boolean sending;

        synchronized void attach(BluetoothSocket value) throws IOException {
            if (cancelled) throw new IOException("Print cancelled");
            socket = value;
        }

        synchronized boolean isCancelled() {
            return cancelled;
        }

        void cancel() {
            BluetoothSocket active;
            synchronized (this) {
                cancelled = true;
                active = socket;
            }
            if (active != null) closeSocket(active);
        }
    }
}
