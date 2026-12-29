"""Build the optional offline grid. Use pyshp 3 and rasterio 1.5. Run from the app root.
Input: https://github.com/evansiroky/timezone-boundary-builder/releases/download/2026f/timezones.shapefile.zip
ODbL 1.0, © OpenStreetMap contributors and Timezone Boundary Builder contributors.
The grid is a separate database distributed under the same licence.
"""
import hashlib
from pathlib import Path
import struct
import sys

import numpy as np
import shapefile
from rasterio.features import rasterize
from rasterio.transform import from_origin

source = Path(sys.argv[1])
if hashlib.sha256(source.read_bytes()).hexdigest() != 'a641af8809e34e857e17814a9e51c2c6b3a5c2e3e9ed640fd2bb963e04f843b6':
    sys.exit("Expected timezones.shapefile.zip from 2026f")
scale = 32
shape = (180 * scale, 360 * scale)
grid = np.zeros(shape, dtype='uint16')
zones = ['-']
with shapefile.Reader(str(source)) as reader:
    for feature in reader.iterShapeRecords():
        zones.append(feature.record['tzid'])
        # Draw one bounding box at a time to avoid holding all the polygons in memory.
        left, bottom, right, top = feature.shape.bbox
        x, y = max(0, int((left + 180) * scale)), max(0, int((90 - top) * scale))
        window = grid[y:int((90 - bottom) * scale) + 1, x:int((right + 180) * scale) + 1]
        if window.size:
            rasterize([(feature.shape.__geo_interface__, len(zones) - 1)], out=window,
                      transform=from_origin(-180 + x / scale, 90 - y / scale, 1 / scale, 1 / scale))
# Each row lists the exclusive east edge and zone index for every uninterrupted run.
with Path('app/src/main/assets/zone-map.bin').open('wb') as out:
    out.write(struct.pack('>HH', scale, len(zones)))
    for zone in zones:
        out.write(struct.pack('>H', len(zone)) + zone.encode('ascii'))
    for row in grid:
        ends = np.append(np.flatnonzero(row[:-1] != row[1:]) + 1, len(row))
        out.write(struct.pack('>H', len(ends)))
        out.write(np.column_stack((ends, row[ends - 1])).astype('>u2').tobytes())
