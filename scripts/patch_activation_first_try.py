#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/CloudBridge.kt")
t = p.read_text()
if "ACTIVATE_FIRST_TRY_V2" in t and "activatePremiumCodeBody" in t:
    print("activation already patched")
    sys.exit(0)

old_claim = """                val canClaim = (st == \"waiting\" || st.isEmpty()) && owner.isNullOrBlank()
                val alreadyClaimedHere = owner == installationId &&
                    (st == \"connecting\" || st == \"connected\" || st == \"waiting\")
                // Allow one-shot retry: if previous attempt left \"connecting\" without owner, reclaim
                val reclaimOrphan = st == \"connecting\" && owner.isNullOrBlank()
                if (!canClaim && !alreadyClaimedHere && !reclaimOrphan) return Transaction.abort()"""

new_claim = """                // ACTIVATE_FIRST_TRY_V2
                val canClaim = (st == \"waiting\" || st.isEmpty() || st == \"pending\") && owner.isNullOrBlank()
                val alreadyClaimedHere = !owner.isNullOrBlank() && owner == installationId
                val reclaimOrphan = (st == \"connecting\" || st == \"connected\") && owner.isNullOrBlank()
                if (!canClaim && !alreadyClaimedHere && !reclaimOrphan) return Transaction.abort()"""

if old_claim not in t:
    print("claim block missing", file=sys.stderr)
    sys.exit(1)
t = t.replace(old_claim, new_claim, 1)

sig = "fun activatePremiumCode(rawCode: String, callback: (Boolean, String) -> Unit) {"
if sig not in t:
    print("sig missing", file=sys.stderr)
    sys.exit(1)

t = t.replace(
    sig,
    "fun activatePremiumCode(rawCode: String, callback: (Boolean, String) -> Unit) {\n"
    "        activatePremiumCodeBody(rawCode.trim().uppercase(), 0, callback)\n"
    "    }\n\n"
    "    private fun activatePremiumCodeBody(rawCode: String, attempt: Int, callback: (Boolean, String) -> Unit) {",
    1,
)

old_fail = """                if (error != null || !committed) {
                    val message = if (error != null) {
                        \"Gagal memvalidasi kode. Periksa koneksi internet.\"
                    } else {
                        \"Kode Premium tidak ditemukan atau sudah digunakan.\"
                    }
                    main.post { callback(false, message) }
                    return
                }"""

new_fail = """                if (error != null || !committed) {
                    if (attempt < 4) {
                        main.postDelayed({ activatePremiumCodeBody(rawCode, attempt + 1, callback) }, 400L + attempt * 200L)
                        return
                    }
                    val message = if (error != null) {
                        \"Gagal memvalidasi kode. Periksa koneksi internet.\"
                    } else {
                        \"Kode Premium tidak ditemukan atau sudah digunakan.\"
                    }
                    main.post { callback(false, message) }
                    return
                }"""

if old_fail not in t:
    print("fail block missing", file=sys.stderr)
    sys.exit(1)
t = t.replace(old_fail, new_fail, 1)

old_null = """        if (p == null) {
            callback(false, \"Aplikasi belum siap. Coba kembali.\")
            return
        }"""
new_null = """        if (p == null) {
            if (attempt < 4) {
                main.postDelayed({ activatePremiumCodeBody(rawCode, attempt + 1, callback) }, 300)
                return
            }
            callback(false, \"Aplikasi belum siap. Coba kembali.\")
            return
        }"""
if old_null not in t:
    print("null block missing", file=sys.stderr)
    sys.exit(1)
t = t.replace(old_null, new_null, 1)

if t.count("{") != t.count("}"):
    print("brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)
p.write_text(t)
print("activation ok", p.stat().st_size)
