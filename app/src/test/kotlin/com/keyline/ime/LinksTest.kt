package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class LinksTest {
    private fun check(from: String, to: String) = assertEquals(to, Links.clean(from))

    private fun stays(text: String) = check(text, text)

    @Test
    fun trackingGoes() {
        check("https://example.com/story?id=42&utm_source=news&utm_medium=email&fbclid=IwAR3x", "https://example.com/story?id=42")
        check("https://example.com/?utm_source=a", "https://example.com/")
        check("https://example.com?gclid=a", "https://example.com")
        check("HTTPS://Example.com/A?UTM_Source=a&B=c", "HTTPS://Example.com/A?B=c")
        check("https://example.com/a?utm_source=x#part-2", "https://example.com/a#part-2")
    }

    @Test
    fun theRestStaysAsItWas() {
        stays("https://example.com/a?b=%20c+d&&e&utm=1&ref=home#utm_source=x")
        stays("https://example.com/?redirect=https%3A%2F%2Fa.com%2F%3Futm_source%3Dx")
        stays("https://en.wikipedia.org/wiki/Mercury_(planet)")
        stays("http://localhost:8080/?si=1")
        stays("no link, but utm_source=x and ://")
        stays("https://")
        stays("")
    }

    @Test
    fun someOnlyOnTheirSite() {
        check("https://youtu.be/abc123?si=XyZ&t=90", "https://youtu.be/abc123?t=90")
        check("https://www.youtube.com/watch?v=abc&list=PL1&pp=x", "https://www.youtube.com/watch?v=abc&list=PL1")
        stays("https://example.com/?si=XyZ&t=90")
        stays("https://notyoutube.com/?si=XyZ")
        check("https://open.spotify.com/track/1?si=2", "https://open.spotify.com/track/1")
        check("https://x.com/a/status/1?s=46&t=abc", "https://x.com/a/status/1")
        stays("https://x.com/search?q=cats&s=1")
        check("https://www.facebook.com/a/posts/1?__cft__%5B0%5D=x&__tn__=y&comment_id=2", "https://www.facebook.com/a/posts/1?comment_id=2")
        check("https://www.amazon.co.uk/dp/B00X/ref=sr_1_1?crid=1&keywords=tea&pd_rd_w=2&th=1", "https://www.amazon.co.uk/dp/B00X?keywords=tea&th=1")
        check("https://www.google.com/search?q=tea&ved=1&ei=2", "https://www.google.com/search?q=tea")
    }

    @Test
    fun linksThatPassYouOn() {
        check("https://www.google.com/url?sa=t&url=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1%26utm_source%3Dx&ved=2", "https://example.com/a?b=1")
        check("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F%3Ffbclid%3D1&h=2", "https://example.com/")
        check("https://l.instagram.com/?u=https%3A%2F%2Fexample.com%2Fa&e=1", "https://example.com/a")
        stays("https://www.instagram.com/?u=https%3A%2F%2Fexample.com")
        stays("https://www.google.com/url?q=javascript%3Aalert(1)")
        stays("https://www.google.com/url?q=%zz")
    }

    @Test
    fun linksInText() {
        check("See https://a.com/?utm_source=x. And (https://b.com/?fbclid=1)!", "See https://a.com/. And (https://b.com/)!")
        check("https://a.com/?utm_source=x\nhttps://b.com/?c=1", "https://a.com/\nhttps://b.com/?c=1")
        check("https://a.com/x_(y)?utm_source=x", "https://a.com/x_(y)")
    }
}
