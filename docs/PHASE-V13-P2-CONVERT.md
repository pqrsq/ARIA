# V1.3 Package 2 — Unit conversion

## Scope

Unit conversion is a local, deterministic calculation. `AssistantCommand.ConvertUnit` and the `UnitType`/`Dimension` model live in the pure Kotlin command package; `UnitConverterActionHandler` converts through one base unit per dimension. It does not use Android APIs, device ports, permissions, or network access. The parser recognizes the utterance and unit aliases only; conversion arithmetic stays in the handler.

Supported dimensions and units:

| Dimension | Unit | Accepted names and symbols |
| --- | --- | --- |
| Length | Millimeter | `mm`, millimeter(s), millimetre(s) |
| Length | Centimeter | `cm`, centimeter(s), centimetre(s) |
| Length | Meter | `m`, meter(s), metre(s) |
| Length | Kilometer | `km`, kilometer(s), kilometre(s) |
| Length | Inch | `in`, inch, inches |
| Length | Foot | `ft`, foot, feet |
| Length | Yard | `yd`, yard(s) |
| Length | Mile | `mi`, mile(s) |
| Mass | Milligram | `mg`, milligram(s) |
| Mass | Gram | `g`, gram(s) |
| Mass | Kilogram | `kg`, kilogram(s) |
| Mass | Tonne | `t`, tonne(s), metric ton(s) |
| Mass | Ounce | `oz`, ounce(s) |
| Mass | Pound | `lb`, `lbs`, pound(s) |
| Temperature | Celsius | `c`, `°C`, Celsius, degree(s) Celsius |
| Temperature | Fahrenheit | `f`, `°F`, Fahrenheit, degree(s) Fahrenheit |
| Temperature | Kelvin | `k`, `°K`, kelvin(s), degree(s) Kelvin |
| Speed | Kilometer per hour | `km/h`, `kmh`, `kph`, kilometer(s) per hour, kilometre(s) per hour |
| Speed | Mile per hour | `mph`, mile(s) per hour |
| Speed | Meter per second | `m/s`, `ms`, `mps`, meter(s) per second, metre(s) per second |

The base units are meter, kilogram, Celsius, and meter per second. Temperature conversion applies offsets explicitly; it is not treated as a scale-only conversion.

## Utterance and response wording

Recognized whole-utterance forms include:

- `convert 5 meters to feet`
- `5 meters to feet`
- `5 m in ft`
- `how many feet is 5 meters`

Only digit values and simple decimal values are parsed (an optional minus sign is accepted, for example `-40`). Unknown units, unsupported number forms, and conversion phrases embedded in larger sentences remain `Unknown`; no partial match or guessed unit is produced.

Successful conversions use this wording, with concise rounding:

> `5 meters is 16.4 feet.`

Ordinary results are rounded to at most two decimal places; very small non-zero results retain six significant digits so a valid conversion does not disappear as zero. The input value is displayed without unnecessary trailing zeroes.

Incompatible dimensions return a failure and no numeric answer:

> `Cannot convert meters to pounds — different kinds of measurement.`

## One-minute smoke check

Use the app's **text input** so the check does not depend on microphone permission or speech recognition:

1. Enter `convert 5 meters to feet`. Expect `5 meters is 16.4 feet.`
2. Enter `how many degrees Fahrenheit is 0 degrees Celsius`. Expect `0 degrees Celsius is 32 degrees Fahrenheit.`
3. Enter `5 meters to pounds`. Expect `Cannot convert meters to pounds — different kinds of measurement.`
4. Enter `I think 5 meters to feet`. Expect the ordinary not-understood response; the embedded phrase must not convert.

**Delivery verification status:** this change was not compiled or executed. Run the project's normal build and unit-test checks before release.
