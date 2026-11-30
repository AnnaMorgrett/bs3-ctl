# Complete Session Data Dump — Black Shark FunCooler 3 Pro (BR31)

## 1. Device & Bluetooth Stack Metadata
- **Device Name:** Black Shark FunCooler 3 Pro (`BR31`)
- **BLE MAC Address:** `04:33:85:98:7B:2D` (`Public`, little-endian in HCI: `2D 7B 98 85 33 04`)
- **Class of Device (CoD):** `0x001F00` (`0-1f-0`)
- **Remote Info:** `08-08891-00529`
- **Security / Pairing:** `BOND_TYPE_UNKNOWN`, `PairingAlgorithm::NONE (0x0)`, `SecureConn: F`, `le_encrypted: F`, `in_resolving_list: F` (unbonded/unencrypted GATT writes)
- **Official App Package:** `com.blackshark.flutter_toolbox`
  - *Note:* Earlier versions used `com.blackshark.toolbox.mi`; `dumpsys bluetooth_manager` confirmed `com.blackshark.flutter_toolbox` as the active client holding `BT_TRANSPORT_LE` ACL connections (`gatt_if` IDs 47–49, `LowLatency` LE scan mode).
  - Must run `am force-stop com.blackshark.flutter_toolbox` prior to CLI writes to avoid GATT handle contention or register overwrites.

---

## 2. Reverse-Engineered BLE GATT & HCI Protocol
- **Transport:** `BluetoothDevice.TRANSPORT_LE`
- **Target Characteristic:** First non-GAP (`0x1800`) / non-GATT (`0x1801`) characteristic with `PROPERTY_WRITE_NO_RESPONSE` (`0x04`) — **Handle `0x0015`**
- **Write Mode:** `BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE` (`0x01`)
- **Inter-Packet Timing:** `150 ms` delay between writes and before `gatt.disconnect()` / `gatt.close()`
- **Firmware Register Latch:** Written values remain latched in the cooler's MCU after BLE disconnects until USB-C power is cut, Power OFF (`05 01 08 00 00`) is sent, or the official app reconnects.

### Command Payloads (5-Byte Hex Frames)
| Function | Channel / Cmd | Hex Payload | Parameter Range & Notes |
| :--- | :--- | :--- | :--- |
| **Power ON** | `01 08` | `05 01 08 00 01` | Powers on cooler subsystem |
| **Power OFF** | `01 08` | `05 01 08 00 00` | Shuts down fan and TEC Peltier |
| **Fan Speed** | `02 00` (Ch 1) | `05 02 00 00 <XX>` | `0x00`–`0x64` (0–100% standard), `0xFA` (250 = Max Overdrive) |
| **TEC Cooling** | `05 00` (Ch 2) | `05 05 00 00 <YY>` | `0x00`–`0x64` (0–100% Peltier power) |

### HCI Snoop (`btsnoop_hci.log`) Findings
- Android adds the target BLE device to the controller's Filter Accept List (`HCI_LE_Add_Device_To_Filter_Accept_List`, opcode `0x2011`) and passes `00:00:00:00:00:00` as the peer address in `HCI_LE_Extended_Create_Connection` (`0x2043`).
- Real peer MAC `04:33:85:98:7B:2D` is recoverable from `0x2011` / `0x2027` HCI commands, raw little-endian byte search (`2D 7B 98 85 33 04`), or `/data/misc/bluetooth/bt_config.conf`.

---

## 3. Android Root / Termux `app_process` Engineering Notes
1. **Direct Framework Execution:** Uses Termux `ecj` (`1:4.12-5`) + `d8` (`37.0.0`) + `openjdk-21` (`21.0.13.1`) to compile `Bs3Ctl.java` into `/data/local/tmp/bs3.dex` (`chmod 644`) and execute directly via `app_process`, bypassing Python `bleak` and Android app-layer scan/permission limits.
2. **`ecj` Compliance Level:** `ecj` defaults to Java `1.7` compliance (rejecting Java 8 lambdas and `-source 1.8` without `-1.8`). Resolved by using anonymous inner classes (`Runnable`, `Thread.UncaughtExceptionHandler`, `BluetoothGattCallback`, `ContextWrapper`).
3. **Root Shell `~` Expansion:** `~` inside double-quoted `su -c "..."` expands to `/` rather than Termux's home directory; scripts must reference `$HOME` (`/data/data/com.termux/files/home`).
4. **UID `0` to UID `1000` (`system`) Drop (`SIGKILL` Fix):**
   - `ActivityThread.systemMain()` initializes the process with the `"android"` system package context (UID `1000`).
   - Running as UID `0` (`root`) triggers a UID/package mismatch in Android's Bluetooth binder service, causing `RuntimeInit` to kill the process with `SIGKILL` (`Killed`).
   - Calling `Os.setgid(1000); Os.setuid(1000);` prior to `ActivityThread.systemMain()` resolves the kill.
5. **Null `getApplicationContext()` Fix:** `ActivityThread.getSystemContext()` returns `null` for `getApplicationContext()`, causing `BluetoothManager.getAdapter()` to fail. Wrapping `sysCtx` with a `ContextWrapper` overriding `getApplicationContext()` to return `this` fixes adapter initialization.
6. **Non-Zygote `BluetoothFrameworkInitializer` & Binder Fallback:** Because standalone `app_process` does not fork from Zygote, `BluetoothFrameworkInitializer.setBluetoothServiceManager(...)` is uninitialized. Reflecting `android.os.BluetoothServiceManager` / `android.bluetooth.BluetoothServiceManager` (via `getDeclaredConstructor().setAccessible(true)`) and providing a fallback `BluetoothAdapter(IBluetoothManager, AttributionSource)` via `ServiceManager.getService("bluetooth_manager")` guarantees a valid `BluetoothAdapter`.

---

## 4. Deployed Artifacts & CLI Usage
- **Java Source:** `$HOME/bs3_build/Bs3Ctl.java`
- **Compiled DEX:** `/data/local/tmp/bs3.dex`
- **Executable Wrapper:** `$PREFIX/bin/bs3`

| Command | Action | Sequence Sent |
| :--- | :--- | :--- |
| `bs3` or `bs3 fa` | Power ON + Fan Max Overdrive | `0501080001` → `05020000FA` |
| `bs3 64` | Power ON + Fan 100% Standard | `0501080001` → `0502000064` |
| `bs3 fa 64` | Power ON + Fan Overdrive + TEC 100% | `0501080001` → `05020000FA` → `0505000064` |
| `bs3 off` | Power OFF (Fan + TEC) | `0501080000` |
