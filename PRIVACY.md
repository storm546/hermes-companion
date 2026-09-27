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
