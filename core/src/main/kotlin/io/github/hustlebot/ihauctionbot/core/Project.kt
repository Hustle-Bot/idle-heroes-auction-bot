package io.github.hustlebot.ihauctionbot.core

/**
 * The project on GitHub. The app has no internet access: its "Check for updates" button only opens [RELEASES_PAGE] in
 * the browser, the app itself downloads nothing.
 */
object Project {

    /** The public repo of the app ("owner/name"). */
    const val PUBLIC_REPO = "Hustle-Bot/idle-heroes-auction-bot"

    /** Releases page of the app (opened in the browser). */
    const val RELEASES_PAGE = "https://github.com/$PUBLIC_REPO/releases"
}
