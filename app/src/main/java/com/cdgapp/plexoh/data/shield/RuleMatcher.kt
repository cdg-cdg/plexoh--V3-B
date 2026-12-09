package com.cdgapp.plexoh.data.shield

import java.net.URI
import java.util.Locale

/**
 * High-speed immutable rule snapshot combining HashSet lookup, reversed-domain prefix trie,
 * and pre-compiled regular expressions for lock-free matching on WebView threads.
 * Supports exception rules (@@) for compatibility with EasyList.
 */
internal class CompiledRuleSet(
    val exactHosts: HashSet<String>,
    private val domainSuffixTrie: DomainSuffixTrie,
    private val urlPrefixTrie: CharPrefixTrie,
    private val urlRegexes: List<Regex>,
    val redirectDomains: HashSet<String>,
    private val redirectPatterns: List<String>,
    private val redirectRegexes: List<Regex>,
    private val exceptions: CompiledRuleSet? = null
) {
    val totalHostRules: Int
        get() = exactHosts.size + urlRegexes.size + (exceptions?.totalHostRules ?: 0)

    val totalRedirectRules: Int
        get() = redirectDomains.size + redirectPatterns.size + redirectRegexes.size

    /**
     * Checks if the given URL/host should be blocked.
     * @return The pattern that matched, or null if allowed.
     */
    fun matchesAdOrTracker(url: String, host: String?): String? {
        // First check if this URL is whitelisted by an exception rule
        if (exceptions != null && exceptions.matchesAdOrTrackerInternal(url, host) != null) {
            return null
        }
        return matchesAdOrTrackerInternal(url, host)
    }

    private fun matchesAdOrTrackerInternal(url: String, host: String?): String? {
        if (!host.isNullOrEmpty()) {
            val lowerHost = host.lowercase(Locale.US)
            // 1. Check exact host or subdomain match via trie
            domainSuffixTrie.findMatch(lowerHost)?.let { return it }
            // 2. Fallback to exact host set if trie didn't catch it
            if (exactHosts.contains(lowerHost)) return lowerHost
        }

        val lowerUrl = url.lowercase(Locale.US)
        // 3. Prefix match (fast)
        urlPrefixTrie.findMatch(lowerUrl)?.let { return it }

        // 4. Regex match (slower, for wildcards and path patterns)
        for (regex in urlRegexes) {
            if (regex.containsMatchIn(lowerUrl)) {
                return regex.pattern
            }
        }
        return null
    }

    fun matchesRedirectBlacklist(targetUrl: String, targetHost: String?): Boolean {
        if (exceptions != null && exceptions.matchesRedirectBlacklistInternal(targetUrl, targetHost)) {
            return false
        }
        return matchesRedirectBlacklistInternal(targetUrl, targetHost)
    }

    private fun matchesRedirectBlacklistInternal(targetUrl: String, targetHost: String?): Boolean {
        if (!targetHost.isNullOrEmpty()) {
            val lowerHost = targetHost.lowercase(Locale.US)
            if (redirectDomains.contains(lowerHost)) return true
            
            // Subdomain check for redirects
            var candidate = lowerHost
            while (true) {
                if (redirectDomains.contains(candidate)) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        val lowerTarget = targetUrl.lowercase(Locale.US)
        if (redirectPatterns.any { lowerTarget.contains(it) }) return true
        return redirectRegexes.any { it.containsMatchIn(lowerTarget) }
    }

    fun withExceptions(exceptions: CompiledRuleSet): CompiledRuleSet {
        return CompiledRuleSet(
            exactHosts, domainSuffixTrie, urlPrefixTrie, urlRegexes,
            redirectDomains, redirectPatterns, redirectRegexes,
            exceptions
        )
    }

    companion object {
        val EMPTY = CompiledRuleSet(
            exactHosts = hashSetOf(),
            domainSuffixTrie = DomainSuffixTrie(),
            urlPrefixTrie = CharPrefixTrie(),
            urlRegexes = emptyList(),
            redirectDomains = hashSetOf(),
            redirectPatterns = emptyList(),
            redirectRegexes = emptyList()
        )
    }
}

/**
 * Reversed-label trie for O(labels) domain suffix matching.
 */
internal class DomainSuffixTrie {
    private class Node {
        val children = HashMap<String, Node>(4)
        var terminalRule: String? = null
    }

    private val root = Node()

    fun insert(domain: String) {
        val labels = domain.lowercase(Locale.US).trim('.').split('.')
        if (labels.isEmpty()) return
        var current = root
        for (i in labels.indices.reversed()) {
            val label = labels[i]
            if (label.isEmpty()) continue
            current = current.children.getOrPut(label) { Node() }
        }
        current.terminalRule = domain
    }

    fun findMatch(host: String): String? {
        val labels = host.lowercase(Locale.US).trim('.').split('.')
        var current = root
        for (i in labels.indices.reversed()) {
            val next = current.children[labels[i]] ?: return null
            next.terminalRule?.let { return it }
            current = next
        }
        return null
    }
}

/**
 * Character-based prefix trie for URL prefix rules.
 */
internal class CharPrefixTrie {
    private class Node {
        val children = HashMap<Char, Node>(4)
        var terminalPrefix: String? = null
    }

    private val root = Node()

    fun insert(prefix: String) {
        if (prefix.isBlank()) return
        var current = root
        for (ch in prefix.lowercase(Locale.US)) {
            current = current.children.getOrPut(ch) { Node() }
        }
        current.terminalPrefix = prefix
    }

    fun findMatch(text: String): String? {
        var current = root
        for (ch in text) {
            val next = current.children[ch] ?: return null
            next.terminalPrefix?.let { return it }
            current = next
        }
        return null
    }
}

internal object RuleListParser {

    fun parse(rawContent: String): CompiledRuleSet {
        val trimmed = rawContent.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return parseJson(trimmed)
        }
        
        val blockLines = mutableListOf<String>()
        val exceptionLines = mutableListOf<String>()
        
        trimmed.lineSequence().forEach { line ->
            val l = line.trim()
            if (l.isEmpty() || l.startsWith("!") || l.startsWith("[") || l.startsWith("#")) return@forEach
            
            if (l.startsWith("@@")) {
                exceptionLines.add(l.substring(2))
            } else {
                blockLines.add(l)
            }
        }
        
        val blockSet = parseTextLines(blockLines.asSequence())
        val exceptionSet = parseTextLines(exceptionLines.asSequence())
        
        return blockSet.withExceptions(exceptionSet)
    }

    private fun parseTextLines(lines: Sequence<String>): CompiledRuleSet {
        val exactHosts = HashSet<String>(1024)
        val domainTrie = DomainSuffixTrie()
        val prefixTrie = CharPrefixTrie()
        val urlRegexes = ArrayList<Regex>(128)
        val redirectDomains = HashSet<String>(128)
        val redirectPatterns = ArrayList<String>(64)
        val redirectRegexes = ArrayList<Regex>(32)

        lines.forEach { rawLine ->
            var line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            // 1. Separate options ($popup, etc.)
            val options = if (line.contains('$')) line.substringAfterLast('$') else null
            line = line.substringBeforeLast('$')
            if (line.isEmpty()) return@forEach

            val isRedirect = options?.contains("popup", ignoreCase = true) == true || 
                             line.startsWith("redirect:", ignoreCase = true)
            
            if (line.startsWith("redirect:", ignoreCase = true)) {
                line = line.substringAfter(':').trim()
            }

            // 2. Handle AdBlock Anchoring
            var startsWithAnchor = false
            if (line.startsWith("||")) {
                startsWithAnchor = true
                line = line.removePrefix("||")
            }
            
            // 3. Regex Rule?
            if (line.startsWith("/") && line.endsWith("/") && line.length > 2) {
                val pattern = line.substring(1, line.length - 1)
                runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }
                    .getOrNull()?.let {
                        if (isRedirect) redirectRegexes.add(it) else urlRegexes.add(it)
                    }
                return@forEach
            }

            // 4. Hosts Format (0.0.0.0 domain)
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ")) {
                val host = line.substringAfter(' ').substringBefore('#').trim().lowercase(Locale.US)
                if (isPlainHost(host) && host != "localhost") {
                    exactHosts.add(host)
                    domainTrie.insert(host)
                }
                return@forEach
            }

            // 5. Categorize and convert to efficient matchers
            if (startsWithAnchor && isPlainHost(line.substringBefore('^').substringBefore('/'))) {
                val host = line.substringBefore('^').substringBefore('/').lowercase(Locale.US)
                if (isRedirect) {
                    redirectDomains.add(host)
                } else {
                    exactHosts.add(host)
                    domainTrie.insert(host)
                }
            } else if (line.contains('*') || line.contains('^') || line.startsWith('|') || line.endsWith('|')) {
                val regex = adblockToRegex(line, startsWithAnchor)
                if (isRedirect) redirectRegexes.add(regex) else urlRegexes.add(regex)
            } else if (isPlainHost(line)) {
                val host = line.lowercase(Locale.US)
                if (isRedirect) {
                    redirectDomains.add(host)
                } else {
                    exactHosts.add(host)
                    domainTrie.insert(host)
                }
            } else if (line.length >= 4) {
                if (line.startsWith("http")) {
                    prefixTrie.insert(line)
                } else {
                    // Treat as substring match via regex
                    urlRegexes.add(Regex(Regex.escape(line), RegexOption.IGNORE_CASE))
                }
            }
        }

        return CompiledRuleSet(
            exactHosts, domainTrie, prefixTrie, urlRegexes,
            redirectDomains, redirectPatterns, redirectRegexes
        )
    }

    private fun isPlainHost(candidate: String): Boolean {
        if (candidate.isEmpty() || candidate.contains(' ') || candidate.contains('/') || candidate.contains('*')) {
            return false
        }
        return candidate.contains('.') && !candidate.startsWith('.') && !candidate.endsWith('.')
    }

    private fun adblockToRegex(pattern: String, domainAnchored: Boolean): Regex {
        var p = pattern
        val startAnchor = p.startsWith("|")
        if (startAnchor) p = p.removePrefix("|")
        val endAnchor = p.endsWith("|")
        if (endAnchor) p = p.removeSuffix("|")
        
        val sb = StringBuilder()
        if (domainAnchored) {
            // ||example.com matches http://example.com or https://any.sub.example.com
            sb.append("^https?://([a-z0-9-]+\\.)*")
        } else if (startAnchor) {
            sb.append("^")
        }
        
        val parts = p.split('*')
        for (i in parts.indices) {
            val part = parts[i]
            val subParts = part.split('^')
            for (j in subParts.indices) {
                sb.append(Regex.escape(subParts[j]))
                if (j < subParts.size - 1) {
                    // ^ matches a separator character: anything but letter, digit, _-.%
                    sb.append("([^a-zA-Z0-9_\\-\\.\\%]|$)")
                }
            }
            if (i < parts.size - 1) {
                sb.append(".*")
            }
        }
        
        if (endAnchor) {
            sb.append("$")
        }
        
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    private fun parseJson(jsonText: String): CompiledRuleSet {
        // Simple fallback parser for JSON rule arrays
        val lines = mutableListOf<String>()
        runCatching {
            if (jsonText.startsWith("[")) {
                extractJsonStringArray(jsonText, 0).first.forEach { item ->
                    if (item.isNotBlank()) lines.add(item)
                }
            } else {
                listOf("hosts", "rules", "patterns", "redirects").forEach { key ->
                    findJsonArrayForKey(jsonText, key).forEach { item ->
                        val prefix = if (key == "redirects") "redirect:" else ""
                        if (item.isNotBlank()) lines.add("$prefix$item")
                    }
                }
            }
        }
        return parseTextLines(lines.asSequence())
    }

    private fun findJsonArrayForKey(json: String, key: String): List<String> {
        val pattern = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\\[")
        val match = pattern.find(json) ?: return emptyList()
        return extractJsonStringArray(json, match.range.last).first
    }

    private fun extractJsonStringArray(json: String, startIndex: Int): Pair<List<String>, Int> {
        val result = mutableListOf<String>()
        var i = startIndex
        if (i >= json.length || json[i] != '[') return result to i
        i++
        while (i < json.length) {
            when (json[i]) {
                ']' -> return result to (i + 1)
                '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < json.length) {
                        val c = json[i]
                        if (c == '\\' && i + 1 < json.length) {
                            val next = json[i + 1]
                            sb.append(when (next) {
                                'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; else -> next
                            })
                            i += 2
                        } else if (c == '"') {
                            i++
                            break
                        } else {
                            sb.append(c); i++
                        }
                    }
                    result.add(sb.toString())
                }
                else -> i++
            }
        }
        return result to i
    }
}

internal object DomainUtils {
    private val multiPartTlds = setOf(
        "co.uk", "org.uk", "com.au", "com.br", "com.ar", "com.mx", "com.es", "co.jp"
    )

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching { 
            val uri = URI(url)
            val host = uri.host?.lowercase(Locale.US)
            host?.removePrefix("www.")
        }.getOrNull()
    }

    fun registrableDomain(host: String?): String? {
        if (host.isNullOrBlank()) return null
        val clean = host.lowercase(Locale.US).removePrefix("www.")
        val parts = clean.split('.')
        if (parts.size <= 2) return clean

        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (lastTwo in multiPartTlds && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }
}
