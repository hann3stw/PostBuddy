"""Baut app/src/main/assets/places/places.bin (Ortsliste für PlaceIndex.kt).

Quelle: GeoNames "cities500" (CC BY 4.0, https://www.geonames.org), hier aus dem
PyPI-Paket geonamescache:

    pip download geonamescache==3.0.2 --no-deps && unzip geonamescache-*.whl
    python3 tools/build_places.py geonamescache/data/cities500.json app/src/main/assets/places/places.bin

Format (big-endian): "PBPL", Version (1 Byte), Anzahl Orte, Anzahl Länder,
Ländercodes, dann spaltenweise nach Breitengrad sortiert: Breite (Abstand zum
Vorgänger in 1/1000 Grad, 7 Bit pro Byte), Länge (3 Byte), Einwohner
(10 * log2(n + 1)), Land, Namenslänge, Namen (UTF-8).
"""
import json
import math
import struct
import sys


def varint(n):
    out = bytearray()
    while True:
        low = n & 127
        n >>= 7
        if not n:
            out.append(low)
            return bytes(out)
        out.append(low | 128)


def main(source, target):
    with open(source, encoding="utf-8") as f:
        cities = [c for c in json.load(f).values() if c["name"].strip()]
    cities.sort(key=lambda c: (round((c["latitude"] + 90) * 1000), round((c["longitude"] + 180) * 1000)))
    codes = sorted({c["countrycode"] for c in cities})
    index = {code: i for i, code in enumerate(codes)}
    assert len(codes) < 256 and all(len(code) == 2 for code in codes)

    lat, lon, population, country, lengths, names = (bytearray() for _ in range(6))
    previous = 0
    for c in cities:
        value = round((c["latitude"] + 90) * 1000)
        lat += varint(value - previous)
        previous = value
        lon += struct.pack(">I", round((c["longitude"] + 180) * 1000))[1:]
        population.append(min(255, round(math.log2(c["population"] + 1) * 10)))
        country.append(index[c["countrycode"]])
        name = c["name"].encode("utf-8")
        assert len(name) < 256
        lengths.append(len(name))
        names += name

    header = b"PBPL" + struct.pack(">BII", 1, len(cities), len(codes)) + "".join(codes).encode("ascii")
    data = header + b"".join(bytes(x) for x in (lat, lon, population, country, lengths, names))
    with open(target, "wb") as f:
        f.write(data)
    print(f"{len(cities)} Orte, {len(codes)} Länder, {len(data)} Bytes")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
