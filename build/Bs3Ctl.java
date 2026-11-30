import android.bluetooth.*;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.IBinder;
import android.os.Looper;
import android.system.Os;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

public class Bs3Ctl {
    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < s.length(); i += 2)
            b[i / 2] = (byte) Integer.parseInt(s.substring(i, i + 2), 16);
        return b;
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
            System.out.println("Usage: bs3 <MAC> <FAN_HEX|off> [TEC_HEX]");
            System.exit(1);
        }
        final String mac = args[0].toUpperCase();
        final String fanArg = args[1].toUpperCase();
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
        Context ctx = new ContextWrapper(sysCtx) {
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

        BluetoothDevice dev = adapter.getRemoteDevice(mac);
        System.out.println("Connecting to " + mac + "...");

        dev.connectGatt(ctx, false, new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.discoverServices();
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        System.out.println("Disconnected with GATT status: " + status);
                    }
                    System.exit(status == 0 ? 0 : 1);
                }
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                try {
                    BluetoothGattCharacteristic target = null;
                    for (BluetoothGattService svc : gatt.getServices()) {
                        String su = svc.getUuid().toString().toLowerCase();
                        if (su.startsWith("00001800") || su.startsWith("00001801")) continue;
                        for (BluetoothGattCharacteristic ch : svc.getCharacteristics()) {
                            if ((ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                                target = ch;
                                break;
                            }
                        }
                        if (target != null) break;
                    }
                    if (target == null) {
                        System.out.println("Target characteristic not found");
                        gatt.disconnect();
                        System.exit(1);
                    }
                    if (fanArg.equals("OFF")) {
                        writeNoResp(gatt, target, hex("0501080000"));
                        Thread.sleep(150);
                        System.out.println("BR31: OFF");
                    } else {
                        writeNoResp(gatt, target, hex("0501080001"));
                        Thread.sleep(150);
                        writeNoResp(gatt, target, hex("05020000" + fanArg));
                        Thread.sleep(150);
                        System.out.println("BR31: ON | Fan=0x" + fanArg);
                        if (tecArg != null) {
                            writeNoResp(gatt, target, hex("05050000" + tecArg));
                            Thread.sleep(150);
                            System.out.println("BR31: TEC=0x" + tecArg);
                        }
                    }
                    gatt.disconnect();
                    Thread.sleep(150);
                    gatt.close();
                    System.exit(0);
                } catch (Exception e) {
                    e.printStackTrace();
                    System.exit(1);
                }
            }
        }, BluetoothDevice.TRANSPORT_LE);

        new Thread(new Runnable() {
            public void run() {
                try { Thread.sleep(10000); } catch (InterruptedException ignored) {}
                System.out.println("Timeout connecting to " + mac);
                System.exit(1);
            }
        }).start();

        Looper.loop();
    }
}
