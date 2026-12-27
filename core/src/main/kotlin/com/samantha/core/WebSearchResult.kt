package com.samantha.core

/** Plain untrusted source text; construction grants no browser authority. */
class WebSearchResult private constructor(val title: String, val url: String, val description: String?) {
    override fun toString(): String = "WebSearchResult"

    companion object {
        fun validate(title: String, url: String, description: String?): WebSearchResult? {
            if (title.length !in 1..300 || url.length !in 1..2048) return null
            if (description != null && description.length !in 1..1000) return null
            val safe = WebSearchUri.validate(url) ?: return null
            return WebSearchResult(title, safe.ascii, description)
        }
    }
}
