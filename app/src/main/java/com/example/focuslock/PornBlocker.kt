package com.example.focuslock

import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

object PornBlocker {

    private val browserPackages = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.sec.android.app.sbrowser",
        "org.mozilla.firefox",
        "org.mozilla.fenix",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.duckduckgo.mobile.android",
        "com.mi.globalbrowser",
        "com.android.browser",
        "com.UCMobile.intl",
        "com.google.android.googlequicksearchbox",
        "com.reddit.frontpage"
    )

    private val blockedDomainsAndKeywords = listOf(
        "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn",
        "brazzers", "chaturbate", "stripchat", "bongacams", "cam4",
        "spankbang", "eporner", "tube8", "txxx", "beeg", "youjizz",
        "tnaflix", "drtuber", "nuvid", "sunporno", "pornone", "hqporner",
        "nhentai", "hanime", "hentaihaven", "rule34", "e621", "gelbooru",
        "onlyfans", "fansly", "erome", "fapello", "motherless", "livejasmin",
        "porn", "xxx", "nsfw", "hentai", "milf", "blowjob", "handjob",
        "camgirl", "sexvideo", "adultvideo", "فیلم سوپر", "سکس", "سکسی", "پورن"
    )

    private val keywordRegex = Regex(
        "\\b(" + blockedDomainsAndKeywords.joinToString("|") { Regex.escape(it) } + ")\\b",
        RegexOption.IGNORE_CASE
    )

    private val domainRegex = Regex(
        "(pornhub|xvideos|xnxx|xhamster|redtube|youporn|brazzers|chaturbate|spankbang|eporner|nhentai|rule34|onlyfans|stripchat|livejasmin|erome)",
        RegexOption.IGNORE_CASE
    )

    fun isBrowserOrSearchApp(packageName: String): Boolean {
        return browserPackages.contains(packageName) ||
            packageName.contains("browser", ignoreCase = true)
    }

    fun scanBrowserWindow(
        root: AccessibilityNodeInfo?,
        checkPorn: Boolean,
        blockedWebsites: Set<String>
    ): Pair<Boolean, String?> {
        if (root == null) return Pair(false, null)

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < 150) {
            val node = queue.removeFirst()
            visited++

            val viewId = node.viewIdResourceName.orEmpty().lowercase(Locale.US)
            val isUrlBar = viewId.contains("url") ||
                viewId.contains("omnibox") ||
                viewId.contains("address")
            val isSearchOrUrl = isUrlBar || viewId.contains("search") || node.isEditable

            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            val lowerText = text.lowercase(Locale.US)

            if (blockedWebsites.isNotEmpty() && isUrlBar && text.isNotEmpty() && !node.isFocused) {
                for (site in blockedWebsites) {
                    val clean = site.lowercase(Locale.US)
                    if (clean.isNotEmpty() && lowerText.contains(clean)) {
                        return Pair(false, clean)
                    }
                }
            }

            if (checkPorn) {
                if (text.isNotEmpty()) {
                    if (isSearchOrUrl && (domainRegex.containsMatchIn(text) || keywordRegex.containsMatchIn(text))) {
                        return Pair(true, null)
                    }
                    if (domainRegex.containsMatchIn(text)) {
                        return Pair(true, null)
                    }
                }
                if (desc.isNotEmpty() && domainRegex.containsMatchIn(desc)) {
                    return Pair(true, null)
                }
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) queue.add(child)
            }
        }
        return Pair(false, null)
    }
}
