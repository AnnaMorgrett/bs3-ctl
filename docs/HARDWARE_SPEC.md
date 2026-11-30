# Black Shark FunCooler 3 Pro (`BR31`) — Hardware & BLE Specification

## 1. Identification & RF
* **Model / Codename:** `BR31` (`BLACKSHARK_COOLER_BR31` / `BR31220518V1`)
* **FCC ID:** `2A2ZHBR31`
* **Advertised GAP Name:** `Black Shark FunCooler 3Pro`
* **Bluetooth Version:** BLE 4.2 (`2402–2480 MHz`, `≤ 2 dBm`)
* **PnP ID (`0x2A50`):** `02 8A 24 66 82 01 00` (USB VID `0x248A` Telink Semiconductor, PID `0x8266`, Rev `0x0001`)
* **Preferred Connection Parameters (`0x2A04`):** `25.0–50.0 ms` interval (`0x0014–0x0028`), `0` latency, `10,000 ms` timeout (`0x03E8`)

---

## 2. Electrical & Mechanical Specifications
* **Input Interface:** USB Type-C (power only; no USB pass-through)
* **Supported Input Profiles:** `5V / 3A`, `9V / 2.22A`, `12V / 1.5A` (USB PD / QC; 20 W minimum adapter recommended)
* **Max Measured Continuous Power:** `~16.8 W` (20 W nominal class)
* **Dimensions / Weight:** `84.3 × 59.5 × 43.7 mm`, `~111–120 g`
* **Clamp Span:** `67–88 mm`

---

## 3. PCB Bill of Materials (BOM)
| Subsystem | Component / Marking | Role |
| :--- | :--- | :--- |
| **MCU & BLE SoC** | **Telink `TLSR8232`** | 32-bit MCU + BLE 4.2 transceiver (`512 KB` Flash, `16 KB` SRAM, `24.0 MHz` XTAL); runs ADC NTC protection & PWM control |
| **USB-C PD Sink** | **Fitipower `FP6606B`** | USB PD / QC fast-charge sink protocol controller |
| **Input TVS** | **Will Semi `ESD56161D24`** | VBUS transient voltage / over-voltage protection |
| **TEC Power Stage** | Buck IC (`CIBi`) + **`721C`** op-amp + inductor | Closed-loop synchronous buck converter driving the Peltier module |
| **Aux Power Rail** | Buck IC (`RZR DGN`) | Step-down regulator for `TLSR8232` logic and 5 V fan rail |
| **Peltier (TEC)** | **`TEC1-11104`** | Notched 20 W-class thermoelectric cooler between copper cold plate and 17-fin anodized aluminum heatsink |
| **Cooling Fan** | **Youwei `YS4010H05`** | `40 × 40 × 10 mm`, `5 V`, 7-blade axial fan (`~6,200 RPM`, `~38 dB`) |
| **RGB LED Driver** | **Awinic `AW9110B`** | I²C 10-channel constant-current LED driver (256-step linear dimming) driving 12 RGB LEDs |
| **Cold-Plate NTC** | 2-pin leaded thermistor | Coupled to copper cold plate; triggers hardcoded sub-zero freeze cutoff (`-5°C` to `-10°C`) |
| **Hot-Side NTC** | PCB SMD thermistor | Coupled to aluminum heatsink beneath `TLSR8232`; triggers thermal shutdown at `>60°C` |

---

## 4. GATT Attribute Table
| ATT Handle | UUID | Type | Properties | Value / Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `0x0001` | `00001800-0000-1000-8000-00805f9b34fb` | Primary Service | — | Generic Access (`GAP`) |
| `0x0003` | `00002a00-0000-1000-8000-00805f9b34fb` | Characteristic | `READ \| NOTIFY` | `"Black Shark FunCooler 3Pro"` |
| `0x0005` | `00002a01-0000-1000-8000-00805f9b34fb` | Characteristic | `READ` | `00 00` (Appearance) |
| `0x0007` | `00002a04-0000-1000-8000-00805f9b34fb` | Characteristic | `READ` | `14 00 28 00 00 00 E8 03` |
| `0x0008` | `00001801-0000-1000-8000-00805f9b34fb` | Primary Service | — | Generic Attribute (`GATT`) |
| `0x000A` | `00002a05-0000-1000-8000-00805f9b34fb` | Characteristic | `INDICATE` | Service Changed (`CCCD` @ `0x000B`) |
| `0x000C` | `0000180a-0000-1000-8000-00805f9b34fb` | Primary Service | — | Device Information (`DIS`) |
| `0x000E` | `00002a50-0000-1000-8000-00805f9b34fb` | Characteristic | `READ` | `02 8A 24 66 82 01 00` (PnP ID) |
| `0x000F` | `00010203-0405-0607-0809-0a0b0c0d1912` | Primary Service | — | Telink OTA Firmware Service |
| `0x0011` | `00010203-0405-0607-0809-0a0b0c0d2b12` | Characteristic | `READ \| WRITE_NO_RESP` | OTA Data (`0x2901` desc @ `0x0012`) |
| `0x0013` | `0000a0a0-3c17-d293-8e48-14fe2e4da212` | Primary Service | — | Black Shark Cooler Control |
| `0x0015` | `0000a001-0000-1000-8000-00805f9b34fb` | Characteristic | `WRITE_NO_RESP` | Host-to-cooler command channel |
| `0x0017` | `0000a002-0000-1000-8000-00805f9b34fb` | Characteristic | `NOTIFY` | Cooler-to-host ACK & `ntcByteData` (`CCCD` @ `0x0018`) |

---

## 5. Wire Protocol Framing
* **Byte 0:** Frame length + direction bit (`0x05` = 5-byte TX; `0x85` = 5-byte RX response; `0x8A` = 10-byte RX response).
* **Byte 1:** Opcode:
  * `0x01`: Power (`05 01 08 00 01` ON / `05 01 08 00 00` OFF → ACK `85 01 08 00 01`)
  * `0x02`: Fan PWM (`05 02 00 00 <XX>` → ACK `85 02 00 00 01`)
  * `0x05`: TEC PWM (`05 05 00 00 <XX>` → ACK `85 05 00 00 01`)
  * `0x06`: Telemetry / `ntcByteData` poll (`05 06 00 00 00` → `8A 06 00 00 01 <5-byte telemetry>`)
  * `0x08`: Handshake / status (`05 08 00 00 00` → `85 08 00 00 01`)

---

## 6. Sub-Zero Freeze Protection Bypass (Hardware Mod)
* Shark Arsenal APK (`v3.07` & `v5.8.8` `libapp.so`) confirms `BR31` has **no BLE opcode or software toggle** to disable NTC freeze protection (unlike `BR52`–`BR64`).
* Replacing the **cold-plate NTC** with a fixed resistor matching its `25°C` nominal resistance (typically **`10 kΩ`** / `103` SMD; verify across unplugged cold-plate NTC leads at room temp first) locks the cold-plate ADC divider at `~25°C` while preserving the **hot-side NTC** `>60°C` thermal shutdown.

---

## 7. `0x06` Telemetry Packet Layout (`8A 06`)
Polling `05 06 00 00 00` on `0000a001` returns a 10-byte notification on `0000a002`:

    Byte:   0    1    2    3    4    5    6    7    8    9
    Hex:   8A   06   00   00   01   00   00   XX   00   00
           │    │    └───┬───┘  │              │
           │    │        │      │              └─ Cold-plate NTC raw 8-bit ADC (inverse temp)
           │    │        │      └─ Status (0x01 = valid)
           │    │        └─ Reserved / sub-command echo
           │    └─ Opcode 0x06 (ntcByteData)
           └─ Direction (0x80) | Length (0x0A = 10 bytes)

| State | `b[7]` Hex | `b[7]` Dec | Notes |
| :--- | :---: | :---: | :--- |
| **Idle / Ambient (`~29–30°C`)** | `0x92` | `146` | Low-side NTC resistance `~8 kΩ` |
| **Max Cooling (`FAN=0xFA, TEC=0x64`)** | `0xDC`–`0xEE` | `220`–`238` | Clamped by firmware sub-zero freeze regulation (`-5°C` to `-9°C` floor) |
