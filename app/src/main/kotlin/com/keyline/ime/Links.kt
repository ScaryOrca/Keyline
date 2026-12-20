package com.keyline.ime

import java.net.URLDecoder

/**
 * Takes the tracking out of web links: the parts that say who shared a link and
 * where, not which page it is. Only parts known to be for tracking go, some of them
 * only on the site that uses them; anything else may be needed, and stays. It works
 * on the link as text, so what stays is exactly as it was.
 */
internal object Links {
    private val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    /** More likely to end the sentence around a link than the link. */
    private const val AFTER = ".,;:!?)]}>'\"’”"

    /** For tracking wherever they are; any that end in _ are the start of several. */
    private val ANYWHERE = setOf(
        "utm_", "mtm_", "hsa_",
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid", "srsltid", "_ga", "_gl",
        "msclkid", "yclid", "ysclid", "twclid", "ttclid", "li_fat_id", "igshid", "epik", "sccid", "rb_clickid",
        "mc_cid", "mc_eid", "mkt_tok", "_hsenc", "_hsmi", "__hstc", "__hssc", "__hsfp", "hsctatracking",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "_openstat", "wickedid",
    )

    /** For tracking on one site, whose address has the name before its ending (amazon.com, amazon.co.uk). */
    private val ON_SITE = mapOf(
        "youtube" to setOf("si", "pp", "feature"),
        "youtu" to setOf("si", "pp", "feature"),
        "spotify" to setOf("si", "pi"),
        "instagram" to setOf("igsh"),
        "facebook" to setOf("mibextid", "rdid", "share_url", "__tn__", "__cft__[0]"),
        "tiktok" to setOf("_r", "_t", "is_from_webapp", "sender_device", "sender_web_id"),
        "reddit" to setOf("share_id", "rdt", "ref_source", "correlation_id"),
        "linkedin" to setOf("trk", "trackingid", "lipi", "midtoken", "rcm"),
        "amazon" to setOf("pd_rd_", "pf_rd_", "ref_", "crid", "sprefix", "qid", "dib", "dib_tag", "content-id"),
        "ebay" to setOf("_trkparms", "_trksid", "mkcid", "mkrid", "mkevt", "amdata"),
        "aliexpress" to setOf("spm", "scm", "pvid", "algo_pvid", "algo_expid"),
        "google" to setOf("sca_esv", "sxsrf", "ved", "ei", "gs_lp", "gs_lcp", "gs_lcrp", "sclient", "iflsig", "uact"),
    )

    /** On a post on X, which shares links with these; elsewhere on the site, s and t could be anything. */
    private val ON_POST = setOf("s", "t", "ref_src", "ref_url")

    /** Addresses that only pass you on to another, and the part that has it. */
    private val PASSES_ON = mapOf(
        "google/url" to listOf("q", "url"),
        "facebook/l.php" to listOf("u"),
        "instagram/" to listOf("u"), // l.instagram.com
        "youtube/redirect" to listOf("q"),
        "reddit/" to listOf("url"), // out.reddit.com
        "duckduckgo/l/" to listOf("uddg"),
    )

    /** How many of those may be inside each other. */
    private const val DEPTH = 3

    /** [text] with every link in it cleaned; as it was if there is nothing to take out. */
    fun clean(text: String): String {
        if ("://" !in text) return text
        return LINK.replace(text) { found ->
            val link = found.value.trimEnd { it in AFTER && !closes(it, found.value) }
            cleanLink(link, DEPTH) + found.value.substring(link.length)
        }
    }

    /** Whether [c] closes a bracket opened in [link], as in Wikipedia's "Mercury_(planet)". */
    private fun closes(c: Char, link: String) = c == ')' && link.count { it == '(' } >= link.count { it == ')' }

    private fun cleanLink(link: String, depth: Int): String {
        val hash = link.indexOf('#').let { if (it < 0) link.length else it }
        val question = link.indexOf('?').let { if (it < 0 || it > hash) hash else it }
        val hostStart = link.indexOf("://") + 3
        val pathStart = link.indexOf('/', hostStart).let { if (it < 0 || it > question) question else it }
        val host = link.substring(hostStart, pathStart).substringAfterLast('@').substringBefore(':').lowercase()
        val site = siteOf(host)
        val path = link.substring(pathStart, question)
        val parts = if (question < hash) link.substring(question + 1, hash).split('&') else emptyList()

        if (depth > 0) target(host, site, path, parts)?.let { return cleanLink(it, depth - 1) }

        val onSite = ON_SITE[site].orEmpty() + if (site in listOf("x", "twitter") && "/status/" in path) ON_POST else emptySet()
        val kept = parts.filterNot { part ->
            val name = part.substringBefore('=').replace("%5B", "[", true).replace("%5D", "]", true).lowercase()
            isIn(ANYWHERE, name) || isIn(onSite, name)
        }
        // Amazon puts one in the path: /dp/B00EXAMPLE/ref=sr_1_1.
        val ref = if (site == "amazon") path.indexOf("/ref=") else -1
        if (kept.size == parts.size && ref < 0) return link
        return link.substring(0, pathStart) + (if (ref < 0) path else path.substring(0, ref)) +
            (if (kept.isEmpty()) "" else kept.joinToString("&", prefix = "?")) + link.substring(hash)
    }

    private fun isIn(names: Set<String>, name: String) =
        name in names || names.any { it.endsWith('_') && name.startsWith(it) }

    /** "amazon" for www.amazon.co.uk; empty if there's no telling. */
    private fun siteOf(host: String): String {
        val names = host.split('.')
        if (names.size < 2) return ""
        // A short name before a country's ending is part of the ending: co.uk, com.au.
        val twoPart = names.size > 2 && names.last().length == 2 && names[names.size - 2] in setOf("co", "com")
        return names[names.size - if (twoPart) 3 else 2]
    }

    /** Where a link that only passes you on goes, or null if it isn't one. */
    private fun target(host: String, site: String, path: String, parts: List<String>): String? {
        val names = PASSES_ON["$site$path"] ?: return null
        if (path == "/" && host != "l.$site.com" && host != "out.$site.com") return null
        for (name in names) {
            val value = parts.firstOrNull { it.startsWith("$name=") }?.substringAfter('=') ?: continue
            val to = try {
                URLDecoder.decode(value, "UTF-8")
            } catch (_: IllegalArgumentException) {
                continue // not written as it should be
            }
            if (LINK.matches(to)) return to
        }
        return null
    }
}
