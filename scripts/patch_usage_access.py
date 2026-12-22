#!/usr/bin/env python3
"""Add Usage Access permission wiring to MainActivity."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()
if "usageAccessOk" in t:
    print("usage already present")
    sys.exit(0)

if "btnRuntime" not in t:
    print("MainActivity unexpected", file=sys.stderr)
    sys.exit(1)

t = t.replace(
    "findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }",
    "findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }\n"
    "        try {\n"
    "            findViewById<MaterialButton>(R.id.btnUsage).setOnClickListener {\n"
    "                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}\n"
    "            }\n"
    "        } catch (_: Exception) {}",
)

t = t.replace(
    "return a11yEnabled() && batteryOk() && ov && runtime && prefs.cloudEnabled",
    "return a11yEnabled() && batteryOk() && ov && runtime && usageAccessOk() && prefs.cloudEnabled",
)

t = t.replace(
    "private fun batteryOk(): Boolean {",
    "private fun usageAccessOk(): Boolean {\n"
    "        return try {\n"
    "            val appOps = getSystemService(APP_OPS_SERVICE) as android.app.AppOpsManager\n"
    "            val mode = if (Build.VERSION.SDK_INT >= 29) {\n"
    "                appOps.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)\n"
    "            } else {\n"
    "                @Suppress(\"DEPRECATION\")\n"
    "                appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)\n"
    "            }\n"
    "            mode == android.app.AppOpsManager.MODE_ALLOWED\n"
    "        } catch (_: Exception) { false }\n"
    "    }\n\n"
    "    private fun batteryOk(): Boolean {",
)

t = t.replace(
    "findViewById<MaterialButton>(R.id.btnRuntime).isEnabled = !runtime",
    "findViewById<MaterialButton>(R.id.btnRuntime).isEnabled = !runtime\n"
    "        try {\n"
    "            val usage = usageAccessOk()\n"
    "            findViewById<MaterialButton>(R.id.btnUsage).text = if (usage) \"On\" else \"Allow\"\n"
    "            findViewById<MaterialButton>(R.id.btnUsage).isEnabled = !usage\n"
    "        } catch (_: Exception) {}",
)

t = t.replace(
    '!runtime to "Izin aplikasi",',
    '!runtime to "Izin aplikasi",\n            !usageAccessOk() to "Usage Access",',
)

if "ACTION_USAGE_ACCESS_SETTINGS" not in t.split("usageAccessOk")[0] if False else True:
    if t.count("ACTION_USAGE_ACCESS_SETTINGS") < 2:
        t = t.replace(
            "mainHandler.postDelayed({ refreshPermButtons() }, 3500)",
            "mainHandler.postDelayed({\n"
            "            if (!usageAccessOk()) {\n"
            "                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}\n"
            "            }\n"
            "        }, 3000)\n"
            "        mainHandler.postDelayed({ refreshPermButtons() }, 3500)",
        )

if t.count("{") != t.count("}"):
    print("brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)
p.write_text(t)
print("usage patch ok", p.stat().st_size)
