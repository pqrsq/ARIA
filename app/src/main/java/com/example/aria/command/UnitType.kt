package com.example.aria.command

import kotlin.math.abs

/** Measurement families used to decide whether two units are compatible. */
enum class Dimension {
    LENGTH,
    MASS,
    TEMPERATURE,
    SPEED
}

/**
 * A supported unit, including its aliases and conversion factors relative to a
 * stable base unit for its dimension. Temperature is the exception to a simple
 * scale: Celsius, Fahrenheit, and Kelvin use the explicit offset formulas below.
 *
 * Base units are meter, kilogram, Celsius, and meter per second.
 */
enum class UnitType(
    val dimension: Dimension,
    val singularLabel: String,
    val pluralLabel: String,
    val aliases: Set<String>,
    val toBaseFactor: Double,
    val fromBaseFactor: Double
) {
    MILLIMETER(
        Dimension.LENGTH, "millimeter", "millimeters",
        setOf("mm", "millimeter", "millimeters", "millimetre", "millimetres"),
        0.001, 1_000.0
    ),
    CENTIMETER(
        Dimension.LENGTH, "centimeter", "centimeters",
        setOf("cm", "centimeter", "centimeters", "centimetre", "centimetres"),
        0.01, 100.0
    ),
    METER(
        Dimension.LENGTH, "meter", "meters",
        setOf("m", "meter", "meters", "metre", "metres"),
        1.0, 1.0
    ),
    KILOMETER(
        Dimension.LENGTH, "kilometer", "kilometers",
        setOf("km", "kilometer", "kilometers", "kilometre", "kilometres"),
        1_000.0, 0.001
    ),
    INCH(
        Dimension.LENGTH, "inch", "inches",
        setOf("in", "inch", "inches"),
        0.0254, 1.0 / 0.0254
    ),
    FOOT(
        Dimension.LENGTH, "foot", "feet",
        setOf("ft", "foot", "feet"),
        0.3048, 1.0 / 0.3048
    ),
    YARD(
        Dimension.LENGTH, "yard", "yards",
        setOf("yd", "yds", "yard", "yards"),
        0.9144, 1.0 / 0.9144
    ),
    MILE(
        Dimension.LENGTH, "mile", "miles",
        setOf("mi", "mile", "miles"),
        1_609.344, 1.0 / 1_609.344
    ),

    MILLIGRAM(
        Dimension.MASS, "milligram", "milligrams",
        setOf("mg", "milligram", "milligrams"),
        0.000001, 1_000_000.0
    ),
    GRAM(
        Dimension.MASS, "gram", "grams",
        setOf("g", "gram", "grams"),
        0.001, 1_000.0
    ),
    KILOGRAM(
        Dimension.MASS, "kilogram", "kilograms",
        setOf("kg", "kilogram", "kilograms"),
        1.0, 1.0
    ),
    TONNE(
        Dimension.MASS, "tonne", "tonnes",
        setOf("t", "tonne", "tonnes", "metric ton", "metric tons"),
        1_000.0, 0.001
    ),
    OUNCE(
        Dimension.MASS, "ounce", "ounces",
        setOf("oz", "ounce", "ounces"),
        0.028349523125, 1.0 / 0.028349523125
    ),
    POUND(
        Dimension.MASS, "pound", "pounds",
        setOf("lb", "lbs", "pound", "pounds"),
        0.45359237, 1.0 / 0.45359237
    ),

    CELSIUS(
        Dimension.TEMPERATURE, "degree Celsius", "degrees Celsius",
        setOf(
            "c", "°c", "° c", "celsius", "degree c", "degrees c",
            "degree celsius", "degrees celsius"
        ),
        1.0, 1.0
    ),
    FAHRENHEIT(
        Dimension.TEMPERATURE, "degree Fahrenheit", "degrees Fahrenheit",
        setOf(
            "f", "°f", "° f", "fahrenheit", "degree f", "degrees f",
            "degree fahrenheit", "degrees fahrenheit"
        ),
        5.0 / 9.0, 9.0 / 5.0
    ),
    KELVIN(
        Dimension.TEMPERATURE, "kelvin", "kelvins",
        setOf("k", "°k", "° k", "kelvin", "kelvins", "degree k", "degrees k", "degree kelvin", "degrees kelvin"),
        1.0, 1.0
    ),

    KILOMETERS_PER_HOUR(
        Dimension.SPEED, "kilometer per hour", "kilometers per hour",
        setOf(
            "km/h", "kmh", "kph", "kilometer per hour", "kilometers per hour",
            "kilometre per hour", "kilometres per hour", "kilometer/hour",
            "kilometers/hour", "kilometre/hour", "kilometres/hour"
        ),
        1.0 / 3.6, 3.6
    ),
    MILES_PER_HOUR(
        Dimension.SPEED, "mile per hour", "miles per hour",
        setOf("mph", "mile per hour", "miles per hour", "mile/hour", "miles/hour"),
        0.44704, 1.0 / 0.44704
    ),
    METERS_PER_SECOND(
        Dimension.SPEED, "meter per second", "meters per second",
        setOf(
            "m/s", "ms", "mps", "meter per second", "meters per second",
            "metre per second", "metres per second", "meter/second", "meters/second"
        ),
        1.0, 1.0
    );

    /** Convert a value in this unit to its dimension's base unit. */
    fun toBase(value: Double): Double = when (this) {
        FAHRENHEIT -> (value - 32.0) * toBaseFactor
        KELVIN -> value - 273.15
        else -> value * toBaseFactor
    }

    /** Convert a value in the dimension's base unit into this unit. */
    fun fromBase(value: Double): Double = when (this) {
        FAHRENHEIT -> value * fromBaseFactor + 32.0
        KELVIN -> value + 273.15
        else -> value * fromBaseFactor
    }

    /** Pick singular wording only when the displayed quantity is exactly one. */
    fun labelFor(value: Double): String =
        if (abs(value) == 1.0) singularLabel else pluralLabel

    companion object {
        private val WHITESPACE = Regex("\\s+")

        /** Resolve an already-normalized spoken name or symbol without guessing. */
        fun fromAlias(alias: String): UnitType? {
            val normalized = alias.trim().lowercase().replace(WHITESPACE, " ")
            return entries.firstOrNull { normalized in it.aliases }
        }
    }
}
