package dk.mustache.dagrofa.core.studio

import dk.mustache.dagrofa.core.ai.wire.api.ProjectSummary
import dk.mustache.dagrofa.core.ai.wire.ids.ProjectId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CadenceProjectsTest {

    private val known = listOf(
        ProjectSummary(
            id = ProjectId("dagrofa-s-engros-android"),
            name = "dgfs-butik",
            path = "/Users/me/Drive/Projekter/dagrofa-s-engros-android",
        ),
        ProjectSummary(
            id = ProjectId("dagrofa-core"),
            name = "Dagrofa Core",
            path = "/Users/me/cmp_projekter/dagrofa-core",
        ),
    )

    @Test
    fun the_checkout_path_wins_over_the_ide_display_name() {
        assertEquals(
            "dagrofa-s-engros-android",
            CadenceProjects.slugForPath(
                basePath = "/Users/me/Drive/Projekter/dagrofa-s-engros-android",
                displayName = "DGFS Butik",
            ) { known },
        )
    }

    @Test
    fun a_trailing_slash_or_dot_segment_still_matches_the_same_project() {
        assertEquals(
            "dagrofa-core",
            CadenceProjects.slugForPath(
                basePath = "/Users/me/cmp_projekter/./dagrofa-core/",
                displayName = "Dagrofa Core",
            ) { known },
        )
    }

    @Test
    fun an_unknown_checkout_falls_back_to_its_directory_name_not_the_display_name() {
        assertEquals(
            "menu-spar-ios",
            CadenceProjects.slugForPath(
                basePath = "/Users/me/menu-spar-ios",
                displayName = "Menu Spar iOS",
            ) { known },
        )
    }

    @Test
    fun a_project_with_no_path_at_all_keeps_the_display_name() {
        assertEquals(
            "Scratch",
            CadenceProjects.slugForPath(basePath = null, displayName = "Scratch") { known },
        )
    }

    @Test
    fun a_registered_checkout_answers_with_the_id_it_was_saved_under() {
        assertEquals(
            ProjectId("dagrofa-core"),
            CadenceProjects.registeredIdForPath("/Users/me/cmp_projekter/dagrofa-core") { known },
        )
    }

    @Test
    fun an_unregistered_checkout_answers_nothing_rather_than_guessing_a_slug() {
        assertNull(CadenceProjects.registeredIdForPath("/Users/me/menu-spar-ios") { known })
        assertNull(CadenceProjects.registeredIdForPath(null) { known })
    }

    @Test
    fun a_freshly_registered_checkout_is_remembered_without_asking_the_server_again() {
        CadenceProjects.remember("/Users/me/menu-spar-android", ProjectId("menu-spar-android"))
        assertEquals(
            ProjectId("menu-spar-android"),
            CadenceProjects.registeredIdForPath("/Users/me/menu-spar-android") { emptyList() },
        )
    }
}
