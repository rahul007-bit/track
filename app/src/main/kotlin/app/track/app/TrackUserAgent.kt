package app.track.app

/**
 * User-Agent sent to track's own servers: "track/<versionName> (<versionCode>; Android)".
 * It carries only the app version so server logs show which builds are in use.
 */
val trackUserAgent: String = "track/${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}; Android)"
