"""Collect download and daily-use numbers of the Android app from GitHub.

GitHub counts how often every release file is downloaded. This reads:
  - the APK files of all releases  -> total downloads, including in-app updates
  - checkin.txt of "app-checkin"   -> one download per device and day (CheckIn.kt)

Run by hand to see the current numbers, or with a folder to append them to
app-stats.csv there and to write the two README badges:

    python tools/app_stats.py [folder]

The counts are estimates. A download is not a person, and a device that is
offline, or whose owner switched counting off, is not counted.
"""
import csv
import datetime
import json
import os
import sys
import urllib.request

REPO = "waivit/Maxus9EV_ODBII"
FIELDS = ["date", "downloads_total", "checkins_total", "checkins_since_last"]


def releases():
    page = 1
    while True:
        url = f"https://api.github.com/repos/{REPO}/releases?per_page=100&page={page}"
        req = urllib.request.Request(url, headers={"User-Agent": "app-stats"})
        if os.environ.get("GITHUB_TOKEN"):
            req.add_header("Authorization", "Bearer " + os.environ["GITHUB_TOKEN"])
        with urllib.request.urlopen(req, timeout=30) as r:
            batch = json.load(r)
        yield from batch
        if len(batch) < 100:
            return
        page += 1


def count(all_releases):
    downloads = checkins = 0
    for rel in all_releases:
        for asset in rel["assets"]:
            if asset["name"].endswith(".apk"):
                downloads += asset["download_count"]
            elif rel["tag_name"] == "app-checkin" and asset["name"] == "checkin.txt":
                checkins += asset["download_count"]
    return downloads, checkins


def update(rows, today, downloads, checkins):
    """One row per day. Running twice on a day replaces that day's row."""
    rows = [r for r in rows if r["date"] != today]
    last = int(rows[-1]["checkins_total"]) if rows else None
    # The count starts again from zero if the file is ever uploaded anew.
    since = "" if last is None else checkins - last if checkins >= last else checkins
    rows.append(dict(zip(FIELDS, [today, downloads, checkins, since])))
    return rows


def badge(label, message, color="blue"):
    return {"schemaVersion": 1, "label": label, "message": str(message), "color": color}


def main():
    downloads, checkins = count(releases())
    print(f"downloads: {downloads}   daily check-ins so far: {checkins}")
    if len(sys.argv) < 2:
        return
    folder = sys.argv[1]
    path = os.path.join(folder, "app-stats.csv")
    rows = []
    if os.path.exists(path):
        with open(path, newline="", encoding="utf-8") as f:
            rows = list(csv.DictReader(f))
    rows = update(rows, datetime.datetime.now(datetime.timezone.utc).date().isoformat(), downloads, checkins)
    with open(path, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, FIELDS)
        w.writeheader()
        w.writerows(rows)
    since = rows[-1]["checkins_since_last"]
    for name, data in (("downloads", badge("downloads", downloads)),
                       ("active", badge("devices per day", "n/a" if since == "" else since, "brightgreen"))):
        with open(os.path.join(folder, f"badge-{name}.json"), "w", encoding="utf-8") as f:
            json.dump(data, f)


if __name__ == "__main__":
    main()
