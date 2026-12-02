package com.example.system

import android.content.Context
import com.example.data.model.ChatImageItem
import com.example.data.model.SwiftResearchReport
import com.example.data.model.SwiftWebSource
import com.example.util.OkHttpSwiftTransport
import com.example.util.SwiftHttpTransport
import com.example.util.SwiftNetworkMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * SWIFT Live Web Search & Cited Research Engine.
 * Aggregates Wikipedia Search/Summary APIs, DuckDuckGo Instant Answers, and attributed Wikimedia/Openverse images
 * into structured [SwiftResearchReport] outputs with clickable source links — zero invented facts.
 */
object SwiftResearchEngine {

    private const val USER_AGENT = "SWIFT-Research/3.0 (https://github.com/st3rlight/swift)"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val defaultTransport: SwiftHttpTransport by lazy {
        OkHttpSwiftTransport(client)
    }

    suspend fun research(
        context: Context,
        rawQuery: String,
        includeImages: Boolean = true,
        transport: SwiftHttpTransport = defaultTransport
    ): Result<SwiftResearchReport> = withContext(Dispatchers.IO) {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a topic or question to research."))
        }
        val net = SwiftNetworkMonitor.getInstance(context).refresh()
        if (!net.isOnline) {
            return@withContext Result.failure(IllegalStateException("Internet connection required for Live Web Research."))
        }

        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val collectedSources = mutableListOf<SwiftWebSource>()
        val summaryBullets = mutableListOf<String>()

        // 1. DuckDuckGo Instant Answer API
        val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
        val ddgRes = transport.execute("GET", ddgUrl, mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json"))
        if (ddgRes.isSuccessful && ddgRes.body.isNotBlank()) {
            parseDuckDuckGo(ddgRes.body, collectedSources, summaryBullets)
        }

        // 2. Wikipedia Open Search API
        val wikiSearchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=4&format=json"
        val wikiSearchRes = transport.execute("GET", wikiSearchUrl, mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json"))
        if (wikiSearchRes.isSuccessful && wikiSearchRes.body.isNotBlank()) {
            parseWikipediaSearch(wikiSearchRes.body, collectedSources, summaryBullets)
        }

        // 3. Real Web Image Results if requested
        val relatedImages: List<ChatImageItem> = if (includeImages) {
            SwiftImageAssistant.searchWebImages(context, cleanQuery, transport, limit = 4)
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val uniqueSources = collectedSources
            .distinctBy { it.url }
            .take(8)

        if (uniqueSources.isEmpty() && summaryBullets.isEmpty() && relatedImages.isEmpty()) {
            return@withContext Result.success(
                SwiftResearchReport(
                    query = cleanQuery,
                    summaryMarkdown = "No live encyclopedia or instant web sources matched **\"$cleanQuery\"**. Try refining the keywords or using broader terms.",
                    sources = emptyList(),
                    relatedImages = emptyList()
                )
            )
        }

        val markdown = buildString {
            appendLine("## Research Summary: $cleanQuery")
            appendLine()
            if (summaryBullets.isNotEmpty()) {
                summaryBullets.distinct().take(5).forEach { bullet ->
                    appendLine("- $bullet")
                }
                appendLine()
            }
            if (uniqueSources.isNotEmpty()) {
                appendLine("### Verified Sources")
                uniqueSources.forEachIndexed { index, src ->
                    appendLine("${index + 1}. **[${src.title}](${src.url})** (`${src.domain}`)")
                    if (src.snippet.isNotBlank()) {
                        appendLine("   ${src.snippet}")
                    }
                }
            }
        }.trim()

        Result.success(
            SwiftResearchReport(
                query = cleanQuery,
                summaryMarkdown = markdown,
                sources = uniqueSources,
                relatedImages = relatedImages
            )
        )
    }

    internal fun parseDuckDuckGo(
        rawJson: String,
        sourcesOut: MutableList<SwiftWebSource>,
        bulletsOut: MutableList<String>
    ) {
        try {
            val root = JSONObject(rawJson)
            val abstractText = root.optString("AbstractText", "").trim()
            val abstractUrl = root.optString("AbstractURL", "").trim()
            val heading = root.optString("Heading", "").trim()
            if (abstractText.isNotBlank()) {
                bulletsOut.add(abstractText)
            }
            if (abstractUrl.isNotBlank()) {
                sourcesOut.add(
                    SwiftWebSource(
                        title = heading.ifBlank { root.optString("AbstractSource", "Reference") },
                        url = abstractUrl,
                        domain = extractDomain(abstractUrl),
                        snippet = abstractText.take(180)
                    )
                )
            }
            val topics = root.optJSONArray("RelatedTopics") ?: JSONArray()
            for (i in 0 until minOf(topics.length(), 4)) {
                val item = topics.optJSONObject(i) ?: continue
                val url = item.optString("FirstURL", "").trim()
                val text = item.optString("Text", "").trim()
                if (url.isNotBlank() && text.isNotBlank()) {
                    sourcesOut.add(
                        SwiftWebSource(
                            title = text.substringBefore(" - ").take(64),
                            url = url,
                            domain = extractDomain(url),
                            snippet = text.take(180)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    internal fun parseWikipediaSearch(
        rawJson: String,
        sourcesOut: MutableList<SwiftWebSource>,
        bulletsOut: MutableList<String>
    ) {
        try {
            val root = JSONObject(rawJson)
            val arr = root.optJSONObject("query")?.optJSONArray("search") ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title", "").trim()
                if (title.isBlank()) continue
                val snippet = obj.optString("snippet", "")
                    .replace(Regex("<[^>]*>"), "")
                    .replace("&quot;", "\"")
                    .replace("&amp;", "&")
                    .trim()
                val urlTitle = URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
                val url = "https://en.wikipedia.org/wiki/$urlTitle"
                sourcesOut.add(
                    SwiftWebSource(
                        title = title,
                        url = url,
                        domain = "en.wikipedia.org",
                        snippet = snippet.take(190),
                        publishedAt = obj.optString("timestamp", "").take(10).takeIf { it.isNotBlank() }
                    )
                )
                if (i == 0 && snippet.isNotBlank()) {
                    bulletsOut.add("$title: $snippet")
                }
            }
        } catch (_: Exception) {
        }
    }

    fun serializeSourcesToJson(sources: List<SwiftWebSource>): String? {
        if (sources.isEmpty()) return null
        val arr = JSONArray()
        sources.forEach { src ->
            arr.put(
                JSONObject().apply {
                    put("title", src.title)
                    put("url", src.url)
                    put("domain", src.domain)
                    put("snippet", src.snippet)
                    if (src.publishedAt != null) put("publishedAt", src.publishedAt)
                }
            )
        }
        return arr.toString()
    }

    fun parseSourcesFromJson(rawJson: String?): List<SwiftWebSource> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    if (url.isBlank()) continue
                    add(
                        SwiftWebSource(
                            title = obj.optString("title", "Source"),
                            url = url,
                            domain = obj.optString("domain", extractDomain(url)),
                            snippet = obj.optString("snippet", ""),
                            publishedAt = obj.optString("publishedAt", "").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extractDomain(url: String): String {
        return try {
            URI(url).host.orEmpty().removePrefix("www.").ifBlank { "web" }
        } catch (_: Exception) {
            "web"
        }
    }
}
