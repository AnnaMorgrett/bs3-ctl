# bs3-ctl

Rooted Android / Termux BLE CLI controller and hardware documentation for the **Black Shark FunCooler 3 Pro (`BR31`)**.

Instead of relying on the bloated Flutter companion app (`com.blackshark.flutter_toolbox`), `bs3-ctl` talks directly to the cooler's Telink `TLSR8232` BLE GATT service via Android's `BluetoothGatt` API running under `app_process` (`UID 1000`).

---

## Features
* **Direct BLE GATT Control:** Power ON/OFF, arbitrary Fan PWM (including `0xFA` overdrive), and TEC Peltier PWM (`0x00`–`0x64`) with firmware state latching after disconnect.
* **Live NTC Telemetry (`bs3 status`):** Subscribes to `0000a002`, polls opcode `0x06` (`05 06 00 00 00`), and decodes the cold-plate NTC raw 8-bit ADC reading from the 10-byte `8A 06` response frame.
* **Zero Background Daemon:** Connects, writes/reads, and disconnects cleanly in `< 1.5s`.

---

## CLI Usage

    bs3            # Power ON + Fan Max Overdrive (0xFA)
    bs3 fa         # Power ON + Fan Max Overdrive (0xFA)
    bs3 64         # Power ON + Fan 100% standard (0x64)
    bs3 fa 64      # Power ON + Fan Overdrive (0xFA) + TEC 100% (0x64)
    bs3 status     # Poll live 8A 06 telemetry & cold-plate NTC ADC value
    bs3 off        # Power OFF (Fan + TEC)

---

## Build & Install (Termux + Root)

1. Compile `Bs3Ctl.java` with `ecj` + `d8` (avoid Java 8 lambdas due to `ecj` 1.7 default compliance):

       ANDROID_JAR=$(find "$PREFIX" "$HOME" -name "android.jar" | head -n 1)
       mkdir -p build
       ecj -d build -cp "$ANDROID_JAR" Bs3Ctl.java
       d8 --lib "$ANDROID_JAR" --output build/ build/*.class
       su -c "cp build/classes.dex /data/local/tmp/bs3.dex && chmod 644 /data/local/tmp/bs3.dex"

2. Install the wrapper script to `$PREFIX/bin/bs3` (update `MAC` to your cooler's BLE address):

       cat << 'WRAP' > "$PREFIX/bin/bs3"
       #!/data/data/com.termux/files/usr/bin/sh
       MAC="04:33:85:98:7B:2D"
       su -c "am force-stop com.blackshark.flutter_toolbox"
       su -c "CLASSPATH=/data/local/tmp/bs3.dex app_process / Bs3Ctl $MAC ${1:-fa} $2"
       WRAP
       chmod 700 "$PREFIX/bin/bs3"

---

## Protocol & Hardware Documentation
* **[docs/HARDWARE_SPEC.md](docs/HARDWARE_SPEC.md)** — Full PCB Bill of Materials (`TLSR8232`, `FP6606B`, `TEC1-11104`, `YS4010H05`, `AW9110B`), GATT attribute table (`0x0001`–`0x0018`), `8A 06` telemetry byte layout, and cold-plate NTC hardware bypass notes.
* **[br31_protocol.txt](br31_protocol.txt)** — Quick-reference BLE opcodes, ACKs, and `app_process` UID 1000 runtime notes.
