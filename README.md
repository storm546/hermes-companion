# Hermes Companion for Android

A native, mobile-first front end for a remote [Hermes Agent](https://hermes-agent.nousresearch.com/). It talks directly to the OpenAI-compatible Hermes API server you configure and keeps tool execution on your server.

## Features

- Direct-to-last-chat launch with a Telegram/Nekogram-style session drawer (search, pinned, previews)
- Create, rename, fork, switch, and delete Hermes sessions
- Tappable tool cards with full terminal command, output, error, exit-code, and generic tool input/result inspectors
- Custom graphite settings, menus, switches, confirms, and input sheets with no OEM-styled dialogs
- Adaptive launcher icon (v26 + v33 themed/monochrome), session-safe streaming (old runs can no longer corrupt a switched conversation), tap-to-retry on failures, transcript export
- SSE response streaming with live tool/run status and stop/steer controls
- Reply-to-message context, copy controls, and server transcript loading
- Slash command palette: `/new`, `/sessions`, `/stop`, `/steer`, `/fork`, `/rename`, `/delete`, `/skills`, `/tools`, `/server`, `/home`, `/next`, `/health`, `/voice`, `/assistant`
- Quick actions for server, Home Assistant, next actions, skills, and commands
- Android speech recognition for hands-free prompts
- Spoken replies using the phone's TTS engine
- Can be selected as Android's **Digital assistant app** and invoked by the assistant gesture / hold-power shortcut
- System voice-recognition sheet for reliable tap-to-talk input
- Quick Settings tile: **Ask Hermes**
- Works over HTTPS, LAN, or Tailscale; API key is encrypted with Android Keystore

## Build

Set `ANDROID_HOME` to your Android SDK path, then:

```bash
./gradlew test assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## First run

The app ships with **no preconfigured server**. On first launch you set up your
own connection:

1. Open the app and go to **Settings → Hermes server**.
2. Enter the URL of your Hermes API server in **Server URL**. The field is empty
   until you fill it in.
   - Prefer a secure URL, e.g. `https://hermes.example.com`.
   - On a trusted LAN or Tailscale network a plain address such as
     `http://192.168.1.50:8889` also works. The app permits cleartext `http://`
     so you can reach explicit LAN/Tailscale endpoints, but HTTPS (or Tailscale)
     is strongly recommended whenever the traffic leaves your home network.
   - A bare host name such as `hermes.example.com` is treated as `http://hermes.example.com`.
3. Enter the API bearer key in **API key**.
4. Tap **Test connection**, then **Save connection**.

The API key is encrypted with Android Keystore before it is stored on the device.

To use the system shortcut, tap **Set as default assistant** and choose Hermes.
Add **Ask Hermes** from Android's Quick Settings tile editor if wanted.

### ADB provisioning

For devices where typing the key is awkward, `ProvisionActivity` accepts one
explicit ADB launch. It stores the settings **only when both an `endpoint` and a
`key` are supplied**, then disables its own exported component. There is no
fallback to any bundled server address.

```bash
adb shell am start \
  -n cloud.stormlabs.hermescompanion/.ProvisionActivity \
  --es endpoint 'https://hermes.example.com' \
  --es key 'YOUR_API_KEY'
```

`session` is an optional extra.

## Secure connection guidance

- **Tailscale**: connect the phone and the server to the same tailnet and use the
  server's Tailscale address (`http://100.x.y.z:8889` or your Tailscale HTTPS
  name). No port forwarding is required.
- **HTTPS**: if the server is reachable over the public internet, put it behind
  HTTPS (reverse proxy or provider TLS). This protects the API key and your
  prompts in transit.
- Cleartext `http://` is supported only for explicit LAN/Tailscale endpoints you
  type yourself; avoid it over untrusted networks.

## Release signing

Release builds are unsigned by default and can be built as-is. To produce a
signed release, provide all four variables in the environment when building:

| Variable | Meaning |
| --- | --- |
| `HERMES_COMPANION_KEYSTORE` | Path to the release keystore file |
| `HERMES_COMPANION_STORE_PASSWORD` | Keystore password |
| `HERMES_COMPANION_KEY_ALIAS` | Key alias |
| `HERMES_COMPANION_KEY_PASSWORD` | Key password |

```bash
export HERMES_COMPANION_KEYSTORE=/path/to/release.keystore
export HERMES_COMPANION_STORE_PASSWORD=...
export HERMES_COMPANION_KEY_ALIAS=...
export HERMES_COMPANION_KEY_PASSWORD=...
./gradlew assembleRelease
```

If any variable is missing, the release build is produced unsigned.

## Privacy

Hermes Companion connects directly to the server you configure, encrypts your API
key locally with Android Keystore, keeps app preferences and its local history cache
on-device, and contains no Stormlabs telemetry. Conversation sessions remain on the
Hermes server you chose. See [PRIVACY.md](PRIVACY.md).

## License

[MIT](LICENSE) © Stormlabs (Adrian Atanasov).
