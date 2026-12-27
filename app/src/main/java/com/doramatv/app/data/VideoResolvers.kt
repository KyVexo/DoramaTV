package com.doramatv.app.data

import android.util.Base64
import org.json.JSONObject
import java.net.URL

/**
 * Pure Kotlin stream resolvers for Doramasia hosts (zero WebView / zero JS engine):
 * - Local JWT decoder for embedshortener.co/e/<JWT>
 * - Mixdrop (eval packer -> MDCore.wurl MP4, verified live HTTP 206)
 * - Ok.ru (data-options JSON -> MP4 by quality)
 * - Streamwish / VidHide (eval packer -> HLS m3u8)
 * - Voe (rot13/junk/base64/char-3/reverse/base64 -> HLS)
 * - StreamTape (robotlink/ideoolink concat -> MP4)
 * - MP4Upload (progressive MP4)
 * - Uqload (MP4)
 */
object VideoResolvers {

    private const val BASE = "https://doramasia.com"
    private val VOE_JUNK = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")
    private const val BASE62_CHARS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun decodeEmbedShortener(url: String): String {
        if (!url.contains("embedshortener.co/e/")) return url
        return try {
            val token = url.substringAfter("/e/").substringBefore("?").substringBefore("#")
            val payloadPart = token.split(".").getOrNull(1) ?: return url
            val payloadJson = String(
                Base64.decode(padBase64(payloadPart), Base64.URL_SAFE or Base64.NO_WRAP),
                Charsets.UTF_8
            )
            val innerB64 = JSONObject(payloadJson).optString("link", "")
            if (innerB64.isEmpty()) return url
            String(
                Base64.decode(padBase64(innerB64), Base64.DEFAULT),
                Charsets.UTF_8
            ).trim()
        } catch (_: Exception) {
            url
        }
    }

    private fun padBase64(s: String): String {
        val rem = s.length % 4
        return if (rem == 0) s else s + "=".repeat(4 - rem)
    }

    fun resolveServer(server: String, rawEmbedUrl: String, language: String): StreamSource {
        val embedUrl = decodeEmbedShortener(rawEmbedUrl)
        return when (server) {
            "Mixdrop" -> fromMixdrop(embedUrl, language)
            "Ok" -> fromOkRu(embedUrl, language)
            "Streamwish" -> fromPackedHls("Streamwish", embedUrl, language)
            "VidHide" -> fromPackedHls("VidHide", embedUrl, language)
            "Voe" -> fromVoe(embedUrl, language)
            "StreamTape" -> fromStreamTape(embedUrl, language)
            "MP4Upload" -> fromMp4Upload(embedUrl, language)
            "Uqload" -> fromUqload(embedUrl, language)
            else -> throw DoramasiaException("unsupported", "Servidor no soportado: $server")
        }
    }

    private fun decodeEscapes(s: String): String {
        val unicode = Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return unicode.replace("\\/", "/")
    }

    private fun decodeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&#x2F;", "/", ignoreCase = true)
        .replace("&#39;", "'")
        .replace("&quot;", "\"")

    private fun resolveUrl(base: String, rel: String): String = try {
        URL(URL(base), rel).toString()
    } catch (_: Exception) {
        rel
    }

    private fun checkVideo(url: String, headers: Map<String, String>): HttpResponse {
        val h = HashMap(headers)
        h["Range"] = "bytes=0-1"
        val res = HttpClient.get(url, headers = h, timeoutMs = 8_000)
        if (res.status != 200 && res.status != 206) {
            throw RuntimeException("HTTP ${res.status}")
        }
        return res
    }

    private fun baseEncode(value: Int, radix: Int): String {
        if (radix <= 1) return value.toString()
        if (value == 0) return "0"
        var n = value
        val sb = StringBuilder()
        while (n > 0) {
            sb.append(BASE62_CHARS[n % radix])
            n /= radix
        }
        return sb.reverse().toString()
    }

    private fun unpackPacker(html: String): String? {
        val re = Regex(
            """eval\(function\(p,a,c,k,e,d\)\{.*?\}\('((?:[^'\\]|\\.)*)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        val m = re.find(html) ?: return null
        var payload = m.groupValues[1].replace("\\'", "'").replace("\\\\", "\\")
        val radix = m.groupValues[2].toIntOrNull() ?: return null
        val count = m.groupValues[3].toIntOrNull() ?: return null
        val dict = m.groupValues[4].split('|')
        for (i in count - 1 downTo 0) {
            val replacement = dict.getOrNull(i)
            if (!replacement.isNullOrEmpty()) {
                val token = baseEncode(i, radix)
                payload = Regex("""\b${Regex.escape(token)}\b""").replace(
                    payload,
                    Regex.escapeReplacement(replacement)
                )
            }
        }
        return payload
    }

    // 1. Mixdrop: Dean Edwards unpacker -> MDCore.wurl MP4
    private fun fromMixdrop(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("mixdrop HTTP ${res.status}")
        val unpacked = unpackPacker(res.body) ?: res.body
        val match = Regex("""MDCore\.wurl\s*=\s*["']([^"']+)["']""").find(unpacked)
            ?: Regex("""MDCore\.furl\s*=\s*["']([^"']+)["']""").find(unpacked)
            ?: throw RuntimeException("mixdrop: no wurl")
        val raw = match.groupValues[1].trim()
        if (raw.isEmpty()) throw RuntimeException("mixdrop: empty wurl")
        val videoUrl = if (raw.startsWith("//")) "https:$raw" else raw
        val finalOrigin = Regex("""^https?://[^/#?]+""").find(res.finalUrl)?.value ?: "https://mixdroop.net"
        val headers = mapOf(
            "User-Agent" to HttpClient.BROWSER_UA,
            "Referer" to "$finalOrigin/"
        )
        checkVideo(videoUrl, headers)
        return StreamSource(
            url = videoUrl,
            mimeType = if (videoUrl.contains(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp4",
            headers = headers,
            serverName = "Mixdrop",
            language = language
        )
    }

    // 2. Ok.ru: data-options JSON -> flashvars.metadata -> videos[] MP4
    private fun fromOkRu(embedUrl: String, language: String): StreamSource {
        val normalized = embedUrl
            .replace("/video/", "/videoembed/")
            .replace("http://", "https://")
        val res = HttpClient.get(
            normalized,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "https://ok.ru/")
        )
        if (!res.isOk) throw RuntimeException("ok.ru HTTP ${res.status}")
        val optMatch = Regex("""data-options="([^"]+)"""").find(res.body)
            ?: throw RuntimeException("ok.ru: sin data-options")
        val optionsJson = JSONObject(decodeHtml(optMatch.groupValues[1]))
        val metaRaw = optionsJson.optJSONObject("flashvars")?.optString("metadata", "").orEmpty()
        if (metaRaw.isEmpty()) throw RuntimeException("ok.ru: sin metadata")
        val meta = JSONObject(metaRaw)
        val videos = meta.optJSONArray("videos") ?: throw RuntimeException("ok.ru: sin videos")
        // Prefer 720p/480p H.264 for TV compatibility
        val pref = listOf("hd", "sd", "low", "full", "lowest", "mobile")
        var bestUrl = ""
        var bestRank = 99
        for (i in 0 until videos.length()) {
            val v = videos.optJSONObject(i) ?: continue
            val name = v.optString("name", "").lowercase()
            val url = v.optString("url", "")
            if (url.isBlank()) continue
            val rank = pref.indexOf(name).let { if (it == -1) 50 else it }
            if (rank < bestRank) {
                bestRank = rank
                bestUrl = url
            }
        }
        if (bestUrl.isEmpty()) throw RuntimeException("ok.ru: sin enlace")
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "https://ok.ru/")
        return StreamSource(
            url = bestUrl,
            mimeType = "video/mp4",
            headers = headers,
            serverName = "Ok",
            language = language
        )
    }

    // 3. Streamwish / VidHide: packed JS -> HLS (.m3u8)
    private fun fromPackedHls(serverName: String, embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("$serverName HTTP ${res.status}")
        val unpacked = unpackPacker(res.body) ?: res.body
        val match = Regex("""["']?(?:hls[234]?|file|src)["']?\s*[:=]\s*["'](https?://[^"']+\.m3u8[^"']*)["']""", RegexOption.IGNORE_CASE)
            .find(unpacked)
            ?: Regex("""sources\s*:\s*\[\s*\{[^}]*["']file["']\s*:\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(unpacked)
            ?: throw RuntimeException("$serverName: sin HLS")
        val hlsUrl = decodeHtml(decodeEscapes(match.groupValues[1]))
        val origin = Regex("""^https?://[^/#?]+""").find(res.finalUrl)?.value ?: embedUrl
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$origin/")
        val check = HttpClient.get(hlsUrl, headers = headers, timeoutMs = 8_000)
        if (!check.isOk || !check.body.contains("#EXTM3U")) {
            throw RuntimeException("$serverName: playlist inválida")
        }
        return StreamSource(
            url = hlsUrl,
            mimeType = "application/vnd.apple.mpegurl",
            headers = headers,
            serverName = serverName,
            language = language
        )
    }

    // 4. Voe: rot13 -> strip junk -> base64 -> char-3 -> reverse -> base64 -> JSON.source
    private fun voeDecode(packed: String): JSONObject {
        val rot13 = buildString(packed.length) {
            for (c in packed) {
                when (c) {
                    in 'A'..'Z' -> append((((c - 'A') + 13) % 26 + 'A'.code).toChar())
                    in 'a'..'z' -> append((((c - 'a') + 13) % 26 + 'a'.code).toChar())
                    else -> append(c)
                }
            }
        }
        var cleaned = rot13
        for (junk in VOE_JUNK) cleaned = cleaned.replace(junk, "")
        val decoded1 = String(Base64.decode(cleaned, Base64.DEFAULT), Charsets.ISO_8859_1)
        val shifted = buildString(decoded1.length) {
            for (c in decoded1) append((c.code - 3).toChar())
        }
        val reversed = shifted.reversed()
        val jsonStr = String(Base64.decode(reversed, Base64.DEFAULT), Charsets.UTF_8)
        return JSONObject(jsonStr)
    }

    private fun voeSourceFrom(html: String): String? {
        val packed = Regex("""<script type="application/json">\s*\[\s*"([^"]+)"\s*\]\s*</script>""")
            .find(html)?.groupValues?.get(1)
        if (!packed.isNullOrEmpty()) {
            try {
                val src = voeDecode(packed).optString("source", "")
                if (src.isNotEmpty()) return src
            } catch (_: Exception) {
                // fall through
            }
        }
        val hls = Regex("""["']hls["']\s*:\s*["']([^"']+)["']""").find(html)?.groupValues?.get(1)
        if (!hls.isNullOrEmpty()) {
            return if (hls.startsWith("http")) hls
            else String(Base64.decode(hls, Base64.DEFAULT), Charsets.UTF_8)
        }
        return null
    }

    private fun fromVoe(embedUrl: String, language: String): StreamSource {
        var url = embedUrl
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        for (hop in 0 until 3) {
            val res = HttpClient.get(url, headers = headers)
            if (!res.isOk) throw RuntimeException("voe HTTP ${res.status}")
            val source = voeSourceFrom(res.body)
            if (source != null) {
                return StreamSource(
                    url = source,
                    mimeType = "application/vnd.apple.mpegurl",
                    headers = mapOf("User-Agent" to HttpClient.BROWSER_UA),
                    serverName = "Voe",
                    language = language
                )
            }
            val next = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]""")
                .find(res.body)?.groupValues?.get(1) ?: break
            url = resolveUrl(url, next)
        }
        throw RuntimeException("voe: sin fuente")
    }

    // 5. StreamTape: robotlink / ideoolink JS concat
    private fun fromStreamTape(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("streamtape HTTP ${res.status}")
        val re = Regex(
            """getElementById\(\s*['"](?:robotlink|ideoolink|norobotlink)['"]\s*\)\.innerHTML\s*=\s*['"]([^'"]*)['"]\s*\+\s*\(\s*['"]([^'"]*)['"]\s*\)((?:\s*\.substring\(\s*\d+\s*\))*)"""
        )
        val links = ArrayList<String>()
        for (m in re.findAll(res.body)) {
            val head = m.groupValues[1]
            var tail = m.groupValues[2]
            val cuts = Regex("""\d+""").findAll(m.groupValues[3]).map { it.value.toInt() }.toList()
            for (cut in cuts) {
                if (cut <= tail.length) tail = tail.substring(cut)
            }
            val full = (if (head.startsWith("//")) "https:" else "") + head + tail
            links.add(full)
        }
        if (links.isEmpty()) throw RuntimeException("streamtape: sin enlace")
        var lastErr: Exception? = null
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA)
        for (link in links.take(3)) {
            try {
                val checked = checkVideo(link, headers)
                return StreamSource(
                    url = checked.finalUrl.ifEmpty { link },
                    mimeType = "video/mp4",
                    headers = headers,
                    serverName = "StreamTape",
                    language = language
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: RuntimeException("streamtape: sin enlace válido")
    }

    // 6. MP4Upload: progressive MP4
    private fun fromMp4Upload(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(embedUrl, headers = mapOf("User-Agent" to HttpClient.BROWSER_UA))
        if (!res.isOk) throw RuntimeException("mp4upload HTTP ${res.status}")
        val html = res.body
        val m = Regex("""<video[^>]+src\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""src\s*:\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""["']?file["']?\s*:\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""<source[^>]+src\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: throw RuntimeException("mp4upload: sin video")
        val url = decodeHtml(decodeEscapes(m.groupValues[1]))
        val headers = mapOf(
            "Referer" to "https://www.mp4upload.com/",
            "User-Agent" to HttpClient.BROWSER_UA
        )
        checkVideo(url, headers)
        return StreamSource(
            url = url,
            mimeType = "video/mp4",
            headers = headers,
            serverName = "MP4Upload",
            language = language
        )
    }

    // 7. Uqload: progressive MP4
    private fun fromUqload(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("uqload HTTP ${res.status}")
        val m = Regex("""sources\s*:\s*\[\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE).find(res.body)
            ?: Regex("""<source[^>]+src\s*=\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE).find(res.body)
            ?: throw RuntimeException("uqload: sin video")
        val url = decodeHtml(decodeEscapes(m.groupValues[1]))
        val origin = Regex("""^https?://[^/#?]+""").find(res.finalUrl)?.value ?: "https://uqload.to"
        val headers = mapOf(
            "Referer" to "$origin/",
            "User-Agent" to HttpClient.BROWSER_UA
        )
        checkVideo(url, headers)
        return StreamSource(
            url = url,
            mimeType = "video/mp4",
            headers = headers,
            serverName = "Uqload",
            language = language
        )
    }
}
