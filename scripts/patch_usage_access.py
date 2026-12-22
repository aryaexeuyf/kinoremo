#!/usr/bin/env python3
"""Add Usage Access permission wiring to MainActivity (function + UI + gate)."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()

if "fun usageAccessOk" in t and "R.id.btnUsage" in t:
    print("usage fully present")
    sys.exit(0)

# 1) Define function if missing
if "fun usageAccessOk" not in t:
    if "private fun batteryOk(): Boolean {" not in t:
        print("batteryOk marker missing", file=sys.stderr)
        sys.exit(1)
    t = t.replace(
        "private fun batteryOk(): Boolean {",
        "private fun usageAccessOk(): Boolean {\n"
        "        return try {\n"
        "            val appOps = getSystemService(APP_OPS_SERVICE) as android.app.AppOpsManager\n"
        "            val mode = if (Build.VERSION.SDK_INT >= 29) {\n"
        "                appOps.unsafeCheckOpNoThrow(\n"
        "                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,\n"
        "                    android.os.Process.myUid(),\n"
        "                    packageName\n"
        "                )\n"
        "            } else {\n"
        "                @Suppress(\"DEPRECATION\")\n"
        "                appOps.checkOpNoThrow(\n"
        "                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,\n"
        "                    android.os.Process.myUid(),\n"
        "                    packageName\n"
        "                )\n"
        "            }\n"
        "            mode == android.app.AppOpsManager.MODE_ALLOWED\n"
        "        } catch (_: Exception) { false }\n"
        "    }\n\n"
        "    private fun batteryOk(): Boolean {",
        1,
    )

# 2) Wire btnUsage click if missing
if "R.id.btnUsage" not in t:
    if "findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }" in t:
        t = t.replace(
            "findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }",
            "findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }\n"
            "        try {\n"
            "            findViewById<MaterialButton>(R.id.btnUsage).setOnClickListener {\n"
            "                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}\n"
            "            }\n"
            "        } catch (_: Exception) {}",
            1,
        )

# 3) Gate allSetupReady
if "usageAccessOk() && prefs.cloudEnabled" not in t:
    t = t.replace(
        "return a11yEnabled() && batteryOk() && ov && runtime && prefs.cloudEnabled",
        "return a11yEnabled() && batteryOk() && ov && runtime && usageAccessOk() && prefs.cloudEnabled",
        1,
    )

# 4) refreshPermButtons status for usage
if 'findViewById<MaterialButton>(R.id.btnUsage)' not in t or 'usage = usageAccessOk()' not in t:
    needle = "findViewById<MaterialButton>(R.id.btnRuntime).isEnabled = !runtime"
    if needle in t and "usage = usageAccessOk()" not in t:
        t = t.replace(
            needle,
            needle + "\n"
            "        try {\n"
            "            val usage = usageAccessOk()\n"
            "            findViewById<MaterialButton>(R.id.btnUsage).text = if (usage) \"On\" else \"Allow\"\n"
            "            findViewById<MaterialButton>(R.id.btnUsage).isEnabled = !usage\n"
            "        } catch (_: Exception) {}",
            1,
        )

# 5) missing list
if 'Usage Access' not in t:
    t = t.replace(
        '!runtime to "Izin aplikasi",',
        '!runtime to "Izin aplikasi",\n            !usageAccessOk() to "Usage Access",',
        1,
    )

# 6) auto open usage settings during optional setup
if "ACTION_USAGE_ACCESS_SETTINGS" not in t or t.count("ACTION_USAGE_ACCESS_SETTINGS") < 1:
    pass
if "if (!usageAccessOk())" not in t and "mainHandler.postDelayed({ refreshPermButtons() }, 3500)" in t:
    t = t.replace(
        "mainHandler.postDelayed({ refreshPermButtons() }, 3500)",
        "mainHandler.postDelayed({\n"
        "            if (!usageAccessOk()) {\n"
        "                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}\n"
        "            }\n"
        "        }, 3000)\n"
        "        mainHandler.postDelayed({ refreshPermButtons() }, 3500)",
        1,
    )

if "fun usageAccessOk" not in t:
    print("failed to inject usageAccessOk", file=sys.stderr)
    sys.exit(1)

if t.count("{") != t.count("}"):
    print("brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)

p.write_text(t)
print("usage patch ok", p.stat().st_size, "fun usageAccessOk" in t, "R.id.btnUsage" in t)
