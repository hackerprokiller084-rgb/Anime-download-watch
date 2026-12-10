package com.example.security

/**
 * Maintained browser-level ad, popunder, tracker, and redirector filter list.
 * Primary HelloAnime domains are strictly protected from blocking.
 */
object AdBlockFilterList {

    const val PRIMARY_HOME_URL = "https://helloanime.in/"
    const val PRIMARY_DOMAIN = "helloanime.in"

    /** Domains that must never be blocked by ad filtering. */
    val protectedHosts: Set<String> = setOf(
        "helloanime.in",
        "www.helloanime.in"
    )

    /** Known third-party ad networks, popunder providers, push-spam, and tracker domains. */
    val blockedDomains: Set<String> = setOf(
        // Major ad networks & trackers
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "adnxs.com",
        "adsrvr.org",
        "amazon-adsystem.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "indexww.com",
        "moatads.com",
        "serving-sys.com",
        "smartadserver.com",
        "advertising.com",
        "adform.net",
        "adroll.com",
        "mediavine.com",
        "adthrive.com",
        "yieldmo.com",
        "sharethrough.com",
        "triplelift.com",
        "33across.com",
        "gumgum.com",
        "undertone.com",
        "revcontent.com",
        "mgid.com",
        "taboola.com",
        "outbrain.com",
        "zemanta.com",
        "teads.tv",
        "spotxchange.com",
        "springserve.com",
        "lkqd.net",

        // Pop-under, redirector, & aggressive streaming ad networks
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propellerclick.com",
        "propu.sh",
        "monetag.com",
        "acscdn.com",
        "adsterra.com",
        "adsterratools.com",
        "effectivegatecpm.com",
        "profitablegatecpm.com",
        "highperformanceformat.com",
        "topcreativeformat.com",
        "exoclick.com",
        "exosrv.com",
        "realsrv.com",
        "juicyads.com",
        "trafficjunky.net",
        "trafficfactory.biz",
        "trafficstars.com",
        "hilltopads.net",
        "clickadu.com",
        "clickadilla.com",
        "admaven.com",
        "ad-maven.com",
        "onclkds.com",
        "onclickads.net",
        "onclickmax.com",
        "onclickperformance.com",
        "deloplen.com",
        "dolohen.com",
        "pussl48.com",
        "bidgear.com",
        "galaksion.com",
        "evadav.com",
        "richpush.co",
        "richads.com",
        "rollerads.com",
        "zeropark.com",
        "a-ads.com",
        "coinzilla.com",
        "bitmedia.io",
        "bidvertiser.com",
        "infolinks.com",
        "chitika.net",
        "adcash.com",
        "ufpcdn.com",
        "wpadmngr.com",
        "tsyndicate.com",
        "dtscout.com",
        "clksite.com",
        "betteradsystem.com",
        "mellowads.com",
        "ero-advertising.com",
        "plugrush.com",

        // Push notification spam & hijackers
        "onesignal.com",
        "pushengage.com",
        "pushnami.com",
        "pushwoosh.com",
        "gravitec.net",
        "izooto.com",
        "subscribers.com",
        "pushcrew.com",
        "sendpulse.com",
        "webpushs.com",
        "notifpush.com",

        // Analytics, session replay, & invasive trackers
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "fullstory.com",
        "mouseflow.com",
        "crazyegg.com",
        "mixpanel.com",
        "amplitude.com",
        "mc.yandex.ru",
        "statcounter.com",
        "histats.com",
        "amung.us",
        "whos.amung.us",
        "facebook.net",
        "connect.facebook.net",
        "ads-twitter.com",
        "analytics.tiktok.com",
        "bat.bing.com",

        // Known browser crypto-miners & malware redirectors
        "coinhive.com",
        "coin-hive.com",
        "cryptoloot.pro",
        "jsecoin.com",
        "minero.cc"
    )

    /** URL path/query tokens strongly indicative of third-party ad scripts (never applied to protected hosts). */
    val suspiciousAdUrlPatterns: List<Regex> = listOf(
        Regex("/popunder[./?_-]", RegexOption.IGNORE_CASE),
        Regex("/pagead/", RegexOption.IGNORE_CASE),
        Regex("/ads/vast", RegexOption.IGNORE_CASE),
        Regex("/adserver/", RegexOption.IGNORE_CASE),
        Regex("[?&](ad_zone|popunder|clickid|ad_unit)=", RegexOption.IGNORE_CASE),
        Regex("doubleclick\\.net|googlesyndication\\.com|popads\\.net", RegexOption.IGNORE_CASE)
    )

    /** Legitimate media extensions that should never be mistakenly blocked as ad scripts. */
    val legitimateMediaExtensions: Set<String> = setOf(
        "mp4", "mkv", "webm", "m4v", "mov", "m3u8", "ts", "mpd", "vtt", "srt", "ass", "mp3", "aac"
    )
}
