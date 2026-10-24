package com.eduprime.arduinobt.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bluetooth service supporting:
 *  - Classic SPP (HC-05, HC-06, standard Arduino BT shields)
 *  - BLE Serial (HM-10, ESP32 BLE UART, other 0xFFE0 UART services)
 */
public class BluetoothService {

    private static final String TAG = "BluetoothService";

    // Classic SPP UUID
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    // HM-10 / BLE UART service + characteristic UUIDs
    private static final UUID BLE_SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID BLE_CHAR_UUID    = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    // Nordic UART service (ESP32 BLE)
    private static final UUID NUS_SERVICE_UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID NUS_RX_UUID      = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID NUS_TX_UUID      = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CLIENT_CHAR_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public enum ConnectionType { CLASSIC, BLE_HM10, BLE_ESP32 }

    public interface OnConnectCallback {
        void onConnected();
        void onConnectionFailed(String reason);
    }

    private static BluetoothService instance;

    // Classic BT
    private BluetoothSocket socket;
    private OutputStream outputStream;
    private InputStream inputStream;
    private Thread readThread;

    // BLE
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic bleWriteChar;
    private ConnectionType connectionType = ConnectionType.CLASSIC;

    // BLE writes are async GATT ops — back-to-back writeCharacteristic() calls without
    // waiting for the prior onCharacteristicWrite callback can silently drop on some
    // stacks, so we queue them and drain one at a time from the callback.
    private final Queue<byte[]> bleWriteQueue = new ArrayDeque<>();
    private boolean bleWriteInFlight = false;

    private final List<OnDataListener> listeners = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    // Classic SPP writes can block on a stalled link; keep them off the UI thread.
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    private Context appContext;
    private OnConnectCallback pendingConnectCallback;

    // Line ending appended to every send() command. Configurable in Settings
    // ("" = none, "\n" = LF, "\r\n" = CRLF). Defaults to LF for backward compat.
    private String lineEnding = "\n";

    private BluetoothService() {}

    /** Device name that never throws when BLUETOOTH_CONNECT is denied (Android 12+). */
    public static String nameOf(BluetoothDevice device) {
        try {
            String n = device == null ? null : device.getName();
            return n != null ? n : "Unknown device";
        } catch (SecurityException e) {
            return "Unknown device";
        }
    }

    public static BluetoothService getInstance() {
        if (instance == null) instance = new BluetoothService();
        return instance;
    }

    public interface OnDataListener {
        void onDataReceived(String data);
        void onConnectionLost();
        void onDataSent(String cmd);
    }

    /**
     * Detect device type, connect, and notify callback when truly ready.
     * Classic: callback fires after socket.connect() succeeds.
     * BLE: callback fires after GATT services are discovered and UART char found.
     */
    @SuppressWarnings("MissingPermission")
    public void connect(BluetoothDevice device, Context context, OnConnectCallback callback) {
        if (socket != null && socket.isConnected()) disconnect();
        appContext = context.getApplicationContext();
        if (pendingConnectCallback != null) {
            OnConnectCallback superseded = pendingConnectCallback;
            pendingConnectCallback = null;
            superseded.onConnectionFailed("Connection attempt superseded");
        }
        pendingConnectCallback = callback;
        lineEnding = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getString("line_ending", "\n");

        if (device.getType() == BluetoothDevice.DEVICE_TYPE_LE) {
            connectBle(device);
        } else {
            new Thread(() -> {
                try {
                    connectClassic(device);
                    mainHandler.post(this::fireConnected);
                } catch (IOException | SecurityException e) {
                    mainHandler.post(() -> fireFailed(e.getMessage()));
                }
            }).start();
        }
    }

    private void fireConnected() {
        OnConnectCallback cb = pendingConnectCallback;
        pendingConnectCallback = null;
        if (cb != null) cb.onConnected();
    }

    private void fireFailed(String reason) {
        OnConnectCallback cb = pendingConnectCallback;
        pendingConnectCallback = null;
        if (cb != null) cb.onConnectionFailed(reason);
    }

    /** Legacy connect — keeps backward compat with existing callers (Classic SPP). */
    public void connect(BluetoothDevice device) throws IOException {
        connectClassic(device);
    }

    @SuppressWarnings("MissingPermission")
    private void connectClassic(BluetoothDevice device) throws IOException {
        connectionType = ConnectionType.CLASSIC;
        // An active discovery scan makes connect() slow and flaky.
        try { android.bluetooth.BluetoothAdapter.getDefaultAdapter().cancelDiscovery(); }
        catch (RuntimeException ignored) {}
        socket = device.createRfcommSocketToServiceRecord(SPP_UUID);
        try {
            socket.connect();
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
            socket = null;
            throw e;
        }
        outputStream = socket.getOutputStream();
        inputStream  = socket.getInputStream();
        startReadLoop();
        Log.d(TAG, "Classic SPP connected to " + nameOf(device));
    }

    @SuppressWarnings("MissingPermission")
    private void connectBle(BluetoothDevice device) {
        if (appContext == null) return;
        gatt = device.connectGatt(appContext, false, gattCallback);
        Log.d(TAG, "BLE connecting to " + nameOf(device));
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        @SuppressWarnings("MissingPermission")
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mainHandler.post(() -> {
                    fireFailed("Device disconnected");
                    for (OnDataListener l : new ArrayList<>(listeners)) l.onConnectionLost();
                });
            }
        }

        @Override
        @SuppressWarnings("MissingPermission")
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            bleWriteChar = null;
            connectionType = ConnectionType.BLE_HM10;

            // Check HM-10 style first (FFE0/FFE1)
            BluetoothGattService svc = g.getService(BLE_SERVICE_UUID);
            if (svc != null) {
                bleWriteChar = svc.getCharacteristic(BLE_CHAR_UUID);
                connectionType = ConnectionType.BLE_HM10;
            }
            // Check Nordic UART (ESP32)
            if (bleWriteChar == null) {
                svc = g.getService(NUS_SERVICE_UUID);
                if (svc != null) {
                    bleWriteChar = svc.getCharacteristic(NUS_RX_UUID);
                    BluetoothGattCharacteristic tx = svc.getCharacteristic(NUS_TX_UUID);
                    if (tx != null) enableNotify(tx);
                    connectionType = ConnectionType.BLE_ESP32;
                }
            }
            if (bleWriteChar != null && connectionType == ConnectionType.BLE_HM10) {
                enableNotify(bleWriteChar);
            }

            if (bleWriteChar != null) {
                Log.d(TAG, "BLE ready. Type: " + connectionType);
                mainHandler.post(BluetoothService.this::fireConnected);
            } else {
                Log.w(TAG, "No UART service found on " + nameOf(g.getDevice()));
                mainHandler.post(() -> fireFailed("No UART service found — is this an HM-10 or ESP32?"));
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g,
                                             BluetoothGattCharacteristic characteristic) {
            String data = characteristic.getStringValue(0);
            if (data == null) return;
            mainHandler.post(() -> {
                for (OnDataListener l : new ArrayList<>(listeners)) l.onDataReceived(data);
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g,
                                           BluetoothGattCharacteristic characteristic, int status) {
            // Previous write finished (successfully or not) — drain the next queued
            // write, if any, so writes never overlap on the GATT stack.
            drainBleWriteQueue();
        }
    };

    @SuppressWarnings("MissingPermission")
    private synchronized void drainBleWriteQueue() {
        byte[] next = bleWriteQueue.poll();
        if (next == null) {
            bleWriteInFlight = false;
            return;
        }
        BluetoothGatt g = gatt; BluetoothGattCharacteristic c = bleWriteChar;
        if (g == null || c == null) { bleWriteQueue.clear(); bleWriteInFlight = false; return; }
        bleWriteInFlight = true;
        try {
            c.setValue(next);
            g.writeCharacteristic(c);
        } catch (SecurityException e) {
            bleWriteInFlight = false;
            notifyConnectionLost();
        }
    }

    private void notifyConnectionLost() {
        mainHandler.post(() -> {
            for (OnDataListener l : new ArrayList<>(listeners)) l.onConnectionLost();
        });
    }

    @SuppressWarnings("MissingPermission")
    private void enableNotify(BluetoothGattCharacteristic characteristic) {
        BluetoothGatt g = gatt;
        if (g == null) return;
        g.setCharacteristicNotification(characteristic, true);
        BluetoothGattDescriptor desc = characteristic.getDescriptor(CLIENT_CHAR_CONFIG);
        if (desc != null) {
            desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(desc);
        }
    }

    /** Sets the line ending appended by send(): "" (none), "\n" (LF), or "\r\n" (CRLF). */
    public void setLineEnding(String ending) {
        lineEnding = ending == null ? "" : ending;
    }

    /** Send a command appending the configured line ending (used by all controls). Notifies listeners. */
    public void send(String command) {
        sendRaw(command + lineEnding);
        mainHandler.post(() -> {
            for (OnDataListener l : new ArrayList<>(listeners)) l.onDataSent(command);
        });
    }

    /** Send raw bytes with no modification — used by Terminal's line-ending selector. */
    @SuppressWarnings("MissingPermission")
    public void sendRaw(String raw) {
        byte[] bytes = raw.getBytes();
        if (gatt != null && bleWriteChar != null) {
            enqueueBleWrite(bytes);
            return;
        }
        final OutputStream out = outputStream;
        if (out == null) return;
        writer.execute(() -> {
            try {
                out.write(bytes);
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "write failed", e);
                notifyConnectionLost();
            }
        });
    }

    /** Queue a BLE write; only one writeCharacteristic() is ever in flight at a time. */
    @SuppressWarnings("MissingPermission")
    private synchronized void enqueueBleWrite(byte[] bytes) {
        if (bleWriteInFlight) {
            bleWriteQueue.add(bytes);
            return;
        }
        BluetoothGatt g = gatt; BluetoothGattCharacteristic c = bleWriteChar;
        if (g == null || c == null) return;
        bleWriteInFlight = true;
        try {
            c.setValue(bytes);
            g.writeCharacteristic(c);
        } catch (SecurityException e) {
            bleWriteInFlight = false;
            notifyConnectionLost();
        }
    }

    public boolean isConnected() {
        boolean classicOk = socket != null && socket.isConnected();
        boolean bleOk = gatt != null && bleWriteChar != null;
        return classicOk || bleOk;
    }

    public ConnectionType getConnectionType() { return connectionType; }

    public void addListener(OnDataListener listener) {
        if (!listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(OnDataListener listener) { listeners.remove(listener); }

    @SuppressWarnings("MissingPermission")
    public void disconnect() {
        try {
            if (readThread != null) readThread.interrupt();
            if (socket != null) socket.close();
            if (gatt != null) { gatt.disconnect(); gatt.close(); }
        } catch (IOException e) { e.printStackTrace(); }
        finally {
            socket = null; outputStream = null; inputStream = null;
            gatt = null; bleWriteChar = null;
            synchronized (this) {
                bleWriteQueue.clear();
                bleWriteInFlight = false;
            }
        }
    }

    private void startReadLoop() {
        readThread = new Thread(() -> {
            byte[] buffer = new byte[1024];
            int bytes;
            while (!Thread.currentThread().isInterrupted() && isConnected()) {
                try {
                    bytes = inputStream.read(buffer);
                    if (bytes == -1) {
                        throw new IOException("stream closed");
                    }
                    final String data = new String(buffer, 0, bytes);
                    mainHandler.post(() -> {
                        for (OnDataListener l : new ArrayList<>(listeners)) l.onDataReceived(data);
                    });
                } catch (IOException e) {
                    mainHandler.post(() -> {
                        for (OnDataListener l : new ArrayList<>(listeners)) l.onConnectionLost();
                    });
                    break;
                }
            }
        });
        readThread.start();
    }
}
