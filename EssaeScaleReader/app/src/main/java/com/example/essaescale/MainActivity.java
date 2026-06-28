package com.example.essaescale;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Minimal app that connects to an Essae DS-252 (Bluetooth Classic / SPP)
 * weighing scale and displays EVERYTHING it receives, as both text and hex.
 *
 * How it works:
 *  1. You pair the scale once in Android's Bluetooth settings (PIN is usually
 *     1234 or 0000).
 *  2. Open this app, tap "Connect", pick the scale from the paired list.
 *  3. Whatever bytes the scale streams are shown live in the log.
 */
public class MainActivity extends AppCompatActivity {

    // Standard Serial Port Profile (SPP) UUID. Bluetooth-to-serial bridges
    // (like the one inside the DS-252) advertise this service.
    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private static final int REQ_PERMS = 1001;

    private BluetoothAdapter adapter;
    private BluetoothSocket socket;
    private Thread readThread;
    private volatile boolean running = false;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView statusView;
    private TextView logView;
    private ScrollView logScroll;
    private CheckBox hexBox;
    private Button connectBtn;

    private final StringBuilder log = new StringBuilder();
    private static final int MAX_LOG_CHARS = 200_000; // keep memory bounded

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusView = findViewById(R.id.statusView);
        logView = findViewById(R.id.logView);
        logScroll = findViewById(R.id.logScroll);
        hexBox = findViewById(R.id.hexBox);
        connectBtn = findViewById(R.id.connectBtn);
        Button clearBtn = findViewById(R.id.clearBtn);
        Button shareBtn = findViewById(R.id.shareBtn);

        logView.setMovementMethod(new ScrollingMovementMethod());

        adapter = BluetoothAdapter.getDefaultAdapter();

        connectBtn.setOnClickListener(v -> {
            if (running) {
                disconnect();
            } else {
                ensurePermissionsThenConnect();
            }
        });

        clearBtn.setOnClickListener(v -> {
            log.setLength(0);
            logView.setText("");
        });

        shareBtn.setOnClickListener(v -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, log.toString());
            startActivity(Intent.createChooser(send, "Share scale log"));
        });

        if (adapter == null) {
            setStatus("This device has no Bluetooth.");
            connectBtn.setEnabled(false);
        }
    }

    // ---------- Permissions ----------

    private String[] neededPermissions() {
        ArrayList<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { // Android 12+
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
            perms.add(Manifest.permission.BLUETOOTH_SCAN);
        } else {
            perms.add(Manifest.permission.BLUETOOTH);
            perms.add(Manifest.permission.BLUETOOTH_ADMIN);
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        return perms.toArray(new String[0]);
    }

    private boolean hasAllPermissions() {
        for (String p : neededPermissions()) {
            if (ContextCompat.checkSelfPermission(this, p)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private void ensurePermissionsThenConnect() {
        if (hasAllPermissions()) {
            chooseDeviceAndConnect();
        } else {
            ActivityCompat.requestPermissions(this, neededPermissions(), REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            if (hasAllPermissions()) {
                chooseDeviceAndConnect();
            } else {
                toast("Bluetooth permission is required to connect.");
            }
        }
    }

    // ---------- Device selection ----------

    private void chooseDeviceAndConnect() {
        if (!adapter.isEnabled()) {
            toast("Please turn on Bluetooth, then tap Connect again.");
            return;
        }

        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (SecurityException e) {
            toast("Missing Bluetooth permission.");
            return;
        }

        if (bonded == null || bonded.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("No paired devices")
                    .setMessage("Pair your scale first:\n\nSettings > Bluetooth > pair the "
                            + "scale (PIN is usually 1234 or 0000), then come back and tap Connect.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        final ArrayList<BluetoothDevice> devices = new ArrayList<>(bonded);
        final String[] names = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice d = devices.get(i);
            String name;
            try {
                name = d.getName();
            } catch (SecurityException e) {
                name = null;
            }
            names[i] = (name == null ? "(unknown)" : name) + "\n" + d.getAddress();
        }

        new AlertDialog.Builder(this)
                .setTitle("Choose your scale")
                .setItems(names, (dialog, which) -> connectTo(devices.get(which)))
                .show();
    }

    // ---------- Connect + read loop ----------

    private void connectTo(final BluetoothDevice device) {
        setStatus("Connecting to " + safeName(device) + " ...");
        connectBtn.setEnabled(false);

        new Thread(() -> {
            BluetoothSocket s = null;
            try {
                adapter.cancelDiscovery(); // discovery slows down connections

                try {
                    s = device.createRfcommSocketToServiceRecord(SPP_UUID);
                    s.connect();
                } catch (Exception primaryFail) {
                    // Fallback used by many cheap serial-Bluetooth modules:
                    // force RFCOMM channel 1 via reflection.
                    safeClose(s);
                    s = fallbackSocket(device);
                    if (s != null) s.connect();
                    else throw primaryFail;
                }

                socket = s;
                final InputStream in = socket.getInputStream();
                running = true;

                ui.post(() -> {
                    setStatus("Connected to " + safeName(device));
                    connectBtn.setText("Disconnect");
                    connectBtn.setEnabled(true);
                });

                byte[] buffer = new byte[1024];
                while (running) {
                    int n = in.read(buffer);
                    if (n < 0) break; // stream closed
                    if (n > 0) {
                        final byte[] chunk = new byte[n];
                        System.arraycopy(buffer, 0, chunk, 0, n);
                        ui.post(() -> appendChunk(chunk));
                    }
                }
            } catch (Exception e) {
                final String msg = e.getMessage();
                ui.post(() -> {
                    setStatus("Connection failed: " + msg);
                    connectBtn.setText("Connect");
                    connectBtn.setEnabled(true);
                });
            } finally {
                running = false;
                safeClose(s);
            }
        }).start();
    }

    private BluetoothSocket fallbackSocket(BluetoothDevice device) {
        try {
            Method m = device.getClass().getMethod(
                    "createRfcommSocket", new Class[]{int.class});
            return (BluetoothSocket) m.invoke(device, 1);
        } catch (Exception e) {
            return null;
        }
    }

    private void disconnect() {
        running = false;
        safeClose(socket);
        socket = null;
        setStatus("Disconnected.");
        connectBtn.setText("Connect");
        connectBtn.setEnabled(true);
    }

    // ---------- Rendering received bytes ----------

    private static final SimpleDateFormat TS =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private void appendChunk(byte[] data) {
        String stamp = TS.format(new Date());
        StringBuilder line = new StringBuilder();
        line.append("[").append(stamp).append("] ");

        if (hexBox.isChecked()) {
            for (byte b : data) {
                line.append(String.format("%02X ", b & 0xFF));
            }
        } else {
            // Decode as text; show non-printable bytes as their escape so
            // nothing is hidden.
            for (byte b : data) {
                int v = b & 0xFF;
                if (v == 13) line.append("\\r");
                else if (v == 10) line.append("\\n\n          ");
                else if (v >= 32 && v < 127) line.append((char) v);
                else line.append(String.format("\\x%02X", v));
            }
        }
        line.append("\n");

        log.append(line);
        if (log.length() > MAX_LOG_CHARS) {
            log.delete(0, log.length() - MAX_LOG_CHARS);
        }
        logView.setText(log.toString());
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ---------- Helpers ----------

    private String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n == null ? d.getAddress() : n;
        } catch (SecurityException e) {
            return d.getAddress();
        }
    }

    private void setStatus(String s) {
        statusView.setText(s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void safeClose(BluetoothSocket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
        safeClose(socket);
    }
}
