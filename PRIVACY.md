# Hermes Companion Privacy Policy

_Last updated: September 2026_

Hermes Companion is an Android front end for the self-hosted Hermes Agent API. It
has no accounts, no cloud backend, and no Stormlabs-operated servers.

## Direct customer-server connections

The app connects directly to the Hermes API server **you** configure (a server
URL and an API key). Stormlabs does not proxy, relay, or observe your traffic.
Every request goes straight from your device to the address you entered.

## API key

The API key you enter is encrypted on-device with **Android Keystore** before it
is written to the app's private storage. It is transmitted only to the server you
configured, over the connection you chose. Prefer `https://` (or a private
network such as Tailscale) so the key and prompts are encrypted in transit.

## Assistant context (all toggleable in Settings)

When you use Hermes as your device assistant, Settings → Assistant lets you control what the
app attaches to a message. Every one of these is opt-in, shown with its current state in
Settings, and can be turned off at any time. All of it is only ever sent to the Hermes server
**you configured** — never to Stormlabs.

- **Phone context**: when "Share phone context" is on, each message includes your local time
  and time zone, device model, system language, approximate battery level, and network state
  (Wi-Fi/mobile/VPN, not the network name). It rides as an ephemeral system message for that
  turn only and is never stored in the transcript.
- **Approximate location**: when "Share approximate location" is on, a coarse location
  (`ACCESS_COARSE_LOCATION`) is attached the same way. The app requests the Android runtime
  permission the first time you turn this on, and turns the setting back off if you deny it.
- **Screen context**: when "Use screen context" is on, invoking the assistant (overlay, "Ask
  Hermes" from text selection or the share sheet) can read the text currently on screen or
  selected, so the assistant can act on what you're looking at. This only happens when you
  invoke the assistant with the setting on — never in the background.
- **Contacts**: "Contacts access" requests `READ_CONTACTS` so Hermes can call or text someone
  by name. Contacts are read **locally on the device only**, to resolve a name to a number;
  they are never uploaded to the Hermes server or anywhere else.
- **On-device actions**: "Act on this phone" lets the assistant carry out actions such as
  timers, alarms, navigation, and opening apps. Actions that would contact another person
  (call, text, email) only pre-fill the relevant app — you always press send. This is on by
  default and can be turned off in Settings.

## Notifications

Hermes Companion posts local notifications for a run's status: an ongoing-run notice while a
reply is being generated (with a Stop action), an approval request when the agent needs your
permission to run a command, and a finished-reply notice with a Reply action. These are
generated on-device from your own conversation with your own server; no notification content
is sent anywhere but through the Android notification system on your phone.

## Android speech recognition

Voice input is handled by the Android speech-recognition framework. When you tap
to talk, audio is sent to the speech recognizer selected by your device (which may
include Google or on-device recognition services) under your Android system
settings. The app does not keep the microphone open in the background and does not
record or upload audio on its own.

## Sessions, local history, and preferences

Hermes conversation sessions are stored by the Hermes server you configure. The
app also keeps its local history cache, session identifier, and preferences in the
app's private storage on your device. None of this data is sent to Stormlabs unless
Stormlabs operates the server address that you explicitly configured.

## No Stormlabs telemetry

Hermes Companion contains no analytics, crash-reporting, advertising, or other
telemetry SDKs. No usage data is collected by Stormlabs.

## Your responsibility for your server and provider

You are responsible for the Hermes server you connect to, including its
configuration, security, and the hosting provider or network you run it on.
Prompts and replies are processed by that server according to the server
operator's own configuration and the provider's policies. Protect the API key,
restrict access to your server (HTTPS and/or Tailscale), and review your
provider's terms before sending sensitive data to it.
