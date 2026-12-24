#!/usr/bin/env python3
from pathlib import Path
p = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
t = p.read_text()
old = t
t = t.replace("try { ExtraControl.notifyAutoPermFailed() } catch (_: Exception) {}", "")
t = t.replace("ExtraControl.notifyAutoPermFailed()", "")
t = t.replace('Log.w(TAG, "auto-perm")', "")
t = t.replace("Log.w(TAG, \"auto-perm\")", "")
if t != old:
    p.write_text(t)
    print("stripped notify/log refs")
else:
    print("clean")
