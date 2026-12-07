# Personal Assistant (Android) — Phase 1

A small Android app that chats with Claude and can prepare alarms and calendar events.

## What it does
- Chat screen that sends your messages to the Gemini API (free tier, model gemini-3.5-flash).
- Two tools the model can call:
  - `set_alarm`: opens the clock app with the alarm filled in.
  - `create_calendar_event`: opens the calendar app with the event filled in.
- The app never saves alarms or events by itself. You confirm in the system app.

## Setup
1. Open the `personal-assistant` folder in Android Studio (Ladybug or newer). It will generate the Gradle wrapper.
2. Build and run on a device with Android 8.0 (API 26) or newer.
3. Enter your Gemini API key in the box at the top of the app and press "Save key". Get a free key from aistudio.google.com/apikey. The key is stored on the phone without encryption.

## Known limits (Phase 1)
- Not compiled in this environment (no Android SDK here). Expect to fix small build issues in Android Studio.
- No voice input, no persistent chat history, no background automation.
- Phase 2 would add an Accessibility Service for controlling other apps. That needs careful permissions and Play Store policy review.

## Voice input
Tap the 🎤 button, speak, then check the text in the input box and press Send. Uses the phone's built-in speech recognition, so it may need Google's speech service on the device.
