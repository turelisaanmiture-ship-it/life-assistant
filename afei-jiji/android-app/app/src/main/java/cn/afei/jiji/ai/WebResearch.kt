package cn.afei.jiji.ai

import android.text.Html
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class WebSource(val id: String = "", val url: String, val title: String, val excerpt: String,
    val authority: String, val organization: String, val retrievedAt: Long,
    val published: String? = null, val content: String = "", val read: Boolean = false,
    val abstractOnly: Boolean = false, val truncated: Boolean = false, val publicationId: String? = null)
@Serializable data class EvidenceQuote(val sourceId: String, val quote: String)
@Serializable data class ResearchFinding(val claim: String, val agreement: String, val evidence: List<EvidenceQuote>, val status: String = "insufficient")

interface ResearchGateway {
    suspend fun search(query: String, health: Boolean): List<WebSource>
    suspend fun read(source: WebSource): WebSource
}

object WebEvidence {
    fun validateQuery(query: String) {
        require(query.length in 3..160 && !query.contains('\n')) { "请使用简短的通用检索词" }
        require(!Regex("(?i)https?://|@|\\d{7,}|\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}|\\d+(?:\\.\\d+)?\\s*(?:kg|cm|公斤|千克|厘米|岁|%)").containsMatchIn(query)) { "公开检索只用通用关键词，不发送联系方式、生日或个人健康数值" }
    }
    fun url(value: String): HttpUrl {
        val parsed = value.toHttpUrlOrNull() ?: error("资料地址无效")
        require(parsed.scheme in setOf("http", "https") && parsed.username.isBlank() && parsed.password.isBlank()) { "资料地址无效" }
        val host = parsed.host.lowercase()
        require(host.contains('.') && host.any(Char::isLetter) && !host.contains(':') && !Regex("[0-9.]+").matches(host) &&
            host != "localhost" && listOf(".localhost", ".local", ".internal", ".test", ".invalid").none(host::endsWith)) { "资料需要公开网站地址" }
        require(parsed.port in setOf(80, 443)) { "资料地址端口不支持" }
        return parsed.newBuilder().scheme("https").port(443).fragment(null).apply {
            parsed.queryParameterNames.filter { it.startsWith("utm_") || it in setOf("fbclid", "gclid") }.forEach { removeAllQueryParameters(it) }
        }.build()
    }
    fun organization(url: String): String {
        val host = WebEvidence.url(url).host.removePrefix("www.")
        return listOf("who.int", "cdc.gov", "nih.gov", "nhs.uk", "acsm.org").firstOrNull { host == it || host.endsWith(".$it") } ?: host
    }
    fun authority(url: String): String {
        val raw = WebEvidence.url(url).host.removePrefix("www.")
        if (raw in setOf("pubmed.ncbi.nlm.nih.gov", "pmc.ncbi.nlm.nih.gov", "europepmc.org", "www.ebi.ac.uk", "ebi.ac.uk")) return "academic"
        val host = organization(url)
        return when {
            host.endsWith(".gov") || host.endsWith(".gov.cn") || host in setOf("who.int", "nhs.uk", "acsm.org") -> "public_institution"
            host.endsWith(".edu") || host in setOf("europepmc.org", "ebi.ac.uk", "pubmed.ncbi.nlm.nih.gov") -> "academic"
            else -> "webpage"
        }
    }
    fun assess(value: ResearchFinding, sources: List<WebSource>): ResearchFinding {
        require(value.claim.isNotBlank() && value.claim.length <= 300 && value.agreement in setOf("consistent", "mixed", "insufficient")) { "请简洁说明资料的一致、分歧或不足" }
        require(value.evidence.size in 1..4)
        val docs = value.evidence.map { evidence ->
            val source = sources.singleOrNull { it.id == evidence.sourceId && it.read } ?: error("需先读取这条真实来源")
            require(evidence.quote.length in 8..240 && source.content.contains(evidence.quote)) { "引文须逐字来自实际读取的内容" }
            source
        }
        val independent = docs.distinctBy { it.publicationId?.lowercase() ?: it.url }
        val organizations = independent.map { it.organization.lowercase().trim() }.distinct()
        val status = when {
            value.agreement == "mixed" -> "mixed"
            value.agreement == "consistent" && organizations.size >= 2 && docs.any { it.authority == "public_institution" } -> "compared"
            else -> "insufficient"
        }
        return value.copy(status = status)
    }
    fun authorityLabel(value: WebSource) = when (value.authority) { "public_institution" -> "公共机构／专业组织"; "academic" -> "学术资料"; else -> "一般网页" }
}

/** Keyless public search; results are leads until fetched. Search never receives the local profile. */
class WebResearchClient @Inject constructor(http: OkHttpClient, private val clock: Clock) : ResearchGateway {
    private val http = http.newBuilder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = InetAddress.getAllByName(hostname).toList().also { addresses ->
                require(addresses.isNotEmpty() && addresses.none { address -> address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress ||
                    (address.address.size == 16 && (address.address[0].toInt() and 254) == 252) ||
                    (address.address.size == 4 && (address.address[0].toInt() and 255) == 100 && (address.address[1].toInt() and 255) in 64..127) }) { "无法读取这个公开资料地址" }
            }
        }).build()
    override suspend fun search(query: String, health: Boolean): List<WebSource> {
        WebEvidence.validateQuery(query)
        val found = mutableListOf<WebSource>()
        val scope = if (health) " (site:cdc.gov OR site:who.int OR site:nhs.uk OR site:acsm.org)" else ""
        val search = "https://www.bing.com/search".toHttpUrlOrNull()!!.newBuilder().addQueryParameter("format", "rss").addQueryParameter("q", query + scope).build()
        optionalLookup {
            val xml = get(search, 180_000).first
            require(xml.contains("<rss", true))
            Regex("<item(?:\\s[^>]*)?>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE).findAll(xml).take(8).forEach { item ->
                fun field(name: String): String = Regex("<$name(?:\\s[^>]*)?>([\\s\\S]*?)</$name>", RegexOption.IGNORE_CASE).find(item.groupValues[1])?.groupValues?.get(1)?.let(::plain).orEmpty()
                runCatching {
                    val url = WebEvidence.url(field("link")).toString()
                    found += WebSource(url = url, title = field("title").take(180), excerpt = field("description").take(400), authority = WebEvidence.authority(url), organization = WebEvidence.organization(url), retrievedAt = clock.millis(), published = field("pubDate").takeIf { it.isNotBlank() }?.take(60))
                }
            }
        }
        if (health) {
            listOf(
                "https://www.cdc.gov/physical-activity-basics/guidelines/adults.html" to "CDC · 成人身体活动指南",
                "https://www.nhs.uk/live-well/exercise/how-to-improve-strength-flexibility/" to "NHS · 力量与柔韧性训练",
                "https://www.who.int/news-room/fact-sheets/detail/physical-activity" to "WHO · 身体活动资料"
            ).forEach { (url, title) -> found += WebSource(url = url, title = title, excerpt = "公开指南入口，尚未读取原文；是否支持当前问题需阅读后判断。", authority = "public_institution", organization = WebEvidence.organization(url), retrievedAt = 0) }
            optionalLookup {
                val endpoint = "https://www.ebi.ac.uk/europepmc/webservices/rest/search".toHttpUrlOrNull()!!.newBuilder()
                    .addQueryParameter("query", "($query) AND (SRC:MED OR SRC:PMC) NOT PUB_TYPE:\"Retracted Publication\"")
                    .addQueryParameter("format", "json").addQueryParameter("resultType", "core").addQueryParameter("pageSize", "3").build()
                val result = Json.parseToJsonElement(get(endpoint, 350_000).first).jsonObject
                result["resultList"]?.jsonObject?.get("result")?.jsonArray?.forEach { raw ->
                    val row = raw.jsonObject; fun string(key: String) = row[key]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (string("source") !in setOf("MED", "PMC") || string("abstractText").isBlank()) return@forEach
                    val url = "https://europepmc.org/article/${string("source")}/${string("id")}"
                    val body = plain(string("abstractText")); val journal = row["journalInfo"]?.jsonObject?.get("journal")?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull
                    found += WebSource(url = url, title = plain(string("title")).take(180), excerpt = body.take(400), authority = "academic", organization = journal?.takeIf { it.isNotBlank() } ?: "europepmc.org", retrievedAt = clock.millis(), published = string("firstPublicationDate").ifBlank { string("pubYear") }.take(40), content = body.take(6000), read = true, abstractOnly = true, truncated = body.length > 6000, publicationId = string("doi").takeIf { it.isNotBlank() }?.lowercase())
                }
            }
        }
        require(found.isNotEmpty()) { "这次公开检索没有取得可用资料，请稍后重试；尚未查证" }
        return found.distinctBy { it.url }.sortedBy { when (it.authority) { "public_institution" -> 0; "academic" -> 1; else -> 2 } }.take(8)
    }
    private suspend fun optionalLookup(block: suspend () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    override suspend fun read(source: WebSource): WebSource {
        if (source.read && source.content.isNotBlank() && clock.millis() - source.retrievedAt < 86_400_000) return source
        val (html, url) = get(WebEvidence.url(source.url), 500_000)
        require(!Regex("<title[^>]*>\\s*(?:Just a moment|Access Denied|Attention Required)", RegexOption.IGNORE_CASE).containsMatchIn(html)) { "网页未返回可核对的资料正文" }
        val body = Regex("<(?:main|article)\\b[^>]*>[\\s\\S]*?</(?:main|article)>", RegexOption.IGNORE_CASE).find(html)?.value ?: html
        val text = plain(body)
        require(text.length >= 120) { "网页没有足够的可读正文，尚未完成查证" }
        val doi = Regex("<meta[^>]+name=[\"']citation_doi[\"'][^>]+content=[\"']([^\"']+)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.lowercase()
        return source.copy(url = url.toString(), authority = WebEvidence.authority(url.toString()), organization = if (source.abstractOnly && url.host == WebEvidence.url(source.url).host) source.organization else WebEvidence.organization(url.toString()), content = text.take(6000), read = true, truncated = text.length > 6000, retrievedAt = clock.millis(), publicationId = doi ?: source.publicationId)
    }
    private suspend fun get(initial: HttpUrl, maxBytes: Int): Pair<String, HttpUrl> {
        var url = initial
        repeat(4) {
            val value = request(url, maxBytes)
                if (value.code in 300..399) {
                    val next = value.location?.let(url::resolve) ?: error("资料跳转无效")
                    url = WebEvidence.url(next.toString())
                } else {
                    require(value.code in 200..299) { "公开资料暂时无法读取（${value.code}）" }
                    return value.text to url
                }
        }
        error("公开资料跳转次数过多")
    }
    private data class PublicResponse(val code: Int, val location: String?, val text: String)
    private suspend fun request(url: HttpUrl, maxBytes: Int): PublicResponse = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).header("User-Agent", "AfeiJiji/1.0 (+public reference lookup)").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(IOException("公开资料网络请求未完成")) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val data = response.use { value ->
                        var text = ""
                        if (value.isSuccessful) {
                            val body = value.body ?: error("公开资料正文为空")
                            val mime = body.contentType()?.toString()?.lowercase().orEmpty()
                            require(mime.isBlank() || mime.startsWith("text/") || "json" in mime || "xml" in mime) { "此资料格式不能直接读取正文" }
                            require(body.contentLength() <= maxBytes) { "公开资料过长，请选择其他来源" }
                            val bytes = ByteArrayOutputStream()
                            body.byteStream().use { stream ->
                                val buffer = ByteArray(8192)
                                while (true) { val size = stream.read(buffer); if (size < 0) break; require(bytes.size() + size <= maxBytes) { "公开资料过长，请选择其他来源" }; bytes.write(buffer, 0, size) }
                            }
                            text = bytes.toByteArray().toString(body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                        }
                        PublicResponse(value.code, value.header("Location"), text)
                    }
                    if (continuation.isActive) continuation.resume(data)
                } catch (_: Exception) { if (continuation.isActive) continuation.resumeWithException(IOException("公开资料读取未完成，尚未查证")) }
            }
        })
    }
    companion object {
        fun plain(html: String): String {
            val safe = html.replace("<![CDATA[", "").replace("]]>", "")
                .replace(Regex("<(script|style|nav|header|footer|noscript|svg)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<!--[\\s\\S]*?-->"), " ")
            return Html.fromHtml(safe, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()
        }
    }
}
