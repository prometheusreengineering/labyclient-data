#!/usr/bin/env python3
"""Downloads LabyMod's public cosmetic index: catalog.py <catalog.json>

Writes its published cosmetics as a JSON object of their entries by id, as LabyMod sends them.
"""
import json
import sys
import urllib.request

INDEX = "https://dl.labymod.net/cosmetics/index.json"


def main(out):
    request = urllib.request.Request(INDEX, headers={"User-Agent": "prometheus-labyclient-data-ci"})
    with urllib.request.urlopen(request, timeout=60) as response:
        cosmetics = json.load(response)["cosmetics"]
    published = {i: entry for i, entry in cosmetics.items() if not entry.get("draft")}
    if not published:
        sys.exit(f"{INDEX} lists no cosmetics")
    with open(out, "w", encoding="utf-8") as file:
        json.dump(published, file)
    print(f"{len(published)} cosmetics in LabyMod's index")


if __name__ == "__main__":
    main(*sys.argv[1:])
