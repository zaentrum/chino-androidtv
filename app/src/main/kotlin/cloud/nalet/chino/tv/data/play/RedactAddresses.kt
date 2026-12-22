package cloud.nalet.chino.tv.data.play

/* What an address says that no log and no bug report may: the pass it is
 * asked with, which carries the account and the play session, and the id of
 * a session in its route. And what an answer that could not be read says: the
 * JSON decoder's words quote it, a pass or a token among the rest. */

private val PASS = Regex("""([?&](?:stream|token)=)[^&#\s"']*""")
private val SESSION = Regex("""(play/sessions/)[^/?#\s"']+""")

/** The quoted answer, up to the stack's next line or the end. All of it: the
 *  decoder cuts a long one anywhere, in the middle of a token too, so its
 *  field's name need not be there. */
private val QUOTED_ANSWER = Regex("""(JSON input: ).*?(?=\n\s*at |\z)""", RegexOption.DOT_MATCHES_ALL)

/** [text] with every pass and session id of its addresses taken out, and
 *  every answer the JSON decoder quotes. */
fun redactAddresses(text: String): String =
    text.replace(QUOTED_ANSWER) { it.groupValues[1] + "…" }
        .replace(PASS) { it.groupValues[1] + "…" }
        .replace(SESSION) { it.groupValues[1] + "…" }
