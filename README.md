# RTSP Streaming Comparison App

An Android app for comparing **native (ExoPlayer)** vs **web-based (WebView)** RTSP video streaming performance side by side.

## Setup

This app was built as a follow up to [this RTSP Stream Demo](https://github.com/nsvolante91/vms-rtsp-stream-demo) in order to outline differences on Android. Before running this application, make sure to follow the steps outlined in the RTSP Stream demo so that the streams that will be used are properly prepared. Once you have the Browser client started, you can proceed with this app. It will run the same RTSP streams through two different rendering paths and collects performance metrics so you can objectively compare them.

> **Note**: WebGPU requires a device with OpenGL ES 3.1+ support. It won't work on the Android Emulator — test on a real device.

## How It Works

The app has two screens:

### Setup Screen
- **Native vs Web** toggle — choose which player technology to test
- **Number of streams** (1–4) — only available for native mode; web always uses 1 WebView that loads a web page which can render multiple streams internally
- **RTSP host** — the address of your RTSP server
- **Start** button — launches the player screen

### Player Screen
- **Native mode**: One or more `ExoPlayer` instances in a grid layout (1 column in portrait, 2×2 in landscape)
- **Web mode**: A single `WebView` loading a web page that handles RTSP via WebTransport
- **Stats overlay** (toggle via toolbar icon): real-time performance metrics updated every second

## Metrics Collected

### System-level (both modes)
| Metric | Description |
|---|---|
| **CPU %** | Process CPU usage relative to one core (5s rolling avg) |
| **Memory** | Total PSS in MB, plus delta since session start (5s rolling avg) |
| **Network** | Throughput in KB/s (5s rolling avg) |
| **Battery** | Current level and drain since session start |

### ExoPlayer-specific (native mode only)
| Metric | Description |
|---|---|
| **FPS** | Rendered frames per second per player |
| **Dropped frames** | Frames the decoder couldn't deliver in time |
| **Jitter** | Standard deviation of inter-frame intervals (ms) |
| **Stutter count** | Frames taking >2× the expected interval |
| **Freeze detection** | Alerts when a stream stops producing frames |
| **Decoder** | Name and type (HW/SW) of the active video decoder |
| **Resolution** | Video resolution from the stream |
| **Latency** | Time-to-first-frame after playback starts |

## Building & Running

1. Open in Android Studio
2. Connect a physical Android device (emulator has GPU limitations)
3. Run the app
4. Enter your RTSP server host on the setup screen and tap **Start**


