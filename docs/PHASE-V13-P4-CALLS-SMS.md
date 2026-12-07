# V1.3 Package 4 — hands-free calls and SMS

Package 4 adds direct calls and plain-text SMS through the existing command → pure handler → Android adapter boundary. The command model, parser, handlers, contact-name matcher, permission port, and JVM fakes do not depend on Android framework types. Android contact, permission, calling, and SMS work stays in adapters.

## Supported command forms

- `call <name>` — resolve one contact and place a direct call.
- `text <name> <message>` — send a text message.
- `sms <name> <message>` — equivalent short form.
- `send a message to <name> saying <message>` — explicit form, including multi-word contact names.

The parser uses whole-utterance anchors, preserves the spoken contact and message entities, and does not execute a command embedded inside another sentence. Bare or incomplete forms such as `call`, `text`, `text Alex`, and `send a message to Alex saying` remain unknown.

## Outcome wording and contact policy

- One uniquely resolved phone number: **“Calling `<name>`.”**
- SMS handoff accepted by `SmsManager`: **“Sent your message to `<name>`.”** This confirms dispatch only; it does **not** confirm delivery.
- No matching contact: **`I couldn't find a contact named "<name>".`**
- More than one distinct matching phone number: **`Several contacts match "<name>". Please say the full name.`**

Name matching is case-insensitive, whitespace-normalized, and contains/equal based. Duplicate contact rows for the same normalized phone number collapse to one dial target; distinct numbers remain ambiguous. ARIA never chooses the first of multiple distinct numbers, and it stores no pending contact or conversation state.

## Runtime permissions

Before contact lookup or any action, handlers check permissions in this order:

1. `READ_CONTACTS`
2. `CALL_PHONE` for calls, or `SEND_SMS` for messages
3. Resolve the requested contact, reject not-found/ambiguous results, then perform the action

A missing permission returns `ExecutionResult.RequiresPermission` with the app-details settings action. The existing RequiresPermission UI offers the user the app's settings page, scoped to this package. After granting a permission, the user reissues the command; ARIA does not automatically retry it. Package 4 adds exactly `READ_CONTACTS`, `CALL_PHONE`, and `SEND_SMS` to the manifest.

## Android SMS adapter on target SDK 35

The SMS adapter obtains the manager with `context.getSystemService(SmsManager::class.java)` and dispatches using `sendTextMessage(...)`. It deliberately does not use deprecated `SmsManager.getDefault()`. A normal return means the message was handed to the SMS service, not that the recipient received it.

## One-minute device smoke test

1. Install a debug build on a phone with a SIM, then grant ARIA **Contacts**, **Phone**, and **SMS** permissions from the app-details screen. Add a real contact to call/text and two contacts sharing a name prefix but having different phone numbers.
2. Say **“Call `<full contact name>`.”** Confirm the Android call screen/direct call opens for that contact; end the call normally.
3. Say **“Text `<first name>` Hello from ARIA.”** Confirm the SMS app/service dispatches the message to the intended number. The spoken success indicates dispatch, not delivery.
4. Say **“Call `<shared name prefix>`”** or text that name. Confirm ARIA returns the ambiguity Failure asking for the full name and does not launch a call or send a message.

If a permission is missing, confirm ARIA offers the app-details page, grant it there, then repeat the command yourself.
