package com.volvasight.muvyn.data.source.youtube

/** One way of asking YouTube's player for streams. Tried in order; the list is the one place to edit when YouTube breaks a client. */
data class YtClient(val name: String, val version: String, val id: Int, val userAgent: String, val extra: Map<String, String>)

/** Never IOS or ANDROID: they return only SABR links with no `url`. */
val YT_CLIENTS: List<YtClient> = listOf(
    YtClient(
        "IOS_PRODUCER", "0.147.945", 92,
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82"),
    ),
    YtClient(
        "VISIONOS", "1.02", 101,
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        mapOf("deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1", "osName" to "visionOS", "osVersion" to "26.5.23O471"),
    ),
    YtClient(
        "ANDROID_VR", "1.65.10", 28,
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        mapOf("deviceMake" to "Oculus", "deviceModel" to "Quest 3", "androidSdkVersion" to "32", "osName" to "Android", "osVersion" to "12L"),
    ),
)
