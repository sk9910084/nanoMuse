package io.github.nanomuse.godseye

import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam

/**
 * God's Eye View globe entry point.
 *
 * God's Eye View (bilawalsidhu/gods-eye-view, MIT) is a JavaScript and Cesium
 * 3D globe with live public signals: planes, ships, satellites, earthquakes,
 * fires, weather and public cameras. It is a WEB app, not an Android library,
 * so it is not ported to native code. This feature opens it in the agent
 * browser and guides the person to the live globe.
 *
 * Honest status, verified 2026-12-05: the official site is a landing page.
 * There is no public hosted globe to open. The hosted version is on a
 * waitlist, and the live globe runs on a computer (clone the repo, npm ci,
 * npm run dev, open http://localhost:4173). This tool never pretends the
 * landing page is the globe. It opens the site, and it tells the agent how
 * to reach the real globe.
 *
 * The agent drives the browser with the existing browser_use tool. This
 * definition only grounds the model with the exact URLs and steps, and
 * [run] returns the plan text for the chosen action.
 */
object Godseye {

    const val NAME = "godseye"

    /** Official site: project, guide, download and the hosted waitlist. */
    const val SITE_URL = "https://godseyeview.ai"

    /** Source repository, MIT licensed. */
    const val REPO_URL = "https://github.com/bilawalsidhu/gods-eye-view"

    /** Setup guide, including Docker. */
    const val GUIDE_URL = "https://godseyeview.ai/guide/"

    /** Download page: Pinokio one click installer and the repo. */
    const val DOWNLOAD_URL = "https://godseyeview.ai/download/"

    /** Waitlist for the official hosted globe. */
    const val WAITLIST_URL = "https://godseyeview.ai/online/"

    /** Local dev server address once the app runs on a computer. */
    const val LOCAL_URL = "http://localhost:4173"

    /**
     * False until the official hosted globe is public. Checked 2026-12-05:
     * the site says the hosted version is coming soon and asks visitors to
     * join the waitlist. Do not flip this to true without re-checking the
     * site, or the agent will send the person to a landing page as if it
     * were the globe.
     */
    const val HOSTED_GLOBE_AVAILABLE = false

    const val LICENSE = "MIT"

    /** Layers that need no key, per the project README. */
    val KEYLESS_LAYERS: List<String> = listOf(
        "flights", "military traffic", "ships", "satellites", "earthquakes",
        "fires", "public cameras", "weather", "radio", "launches",
    )

    /**
     * Ordered browser_use steps for opening the official site. The agent
     * executes these with browser_use; this only states them.
     */
    fun openPlan(): String = buildString {
        append("Open God's Eye View in the agent browser:\n")
        append("1. browser_use navigate to $SITE_URL\n")
        append("2. browser_use screenshot to confirm the site loaded\n")
        append("3. Tell the person what is on the page: the project, the guide, ")
        append("the download page and the hosted waitlist\n")
        append("4. Do not claim the page is the live globe. It is the project ")
        append("site. The live globe runs on a computer, see the guide action")
    }

    /**
     * How to run the live globe on a computer. Needs Node.js 24.14 or later.
     * The phone cannot run it yet.
     */
    fun localRunPlan(): String = buildString {
        append("Run the live God's Eye View globe on a computer:\n")
        append("1. git clone $REPO_URL\n")
        append("2. cd gods-eye-view\n")
        append("3. npm ci\n")
        append("4. npm run doctor\n")
        append("5. npm run dev\n")
        append("6. Open $LOCAL_URL in a browser\n")
        append("No account or API keys are needed to start. Flights, ships, ")
        append("satellites, earthquakes, public cameras, radio and launches ")
        append("work without keys. Photorealistic 3D needs a Cesium ion token ")
        append("or a Google Maps key, added through the app POWER UP panel")
    }

    /** What the globe shows, in one line for the person. */
    fun whatItShows(): String =
        "A live 3D globe of the planet with real public signals: planes, " +
            "ships, satellites, earthquakes, fires, weather and public cameras. " +
            "Click any plane, ship, satellite or camera to track it."

    /**
     * Tool definition for AgentTools. Registration is one line in
     * AgentTools.makeAgentTools: add(Godseye.definition()). Execution is
     * one dispatch case returning [run]; the agent then drives browser_use.
     */
    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Open God's Eye View, the live 3D globe with real " +
            "planes, ships, satellites, earthquakes, fires, weather and " +
            "public cameras. Action open shows the official site in the " +
            "agent browser. Action guide explains how to run the live globe " +
            "on a computer. The official hosted globe is on a waitlist, so " +
            "the site is a project page, not the live globe, and the tool " +
            "says so. Use the optional place to fly the globe to a city, " +
            "landmark or coordinates once the live globe is running.",
        parameters = mapOf(
            "tool_title" to AgentToolParam(
                "string",
                "A concise 5-10 word summary of what this tool call does, shown to the user. Use the same language as the user.",
            ),
            "action" to AgentToolParam(
                "string",
                "What to do: open shows the official site in the agent browser, guide explains how to run the live globe on a computer.",
                enumValues = listOf("open", "guide"),
            ),
            "place" to AgentToolParam(
                "string",
                "Optional place to look at on the globe: a city, a landmark, decimal coordinates, or a flight or ship to track. Only used once the live globe is running.",
            ),
        ),
        required = listOf("tool_title", "action"),
        propertyOrdering = listOf("tool_title", "action", "place"),
    )

    /**
     * Returns the plan text for the action. The dispatcher returns this
     * string as the tool result. The agent then executes it with
     * browser_use. Nothing here navigates by itself.
     */
    fun run(action: String, place: String?): String {
        val target = place?.trim().orEmpty()
        return when (action) {
            "guide" -> localRunPlan() + if (target.isNotEmpty()) {
                "\nOnce the globe is running, fly to: $target"
            } else {
                ""
            }
            else -> openPlan() + "\n" + whatItShows() +
                "\nHosted globe public: $HOSTED_GLOBE_AVAILABLE. " +
                "If the person wants the live globe now, use action guide."
        }
    }
}
