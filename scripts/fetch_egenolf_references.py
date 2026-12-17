import csv
import io
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image

root = Path(__file__).resolve().parent.parent
target_dir = root / "reference" / "images" / "sheets"
target_dir.mkdir(parents=True, exist_ok=True)
agent = sys.argv[1] if len(sys.argv) > 1 else "moonwatch-reference-fetch/1.0"


def get(url):
    request = urllib.request.Request(urllib.parse.quote(url, safe=":/%?=&"), headers={"User-Agent": agent})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read()


pages = {}
for row in csv.DictReader(open(root / "reference" / "comps.csv", encoding="utf-8")):
    if "Egenolf" in row["venue"] and "/products/" in row["url"]:
        pages.setdefault(int(row["stevenson_no"]), row["url"])

sources = [("stevenson_no", "page", "image_url", "note")]
for design, page in sorted(pages.items()):
    target = target_dir / f"{design:02d}.jpg"
    try:
        product = json.loads(get(page.split("?")[0] + ".json"))["product"]
        image_url = product["images"][0]["src"]
        if not target.exists():
            image = Image.open(io.BytesIO(get(image_url))).convert("RGB")
            image.thumbnail((1400, 1400))
            image.save(target, quality=88)
        sources.append((design, page, image_url.split("?")[0], "Egenolf Gallery sale photo, full sheet"))
        print(f"{target.name}: ok")
    except (urllib.error.URLError, KeyError, IndexError, ValueError) as e:
        print(f"{target.name}: {e}")
    time.sleep(2)

with open(target_dir / "SOURCES.csv", "w", newline="", encoding="utf-8") as f:
    csv.writer(f).writerows(sources)
