package com.anas_mugally.videodownloader.data

import android.webkit.CookieManager
import java.net.URI

enum class LoginPlatform(
    val id: String,
    val displayName: String,
    val homeUrl: String,
    val loginUrl: String,
    val cookieDomains: List<String>,
    val authCookieNames: Set<String>,
) {
    YOUTUBE(
        id = "youtube",
        displayName = "YouTube",
        homeUrl = "https://m.youtube.com/",
        loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F",
        cookieDomains = listOf("youtube.com", "google.com", "youtu.be"),
        authCookieNames = setOf("SAPISID", "SID", "LOGIN_INFO", "__Secure-3PSID", "__Secure-1PSID"),
    ),
    FACEBOOK(
        id = "facebook",
        displayName = "Facebook",
        homeUrl = "https://m.facebook.com/",
        loginUrl = "https://m.facebook.com/login/",
        cookieDomains = listOf("facebook.com", "fb.com"),
        authCookieNames = setOf("c_user", "xs"),
    ),
    INSTAGRAM(
        id = "instagram",
        displayName = "Instagram",
        homeUrl = "https://www.instagram.com/",
        loginUrl = "https://www.instagram.com/accounts/login/",
        cookieDomains = listOf("instagram.com"),
        authCookieNames = setOf("sessionid", "ds_user_id"),
    ),
    X(
        id = "x",
        displayName = "X / Twitter",
        homeUrl = "https://x.com/",
        loginUrl = "https://x.com/i/flow/login",
        cookieDomains = listOf("x.com", "twitter.com"),
        authCookieNames = setOf("auth_token", "ct0"),
    ),
    TIKTOK(
        id = "tiktok",
        displayName = "TikTok",
        homeUrl = "https://www.tiktok.com/",
        loginUrl = "https://www.tiktok.com/login",
        cookieDomains = listOf("tiktok.com"),
        authCookieNames = setOf("sessionid", "sessionid_ss", "sid_tt"),
    ),
    REDDIT(
        id = "reddit",
        displayName = "Reddit",
        homeUrl = "https://www.reddit.com/",
        loginUrl = "https://www.reddit.com/login/",
        cookieDomains = listOf("reddit.com", "redd.it"),
        authCookieNames = setOf("token_v2", "reddit_session"),
    ),
    VIMEO(
        id = "vimeo",
        displayName = "Vimeo",
        homeUrl = "https://vimeo.com/",
        loginUrl = "https://vimeo.com/log_in",
        cookieDomains = listOf("vimeo.com"),
        authCookieNames = setOf("vimeo", "vuid"),
    ),
    DAILYMOTION(
        id = "dailymotion",
        displayName = "Dailymotion",
        homeUrl = "https://www.dailymotion.com/",
        loginUrl = "https://www.dailymotion.com/signin",
        cookieDomains = listOf("dailymotion.com"),
        authCookieNames = setOf("access_token", "sid"),
    ),
    TWITCH(
        id = "twitch",
        displayName = "Twitch",
        homeUrl = "https://m.twitch.tv/",
        loginUrl = "https://www.twitch.tv/login",
        cookieDomains = listOf("twitch.tv"),
        authCookieNames = setOf("auth-token", "login"),
    ),
    PINTEREST(
        id = "pinterest",
        displayName = "Pinterest",
        homeUrl = "https://www.pinterest.com/",
        loginUrl = "https://www.pinterest.com/login/",
        cookieDomains = listOf("pinterest.com"),
        authCookieNames = setOf("_pinterest_sess", "_auth"),
    ),
    THREADS(
        id = "threads",
        displayName = "Threads",
        homeUrl = "https://www.threads.net/",
        loginUrl = "https://www.threads.net/login",
        cookieDomains = listOf("threads.net", "threads.com", "instagram.com"),
        authCookieNames = setOf("sessionid", "ds_user_id"),
    ),
    SOUNDCLOUD(
        id = "soundcloud",
        displayName = "SoundCloud",
        homeUrl = "https://m.soundcloud.com/",
        loginUrl = "https://soundcloud.com/signin",
        cookieDomains = listOf("soundcloud.com"),
        authCookieNames = setOf("oauth_token"),
    ),
}

object PlatformCookieManager {
    private val wvRegex = Regex(""";\s*wv\b""", RegexOption.IGNORE_CASE)
    private val versionRegex = Regex("""Version/\d+\.\d+\s*""", RegexOption.IGNORE_CASE)

    fun platformForUrl(url: String): LoginPlatform? {
        val host = runCatching { URI(url.trim()).host?.lowercase()?.trimEnd('.') }.getOrNull()
            ?: return null
        return LoginPlatform.entries.firstOrNull { platform ->
            platform.cookieDomains.any { dom -> host == dom || host.endsWith(".$dom") }
        }
    }

    fun browserUserAgent(defaultUa: String): String =
        defaultUa
            .replace(wvRegex, "")
            .replace(versionRegex, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

    fun formatNetscapeCookies(
        domainCookiePairs: List<Pair<String, String>>,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String? {
        val expiry = nowEpochSeconds + 30L * 86_400L
        val seen = LinkedHashMap<String, String>()
        for ((rawDomain, rawHeader) in domainCookiePairs) {
            val cleanDomain = rawDomain.trim().lowercase().trimStart('.')
            if (cleanDomain.isBlank() || rawHeader.isBlank()) continue
            val netscapeDomain = ".$cleanDomain"
            rawHeader.split(';').forEach { entry ->
                val trimmed = entry.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) return@forEach
                val name = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (name.isEmpty() || name.contains('\t') || name.contains('\n') || value.contains('\n')) return@forEach
                val key = "$netscapeDomain|$name"
                seen[key] = "$netscapeDomain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value"
            }
        }
        if (seen.isEmpty()) return null
        return "# Netscape HTTP Cookie File\n" + seen.values.joinToString("\n") + "\n"
    }

    fun getCookieHeaderForUrl(url: String): String? = runCatching {
        CookieManager.getInstance().getCookie(url)?.trim()?.takeIf(String::isNotEmpty)
    }.getOrNull()

    fun isSignedIn(platform: LoginPlatform): Boolean {
        return runCatching {
            val manager = CookieManager.getInstance()
            platform.cookieDomains.any { domain ->
                val raw = manager.getCookie("https://www.$domain/")
                    ?: manager.getCookie("https://$domain/")
                    ?: return@any false
                val names = raw.split(';')
                    .mapNotNull { part -> part.substringBefore('=').trim().takeIf(String::isNotEmpty) }
                    .toSet()
                platform.authCookieNames.any { it in names }
            }
        }.getOrDefault(false)
    }

    fun signedInPlatforms(): Set<LoginPlatform> =
        LoginPlatform.entries.filter(::isSignedIn).toSet()

    fun exportNetscapeCookiesForUrl(url: String): String? {
        return runCatching {
            val manager = CookieManager.getInstance()
            val pairs = mutableListOf<Pair<String, String>>()
            val platform = platformForUrl(url)
            if (platform != null) {
                if (!isSignedIn(platform)) return@runCatching null
                platform.cookieDomains.forEach { domain ->
                    val raw = manager.getCookie("https://www.$domain/")
                        ?: manager.getCookie("https://$domain/")
                    if (!raw.isNullOrBlank()) {
                        pairs += domain to raw
                    }
                }
            } else {
                val host = URI(url.trim()).host?.lowercase()?.trimEnd('.') ?: return@runCatching null
                val raw = manager.getCookie(url)
                if (!raw.isNullOrBlank()) {
                    pairs += host to raw
                }
            }
            if (pairs.isEmpty()) null else formatNetscapeCookies(pairs)
        }.getOrNull()
    }

    fun clearPlatformCookies(platform: LoginPlatform) {
        runCatching {
            val manager = CookieManager.getInstance()
            platform.cookieDomains.forEach { domain ->
                val targets = listOf("https://$domain/", "https://www.$domain/", "https://m.$domain/")
                targets.forEach { target ->
                    val raw = manager.getCookie(target) ?: return@forEach
                    raw.split(';').forEach { entry ->
                        val name = entry.substringBefore('=').trim()
                        if (name.isNotEmpty()) {
                            manager.setCookie(target, "$name=; Max-Age=0; Path=/; Domain=.$domain")
                            manager.setCookie(target, "$name=; Max-Age=0; Path=/")
                        }
                    }
                }
            }
            manager.flush()
        }
    }

    fun clearAllCookies() {
        runCatching {
            val manager = CookieManager.getInstance()
            manager.removeAllCookies(null)
            manager.flush()
        }
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }
}
