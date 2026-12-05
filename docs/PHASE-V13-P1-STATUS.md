# V1.3 Package 1 — Device status queries

**Status:** authored; not compiled or executed in this environment.

## Scope and architecture

Package 1 adds four read-only queries: battery level/charging state, validated internet
connectivity and active transport, local time, and local date. The command model and
`DeviceStatusActionHandler` use pure Kotlin only. `BatteryProvider`, `NetworkProvider`,
and `ClockProvider` are ports; Android system-service access stays in the production
provider adapters. The ViewModel and command package do not import `android.*`.

Network inspection uses Android's normal `ACCESS_NETWORK_STATE` permission. It is
installed automatically and does not trigger a runtime permission dialog. ARIA reads
connectivity state only; it does not enable or disable radios.

## Anchors and wording

The parser matches only the complete normalized utterance. It does not match a query
embedded in a longer sentence.

| Whole-utterance input | Command | Success wording |
|---|---|---|
| “how much battery do I have” / “what's my battery level” | `BatteryLevel` | **“Battery is at 73 percent and charging.”** The percentage and charging clause come from the provider. When not charging: **“Battery is at 18 percent and not charging.”** |
| “am I connected to the internet” / “is wifi on” | `NetworkStatus` | Validated Wi-Fi: **“You are connected to Wi-Fi.”** No validated internet: **“You are not connected to the internet.”** Other known transports are reported as a connection method; an unknown type gets a neutral connected-to-internet reply. |
| “what time is it” / “what's the time” | `CurrentTime` | **“It is 3:45 PM.”** Uses the device's local time, formatted as 12-hour time with an uppercase AM/PM marker. |
| “what's today's date” / “what day is it” | `CurrentDate` | **“Today is Saturday, December 5th.”** Uses the device's local date and English weekday/month names with an ordinal day suffix. |

`NetworkStatus` treats the default network as connected only when Android reports both
internet capability and validation. `networkType` is read only after connectivity is
confirmed. “Is Wi-Fi on?” reports the active validated connection; it does not toggle or
claim the Wi-Fi radio state when another transport (such as mobile data) is active. No
runtime permission, special access, or user setting change is involved.

## One-minute device smoke script

1. Install and open ARIA. Confirm no runtime permission prompt appears for network status.
2. Ask **“how much battery do I have”** while charging and again while not charging;
   compare the percentage and charging state with Android's Battery settings.
3. On validated Wi-Fi, ask **“am I connected to the internet”** and **“is wifi on”**;
   confirm ARIA reports **“You are connected to Wi-Fi.”** Then disconnect all internet
   access and confirm **“You are not connected to the internet.”**
4. Ask **“what time is it”** and **“what's today's date”**; compare both answers with
   the device's local clock and calendar.
5. Enter **“my battery is low”**. It must remain `Unknown`; the query anchor must not
   be extracted from a sentence.

This script is a checklist, not a claim that a device run has taken place.