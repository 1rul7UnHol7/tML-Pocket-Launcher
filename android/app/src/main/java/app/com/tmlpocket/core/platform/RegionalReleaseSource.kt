package app.com.tmlpocket.core.platform

import android.content.Context
import android.content.res.Resources
import android.telephony.TelephonyManager
import app.com.tmlpocket.feature.releases.TmlReleaseSource

/** Read the current network region independently of the launcher's display language. */
internal fun Context.regionalReleaseSource(): TmlReleaseSource =
    TmlReleaseSource.forCountry(
        runCatching { getSystemService(TelephonyManager::class.java)?.networkCountryIso }.getOrNull(),
        Resources.getSystem().configuration.locales[0].country,
    )
