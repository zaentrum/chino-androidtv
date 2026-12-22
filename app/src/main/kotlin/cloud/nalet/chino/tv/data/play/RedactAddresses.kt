package cloud.nalet.chino.tv.data.play

/* What an address says that no log and no bug report may: the pass it is
 * asked with, which carries the account and the play session, and the id of
 * a session in its route. */

private val PASS = Regex("""([?&](?:stream|token)=)[^&#\s"']*""")
private val SESSION = Regex("""(play/sessions/)[^/?#\s"']+""")

/** [text] with every pass and session id of its addresses taken out. */
fun redactAddresses(text: String): String =
    text.replace(PASS) { it.groupValues[1] + "…" }.replace(SESSION) { it.groupValues[1] + "…" }
