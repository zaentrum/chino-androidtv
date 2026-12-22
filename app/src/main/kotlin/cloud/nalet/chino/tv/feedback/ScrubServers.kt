package cloud.nalet.chino.tv.feedback

/*
 * No report names a server: an exception's words carry its host name and its
 * address ("Failed to connect to host/10.0.0.1:443"), and a report leaves
 * the TV and is kept on it. Every address, host name and IP, and every whole
 * address with a scheme, is replaced before a report is written or sent.
 * Pure: ScrubServersTest runs it on the JVM.
 */

const val SERVER = "[server]"

/** [text] with every server it names replaced by [SERVER]. [hosts] are the
 *  ones this TV is connected to: replaced whatever their shape. */
fun scrubServers(text: String, hosts: Collection<String> = emptyList()): String {
    var out = URL.replace(text, SERVER)
    for (host in hosts.filter { it.isNotBlank() }.sortedByDescending { it.length }) {
        out = Regex("(?<![A-Za-z0-9_-])${Regex.escape(host)}(?![A-Za-z0-9_-]|\\.[A-Za-z0-9])", RegexOption.IGNORE_CASE)
            .replace(out, SERVER)
    }
    for (said in SAID) {
        out = said.replace(out) { match -> match.value.replaceRange(match.groups[1]!!.range.shift(-match.range.first), SERVER) }
    }
    out = IPV4.replace(out, SERVER)
    out = IPV6.replace(out, SERVER)
    return DOTTED.replace(out) { if (namesAHost(it.value)) SERVER else it.value }
}

private fun IntRange.shift(by: Int): IntRange = (first + by)..(last + by)

private val URL = Regex("\\b[A-Za-z][A-Za-z0-9+.-]*://(?:\\[[^\\]\\s]*\\])?[^\\s\"'<>)\\]]*")

/** Where the platform's and OkHttp's words name a host, also one without a
 *  dot: the host is the group. */
private val SAID = listOf(
    Regex("(?i)failed to connect to ([^\\s/]+)/"),
    Regex("(?i)failed to connect to (?!/)([^\\s/:]+)"),
    Regex("(?i)unable to resolve host \"([^\"]+)\""),
    Regex("(?i)\\bhostname ([^\\s:]+) (?:not verified|was not verified)"),
    Regex("(?i)communication to ([^\\s]+) not permitted"),
    Regex("UnknownHostException: ([A-Za-z0-9_.-]+)(?=\\s*(?:\\n|$))"),
    // A certificate's names are hosts, whatever they start with.
    Regex("\\bCN=([^,\\s\\]\\)\"]+)"),
    Regex("\\bDNS:([^,\\s\\]\\)\"]+)"),
    Regex("subjectAltNames: \\[([^\\]\\n]+)\\]"),
)

private val IPV4 = Regex("(?<![\\w.])(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?![\\w]|\\.\\d)")

private const val H = "[0-9A-Fa-f]{1,4}"

/** Eight groups, or fewer around "::"; with its zone. */
private val IPV6 = Regex(
    "(?<![\\w:])(?:(?:$H:){7}$H|(?:$H(?::$H){0,6})::(?:$H(?::$H){0,6})?|::$H(?::$H){0,6})(?:%\\w+)?(?![\\w:])",
)

/** A dotted word, but not the second half of a media type
 *  (audio/vnd.dts.hd, application/vnd.apple.mpegurl). */
private val DOTTED = Regex("(?<!\\b(?:application|audio|image|text|video)/)(?<![A-Za-z0-9_$-])(?<![A-Za-z0-9_$-]\\.)[A-Za-z0-9_$-]+(?:\\.[A-Za-z0-9_$-]+)+(?![A-Za-z0-9_$(-])")

private val LABEL = Regex("[a-z0-9-]+")
private val LAST_LABEL = Regex("[a-z]{2,}|xn--[a-z0-9-]+")

/** Where a package or a codec's name begins: not a host's. */
private val NOT_A_HOSTS_FIRST = setOf(
    "android", "androidx", "c2", "cloud", "com", "dalvik", "io", "java", "javax", "kotlin", "kotlinx", "libcore",
    "net", "okhttp3", "okio", "omx", "org", "retrofit2", "sun",
)

/** A file's name, not a host's. */
private val NOT_A_HOSTS_LAST = setOf("java", "json", "kt", "m3u8", "m4s", "mp4", "so", "sup", "vtt", "xml")

/** A host name as servers are named: lower case, dotted, a name at its end.
 *  A class, a field or a method has capitals or underscores. */
private fun namesAHost(word: String): Boolean {
    val labels = word.split('.')
    return labels.all { LABEL.matches(it) } &&
        LAST_LABEL.matches(labels.last()) &&
        labels.first() !in NOT_A_HOSTS_FIRST &&
        labels.last() !in NOT_A_HOSTS_LAST
}
