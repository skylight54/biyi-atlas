"""Copy saved chunk samples and region geometry to an isolated survey test directory."""
import argparse
import gzip
import json
import math
from pathlib import Path
import struct
import zlib

parser = argparse.ArgumentParser()
parser.add_argument("content", type=Path)
parser.add_argument("region_dir", type=Path)
parser.add_argument("output", type=Path)
parser.add_argument("--full-region")
args = parser.parse_args()
target = args.output.resolve()
target.mkdir(parents=True, exist_ok=True)
areas = json.loads(args.content.read_text("utf-8-sig"))["Regions"]["list"]
cases = []
for area in areas:
    polygon = area["outline"]
    points = [(area["labelX"], area["labelZ"]), polygon[0], polygon[len(polygon)//2]]
    positions = [(math.floor(x/16), math.floor(z/16)) for x,z in points]
    if area["id"] == args.full_region:
        xs, zs = zip(*polygon)
        positions = [(cx,cz) for cz in range(math.floor(min(zs)/16),math.ceil(max(zs)/16))
                     for cx in range(math.floor(min(xs)/16),math.ceil(max(xs)/16))]
    for cx,cz in dict.fromkeys(positions):
        region = args.region_dir / f"r.{cx//32}.{cz//32}.mca"
        if not region.is_file():
            continue
        with region.open("rb") as stream:
            stream.seek(4*((cx%32)+(cz%32)*32))
            offset = int.from_bytes(stream.read(3),"big")
            if not offset:
                continue
            stream.seek(offset*4096)
            size,codec = struct.unpack(">IB",stream.read(5))
            raw = stream.read(size-1)
        if codec not in (1,2,3):
            raise ValueError(f"Unsupported chunk encoding {codec} in {region}")
        data = raw if codec==3 else zlib.decompress(raw,31 if codec==1 else 15)
        (target/f"{cx}_{cz}.nbt.gz").write_bytes(gzip.compress(data,mtime=0))
        cases.append(dict(id=area["id"],cx=cx,cz=cz,outline=polygon))
(target/"manifest.json").write_text(json.dumps(cases),encoding="utf-8")
