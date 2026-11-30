import android.bluetooth.*;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.IBinder;
import android.os.Looper;
import android.system.Os;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.UUID;

public class Bs3Ctl {
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final UUID CH_WRITE = UUID.fromString("0000a001-0000-1000-8000-00805f9b34fb");
    static final UUID CH_NOTIFY = UUID.fromString("0000a002-0000-1000-8000-00805f9b34fb");

    static volatile boolean connected = false;
    static volatile boolean disconnecting = false;
    static volatile boolean gotTelemetry = false;
    static volatile int exitCode = 0;
    static volatile BluetoothGatt activeGatt = null;

    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < s.length(); i += 2)
            b[i / 2] = (byte) Integer.parseInt(s.substring(i, i + 2), 16);
        return b;
    }

    static String toHex(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    static String describeNtc(int adc) {
        if (adc <= 165) return "Idle / Ambient (~25-30C)";
        if (adc <= 215) return "Active Cooling (above freeze floor)";
        return "Sub-Zero Freeze Regulation (-5C to -9C cutoff band)";
    }

    static void finishAndExit(BluetoothGatt gatt, int code) {
        exitCode = code;
        disconnecting = true;
        try {
            if (gatt != null) gatt.disconnect();
            Thread.sleep(400);
            if (gatt != null) gatt.close();
        } catch (Exception ignored) {}
        System.exit(code);
    }

    static void writeNoResp(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] data) throws Exception {
        try {
            Method m = BluetoothGatt.class.getMethod(
                "writeCharacteristic", BluetoothGattCharacteristic.class, byte[].class, int.class);
            m.invoke(gatt, ch, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        } catch (NoSuchMethodException e) {
            ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            ch.setValue(data);
            gatt.writeCharacteristic(ch);
        }
    }

    static void initBtFramework() {
        String[] pkgs = {"android.os.BluetoothServiceManager", "android.bluetooth.BluetoothServiceManager"};
        for (String clsName : pkgs) {
            try {
                Class<?> bfi = Class.forName("android.bluetooth.BluetoothFrameworkInitializer");
                Class<?> bsm = Class.forName(clsName);
                Constructor<?> ctor = bsm.getDeclaredConstructor();
                ctor.setAccessible(true);
                bfi.getMethod("setBluetoothServiceManager", bsm).invoke(null, ctor.newInstance());
                return;
            } catch (Throwable ignored) {}
        }
    }

    static BluetoothAdapter getAdapterFallback() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "bluetooth_manager");
        if (binder == null) throw new RuntimeException("bluetooth_manager binder is null");
        Class<?> stub = Class.forName("android.bluetooth.IBluetoothManager$Stub");
        Object mgr = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        Object attr = null;
        try {
            Class<?> attrCls = Class.forName("android.content.AttributionSource");
            attr = attrCls.getMethod("myAttributionSource").invoke(null);
        } catch (Throwable ignored) {}

        for (Constructor<?> c : BluetoothAdapter.class.getDeclaredConstructors()) {
            c.setAccessible(true);
            Class<?>[] pt = c.getParameterTypes();
            if (pt.length == 2 && pt[0].getName().equals("android.bluetooth.IBluetoothManager") && attr != null) {
                return (BluetoothAdapter) c.newInstance(mgr, attr);
            }
            if (pt.length == 1 && pt[0].getName().equals("android.bluetooth.IBluetoothManager")) {
                return (BluetoothAdapter) c.newInstance(mgr);
            }
        }
        throw new RuntimeException("No matching BluetoothAdapter constructor found");
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("Usage: bs3 <MAC> <FAN_HEX|off|status> [TEC_HEX]");
            System.exit(1);
        }
        final String mac = args[0].toUpperCase();
        final String cmdArg = args[1].toUpperCase();
        final String tecArg = args.length >= 3 ? args[2].toUpperCase() : null;

        if (Os.getuid() == 0) {
            Os.setgid(1000);
            Os.setuid(1000);
        }

        Looper.prepareMainLooper();
        initBtFramework();

        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Object at = atClass.getMethod("systemMain").invoke(null);
        Context sysCtx = (Context) atClass.getMethod("getSystemContext").invoke(at);
        final Context ctx = new ContextWrapper(sysCtx) {
            @Override
            public Context getApplicationContext() {
                return this;
            }
        };

        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                e.printStackTrace();
                System.exit(1);
            }
        });

        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = (bm != null) ? bm.getAdapter() : null;
        if (adapter == null) adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) adapter = getAdapterFallback();

        final BluetoothDevice dev = adapter.getRemoteDevice(mac);
        System.out.println("Connecting to " + mac + "...");

        final BluetoothGattCallback cb = new BluetoothGattCallback() {
            BluetoothGattCharacteristic wrCh = null;
            BluetoothGattCharacteristic ntCh = null;

            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connected = true;
                    gatt.discoverServices();
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (disconnecting) {
                        try { gatt.close(); } catch (Exception ignored) {}
                        System.exit(exitCode);
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS && !gotTelemetry) {
                        System.out.println("Disconnected with GATT status: " + status);
                    }
                    try { gatt.close(); } catch (Exception ignored) {}
                    System.exit((status == 0 || gotTelemetry) ? 0 : 1);
                }
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                try {
                    for (BluetoothGattService svc : gatt.getServices()) {
                        String su = svc.getUuid().toString().toLowerCase();
                        if (su.startsWith("00001800") || su.startsWith("00001801")) continue;
                        for (BluetoothGattCharacteristic ch : svc.getCharacteristics()) {
                            if (ch.getUuid().equals(CH_WRITE)) wrCh = ch;
                            else if (ch.getUuid().equals(CH_NOTIFY)) ntCh = ch;
                            else if (wrCh == null && (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                                wrCh = ch;
                            }
                        }
                    }

                    if (wrCh == null) {
                        System.out.println("Write characteristic (0000a001) not found");
                        finishAndExit(gatt, 1);
                        return;
                    }

                    if (cmdArg.equals("STATUS")) {
                        if (ntCh == null) {
                            System.out.println("Notify characteristic (0000a002) not found");
                            finishAndExit(gatt, 1);
                            return;
                        }
                        gatt.setCharacteristicNotification(ntCh, true);
                        BluetoothGattDescriptor cccd = ntCh.getDescriptor(CCCD);
                        if (cccd == null) {
                            System.out.println("CCCD (0x2902) not found on 0000a002");
                            finishAndExit(gatt, 1);
                            return;
                        }
                        cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        gatt.writeDescriptor(cccd);
                        return;
                    }

                    if (cmdArg.equals("OFF")) {
                        writeNoResp(gatt, wrCh, hex("0502000000"));
                        Thread.sleep(120);
                        writeNoResp(gatt, wrCh, hex("0505000000"));
                        Thread.sleep(120);
                        writeNoResp(gatt, wrCh, hex("0501180000"));
                        Thread.sleep(120);
                        writeNoResp(gatt, wrCh, hex("0501080000"));
                        Thread.sleep(120);
                        System.out.println("BR31: OFF");
                    } else {
                        writeNoResp(gatt, wrCh, hex("0501080001"));
                        Thread.sleep(120);
                        writeNoResp(gatt, wrCh, hex("0502100000"));
                        Thread.sleep(120);
                        writeNoResp(gatt, wrCh, hex("05020000" + cmdArg));
                        Thread.sleep(120);
                        System.out.println("BR31: ON (Manual) | Fan=0x" + cmdArg);
                        if (tecArg != null) {
                            writeNoResp(gatt, wrCh, hex("05050000" + tecArg));
                            Thread.sleep(120);
                            System.out.println("BR31: TEC=0x" + tecArg);
                        }
                    }
                    finishAndExit(gatt, 0);
                } catch (Exception e) {
                    e.printStackTrace();
                    finishAndExit(gatt, 1);
                }
            }

            @Override
            public void onDescriptorWrite(final BluetoothGatt gatt, BluetoothGattDescriptor d, int status) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    System.out.println("Failed to subscribe to notifications: status=" + status);
                    finishAndExit(gatt, 1);
                    return;
                }
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            Thread.sleep(250);
                            writeNoResp(gatt, wrCh, hex("0506000000"));
                            Thread.sleep(900);
                            if (!gotTelemetry) {
                                writeNoResp(gatt, wrCh, hex("0506000000"));
                                Thread.sleep(1200);
                            }
                            if (!gotTelemetry) {
                                System.out.println("No telemetry response received for 0x06 poll");
                                finishAndExit(gatt, 1);
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                            finishAndExit(gatt, 1);
                        }
                    }
                }).start();
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic ch) {
                byte[] v = ch.getValue();
                if (v != null && v.length >= 10 && (v[1] & 0xFF) == 0x06) {
                    gotTelemetry = true;
                    int ntc = v[7] & 0xFF;
                    System.out.println("BR31 Telemetry:");
                    System.out.println("  Raw Frame : " + toHex(v));
                    System.out.printf("  Cold NTC  : 0x%02X (%d) — %s%n", ntc, ntc, describeNtc(ntc));
                    System.out.printf("  Payload   : [%d, %d, %d, %d, %d]%n",
                        v[5] & 0xFF, v[6] & 0xFF, v[7] & 0xFF, v[8] & 0xFF, v[9] & 0xFF);
                    finishAndExit(gatt, 0);
                }
            }
        };

        activeGatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);

        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(3500);
                    if (!connected) {
                        if (activeGatt != null) {
                            try { activeGatt.disconnect(); activeGatt.close(); } catch (Exception ignored) {}
                        }
                        activeGatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
                    }
                    Thread.sleep(6500);
                } catch (InterruptedException ignored) {}
                System.out.println("Timeout connecting to " + mac);
                System.exit(1);
            }
        }).start();

        Looper.loop();
    }
}
