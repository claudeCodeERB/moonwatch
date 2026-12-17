import csv
import io
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image

root = Path(__file__).resolve().parent.parent
sheets = root / "reference" / "images" / "sheets"
agent = sys.argv[1] if len(sys.argv) > 1 else "moonwatch-reference-fetch/1.0"
for row in csv.DictReader(open(sheets / "SOURCES.csv", encoding="utf-8")):
    target = sheets / f"{int(row['stevenson_no']):02d}.jpg"
    if target.exists():
        continue
    request = urllib.request.Request(urllib.parse.quote(row["image_url"], safe=":/%"), headers={"User-Agent": agent})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            image = Image.open(io.BytesIO(response.read())).convert("RGB")
    except urllib.error.URLError as e:
        print(f"{target.name}: {e}")
        continue
    image.thumbnail((1200, 1200))
    image.save(target, quality=82)
    print(f"{target.name}: saved")
    time.sleep(2)
