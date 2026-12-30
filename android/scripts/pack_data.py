"""Packs a region's game data into the app's assets.

Usage: pack_data.py <belfast checkout> <assets dir> [region]

Writes <assets dir>/data.zip (the files under data/<region>) and
<assets dir>/data.version, a hash of their names and contents, which the app
compares to decide whether to extract the data again. <assets dir>/game.version
names the region and the game version the data comes from.
"""

import hashlib
import json
import os
import sys
import zipfile


def main() -> None:
    checkout, assets = sys.argv[1], sys.argv[2]
    region = sys.argv[3] if len(sys.argv) > 3 else "EN"
    assets = os.path.abspath(assets)
    os.makedirs(assets, exist_ok=True)
    os.chdir(checkout)

    source = os.path.join("data", region)
    if not os.path.isdir(source):
        sys.exit(f"no game data at {os.path.abspath(source)}")

    digest = hashlib.sha256()
    out = os.path.join(assets, "data.zip")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for root, dirs, files in os.walk(source):
            dirs.sort()
            for name in sorted(files):
                path = os.path.join(root, name)
                arcname = path.replace(os.sep, "/")
                archive.write(path, arcname)
                digest.update(arcname.encode())
                with open(path, "rb") as f:
                    digest.update(f.read())

    with open(os.path.join(assets, "data.version"), "w") as f:
        f.write(digest.hexdigest()[:16])
    with open(os.path.join("data", "versions.json"), encoding="utf-8") as f:
        client = json.load(f)[region]["client"]
    with open(os.path.join(assets, "game.version"), "w") as f:
        f.write(f"{region} {client}")
    print(f"data.zip: {os.path.getsize(out) // (1024 * 1024)} MB")


if __name__ == "__main__":
    main()
