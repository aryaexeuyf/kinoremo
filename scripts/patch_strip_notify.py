#!/usr/bin/env python3
from pathlib import Path
p = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
t = p.read_text()
if "notifyAutoPermFailed" not in t:
    print("no notify refs")
else:
    t = t.replace("try { ExtraControl.notifyAutoPermFailed() } catch (_: Exception) {}", "Log.w(TAG, \"auto-perm max rounds\")")
    t = t.replace("ExtraControl.notifyAutoPermFailed()", "Log.w(TAG, \"auto-perm max rounds\")")
    p.write_text(t)
    print("stripped notifyAutoPermFailed", t.count("notifyAutoPermFailed"))
