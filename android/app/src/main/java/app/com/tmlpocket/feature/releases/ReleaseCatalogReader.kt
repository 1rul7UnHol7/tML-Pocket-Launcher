package app.com.tmlpocket.feature.releases

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

internal fun readReleaseCatalog(
    params: JSONObject,
    preferred: TmlReleaseClient,
    cache: MutableMap<String, TmlRelease>,
    cancelled: () -> Boolean,
): JSONObject {
    val selection = params.optString("source", "auto")
    var client = when (selection) {
        "auto" -> preferred
        "gitee" -> TmlReleaseClient(TmlReleaseSource.GITEE)
        "github" -> TmlReleaseClient(TmlReleaseSource.GITHUB)
        else -> error("Invalid tModLoader download source.")
    }
    val number = params.optInt("page", 1)
    var pinnedOnly = false
    fun read(provider: TmlReleaseClient): TmlReleasePage {
        try {
            val page = provider.releases(number, cancelled)
            if (number != 1 || page.releases.isNotEmpty() || provider.source != TmlReleaseSource.GITEE) return page
        } catch (error: IOException) {
            if (provider.source != TmlReleaseSource.GITEE || number != 1 || cancelled() || Thread.currentThread().isInterrupted) throw error
        }
        return provider.giteeWebCatalog(cancelled)
    }
    fun pinned(): TmlReleasePage {
        pinnedOnly = true
        return TmlReleasePage(if (client.source == TmlReleaseSource.GITEE) TmlReleaseClient.verifiedGiteeReleases() else listOf(client.source.defaultRelease()), false)
    }
    val page = try {
        read(client)
    } catch (first: IOException) {
        if (number != 1 || cancelled() || Thread.currentThread().isInterrupted) throw first
        if (selection == "auto") {
            val alternate = TmlReleaseClient(TmlReleaseSource.entries.first { it != client.source })
            try {
                read(alternate).also { client = alternate }
            } catch (second: IOException) {
                if (cancelled() || Thread.currentThread().isInterrupted) throw second
                pinned()
            }
        } else if (client.source == TmlReleaseSource.GITEE) pinned() else throw first
    }
    val entries = JSONArray()
    for (release in page.releases) {
        val key = client.source.key(release.id)
        cache[key] = release
        entries.put(JSONObject().put("id", key).put("tag", release.tag).put("name", release.name)
            .put("preview", release.preview).put("size", release.size).put("publishedAt", release.publishedAt))
    }
    return JSONObject().put("source", client.source.name.lowercase()).put("pinnedOnly", pinnedOnly)
        .put("hasMore", page.hasMore).put("releases", entries)
}
