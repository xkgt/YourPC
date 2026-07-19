# YourPC

[中文](README.md) | English

Snap a photo on your phone, paste it on your PC. No more sending photos to yourself via chat apps — just open the app, take a shot, and hit `Ctrl+V` on your computer.

## Architecture

YourPC has three components:

- **Windows Server**: runs on your PC, starts an HTTP service to receive photos and copies them to clipboard
- **Android Client**: installed on your phone, handles taking/selecting photos and uploading to PC
- **NATS Message Server** (optional): relay service that helps the phone discover the PC's address; also transfers image data to clipboard when the PC lacks a public IPv6 address. Not needed if you scan the QR code directly

## Usage

### Prerequisites

- Windows 10+
- Android 7.0+
- A **public IPv6 address** on your PC enables direct HTTP transfers; without one, images are relayed via NATS

### Deploy NATS (optional)

If you have a dynamic IPv6 at home with a fixed-IP public server, you can deploy [NATS](https://github.com/nats-io/nats-server) as a relay for phone-to-PC discovery.

Example: `nats-server --user kgg --pass 123`  
Corresponding URL: `nats://kgg:123@localhost:4222`

> Ensure both your phone and PC can reach the NATS server's IP and port.

### Install Windows App

1. Download and run the YourPC Windows server program
2. On first launch, a **PowerShell window will pop up** — this is the program requesting admin privileges to configure firewall rules. This is normal; just wait for it to close.
3. Once the config window appears:
   - The app automatically detects your IPv6 address and generates a pairing QR code
   - If using NATS, fill in the NATS server address and channel, then click **Save** (the NATS URL input is password-masked by default, revealing text on focus)
   - To auto-start on boot, click the **开机自启** button
4. Clicking the **X** button only hides the window to the system tray; click **关闭服务** to fully exit
5. To reopen the config window, simply run the program again
![windows.png](windows.png)

### Install Android App

1. Install the YourPC Android APK
2. Open the app — there are two ways to connect:
   - **QR Scan**: tap the **扫码** button and scan the QR code on the PC's config window for instant pairing
   - **NATS**: enter the NATS server address and channel (must match the PC side), then tap **连接**
3. Once connected, tap **拍照** (take photo) or **选择照片** (select photo) — the photo is instantly sent to your PC and copied to clipboard
![android.png](android.png)

## Architecture Design

### Two Communication Modes

#### Mode 1: QR Direct Connect (no NATS)

```
Phone                          PC
 │                             │
 │     ① Scan QR code          │
 │ ◄─────────────────────────│  QR contains: IPv6 + Port + Token
 │                             │
 │    ② HTTP PUT /image        │
 │ ─────────────────────────► │  Direct access via public IPv6
 │                             │
 │    ③ Copy to clipboard      │
 │ ◄─────────────────────────│  Result + desktop notification
 │                             │
```

The PC gets its public IPv6 address on startup and encodes it together with the auth token into a QR code. The phone scans it and uploads photos directly to the PC via HTTP — no third-party server needed.

#### Mode 2: NATS Relay

```
Phone              NATS Server                PC
 │                     │                      │
 │  ① Subscribe        │   ② Subscribe        │
 │ ───────────────────│◄─────────────────────│
 │                     │                      │
 │  ③ Send get_address │                      │
 │ ───────────────────►│                      │
 │                     │  ④ Forward            │
 │                     │─────────────────────►│
 │                     │                      │
 │                     │  ⑤ Return addr+token  │
 │                     │◄─────────────────────│
 │  ⑥ Return addr+token│                      │
 │ ◄───────────────────│                      │
 │                     │                      │
 │            ⑦ Image transfer path              │
 │                                              │
 │   ┌─ Public IPv6 → HTTP direct ────────────►│
 │   │                                          │
 │   └─ Address ::1 → NATS relay ────►│───────►│
 │                                              │
 │            ⑧ Copy to clipboard               │
 │ ◄────────────────────────────────────────────│
```

Both phone and PC connect to NATS and subscribe to the same channel. NATS handles both service discovery and image relay:

- When the PC has a public IPv6, the phone uploads photos directly via HTTP (NATS is only used for address discovery)
- When the PC lacks a public IPv6 (address `::1`), image data is relayed through NATS to the clipboard

### Key Design Decisions

- **Smart transfer path**: prefers direct HTTP photo transfer; when the PC has no public IPv6 (address is `::1`), automatically switches to NATS relay to copy images to the clipboard
- **Auto-generated token**: a 32-character random token is generated on first launch. The phone obtains it via QR scan or NATS, and all subsequent uploads carry this token for authentication.
- **Single instance + named pipe**: the Windows app uses a mutex to ensure only one instance runs. Subsequent launches send a message via named pipe to the existing instance to bring up the config window.
