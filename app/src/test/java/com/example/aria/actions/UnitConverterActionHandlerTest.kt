package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.UnitType
import org.junit.Assert.assertEquals
import org.junit.Test

class UnitConverterActionHandlerTest {

    private val handler = UnitConverterActionHandler()

    @Test
    fun `length conversions use the meter base unit`() {
        assertEquals(
            "5 meters is 16.4 feet.",
            ExecutionResult.Success("5 meters is 16.4 feet."),
            handler.handle(AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT))
        )
        assertEquals(
            "2.54 centimeters is 1 inch.",
            ExecutionResult.Success("2.54 centimeters is 1 inch."),
            handler.handle(AssistantCommand.ConvertUnit(2.54, UnitType.CENTIMETER, UnitType.INCH))
        )
    }

    @Test
    fun `mass conversions use the kilogram base unit`() {
        assertEquals(
            "1000 grams is 2.2 pounds.",
            ExecutionResult.Success("1000 grams is 2.2 pounds."),
            handler.handle(AssistantCommand.ConvertUnit(1000.0, UnitType.GRAM, UnitType.POUND))
        )
    }

    @Test
    fun `speed conversions use the meters per second base unit`() {
        assertEquals(
            "60 miles per hour is 96.56 kilometers per hour.",
            ExecutionResult.Success("60 miles per hour is 96.56 kilometers per hour."),
            handler.handle(
                AssistantCommand.ConvertUnit(
                    60.0,
                    UnitType.MILES_PER_HOUR,
                    UnitType.KILOMETERS_PER_HOUR
                )
            )
        )
    }

    @Test
    fun `temperature conversions apply their offsets`() {
        assertEquals(
            "0 degrees Celsius is 32 degrees Fahrenheit.",
            ExecutionResult.Success("0 degrees Celsius is 32 degrees Fahrenheit."),
            handler.handle(AssistantCommand.ConvertUnit(0.0, UnitType.CELSIUS, UnitType.FAHRENHEIT))
        )
        assertEquals(
            "273.15 kelvins is 0 degrees Celsius.",
            ExecutionResult.Success("273.15 kelvins is 0 degrees Celsius."),
            handler.handle(AssistantCommand.ConvertUnit(273.15, UnitType.KELVIN, UnitType.CELSIUS))
        )
        assertEquals(
            "-40 degrees Fahrenheit is -40 degrees Celsius.",
            ExecutionResult.Success("-40 degrees Fahrenheit is -40 degrees Celsius."),
            handler.handle(AssistantCommand.ConvertUnit(-40.0, UnitType.FAHRENHEIT, UnitType.CELSIUS))
        )
        assertEquals(
            "0 degrees Celsius is 273.15 kelvins.",
            ExecutionResult.Success("0 degrees Celsius is 273.15 kelvins."),
            handler.handle(AssistantCommand.ConvertUnit(0.0, UnitType.CELSIUS, UnitType.KELVIN))
        )
    }

    @Test
    fun `conversion keeps input precision and rounds the result sensibly`() {
        assertEquals(
            "1.234 meters is 4.05 feet.",
            ExecutionResult.Success("1.234 meters is 4.05 feet."),
            handler.handle(AssistantCommand.ConvertUnit(1.234, UnitType.METER, UnitType.FOOT))
        )
    }

    @Test
    fun `small converted values retain meaningful precision`() {
        assertEquals(
            "1 milligram is 0.000001 kilograms.",
            ExecutionResult.Success("1 milligram is 0.000001 kilograms."),
            handler.handle(AssistantCommand.ConvertUnit(1.0, UnitType.MILLIGRAM, UnitType.KILOGRAM))
        )
    }

    @Test
    fun `different dimensions fail instead of returning a number`() {
        assertEquals(
            "Cannot convert meters to pounds — different kinds of measurement.",
            ExecutionResult.Failure(
                "Cannot convert meters to pounds — different kinds of measurement."
            ),
            handler.handle(AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.POUND))
        )
    }
}
