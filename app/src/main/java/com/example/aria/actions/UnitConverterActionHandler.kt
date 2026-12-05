package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.UnitType
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Converts compatible units using the pure command-model base-unit factors.
 * This handler has no Android ports, permissions, or side effects.
 */
class UnitConverterActionHandler {

    fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.ConvertUnit -> convert(command)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private fun convert(command: AssistantCommand.ConvertUnit): ExecutionResult {
        if (command.from.dimension != command.to.dimension) {
            return ExecutionResult.Failure(
                "Cannot convert ${command.from.pluralLabel} to ${command.to.pluralLabel} " +
                    "— different kinds of measurement."
            )
        }

        val convertedValue = command.to.fromBase(command.from.toBase(command.value))
        if (!convertedValue.isFinite()) {
            return ExecutionResult.Failure("The converted value is outside the supported numeric range.")
        }

        val input = BigDecimal.valueOf(command.value).stripTrailingZeros()
        val result = roundedResult(convertedValue)
        val targetValue = result.toDouble()
        val message = "${input.toPlainString()} ${command.from.labelFor(command.value)} is " +
            "${result.toPlainString()} ${command.to.labelFor(targetValue)}."
        return ExecutionResult.Success(message)
    }

    /** Keep everyday answers concise while retaining precision for tiny values. */
    private fun roundedResult(value: Double): BigDecimal {
        val number = BigDecimal.valueOf(value)
        val rounded = if (value != 0.0 && abs(value) < 0.01) {
            number.round(SMALL_RESULT_CONTEXT)
        } else {
            number.setScale(2, RoundingMode.HALF_UP)
        }
        return rounded.stripTrailingZeros()
    }

    private companion object {
        val SMALL_RESULT_CONTEXT = MathContext(6, RoundingMode.HALF_UP)
    }
}
