package dk.mustache.dagrofa.core.studio

import java.awt.Color

internal object CadencePalette {
    val primary = Color(0xCE, 0x00, 0x29)
    val positive = Color(0x60, 0x94, 0x33)
    val warning = Color(0xF0, 0xC9, 0x47)
    val backgroundDark = Color(0x1C, 0x1C, 0x1A)
    val stageGlow = Color(0xCE, 0x00, 0x29, 64)
    val surface = Color(0xFF, 0xFF, 0xFF)

    val onDark = Color(0xFF, 0xFF, 0xFF)
    val onDarkMuted = Color(255, 255, 255, 178)
    val onDarkFaint = Color(255, 255, 255, 128)
    val onDarkGhost = Color(255, 255, 255, 115)

    val dialTrack = Color(255, 255, 255, 20)
    val dialTick = Color(255, 255, 255, 46)

    val pillPrimary = primary
    val pillPrimaryHover = Color(0xA5, 0x00, 0x21)
    val pillSecondary = Color(255, 255, 255, 28)
    val pillSecondaryHover = Color(255, 255, 255, 48)
    val pillDisabled = Color(255, 255, 255, 14)
}
