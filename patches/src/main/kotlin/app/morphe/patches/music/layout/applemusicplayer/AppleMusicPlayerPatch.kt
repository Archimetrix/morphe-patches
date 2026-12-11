/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.applemusicplayer

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.layout.animatedartwork.PlayerThumbnailFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.mode.AudioVideoToggleFingerprint
import app.morphe.patches.music.video.mode.audioVideoModePatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/applemusicplayer/AppleMusicPlayerPatch;"

@Suppress("unused")
val appleMusicPlayerPatch = patch(
    name = "Morphe Player - Apple Music Player",
    description = "Shows song artwork as a full-width Apple Music-style player backdrop with a smooth lower fade."
) {
    dependsOn(sharedExtensionPatch, settingsPatch, audioVideoModePatch)
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_apple_player", summary = true)
        )

        PlayerThumbnailFingerprint.let {
            // Other player patches can insert instructions in this constructor after the
            // fingerprint is resolved. Find the actual field write again in the live method.
            val artworkField = it.instructionMatches.last().fieldReference
            val instructions = it.method.implementation?.instructions
                ?: error("Player thumbnail constructor has no implementation")
            val index = instructions.indexOfFirst { instruction ->
                instruction.opcode == Opcode.IPUT_OBJECT
                        && instruction is ReferenceInstruction
                        && instruction.reference == artworkField
            }
            check(index >= 0) { "Could not find the player thumbnail field write" }
            val register = it.method.getInstruction<TwoRegisterInstruction>(index).registerA
            it.method.addInstruction(
                index + 1,
                "invoke-static { v$register }, $EXTENSION_CLASS->onPlayerThumbnail(Landroid/widget/ImageView;)V"
            )
        }

        AudioVideoToggleFingerprint.let {
            // Refresh immediately after the song/video mode switch has broadcast its new state.
            val index = it.instructionMatches[2].index
            it.method.addInstruction(
                index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->onAudioVideoModeChanged(" +
                        "Lapp/morphe/extension/music/shared/AudioVideoModeAccess;)V"
            )

            // Capture the dispatcher when YouTube Music creates it, so the first player frame
            // already knows whether the current item is a song or a music video.
            it.classDef.methods.filter { method -> method.name == "<init>" }.forEach { method ->
                val instructions = method.implementation?.instructions ?: return@forEach
                val lastIndex = instructions.lastIndex
                if (lastIndex >= 0 && instructions[lastIndex].opcode == Opcode.RETURN_VOID) {
                    method.addInstruction(
                        lastIndex,
                        "invoke-static { p0 }, $EXTENSION_CLASS->onAudioVideoModeChanged(" +
                                "Lapp/morphe/extension/music/shared/AudioVideoModeAccess;)V"
                    )
                }
            }
        }
    }
}
