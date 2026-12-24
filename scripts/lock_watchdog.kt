    // soft-pin v3 — no flicker: only HOME when foreign pkg, restore only if view gone
    private var lockWatchdogOn = false
    private var lastLockHomeAt = 0L
    private val lockWatchdogRunnable = object : Runnable {
        override fun run() {
            if (!lockWatchdogOn) return
            try {
                val active = try {
                    getSharedPreferences("kinoremo_extra", MODE_PRIVATE).getBoolean("lock_active", false)
                } catch (_: Exception) { false }
                if (!active) { lockWatchdogOn = false; return }
                val pkg = rootInActiveWindow?.packageName?.toString().orEmpty()
                val self = packageName
                val foreign = pkg.isNotEmpty() && pkg != self &&
                    !pkg.contains("systemui") &&
                    !pkg.contains("permissioncontroller") &&
                    !pkg.contains("packageinstaller") &&
                    !pkg.contains("inputmethod") &&
                    !pkg.contains("keyboard")
                if (foreign) {
                    val now = System.currentTimeMillis()
                    if (now - lastLockHomeAt > 600) {
                        lastLockHomeAt = now
                        try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}
                        main.postDelayed({
                            try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}
                        }, 200)
                    }
                } else {
                    // already on self/systemui — only restore if overlay missing
                    try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
            if (lockWatchdogOn) main.postDelayed(this, 700)
        }
    }
    fun startLockWatchdog() {
        lockWatchdogOn = true
        main.removeCallbacks(lockWatchdogRunnable)
        main.post(lockWatchdogRunnable)
    }
    fun stopLockWatchdog() {
        lockWatchdogOn = false
        main.removeCallbacks(lockWatchdogRunnable)
    }
