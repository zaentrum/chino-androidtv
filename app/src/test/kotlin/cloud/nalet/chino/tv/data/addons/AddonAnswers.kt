package cloud.nalet.chino.tv.data.addons

/*
 * Answers of portal-api as it answers for the sample addon, recorded with
 * chino-web's harness (harness/recorded/) and shortened here: the sealed
 * pictures' seals are short, and a list holds fewer rows. The titles are
 * the open movies the sample addon serves.
 */

internal const val LIST_ETAG = "\"9a398d4abff739e284a7ca5605ada1c3\""

internal const val LIST = """{
  "contributions": [
    {"addon": "sample", "addonTitle": "Sample addon", "key": "find", "slot": "search.group", "template": "cards", "title": "open titles", "icon": ""},
    {"addon": "sample", "addonTitle": "Sample addon", "key": "about", "slot": "title.section", "template": "facts", "title": "about this open title", "icon": ""},
    {"addon": "sample", "addonTitle": "Sample addon", "key": "more", "slot": "title.section", "template": "cards", "title": "more open titles", "icon": ""},
    {"addon": "sample", "addonTitle": "Sample addon", "key": "discover", "slot": "page", "template": "rows", "title": "discover", "icon": "globe"},
    {"addon": "sample", "addonTitle": "Sample addon", "key": "kept", "slot": "page", "template": "list", "title": "kept", "icon": "list-video"},
    {"addon": "sample", "addonTitle": "Sample addon", "key": "title", "slot": "detail", "template": "detail", "title": "", "icon": ""}
  ],
  "newer": [],
  "readAt": "2026-12-10T18:03:07Z",
  "schema": 1
}"""

internal const val LIST_NONE = """{"contributions": [], "newer": [], "readAt": "2026-12-10T23:12:37Z", "schema": 1}"""

internal const val FIND_EL = """{
  "addon": "sample",
  "items": [
    {"line": "2006", "open": {"key": "title", "with": {"id": "2", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.mAXTIpL-zhrnwulx3BFVHZ", "title": "Elephants Dream"},
    {"line": "2010", "open": {"key": "title", "with": {"id": "3", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.rGSDVUfQt2TM_M8NmNmZ", "title": "Sintel"},
    {"line": "2012", "open": {"key": "title", "with": {"id": "4", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.85X_yyc3FXipL8yvT2n5", "title": "Tears of Steel"}
  ],
  "key": "find",
  "template": "cards",
  "title": "open titles"
}"""

internal const val ABOUT_SINTEL = """{
  "addon": "sample",
  "facts": [{"label": "year", "text": "2010"}, {"label": "kind", "text": "film"}],
  "key": "about",
  "template": "facts",
  "title": "about this open title"
}"""

internal const val DISCOVER = """{
  "addon": "sample",
  "empty": "Nothing to discover yet.",
  "key": "discover",
  "rows": [
    {"items": [
      {"line": "2019", "open": {"key": "title", "with": {"id": "7", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.KAj1EgvELvYH8kb3", "title": "Spring"},
      {"line": "2012", "open": {"key": "title", "with": {"id": "4", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.J7ym4fHnitdG9siN", "title": "Tears of Steel"}
    ], "title": "new open films"},
    {"items": [], "title": "a row with nothing in it"}
  ],
  "template": "rows",
  "title": "discover"
}"""

internal const val KEPT = """{
  "addon": "sample",
  "empty": "Keep a title on its page, and it is listed here.",
  "items": [
    {
      "actions": [{"confirm": "Let go of Pioneer One? It leaves the titles you kept.", "danger": true, "key": "let-go", "label": "let go", "with": {"id": 8}}],
      "line": "2010",
      "note": "A capsule falls from the sky.",
      "open": {"item": "demo-pioneer-one"},
      "picture": "/api/portal/contributions/chino/sample/pictures/s1.HRLGaiu-rKDpoP7I",
      "status": {"state": "success", "text": "kept"},
      "time": "2026-12-10T18:11:08Z",
      "title": "Pioneer One"
    },
    {
      "actions": [{"confirm": "Let go of Tears of Steel? It leaves the titles you kept.", "danger": true, "key": "let-go", "label": "let go", "with": {"id": 4}}],
      "line": "2012",
      "open": {"key": "title", "with": {"id": "4", "kind": "movie"}},
      "status": {"state": "success", "text": "kept"},
      "time": "2026-12-10T18:11:08Z",
      "title": "Tears of Steel"
    }
  ],
  "key": "kept",
  "template": "list",
  "title": "kept"
}"""

internal const val KEPT_EMPTY = """{
  "addon": "sample",
  "empty": "Keep a title on its page, and it is listed here.",
  "items": [],
  "key": "kept",
  "template": "list",
  "title": "kept"
}"""

internal const val TITLE_SINTEL = """{
  "actions": [{"key": "keep", "label": "keep", "with": {"id": 3}}],
  "addon": "sample",
  "facts": [{"label": "year", "text": "2010"}, {"label": "kind", "text": "film"}],
  "key": "title",
  "picture": "/api/portal/contributions/chino/sample/pictures/s1.qFapTNvTp2IjLA-q",
  "sections": [
    {"items": [
      {"line": "2008", "open": {"key": "title", "with": {"id": "1", "kind": "movie"}}, "picture": "/api/portal/contributions/chino/sample/pictures/s1.U47FhZtduKJYdLQq", "title": "Big Buck Bunny"}
    ], "title": "more open films"}
  ],
  "template": "detail",
  "text": "A lonely young woman, Sintel, helps and befriends a dragon.",
  "title": "Sintel"
}"""
