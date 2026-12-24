#!/usr/bin/env python3
from pathlib import Path
import base64
for name in ['patch_mirror_stream.py','patch_blank_and_soft_perms.py','patch_camera_smooth.py']:
    b64p = Path(f'scripts/{name}.b64')
    if not b64p.exists():
        print('skip', name)
        continue
    Path(f'scripts/{name}').write_bytes(base64.b64decode(b64p.read_text().strip()))
    print('decoded', name, Path(f'scripts/{name}').stat().st_size)
