#!/usr/bin/env python3
from pathlib import Path
import base64, sys
b = Path('scripts/patch_extra_stability.b64')
if not b.exists() or b.stat().st_size < 100:
    print('no b64'); sys.exit(0)
try:
    data = base64.b64decode(b.read_text().strip())
    Path('scripts/patch_extra_stability.py').write_bytes(data)
    print('decoded stability', len(data))
except Exception as e:
    print('decode fail', e)
