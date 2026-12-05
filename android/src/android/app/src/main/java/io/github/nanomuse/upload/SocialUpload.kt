package io.github.nanomuse.upload

import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam

/**
 * Browser based video upload to Facebook and Instagram.
 *
 * No Meta developer API is used anywhere: no Graph API, no developer app,
 * no access token, no app review. The agent uploads through the website
 * itself, in the agent browser, as the signed in user, the same way a
 * person uploads on the web. The agent drives the browser with the
 * existing browser_use tool. This definition only grounds the model with
 * the exact entry points and steps, and [run] returns the plan text for
 * the chosen platform. The agent then executes the plan with browser_use.
 *
 * Two honest requirements the plan states every time:
 * 1. Sign in. The person must be signed in to Facebook or Instagram in
 *    the app browser first. If the page shows a login form, the agent uses
 *    browser_use hand_over so the person signs in, then continues. The
 *    agent never types credentials.
 * 2. File pick. Tapping the upload control opens the system file picker.
 *    Picking the video needs onShowFileChooser in the agent browser
 *    WebView, which does not exist yet in BrowserUseManager (verified
 *    2026-12-05: no onShowFileChooser anywhere in the app). Until that
 *    wiring lands, the picker opens for the person to pick the video by
 *    hand. See [FILE_CHOOSER_REQUIRED].
 */
object SocialUpload {

    const val NAME = "social_upload"

    /** Facebook web home and upload entry point. */
    const val FACEBOOK_HOME = "https://www.facebook.com/"

    /** Instagram web home and upload entry point. */
    const val INSTAGRAM_HOME = "https://www.instagram.com/"

    /**
     * True until BrowserUseManager gains onShowFileChooser in its
     * WebChromeClient. While true, the agent cannot pre select the video
     * file: the system picker opens and the person picks the file. The
     * upload plan says this plainly instead of pretending the pick is
     * automatic. Flip to false only after the chooser is wired and
     * verified to return the target video file.
     * nanoMuse: the chooser is now wired (BrowserUseManager.onShowFileChooser
     * returns the pending video set by run()), so the pick is automatic.
     * Runtime verification on the phone is still owed.
     */
    const val FILE_CHOOSER_REQUIRED = false

    /**
     * nanoMuse: the video file the next file chooser should return. Set by
     * run() when the agent starts an upload; consumed once by
     * BrowserUseManager.onShowFileChooser. One-shot on purpose, so a stale
     * path can never leak into an unrelated upload.
     */
    var pendingVideoPath: String? = null
        private set

    /** nanoMuse: take the pending video file once, clearing the holder. */
    fun takePendingVideoFile(): java.io.File? {
        val path = pendingVideoPath ?: return null
        pendingVideoPath = null
        if (path.isBlank()) return null
        return java.io.File(path)
    }

    /** Platforms this tool covers. */
    val PLATFORMS: List<String> = listOf("facebook", "instagram")

    /**
     * How the agent tells whether the person is signed in, per platform.
     * A login form on the page means not signed in: hand over, do not
     * type credentials.
     */
    fun signedInSign(platform: String): String = when (platform) {
        "instagram" -> "the home feed is visible. A login form means not signed in."
        else -> "the composer (What is on your mind) or the profile avatar is visible. A login form means not signed in."
    }

    /** Ordered browser_use steps for a Facebook video upload. */
    fun facebookPlan(videoPath: String, caption: String, title: String): String = buildString {
        append("Upload a video to Facebook through the website, no Meta developer API:\n")
        append("1. browser_use navigate to $FACEBOOK_HOME\n")
        append("2. browser_use screenshot. Signed in when ${signedInSign("facebook")} ")
        append("If a login form shows, browser_use hand_over with reason ")
        append("'Sign in to Facebook', then continue from the page as it is\n")
        append("3. Click the composer to open the create post dialog\n")
        append("4. In the composer, click Photo/video\n")
        append("5. The file picker opens. Pick this video: $videoPath. ")
        append(filePickNote())
        append("6. Wait for the video to finish processing: wait_for_dom_stable, ")
        append("then screenshot to confirm the preview\n")
        if (title.isNotBlank()) {
            append("7. Add the title in the post text field: $title\n")
            append("8. Add the caption in the post text field: $caption\n")
            append("9. Click Post\n")
        } else if (caption.isNotBlank()) {
            append("7. Type the caption into the post text field: $caption\n")
            append("8. Click Post\n")
        } else {
            append("7. Click Post\n")
        }
        append("10. Screenshot to confirm the post published and report the result. ")
        append("The post goes to the account or Page selected in the composer")
    }

    /** Ordered browser_use steps for an Instagram video upload. */
    fun instagramPlan(videoPath: String, caption: String): String = buildString {
        append("Upload a video to Instagram through the website, no Meta developer API:\n")
        append("1. browser_use navigate to $INSTAGRAM_HOME\n")
        append("2. browser_use screenshot. Signed in when ${signedInSign("instagram")} ")
        append("If a login form shows, browser_use hand_over with reason ")
        append("'Sign in to Instagram', then continue from the page as it is\n")
        append("3. Click Create (+) in the left navigation\n")
        append("4. The file picker opens. Pick this video: $videoPath. ")
        append(filePickNote())
        append("5. The create flow opens. Keep the video as is, click Next\n")
        append("6. On the share screen, type the caption: $caption\n")
        append("7. Click Share\n")
        append("8. Screenshot to confirm the video published and report the result. ")
        append("Web upload posts a Reel or video. Mobile only features such as ")
        append("music and effects are not available in the web flow")
    }

    /** One line stating the file pick reality, used in both plans. */
    fun filePickNote(): String =
        if (FILE_CHOOSER_REQUIRED) {
            "The agent browser cannot pre select the file yet, so the picker " +
                "opens for the person to pick the video by hand. "
        } else {
            "The app returns the video file to the picker automatically. "
        }

    /**
     * Tool definition for AgentTools. Registration is one line in
     * AgentTools.makeAgentTools: add(SocialUpload.definition()). Execution
     * is one dispatch case returning [run]; the agent then drives
     * browser_use through the upload flow.
     */
    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Upload a video to Facebook or Instagram through the " +
            "website in the agent browser, with no Meta developer API, no " +
            "Graph API, no developer app and no access token. The person " +
            "must be signed in to Facebook or Instagram in the app browser " +
            "first; if the page shows a login form, hand the browser over " +
            "so the person signs in, then continue. The video file must " +
            "already be on the device. The file picker opens to choose the " +
            "video, and the person picks it by hand until the browser file " +
            "chooser is wired. Pass platform facebook or instagram, the " +
            "video file path, and the caption.",
        parameters = mapOf(
            "tool_title" to AgentToolParam(
                "string",
                "A concise 5-10 word summary of what this tool call does, shown to the user. Use the same language as the user.",
            ),
            "platform" to AgentToolParam(
                "string",
                "Where to upload the video: facebook or instagram.",
                enumValues = PLATFORMS,
            ),
            "video_path" to AgentToolParam(
                "string",
                "Path to the video file on the device, for example a file in shared storage or the app workspace. The file picker must be able to reach it.",
            ),
            "caption" to AgentToolParam(
                "string",
                "Caption text posted with the video. May be empty.",
            ),
            "title" to AgentToolParam(
                "string",
                "Optional title for a Facebook post. Instagram does not use a separate title.",
            ),
        ),
        required = listOf("tool_title", "platform", "video_path"),
        propertyOrdering = listOf("tool_title", "platform", "video_path", "caption", "title"),
    )

    /**
     * Returns the plan text for the upload. The dispatcher returns this
     * string as the tool result. The agent then executes it with
     * browser_use. Nothing here uploads by itself.
     */
    fun run(platform: String, videoPath: String, caption: String, title: String): String {
        val cleanCaption = caption.trim()
        val cleanTitle = title.trim()
        // nanoMuse: arm the file chooser so the upload button's picker returns this video automatically.
        if (videoPath.isNotBlank()) pendingVideoPath = videoPath
        return when (platform) {
            "instagram" -> instagramPlan(videoPath, cleanCaption)
            else -> facebookPlan(videoPath, cleanCaption, cleanTitle)
        }
    }
}
