#!/usr/bin/env python3
"""Puts one app bundle on Google Play's internal testing track.

  play_internal.py next                       prints the next VERSION_CODE
  play_internal.py publish phone|tv FILE.aab  uploads the bundle and releases it

The phone app and the TV app share one Play listing, and a release on a track
replaces the one before it with everything in it. So each app's release takes
over the other app's newest bundle from the track. The TV app's version codes
are VERSION_CODE + 2,000,000 (its build adds that), the phone app's lie below.

Environment: PLAY_TOKEN (an access token for the Android Publisher API),
NOTES (what's new, en-US, at most 500 characters), DRY_RUN=true (Google checks
the release, and nothing is published). The same file is in both apps' repos.
"""
import json
import os
import sys
import urllib.error
import urllib.request

PACKAGE = "io.github.zaentrum.chino"
HOST = os.environ.get("PLAY_HOST", "https://androidpublisher.googleapis.com")
APP = f"/androidpublisher/v3/applications/{PACKAGE}"
TRACK = "internal"
TV = 2_000_000


def call(method, path, body=None, kind="application/json"):
    data = json.dumps(body).encode() if isinstance(body, dict) else body
    request = urllib.request.Request(HOST + path, data=data, method=method, headers={
        "Authorization": "Bearer " + os.environ["PLAY_TOKEN"], "Content-Type": kind})
    try:
        with urllib.request.urlopen(request, timeout=300) as answer:
            return json.loads(answer.read() or b"{}")
    except urllib.error.HTTPError as error:
        sys.exit(f"Google Play answered {error.code} to {method} {path}:\n{error.read().decode(errors='replace')}")


def is_tv(code):
    return code >= TV


def next_code(edit):
    """One above every bundle Play has, of both apps, so the two stay in step."""
    bundles = call("GET", f"{APP}/edits/{edit}/bundles").get("bundles", [])
    codes = [b["versionCode"] for b in bundles]
    if not codes:
        sys.exit("Google Play lists no bundle of this app")
    return max(c - TV if is_tv(c) else c for c in codes) + 1


def on_track(edit, tv):
    """The newest version code of one app that is released on the track."""
    releases = call("GET", f"{APP}/edits/{edit}/tracks/{TRACK}").get("releases", [])
    codes = [int(c) for r in releases if r.get("status") == "completed" for c in r.get("versionCodes", [])]
    return max((c for c in codes if is_tv(c) == tv), default=None)


def publish(edit, tv, file):
    notes = os.environ.get("NOTES", "").strip()
    if not 0 < len(notes) <= 500:
        sys.exit(f"NOTES has {len(notes)} characters; it needs 1 to 500")
    other = on_track(edit, not tv)
    if other is None:
        sys.exit("the track has no release of the other app: look at it in the Play Console first")
    with open(file, "rb") as bundle:
        code = call("POST", f"/upload{APP}/edits/{edit}/bundles?uploadType=media", bundle.read(),
                    "application/octet-stream")["versionCode"]
    if is_tv(code) != tv:
        sys.exit(f"version code {code} is not one of this app")
    phone, television = (other, code) if tv else (code, other)
    call("PUT", f"{APP}/edits/{edit}/tracks/{TRACK}", {"track": TRACK, "releases": [{
        "name": f"phone {phone} - TV {television}",
        "status": "completed",
        "versionCodes": [str(phone), str(television)],
        "releaseNotes": [{"language": "en-US", "text": notes}],
    }]})
    call("POST", f"{APP}/edits/{edit}:validate")
    if os.environ.get("DRY_RUN") == "true":
        print(f"Checked, not published: phone {phone}, TV {television}")
        return
    call("POST", f"{APP}/edits/{edit}:commit")
    print(f"On internal testing: phone {phone}, TV {television}")


def main(args):
    if args != ["next"] and not (len(args) == 3 and args[0] == "publish" and args[1] in ("phone", "tv")):
        sys.exit(__doc__)
    edit = call("POST", f"{APP}/edits", {})["id"]
    if args[0] == "next":
        print(next_code(edit))
        call("DELETE", f"{APP}/edits/{edit}")
    else:
        publish(edit, args[1] == "tv", args[2])


if __name__ == "__main__":
    main(sys.argv[1:])
