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
images = root / "reference" / "images"
agent = sys.argv[1] if len(sys.argv) > 1 else "moonwatch-reference-fetch/1.0"
missing = 0
for row in csv.DictReader(open(images / "SOURCES.csv", encoding="utf-8")):
    target = images / f"{int(row['stevenson_no']):02d}.jpg"
    if target.exists():
        continue
    request = urllib.request.Request(urllib.parse.quote(row["file_url"], safe=":/%"), headers={"User-Agent": agent})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            data = response.read()
    except urllib.error.HTTPError as e:
        print(f"{target.name}: HTTP {e.code}, try again later")
        missing += 1
        time.sleep(30)
        continue
    image = Image.open(io.BytesIO(data)).convert("RGB")
    image.thumbnail((1000, 1000))
    image.save(target, quality=85, optimize=True)
    print(f"{target.name}: saved")
    time.sleep(5)
print(f"{missing} still missing" if missing else "all reference images present")
