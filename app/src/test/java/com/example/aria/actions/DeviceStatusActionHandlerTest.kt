package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceStatusActionHandlerTest {

    @Test
    fun `battery status reports level and charging state`() {
        val battery = FakeBatteryProvider(levelValue = 73, chargingValue = true)
        val handler = DeviceStatusActionHandler(
            batteryProvider = battery,
            networkProvider = FakeNetworkProvider(),
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("Battery is at 73 percent and charging."),
            handler.handle(AssistantCommand.BatteryLevel)
        )
        assertEquals(listOf("level", "isCharging"), battery.calls)
    }

    @Test
    fun `battery status reports when the device is not charging`() {
        val battery = FakeBatteryProvider(levelValue = 18, chargingValue = false)
        val handler = DeviceStatusActionHandler(
            batteryProvider = battery,
            networkProvider = FakeNetworkProvider(),
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("Battery is at 18 percent and not charging."),
            handler.handle(AssistantCommand.BatteryLevel)
        )
    }

    @Test
    fun `connected wifi is named explicitly`() {
        val network = FakeNetworkProvider(connectedValue = true, networkTypeValue = "Wi-Fi")
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = network,
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("You are connected to Wi-Fi."),
            handler.handle(AssistantCommand.NetworkStatus)
        )
        assertEquals(listOf("isConnected", "networkType"), network.calls)
    }

    @Test
    fun `offline status is explicit and does not query an absent network type`() {
        val network = FakeNetworkProvider(connectedValue = false, networkTypeValue = "Wi-Fi")
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = network,
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("You are not connected to the internet."),
            handler.handle(AssistantCommand.NetworkStatus)
        )
        assertEquals(listOf("isConnected"), network.calls)
    }

    @Test
    fun `connected network without a known type uses a neutral internet message`() {
        val network = FakeNetworkProvider(connectedValue = true, networkTypeValue = null)
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = network,
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("You are connected to the internet."),
            handler.handle(AssistantCommand.NetworkStatus)
        )
    }

    @Test
    fun `other network types are reported as a connection method`() {
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(true, "mobile data"),
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.Success("You are connected via mobile data."),
            handler.handle(AssistantCommand.NetworkStatus)
        )
    }

    @Test
    fun `current time uses a twelve hour clock and an uppercase meridiem`() {
        val clock = FakeClockProvider(timeValue = LocalTime.of(15, 45))
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(),
            clockProvider = clock
        )

        assertEquals(
            ExecutionResult.Success("It is 3:45 PM."),
            handler.handle(AssistantCommand.CurrentTime)
        )
        assertEquals(listOf("currentTime"), clock.calls)
    }

    @Test
    fun `midnight and noon format without a leading zero`() {
        val clock = FakeClockProvider(timeValue = LocalTime.MIDNIGHT)
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(),
            clockProvider = clock
        )

        assertEquals(
            ExecutionResult.Success("It is 12:00 AM."),
            handler.handle(AssistantCommand.CurrentTime)
        )
        clock.timeValue = LocalTime.NOON
        assertEquals(
            ExecutionResult.Success("It is 12:00 PM."),
            handler.handle(AssistantCommand.CurrentTime)
        )
    }

    @Test
    fun `current date includes weekday full month and ordinal day`() {
        val clock = FakeClockProvider(dateValue = LocalDate.of(2026, 12, 5))
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(),
            clockProvider = clock
        )

        assertEquals(
            ExecutionResult.Success("Today is Saturday, December 5th."),
            handler.handle(AssistantCommand.CurrentDate)
        )
        assertEquals(listOf("currentDate"), clock.calls)
    }

    @Test
    fun `date suffix handles teen exceptions and twenty first`() {
        val clock = FakeClockProvider(dateValue = LocalDate.of(2026, 11, 11))
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(),
            clockProvider = clock
        )

        assertEquals(
            ExecutionResult.Success("Today is Wednesday, November 11th."),
            handler.handle(AssistantCommand.CurrentDate)
        )
        clock.dateValue = LocalDate.of(2026, 11, 21)
        assertEquals(
            ExecutionResult.Success("Today is Saturday, November 21st."),
            handler.handle(AssistantCommand.CurrentDate)
        )
    }

    @Test
    fun `a command outside this handler is not reported as success`() {
        val handler = DeviceStatusActionHandler(
            batteryProvider = FakeBatteryProvider(),
            networkProvider = FakeNetworkProvider(),
            clockProvider = FakeClockProvider()
        )

        assertEquals(
            ExecutionResult.NotSupported(ActionMessages.UNEXPECTED),
            handler.handle(AssistantCommand.Unknown("make me a sandwich"))
        )
    }
}

class FakeBatteryProvider(
    var levelValue: Int = 73,
    var chargingValue: Boolean = true
) : BatteryProvider {
    val calls: MutableList<String> = mutableListOf()

    override fun level(): Int {
        calls += "level"
        return levelValue
    }

    override fun isCharging(): Boolean {
        calls += "isCharging"
        return chargingValue
    }
}

class FakeNetworkProvider(
    var connectedValue: Boolean = true,
    var networkTypeValue: String? = "Wi-Fi"
) : NetworkProvider {
    val calls: MutableList<String> = mutableListOf()

    override fun isConnected(): Boolean {
        calls += "isConnected"
        return connectedValue
    }

    override fun networkType(): String? {
        calls += "networkType"
        return networkTypeValue
    }
}

class FakeClockProvider(
    var timeValue: LocalTime = LocalTime.of(15, 45),
    var dateValue: LocalDate = LocalDate.of(2026, 12, 5)
) : ClockProvider {
    val calls: MutableList<String> = mutableListOf()

    override fun currentTime(): LocalTime {
        calls += "currentTime"
        return timeValue
    }

    override fun currentDate(): LocalDate {
        calls += "currentDate"
        return dateValue
    }
}
