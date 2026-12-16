package dk.mustache.dagrofa.core.studio

import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimeslotRequestTest {

    @Test
    fun the_hour_button_names_the_project_the_window_has_open() {
        assertEquals(
            "1 hour timeslot: dgfs-butik",
            slotButtonLabel(SlotLength.ONE_HOUR, "dgfs-butik", LocalTime(9, 0)),
        )
    }

    @Test
    fun the_rest_of_day_button_aims_at_16_until_the_clock_passes_it() {
        assertEquals(
            "Until 16:00: dgfs-butik",
            slotButtonLabel(SlotLength.REST_OF_DAY, "dgfs-butik", LocalTime(15, 59)),
        )
        assertEquals(
            "Rest of day: dgfs-butik",
            slotButtonLabel(SlotLength.REST_OF_DAY, "dgfs-butik", LocalTime(16, 0)),
        )
    }

    @Test
    fun each_button_asks_for_its_own_window() {
        assertEquals(LocalTime(10, 20) to LocalTime(11, 20), SlotLength.ONE_HOUR.window(LocalTime(10, 20)))
        assertEquals(LocalTime(10, 20) to LocalTime(16, 0), SlotLength.REST_OF_DAY.window(LocalTime(10, 20)))
    }

    @Test
    fun neither_button_has_a_window_left_at_2359() {
        assertNull(SlotLength.ONE_HOUR.window(LocalTime(23, 59)))
        assertNull(SlotLength.REST_OF_DAY.window(LocalTime(23, 59)))
    }
}
