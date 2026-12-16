package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.calendar.WORKDAY_END
import dk.mustache.dagrofa.core.calendar.WorkSlot
import dk.mustache.dagrofa.core.calendar.oneHourWindow
import dk.mustache.dagrofa.core.calendar.restOfDayWindow
import kotlinx.datetime.LocalTime

internal enum class SlotLength { ONE_HOUR, REST_OF_DAY }

internal sealed interface SlotOutcome {
    data class Created(val slot: WorkSlot) : SlotOutcome

    data object TooLate : SlotOutcome

    data class Failed(val message: String) : SlotOutcome
}

internal fun SlotLength.window(now: LocalTime): Pair<LocalTime, LocalTime>? = when (this) {
    SlotLength.ONE_HOUR -> oneHourWindow(now)
    SlotLength.REST_OF_DAY -> restOfDayWindow(now)
}

internal fun slotButtonLabel(length: SlotLength, projectName: String, now: LocalTime): String =
    when (length) {
        SlotLength.ONE_HOUR -> "1 hour timeslot: $projectName"
        SlotLength.REST_OF_DAY ->
            if (now < WORKDAY_END) "Until $WORKDAY_END: $projectName" else "Rest of day: $projectName"
    }
