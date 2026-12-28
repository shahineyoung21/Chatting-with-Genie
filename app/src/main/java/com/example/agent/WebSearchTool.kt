package com.example.agent

import com.example.model.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class WebSearchTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    suspend fun search(query: String, preferredLanguage: AppLanguage): String =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@withContext "Empty search query."

            val results = mutableListOf<String>()

            // 1. DuckDuckGo Instant Answer API
            runCatching {
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
                val request = Request.Builder()
                    .url(ddgUrl)
                    .header("User-Agent", "GenieAndroidAgent/1.0")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        if (body.isNotBlank()) {
                            val json = JSONObject(body)
                            val abstractText = json.optString("AbstractText").trim()
                            val answer = json.optString("Answer").trim()
                            if (answer.isNotEmpty()) {
                                results.add("Instant Answer: $answer")
                            }
                            if (abstractText.isNotEmpty()) {
                                val source = json.optString("AbstractSource").trim()
                                results.add("Summary ($source): $abstractText")
                            }
                            val related = json.optJSONArray("RelatedTopics")
                            if (related != null) {
                                var count = 0
                                for (i in 0 until related.length()) {
                                    if (count >= 3) break
                                    val item = related.optJSONObject(i) ?: continue
                                    val text = item.optString("Text").trim()
                                    if (text.isNotEmpty()) {
                                        results.add("- $text")
                                        count++
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Wikipedia OpenSearch + Summary (Arabic or English depending on query/language)
            val hasArabic = cleanQuery.any { it in '\u0600'..'\u06FF' }
            val wikiLang = if (hasArabic || preferredLanguage == AppLanguage.AR) "ar" else "en"
            runCatching {
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val wikiSearchUrl =
                    "https://$wikiLang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=3&format=json&utf8=1"
                val request = Request.Builder()
                    .url(wikiSearchUrl)
                    .header("User-Agent", "GenieAndroidAgent/1.0")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        if (body.isNotBlank()) {
                            val json = JSONObject(body)
                            val searchArr = json.optJSONObject("query")?.optJSONArray("search")
                            if (searchArr != null) {
                                for (i in 0 until minOf(3, searchArr.length())) {
                                    val obj = searchArr.optJSONObject(i) ?: continue
                                    val title = obj.optString("title")
                                    val snippet = obj.optString("snippet")
                                        .replace(Regex("<[^>]*>"), "")
                                        .trim()
                                    if (title.isNotEmpty() && snippet.isNotEmpty()) {
                                        results.add("Wikipedia [$title]: $snippet")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (results.isEmpty()) {
                "No live web snippets found for '$cleanQuery'. Answer using verified reasoning and clearly note if real-time confirmation is unavailable."
            } else {
                results.joinToString("\n").take(2500)
            }
        }
}
