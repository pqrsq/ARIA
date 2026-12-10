# V1.3 Package 4 — hands-free calls and SMS

Package 4 adds direct calls and plain-text SMS through the existing command → pure handler → Android adapter boundary. The command model, parser, handlers, contact-name matcher, permission port, and JVM fakes do not depend on Android framework types. Android contact, permission, calling, and SMS work stays in adapters.

## Supported command forms

- `call <name>` — resolve one contact and place a direct call.
- `text <name> <message>` — send a text message.
- `sms <name> <message>` — equivalent short form.
- `send a message to <name> saying <message>` — explicit form, including multi-word contact names.

The parser uses whole-utterance anchors, preserves the spoken contact and message entities, and does not execute a command embedded inside another sentence. Bare or incomplete forms such as `call`, `text`, `text Alex`, and `send a message to Alex saying` remain unknown.

## Outcome wording and contact policy

- One uniquely resolved phone number: the confirmation gate opens (see below); after explicit consent, **“Calling `<name>`.”**
- SMS handoff accepted by `SmsManager` (after consent): **“Sent your message to `<name>`.”** This confirms dispatch only; it does **not** confirm delivery.
- No matching contact: **`I couldn't find a contact named "<name>".`**
- More than one distinct matching phone number: **`Several contacts match "<name>". Please say the full name.`**

Name matching is case-insensitive, whitespace-normalized, and contains/equal based. Duplicate contact rows for the same normalized phone number collapse to one dial target; distinct numbers remain ambiguous. ARIA never chooses the first of multiple distinct numbers. ARIA stores no pending *contact* state of its own: the gate is pure UI state in the ViewModel (see below) and never decides who to message.

## Confirmation gate (V1.4) — fail-closed consent before dispatch

A call or a text leaves the device, so since V1.4 nothing is dispatched on the
strength of the command alone. After the permission and ambiguity checks above
pass and the contact resolves uniquely, ARIA opens a **confirmation gate**
(`ExecutionResult.NeedsConfirmation` → `AssistantStatus.CONFIRMING`):

- **What is shown:** the resolved contact name + number, and for SMS the
  **exact message text**, plus Confirm and Cancel buttons; the same prompt is
  spoken (`Call <name> at <number>? Say yes to confirm or no to cancel.`).
- **Two answer paths, one pipeline:** a Confirm/Cancel button tap, or a
  spoken/typed **“yes”/“no”** that enters through the same `runCommand`
  pipeline the command did. Only an explicit yes dispatches — through
  `ActionExecutor.executeConfirmed`, which re-runs the permission and
  ambiguity checks (fail-closed: a grant revoked between gate and consent
  blocks the dispatch) and then dispatches **exactly once**.
- **Auto-cancel after 20 seconds**, and cancellation on **ON_STOP**, on a
  **new command/speech failure** that supersedes the gate, and on any other
  non-answer (fail-closed: absent an explicit yes, nothing is sent).
- **Truthful history:** the gate itself writes no row (the attempt has not
  happened yet). Every exit writes exactly one row — the dispatch result, or a
  `NOT DONE` (REJECTED) row naming what was cancelled and that nothing was
  dialed/sent. Stale callbacks (a confirm after the gate left) are no-ops.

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
2. Say **“Call `<full contact name>`.”** Confirm the gate shows the resolved name + number with Confirm/Cancel and that **no call is placed yet**. Tap **Confirm** (or say **“yes”**) and confirm the Android call screen/direct call opens for that contact; end the call normally. Repeat and choose **Cancel** (or say **“no”**) instead: confirm nothing is dialed and the history shows one `NOT DONE` row saying the call was cancelled.
3. Say **“Text `<first name>` Hello from ARIA.”** Confirm the gate shows the exact text `Hello from ARIA.`, then consent and confirm the SMS app/service dispatches that text to the intended number. The spoken success indicates dispatch, not delivery.
4. Say **“Call `<shared name prefix>`”** or text that name. Confirm ARIA returns the ambiguity Failure asking for the full name, **without opening a gate**, and does not launch a call or send a message.
5. Open a gate and wait 20 seconds without answering: confirm it auto-cancels with a truthful `NOT DONE` row and nothing was dispatched. Open another gate and press Home: confirm the same on return.

If a permission is missing, confirm ARIA offers the app-details page, grant it there, then repeat the command yourself.
