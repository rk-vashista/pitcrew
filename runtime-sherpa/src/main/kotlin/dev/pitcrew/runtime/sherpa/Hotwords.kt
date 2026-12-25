package dev.pitcrew.runtime.sherpa

import java.io.File

/**
 * The words a command is made of, which Parakeet is nudged towards. On synthetic audio this raised the command words
 * heard from 84% to 90% and took about 15% longer to decode on a laptop; the effect on whole commands was within noise
 * (eval/README.md). Contact names and the user's own wake phrase are not here.
 */
internal object Hotwords {
    /** Measured best on the development set: higher scores start inventing these words. */
    const val SCORE: Float = 1.0f

    private val words = listOf(
        "Decline", "Reject", "Answer", "Attend", "Pause", "Play", "Next", "Previous", "Skip", "Volume", "Mute", "Unmute",
        "Messages", "Reply", "Repeat", "Stop",
    )

    /** One phrase a line, in both spellings, since the model writes capitals. */
    val lines: List<String> = words.flatMap { listOf(it, it.lowercase()) } + listOf("driving", "louder", "quieter", "Pitcrew")

    /** Writes the list beside the model it is for and returns it. */
    fun write(modelDir: File): File = File(modelDir, "pitcrew-hotwords.txt").also { it.writeText(lines.joinToString("\n", postfix = "\n")) }
}
