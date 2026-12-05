package io.github.nanomuse.skills

import android.content.Context
import com.openminis.app.data.repository.SkillRepository

/** App-managed instructions remain readable and can still be disabled. */
object BundledSkills {
    const val CREATOR_VERSION = "2.1.0"
    // nanoMuse: content revisions for the bundled godseye and social-upload skills.
    const val GODSEYE_VERSION = "1.0.0"
    const val SOCIAL_UPLOAD_VERSION = "1.0.0"
    // nanoMuse: content revision for the bundled offline-tts skill.
    const val OFFLINE_TTS_VERSION = "1.0.0"

    fun creator(context: Context): String =
        context.assets.open("nanomuse/skill-creator.md").bufferedReader().use { it.readText() }

    // nanoMuse: packaged skill markdown for the God's Eye globe and social upload.
    fun godseye(context: Context): String =
        context.assets.open("nanomuse/godseye.md").bufferedReader().use { it.readText() }

    fun socialUpload(context: Context): String =
        context.assets.open("nanomuse/social-upload.md").bufferedReader().use { it.readText() }

    // nanoMuse: packaged skill markdown for free offline voice (Kokoro and Piper).
    fun offlineTts(context: Context): String =
        context.assets.open("nanomuse/offline-tts.md").bufferedReader().use { it.readText() }

    fun canEdit(source: String): Boolean = source != "bundled"

    /** Preserve user-owned names and all installed state when refreshing bundled text. */
    fun creatorUpdate(
        current: SkillRepository.Skill,
        description: String,
        body: String,
        now: Long,
    ): SkillRepository.Skill? {
        if (!current.isReadOnly || current.version >= CREATOR_VERSION) return null
        return current.copy(
            description = description,
            version = CREATOR_VERSION,
            body = body,
            updatedAt = now,
        )
    }
}
